# Plan: route compat/generic DB entries into the correct app section (plan only)

Status: **implemented on rewrite/data-core** (kindOfDb routing, DRUGS + GLOSSARY groups, 46-check module-groups self-test); the H3 device gate remains pending. The analysis below is the original approved plan; see the commit message for what shipped. Baseline tree was clean at `4b2d3ea`.

---

## 1. Verified gap

Your reading is confirmed, with one extra compile-level consequence:

- `ModuleGroups.kt:163` sends **every** non-search `GenericDbRef` to `ModuleGroupKind.REFERENCE`.
- `ModuleGroups.kt:131-133` sends `ModuleFamily.DRUGS` and the `LIBRARY_TOKENS` entries `lexi-drugs`/`drugs` (`:60`) to **LIBRARIES**.
- `ModuleGroupKind` (`ModuleGroups.kt:14-21`) has no DRUGS value; `visibleKinds` (`:165-171`) has no DRUGS entry.
- DB-level evidence exists and is already in memory: `GenericDbRef.packId/packTitle/relPath/bytes/tables` (`MedRepository.kt:218-221`); table signatures mirror `SqliteMedRepository.knownSchema()` (`:1335-1344`: `questions`; `toc`+`docs`; `topics`/`topic_asset`; `glossary`; `drugs`+`drug_dosing_rules`; `diseases`+`aliases`; `entries`) and `JvmPacks.detectSchemaKind()` (`:974-995`: `lexi-drugs`→`lexidocs.v1` from `document`+`field`, `glossary`, `disease`, `visualdx`, `search-index`).
- **Extra change site:** `ModulesSheet.kt:42-51` `GroupIcon` is an exhaustive `when (kind)` over all six enum values. Adding any new kind will not compile until branches are added there. `ModuleGroupDetailSheet` itself needs no change: its header uses `group.kind.title` (`:560`) and its member rows already route packs/DBs to the existing metadata sheets (`:578-615`).

---

## 2. DB-level classifier: `kindOfDb(db)`

Add `private fun kindOfDb(db: GenericDbRef): ModuleGroupKind` in `ModuleGroups.kt`. It reads only `db.tables` names, `db.relPath`, `db.packTitle` and `db.packId` (all existing metadata); it lowercases and splits on `/`, `_`, `-`, `.` and whitespace, reusing the existing token helper pattern (`tokens()` at `:81-91`, generalized into a string-set helper). **No exact zip names, no fabricated labels, no disk I/O and no state writes.** First match wins:

1. **SEARCH_FEEDS (hidden):** keep `dbIsSearchOnly(db)` (`:145-149`) as the very first gate — search-only tables, concept-graph tables, or `idx-`/`global_search`/`searchindex` path tokens. Unchanged behavior.
2. **QUIZ_BANKS:** tables `questions` + `answers`, or DB tokens from `QUIZ_TOKENS` (`:59`), or `ModuleFamily.ofPath(db.relPath) == QBANK` (reuses `ModuleFamilies.kt:46-47`: `nbme`, `mehlman`, `boardvitals`, `mksap`, `qbank`, `assesment/assessment`).
3. **DRUGS:** tables `document`+`field` (`lexidocs.v1`), `drugs`, `drug_dosing_rules`, any `sanford_*`, `openfda_labels`, `rxnorm_labels`; or tokens `lexi`, `lexidocs`, `drug`, `drugs`, `sanford`, `openfda`, `rxnorm`, `formulary`, `martindale`, `trissel`; or `ModuleFamily.ofPath(db.relPath) == DRUGS` (`ModuleFamilies.kt:48-49`). This puts `lexi-drugs`, `ref-sanford`, `ref-openfda` and drug-core DBs together under Drugs.
4. **LIBRARIES:** tables `toc`+`docs`, `topics`, `topic_asset`, `ddx`/`ddx_*`; or tokens `library`, `book`, `article`, `uptodate`, `utd`, `clinical`, `firstaid`, `ddx`; or `ModuleFamily.ofPath` ∈ {`LIBRARY`, `UPTODATE`}. UpToDate DDx lands with the reading/clinical content, consistent with `ModuleFamilies.kt:43-45`.
5. **GLOSSARY (recommended, see §3):** table `glossary`/`glossary_fts` or tokens `glossary`, `abbreviation`, `definition`.
6. **TOOLS:** tokens `tool`, `model`, `anatomy`, `3d`, `assets`; or `ModuleFamily.ofPath` token `tool`/`anatomy` in path/title. This correctly moves the `tool-ao` DB out of Reference.
7. **Fallback:** REFERENCE & Data (e.g. `Facts`/`Notes`, diseases, anything unrecognized).

