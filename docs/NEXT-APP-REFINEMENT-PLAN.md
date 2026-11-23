# Plan: next app-side refinement — universal schema support, evidence-driven routing, family nesting, vendor scrub, screen coverage

> **Superseded by [FINAL-APP-REFINEMENT-PLAN.md](FINAL-APP-REFINEMENT-PLAN.md).** Every item here
> shipped in `d33c555` (single SchemaRegistry, no-restart imports, data-first Q-Bank families,
> SampleVendor scrub, static screen coverage). Continue with the FINAL plan for the remaining
> close-out (now shipped in the final refinement): container imports, B1/B2/B3 and final verification. The analysis below is kept as the
> original approved plan for history.

Status: **implemented on `rewrite/data-core`** (single SchemaRegistry, no-restart import rewiring, data-first Q-Bank families, SampleVendor scrub, static screen coverage; 21 CI self-tests green). The H3 device gate remains pending. The analysis below is the original approved plan; see the commit message for what shipped. Baseline tree was clean at `d7ec939`.

Global constraints for every step below: no INTERNET permission, no bundled data, no fabricated labels, no `data:`/`table:`/`file:` browser route, v3 + compat import paths continue to work, atomic single-pass import unchanged, cold-start safe (no state writes in composition), platform-neutral/commonMain logic where possible. The Kate branch is an ancestor; the architecture agent verifies that separately.

---

## Item 1 — "Support all data structures in the app so all their modules get supported"

### Root cause (verified)
Schema recognition is split across **three different vocabularies**, so a DB can be valid and installed yet unrecognised at runtime:

- `SqliteMedRepository.knownSchema()` (`shared/src/jvmCommonMain/.../data/SqliteMedRepository.kt:1335-1344`) hard-codes only 7 signatures: `questions`; `toc`+`docs`; `topics`/`topic_asset`; `glossary`; `drugs`+`drug_dosing_rules`; `diseases`+`aliases`; `entries`. It misses lexidocs (`document`+`field`), `sanford_*`, `openfda_labels`, `rxnorm_labels`, `ddx`, `visualdx`, flashcards and concept graphs.
- `JvmPacks.detectSchemaKind()` (`.../data/packs/JvmPacks.kt:974-995`) is the import-time classifier and knows 11 shapes (`flashcard`, `qbank`, `uptodate`, `article`, `lexi-drugs`/`lexidocs.v1`, `drugs`, `glossary`, `disease`, `visualdx`, `search-index`, `sqlite.generic`), but its result only becomes `manifest.capabilities` / v3 `type` (`:833-852`) and is never reused by the runtime reader check.
- `ModuleGroups.kt:55-100` defines a third set of token/table sets for grouping (`DRUG_TABLES`, `GLOSSARY_TABLES`, `SEARCH_TABLES`, …), and mostly duplicates the two above.
- `GenericDbRef.knownSchema` is a bare `Boolean` (`.../data/MedRepository.kt:218-222`). UI uses it only to print "Reader available" vs "Metadata only" (`.../ui/sheets/ModulesSheet.kt:214`, `:658-662`, `:693-697`) with a generic sentence that never names the target screen. Worse, `entries` (a search feed) currently yields `knownSchema=true`, so a hidden internal feed is falsely badged "Reader available".
- The generic path itself is sound and must be kept: `genericDbIndex()` (`:1270-1294`) exposes **every** installed SQLite file from `sqlite_master` with bounded reads, skips corrupt files per-file (`:1278-1284`), and `GenericDbDetailSheet` (`ModulesSheet.kt:641-703`) is metadata-only. Unknown-but-valid structures therefore already get a screen; what is missing is recognition and correct section routing.

### Change sites
1. **New** `shared/src/commonMain/kotlin/com/medos/mobile/data/SchemaRegistry.kt`.
2. `SqliteMedRepository.kt:1323-1326` (`genericDbRef` construction), `:1335-1344` (`knownSchema`).
3. `MedRepository.kt:218-222` (`GenericDbRef` — add a defaulted field).
4. `JvmPacks.kt:974-995` (`detectSchemaKind` delegate).
5. `ModuleGroups.kt:145-228` (`kindOf` / `kindOfDb` use registry evidence).
6. `ModulesSheet.kt:214`, `:658-662`, `:693-697` (badge + honest copy).
7. New `SchemaRegistrySelfTest.kt` (jvmCommonMain), registered as the 18th CI test in `desktopApp/.../Main.kt:40-58`.

### Fix
Add a pure, ordered registry of `SchemaSignature(role, version, section: ModuleGroupKind?, requiredTables, anyTables, pathTokens, hintTokens)` and a single entry point `detectSchema(tables: Collection<String>, path: String, hint: String = ""): SchemaSignature?` (first match, specific before generic). `section` reuses the existing `ModuleGroupKind` (`QUIZ_BANKS`, `LIBRARIES`, `DRUGS`, `TOOLS`, `GLOSSARY`, `REFERENCE`, `SEARCH_FEEDS`); unknown structures return `null` and stay metadata-only. Seed rows from the evidence already in the code and from the Data Integrity report received so far:

`questions+answers`→QBANK; cards/questions-only→flashcard/QBANK; `docs+toc+graphics` or `utd` path→UPTODATE/LIBRARIES; `docs+toc`→article/LIBRARIES; `document+field`→lexidocs/DRUGS; `drugs`/`drug_dosing_rules`/`sanford_*`/`openfda_labels`/`rxnorm_labels`/`drug`+`library` tokens→DRUGS; `glossary`/`glossary_fts`→GLOSSARY; `diseases+aliases`/`disease_algorithms`→REFERENCE; `ddx`/`ddx_*`→LIBRARIES; `conditions+images` or `visualdx` path→LIBRARIES; `entries`/`entries_fts`/`idx-*` path→SEARCH_FEEDS (hidden, **not** a reader); 2+ of `concept_links`/`content_concepts`/`entities`→SEARCH_FEEDS; `tool`/`model`/`anatomy`/`3d`/`assets` path or media-only pack→TOOLS.

Then: `detectSchemaKind()` returns `sig?.role to sig?.version` (fallback `"sqlite" to "sqlite.generic"`), preserving its current callers; `knownSchema = detectSchema(...)?.let { it.section != null && it.section != SEARCH_FEEDS } == true`; add `val schemaKind: String = ""` to `GenericDbRef` (default keeps every existing constructor and fixture compiling) and populate it at `:1323-1326`; `ModuleGroups.kindOfDb()` prefers `detectSchema(names + dbTokens + relPath)?.section` before its token fallback, and `kindOf()` reads the same roles from `manifest.capabilities`; the detail sheet shows the matched section name and a link to that section, while search feeds and unknowns keep the honest "metadata only" copy. When the Data Integrity agent's final inventory lands, add signatures only — no UI or classifier-structure change.

### Acceptance
- Every SQLite file in an installed pack appears exactly once in `genericDbIndex()`; corrupt/unreadable files are skipped with a warning, never fabricated.
- Every known shape gets `knownSchema=true`, a non-blank `schemaKind`, and lands in the section that owns its reader; search feeds are hidden and are **not** badged "Reader available".
- Unknown-but-valid structures still get a metadata-only detail screen (no crash, no row browser).
- Adding a newly discovered schema = one registry row + one self-test case; no hardcoded zip names, no new route, no UI change.
- Both self-test suites pass; no INTERNET, no bundled/fabricated data.

---

## Item 2 — "Each installed module fetches what it does & rewire it with app functionality (lexi → Drugs), evidence-driven and exhaustive, no restart, no hardcoded names"

### Root cause (verified)
The runtime wiring is already correct and complete; the defect is that the **evidence** it consumes is the split vocabulary from Item 1:

- Import writes roles into the manifest: `JvmPacks.kt:833-852` (compat) and the v3 path both call `detectSchemaKind` and add `role` to `capabilities`/`type`.
- After a successful import, `ImportController.kt:327` (once per batch), `:427` and `:464` call `repo.invalidate()`; rescan calls `p.store.invalidate()` at `:203` and `repo.invalidate()` only if the installed set changed at `:216`.
- `SqliteMedRepository.invalidate()` (`:1162-1179`) clears `quizDbs`, `quizBanksCache`, `genericDbIndexCache`, connections and bumps `_changes` (`:1178`).
- `JvmPackStore.invalidate()` (`JvmPacks.kt:190-195`) clears `byDir`, `nested`, `nestedSynthetic`, `all`.
- `MedApp.kt:96-97` collects `repo.changes` and calls `repoData.reload()`; `RepoData.reload()` (`ui/RepoData.kt:102-120`) rebuilds `documents`, `clinicalArticles`, `quizBanks`, `drugs`, `genericDbIndex` and `glossaryCount`. The sheet host recomputes `classify(installed, genericDbIndex)` from those snapshots with `remember`, so no restart is needed today.
- Missing: a single evidence source means a shape can be classified as `lexidocs.v1` at import but reported `knownSchema=false` / grouped into the wrong section at runtime (the exact "lexi should be in Drugs" complaint). There is also a low-risk edge case: a re-import that updates a pack **in place** with the same id/version leaves the installed set unchanged, so `rescan()` at `:216-220` skips `repo.invalidate()`; the normal import paths at `:327/:427/:464` do invalidate, so this only affects a manual rescan after an external file swap.