Diseases are deliberately **not** given a rule → they fall through to REFERENCE under the recommendation in §3.

**Keep the rules read-only and deterministic.** Reuse the existing constants where possible; introduce `DRUG_TOKENS`, `DRUG_TABLES`, `LIBRARY_DB_TOKENS`, `GLOSSARY_TOKENS`, `TOOL_DB_TOKENS` beside the current token sets (`ModuleGroups.kt:48-79`). Do not add a new metadata field or schema write.

---

## 3. Enum and app-section alignment

Add to `ModuleGroupKind` (`ModuleGroups.kt:14-21`):
- `DRUGS("Drugs")` — mandatory.
- `GLOSSARY("Glossary")` — recommended (user decision below).

Add both to `visibleKinds` (`:165-171`) in app-like order: QUIZ_BANKS, LIBRARIES, DRUGS, TOOLS, GLOSSARY, REFERENCE, OTHER.

**Pack-level fix in `kindOf` (`:116-143`):** insert a DRUGS branch *before* rule 3 (`:131-133`): `family == ModuleFamily.DRUGS || hasAny(tok, DRUG_TOKENS) || hasTables(tables, ...)`. Remove `lexi-drugs` and `drugs` from `LIBRARY_TOKENS` (`:60`) so those packs no longer fall into Libraries; `article`, `uptodate`, `TOC+Docs` still route there. Keep `:126-128` (quiz), `:135-138` (tools), `:140-142` (reference/other) and the search-first guard (`:122-124`) intact. Result: packs and DBs of the same kind co-locate.

**Why GLOSSARY gets its own group but DISEASES stays in Reference & Data:** `Feature.kt:29` exposes `Glossary` as a first-class destination with its own visibility gate `hasGlossary` (`:68`) backed by a dedicated DB (`SqliteMedRepository.kt:96`, `:479-520`), so a Glossary container mirrors a real app section. `Feature.Diseases` (`:30`) is instead gated by `hasClinical` (`:66`), i.e. the same clinical-article snapshot that backs Library/Clinical, and disease documents live in the shared reader document list (`SqliteMedRepository.kt:198`, `:239-253`); a separate module container would imply a separate store the app does not have. Disease DBs therefore remain visible members of **Reference & Data**, keeping their own titles and "Reader" badge. With DRUGS + GLOSSARY added, typical installs show 6–7 visible containers (upper bound 8 when OTHER is also populated) — inside the 5–8 target.

---

## 4. Exact change sites

1. **`shared/src/commonMain/kotlin/com/medos/mobile/data/packs/ModuleGroups.kt`**
   - `:14-21` add DRUGS and GLOSSARY enum values; `:165-171` add them to `visibleKinds`.
   - `:51-79` add the new token/table sets; remove `lexi-drugs`/`drugs` from `LIBRARY_TOKENS` (`:60`).
   - `:81-91` generalize a token splitter for strings so `dbTokens(db)` can reuse it.
   - `:116-143` add the DRUGS pack branch before the library branch.
   - `:145-149` keep `dbIsSearchOnly`; add `kindOfDb(db)` after it.
   - `:163` replace `dbs(if (dbIsSearchOnly(it)) SEARCH_FEEDS else REFERENCE)` with `dbs(kindOfDb(it))`.
   - Update the class doc at `:5-13` to say DB entries are routed by table/path evidence, not all to Reference.