### Change sites
Same as Item 1, plus a focused self-test: new `ImportRewireSelfTest.kt` (jvmCommonMain) registered after `ModuleGroupsSelfTest`, and an optional one-line hardening at `ImportController.kt:203-220` (invalidate the repository after any successful in-place manifest change, not only a set change).

### Fix
Make `SchemaRegistry` the single source of truth consumed at import time, at runtime recognition and at grouping time. `GenericDbRef.schemaKind` carries the matched role into the UI. Add a JVM self-test that (1) writes a synthetic v3/compat pack containing a lexidocs DB and a new qbank subject DB, (2) imports it through the existing `JvmPackInstaller` path, (3) calls `store.invalidate()` + `repo.invalidate()` (the same sequence as `ImportController`), (4) asserts `repo.genericDbIndex()` reports the roles, `classify(...)` places them in DRUGS and QUIZ_BANKS, and `repo.quizBanks()` contains the new subject — all without a process restart. No functional change to the `changes` flow itself.

### Acceptance
- A newly imported `lexi`/`sanford`/`openfda` DB is recognised and grouped under **Drugs** on the first post-import snapshot, with no app restart.
- Import-time `capabilities` and runtime `schemaKind`/`knownSchema`/`ModuleGroupKind` agree for every signature in the registry.
- Any newly discovered schema is absorbed by adding one registry row; nothing is keyed to a zip filename.
- Post-import invalidation remains atomic and once-per-batch; no state writes during composition; Search untouched.

---

## Item 3 — "A main module (vendor family) holds ALL its subjects; a newly imported subject joins its family automatically; family titles come from data"

### Root cause (verified)
The data path mostly works already; the gaps are hardcoded labels and an untested helper.

- Metadata chain: `ResourceDbV3.family/subject` (`ResourceV3.kt:16-30`) is filled from DB paths at compat import (`JvmPacks.kt:755-765`, `:839-843`), mapped into `PackManifest.family/subject/dbMeta` by `ResourceV3.toPackManifest` (`Packs.kt:45-46`, `:52-88`).
- `discoverQuizDbs()` (`SqliteMedRepository.kt:854-895`) resolves `family` as `vendorLabel(rel)` (`:882-883`) → `dbMeta.family` → `packFamily`; for generic packs it parses `ModuleFamily.subjectTokens(rel)` live at `:878-880`, so a new manually imported subject DB does inherit its family from the folder path without any code change. `quizBanks()` (`:916-955`) builds the subject list from the DB's own `Subjects` table (or an "All questions" fallback at `:944-947`).
- Q-Bank UI already nests three levels: `QBankScreen.kt:90` derives `families` from `banks.map { it.family }`; `FamilyPicker` (`:236-325`) → `BankPicker` (`:358-414`) → `SubjectPicker` (`:526-654`). `FamilyCard` only shows banks and questions (`:343`), not a subject count.
- New imports flow through `repo.invalidate()` → `repo.changes` → `reload()` (Item 2), so `families` recomputes via `remember(banks)` at `:90` and stale selections are dropped by `LaunchedEffect(families)` at `:100-102`. Recents use the path-stable `QuizRecent.key(bank, subject, bank.family)` at `:189`; `BugfixSelfTest.kt:53-77` verifies re-import stability.
- **Gap A — hardcoded titles:** `ModuleFamily` (`ModuleFamilies.kt:14-21`) hard-codes vendor display titles, and `vendorLabel()` (`SqliteMedRepository.kt:758-768`) hard-codes six vendor words that win over path metadata. A brand-new family label therefore requires a code change, contrary to "family titles come from data".
- **Gap B — loose DBs:** `JvmPacks.discoverNested()` builds a synthetic manifest for loose SQLite files at `:248-255` with **no** `family`/`subject`/`dbMeta`; it relies on the live path parse at `SqliteMedRepository:879`. That works but leaves two sources of truth.
- **Gap C — testability:** the family derivation at `QBankScreen.kt:90` is inline inside a composable, so it cannot be unit-tested for the "new subject joins its family" rule.

### Change sites
`SqliteMedRepository.kt:758-768`, `:877-889`; `JvmPacks.kt:248-255`; `QBankScreen.kt:90`, `:328-353`; new pure `shared/src/commonMain/kotlin/com/medos/mobile/data/packs/QBankFamily.kt`; `ModuleGroupsSelfTest.kt` and `BugfixSelfTest.kt:53-77` (and the vendor scrub in Item 4 must be applied to the same fixtures). `ModuleFamilies.familyLabel` (`:114-119`) stays as the compatibility fallback.

### Fix
Introduce a data-first title resolver, e.g. `fun familyTitle(familyMeta: String, dbMetaFamily: String, path: String, packId: String): String`, used by `discoverQuizDbs` in place of the raw `vendorLabel` precedence: prefer `dbMeta.family` / `manifest.family` / path-derived `subjectTokens`, and consult the hardcoded vendor alias list **only** for the shipped family ids/titles so existing vendor names are byte-for-byte unchanged. New family words never need a code entry. Populate `family`, `subject` and `dbMeta` on the synthetic loose-DB manifest in `discoverNested()` using `ModuleFamily.subjectTokens(rel)` (blank when no token — no invention). Extract `fun qbankFamilies(banks: List<QuizBank>): List<String>` into `QBankFamily.kt`, call it from `QBankScreen.kt:90`, and add the total subject count to `FamilyCard` (`:343`) so a family visibly contains all subjects. Add self-test cases: import a second subject DB with the same family token → one family container, two banks, all subjects present; a different new family token → a new container without code change; recents key still resolves.

### Acceptance
- A family container groups every bank and every subject, including a subject DB imported manually after the family first appeared; no restart required.
- Family labels come from manifest/path metadata for new families; existing known vendor titles unchanged; blank metadata produces the existing neutral fallback, never a fabricated name.
- Family/subject/recents behaviour is covered by pure self-tests; Search and the metadata-only screens remain untouched.

---

## Item 4 — "No need to mention [specific vendor] & [specific family] in the repo; make them weird names so nothing is known"

### Root cause (verified)
Case-insensitive search for the two legacy vendor tokens finds **37 occurrences in 13 tracked files** (the earlier case-sensitive pass found 29 and missed the title-case form in `BugfixSelfTest`). They are all comments, docs, synthetic ids and self-test fixtures — no runtime vendor lookup reads them (`vendorLabel()` at `SqliteMedRepository.kt:758-768` has no such word). Git history commit `f9d8b77` also contains the names and **cannot be rewritten**; it must be disclosed, not "fixed".

Exact working-tree hits:
- `CHANGELOG.md:13`
- `docs/BUGFIX_PLAN.md:11,14,16,28`
- `docs/COMPAT-IMPORT.md:58,61,66,74,77`
- `docs/PACKS.md:77`
- `shared/src/commonMain/.../data/AnkiExportSelfTest.kt:9,21,29,42,45,47`
- `shared/src/commonMain/.../data/PdfExportSelfTest.kt:12`
- `shared/src/commonMain/.../data/packs/ModuleFamilies.kt:88`
- `shared/src/jvmCommonMain/.../data/BugfixSelfTest.kt:35,36,40,45,46,49,50,57,59,60,61,70`
- `shared/src/jvmCommonMain/.../data/ModuleGroupsSelfTest.kt:135,136,139`
- `shared/src/jvmCommonMain/.../data/QBankCrypto.kt:61`
- `shared/src/jvmCommonMain/.../data/SqliteMedRepository.kt:773`
- `shared/src/jvmCommonMain/.../data/packs/ExternalQbankSelfTest.kt:9`

### Change sites
Exactly those files/lines; no production lookup table, no data files, no on-disk names.