2. **`shared/src/jvmCommonMain/kotlin/com/medos/mobile/data/ModuleGroupsSelfTest.kt`**
   - `:82-88` change the expected count to 6 and the expected set to include DRUGS (the six `medos-drugs` packs in `mixed` at `:61` move there).
   - `:157-167` strengthen the existing `visibleOnlyDbs` check: assert exact kinds — `tool-ao` → TOOLS, `ref-uptodate-ddx` → LIBRARIES, `ref-sanford` → DRUGS, `ref-openfda` → DRUGS — instead of only "stay visible".
   - Add synthetic DB cases (same `db(...)` factory at `:38-45`, no real data):
     - `lexi-drugs` (`document`,`field`) → DRUGS; `sanford` (`Drugs`) → DRUGS; `openfda` (`Drugs`,`Labels`) → DRUGS; `drug-core` (`drugs`,`drug_dosing_rules`) → DRUGS.
     - qbank DB (`Questions`,`Answers`) → QUIZ_BANKS; library DB (`TOC`,`Docs`) → LIBRARIES; `topic_asset` → LIBRARIES; `tool-ao` (`Assets`,`Models`) → TOOLS.
     - `glossary` (`glossary`,`glossary_fts`) → GLOSSARY; `cliniccons` (`diseases`,`aliases`,`disease_algorithms`) → REFERENCE.
     - search-feed DB still hidden; plain `Facts`/`Notes` DB still REFERENCE.
   - Add pack cases: `medos-drugs` family → DRUGS; `lexi-drugs` type → DRUGS; existing `article` → LIBRARIES and vendor/family/subject test (`:129-135`) unchanged.
   - Keep the completeness checks (`:96-97`), determinism (`:170-171`) and empty-input check (`:126-127`), extending them to the new fixtures.

3. **`shared/src/commonMain/kotlin/com/medos/mobile/ui/sheets/ModulesSheet.kt`** — required, not optional: `GroupIcon` (`:42-52`) must gain exhaustive branches for the new kinds (suggested `DRUGS -> Icons.Rounded.Medication to x.green`, `GLOSSARY -> Icons.Rounded.Spellcheck to x.teal`; available tones are defined in `theme/Theme.kt:49`). No changes to `ModuleGroupCard` (`:350+`) or `ModuleGroupDetailSheet` (`:552+`) — both read `kind.title` and member rows generically.

4. **No other changes:** `SqliteMedRepository`, `RepoData`, `ImportController`, `JvmPacks`, Feature, route table and sheet stack stay untouched. Search stays on `indexes()`/`search()`; no `data:`/`table:`/`file:` route is added; no INTERNET permission, bundled data or state writes in composition.

---

## 5. Acceptance criteria

- `lexi-drugs`, `sanford`, `openfda` and drug-core DBs (and DRUGS-family packs) appear under **Drugs**; qbank DBs under **Question Banks**; `TOC+Docs`/UpToDate/DDx DBs under **Libraries & Reading**; `tool-ao` and other tool DBs under **Tools**; `glossary` under **Glossary**; diseases and unrecognized DBs under **Reference & Data**.
- Search feeds remain hidden and still power Search; `ModuleIndex.hidden` unchanged in content.
- Every pack and DB still lands in exactly one bucket; no member or DB is dropped or duplicated.
- Vendor/family/subject titles are unchanged; only container titles are new.
- `classify` stays pure (no state writes during composition, no new disk reads); the 17th self-test `module-groups` (`desktopApp/.../Main.kt:57`) passes with the new cases via `./gradlew :desktopApp:run --args="--ci-selftests" --offline`.
- No INTERNET, no bundled/fabricated data, no `data:`/`table:`/`file:` browser route.

---

## 6. Decisions and pending gates

- **User decision:** keep the recommended GLOSSARY group, or fold glossary into Reference & Data to hold at 6 groups; and confirm diseases stay in Reference & Data (alternative: add a `DISEASES("Diseases")` group → 8 visible max, still within 5–8). Either choice is a two-line enum/token change plus self-test expectations.
- **Data Integrity dependency:** its report's confirmed table/path evidence (`idx-*`, concept graph, and the four generic-DB-only references already encoded at `ModuleGroupsSelfTest.kt:137-167`) is the source of the new token sets; refine tokens only, never hardcode zip names or move files.
- **H3 device gate still pending:** open-with/share-to with the synthetic fixture on a real device has not been run; this classifier change is testable in the 17th JVM self-test but does not close that gate.