### Fix
Apply one consistent synthetic vocabulary:
- display/path folder: the upper-case legacy token → `SampleVendor` (e.g. `data/SampleVendor_Ethics/Ethics.db`, title `"SampleVendor Ethics"`);
- lowercase id/tag/slug: the lower-case legacy token → `samplevendor` (e.g. `qbank-samplevendor`, `id = "samplevendor"`, tag `medos samplevendor_ethics`);
- title case legacy token → `SampleVendor` in every `BugfixSelfTest` fixture and assertion;
- prose vendor names → `SampleVendor` or "a third-party plain-text vendor" where the sentence reads better.
Keep generic subject tokens (`Ethics`, `Physiology`) unchanged so the **structure** of every assertion is identical: `subjectTokens(...)` still returns family/subject, `QuizRecent.key(...)` still yields the same 6-part shape, `medos samplevendor_ethics wrong` still tests the wrong-tag suffix, Anki/PDF file-name sanitisation checks unchanged. Do not touch real user data, imported pack ids or installed folder names. Add a working-tree gate step to the Worker pass: a case-insensitive grep for the two legacy vendor tokens over `<repo>` must return zero hits (git history is out of scope and is disclosed).

### Acceptance
- Zero case-insensitive hits in tracked working-tree files; all self-test check counts and semantics unchanged; no production behaviour, real data or on-disk name changed.
- Disclosure recorded: commit `f9d8b77` in history still contains the names and is not rewritten.

---

## Item 5 — "At least each screen has 1 module associated with it"

### Root cause (verified)
There is no static coverage contract, so a destination can exist with no backing module and no install guidance.

- `Feature.kt:15-31` defines 14 destinations; `availableFeatures()` (`:49-72`) gates each content destination on a snapshot field (`hasDocuments`, `hasClinical`, `hasDrugs`, `hasBanks`, `hasGlossary`, installed ids for ACLS/Anatomy3D) or keeps it always-on (Home, Search, Calculators, Dose).
- Route dispatch: `MedApp.kt:432-526` registers every screen; detail/utility routes (`reader:`, `drug:`, `question:`, `calc:`, `glb:`, `book*`, `bookmarks`, `notes`, `logs`, `help`, `convert`, `settings/*`) are system or drill-down and are exempt.
- Install-path empty states exist for Q-Bank (`QBankScreen.kt:309-310`, `:397-398`), Library/reader (`DetailScreens.kt:571`), Clinical (`:724-725`), Drugs (`:1113`), Dose (`DoseScreen.kt:54`), Diseases (`:1380`), Glossary (`:1411`), Anatomy (`AnatomyScreen.kt:107`), Anatomy3D (`Anatomy3DScreen.kt:119`), Search (`MainScreens.kt:285`, `:338`) and Home (`:153`).
- **Gaps:** the Q-Bank-derived learning/review screens — Flashcards (`LearningScreens.kt:74-79`), Stats (`:144`), Incorrect (`IncorrectQuestionsScreen.kt:44-95`), Highlights (`HighlightsScreen.kt:101-105`) — render empty states or progress lists but never say "import a Q-Bank pack in Settings › Modules". Export (`QBankScreen.kt:441-497`) is a Q-Bank action, not a destination, and has no coverage declaration. No self-test asserts any Feature→section mapping.

### Change sites
New pure `shared/src/commonMain/kotlin/com/medos/mobile/ui/ScreenCoverage.kt` (or `data/` if UI imports are undesirable); empty-state copy at `LearningScreens.kt:74-79` and `:144+`, `IncorrectQuestionsScreen.kt:44-95`, `HighlightsScreen.kt:101-105`; new `ScreenCoverageSelfTest.kt` registered in `desktopApp/.../Main.kt:40-58`.

### Fix
Add a static table `ScreenCoverage(feature, route, supplies: Set<ModuleGroupKind>, dataIndependent: Boolean, installHint: String)` for the 14 Features plus the three Q-Bank actions (`incorrect`, `export`, `highlights`):

`QBank`/`Flashcards`/`Stats`/`incorrect`/`export` → `QUIZ_BANKS`; `Library` → `LIBRARIES`; `Clinical` → `LIBRARIES`; `Drugs`/`Dose` → `DRUGS`; `Glossary` → `GLOSSARY`; `Diseases` → `REFERENCE`; `Anatomy3D`/`Acls` → `TOOLS`; `Search`/`Home`/`Calculators` → `dataIndependent=true` (Search and Home aggregate every group; calculators need no data); `highlights` → cross-cutting reader content with its own saved-data empty state (declare `supplies = all reader groups`, `installHint` points to Modules).

Every content row must have either a non-empty `supplies` set or `dataIndependent=true`, a registered `route`, and a non-blank `installHint` containing the `Settings › Modules` path. Add/install-path copy to the four Q-Bank-derived screens so the table and the UI agree. The self-test asserts the table is exhaustive over `Feature.visible` (excluding system screens), every route is registered, no row invents a module, and every `supplies` value is a real `ModuleGroupKind`. This is a metadata assertion — it does not fabricate modules or require device fixtures.

### Acceptance
- Every content destination maps to at least one real module group or is explicitly data-independent; every module-dependent screen with no content shows a clear "import in Settings › Modules" state.
- System screens (Settings/About/Logs/Help) and drill-down detail routes remain exempt.
- Coverage enforced by a pure CI self-test; no fabricated modules/data, no INTERNET, no new route.

---

## Ordered Worker pass

1. **Foundation (Items 1+2):** create `SchemaRegistry.kt` and its self-test; migrate `detectSchemaKind`, `knownSchema`, `GenericDbRef` and `ModuleGroups` to it. Risk: signature order — put specific shapes before generic (`entries` search feeds before `sqlite.generic`); the self-test must assert that a search feed is hidden and *not* reader-badged. Decision: confirm the signature set against the Data Integrity report when it lands; add rows only.
2. **Runtime/UI wiring (Item 1):** badge + section hint in `ModulesSheet`. Risk: `GenericDbRef` constructor change — use a defaulted field so existing fixtures compile; verify both self-test suites.
3. **Q-Bank family nesting (Item 3):** data-first `familyTitle`, loose-DB metadata, `QBankFamily.qbankFamilies`, family subject count and self-tests. Risk: changing vendor precedence could alter existing family labels — keep the legacy alias map as fallback and assert known labels unchanged in the self-test. Decision: keep family → bank → subject (current 3-level picker) or flatten to family → subject; this plan recommends keeping the 3-level picker and adding a subject count.
4. **Vendor scrub (Item 4):** apply the replacement map across the 13 files, then run the grep gate and both self-test suites. Do this after steps 1–3 so any new fixtures added there are covered by the same vocabulary. Risk: missing title-case vendor-token hits — the case-insensitive grep is the gate. Disclosure: `f9d8b77` remains in history.
5. **Screen coverage (Item 5):** add `ScreenCoverage.kt` + self-test and the four install-path empty states. Risk: over-strict table could fail on legitimate data-independent screens — the `dataIndependent` flag handles Home/Search/Calculators. Decision: choose metadata-only CI assertion (recommended) vs a runtime UI check.
6. **Full verification:** `./gradlew :desktopApp:run --args="--ci-selftests" --offline` (now 18 tests: 17 existing + SchemaRegistry + ScreenCoverage as added), `./gradlew :desktopApp:run --args="--bugfix-selftest" --offline`, Android build with `-Pandroid.aapt2FromMavenOverride=/usr/bin/aapt2`, then the working-tree grep gate. Do not commit or push without the user's approval.

## User decisions needed
1. Add a dedicated **Diseases** group (currently diseases stay in Reference & Data) or keep the 8-kind enum as-is?
2. Keep family → bank → subject drill-down with a subject count (recommended), or flatten family → subject?
3. Screen-coverage enforcement: pure static self-test (recommended) or a stricter runtime assertion?
4. Confirm the neutral identifiers `SampleVendor` / `samplevendor` / `SubjectAlpha` if desired (this plan keeps the generic subject words `Ethics`/`Physiology` unchanged to preserve self-test structure), and accept the `f9d8b77` history disclosure.

## Pending gates
- **Data Integrity agent's final schema inventory** — integrate as registry rows only; no UI/classifier-structure change. Its report's `idx-*` and concept-graph evidence is already encoded in `ModuleGroupsSelfTest.kt:142-160`.
- **H3 device gate** — open-with/share-to with a synthetic fixture on a real device has not been run; none of these JVM-side changes close it.
- **Architecture agent** — Kate-ancestor regression check is separate; not touched here.
