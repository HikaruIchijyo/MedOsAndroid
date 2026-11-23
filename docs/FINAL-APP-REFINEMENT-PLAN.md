# Final App Refinement Plan — container imports, gap closure, verification

Status: **IMPLEMENTED AND VERIFIED (code/CI); H3 real-device gate still pending.** All Part A
container work, B1 helper alignment, B2 same-version re-import fix and B3 Tools screen are in the
working tree. Verified: shared + desktop compile, Android `assembleDebug`, 22/22 CI self-tests
(including the new `container-import`), bugfix 19/19, import-pathways and container-import standalone
runs, module-groups 46 checks, screen-coverage 159 checks, grep gate zero. The four-step H3
open-with/share-to gate (§B6) needs a real device and cannot be claimed here. See
[FINAL-REFINEMENT-FOLLOW-UP.md](FINAL-REFINEMENT-FOLLOW-UP.md) for deferrals and the remaining gate.

The plan below is kept verbatim as the approved specification; the acceptance criteria describe
what now ships.

Repo state at time of writing: branch `rewrite/data-core`, clean tree at
`d33c555 refactor(data): single schema registry, no-restart imports, data-first Q-Bank families`.
That commit already delivered the single schema registry, no-restart imports and data-first Q-Bank
families described in `NEXT-APP-REFINEMENT-PLAN.md`; this plan is the remaining close-out.

## 0. Scope, facts and constraints

### 0.1 The 25-file Telegram upload set (fixed, do not re-derive)

- 18 original Q-bank zips — directly importable verbatim today.
- 7 category containers, STORE-mode, each holding whole original `.zip` files nested inside, with
  **no root `manifest.json`**:
  `indexes.zip`, `tools.zip`, `large-index.zip`, `library-part1.zip`, `library-part2.zip`,
  `refs-part1.zip`, `refs-part2.zip`.
- Superseded oversize `library.zip` and `refs.zip` are **not** in the set. If they appear on a
  device they are stale copies, not import targets.

User's acceptance for the two reference containers: `refs-part1.zip` installs `ref-uptodate`;
`refs-part2.zip` installs its 9 refs. Every category part must import individually.

### 0.2 Hard constraints (unchanged)

- No INTERNET, no bundled data, no fabricated labels/data or filenames used as identity beyond
  honest path-derived naming.
- No `data:` / `table:` / `file:` browser route. `MedApp.kt:331-334` already purges restored tabs
  with those prefixes — preserve that.
- v3 + compat normalization must keep working; a v3 pack and a compat pack must both install and
  appear in the catalog/classifier without restart.
- Import must stay atomic single-pass with per-member isolation; cold-start safe — **no app/settings
  state writes while composing** a module view.
- Preserve the FTS5 native-crash fix: never add FTS5 `rank`/`bm25` ordering
  (`SqliteMedRepository.kt:569-570`, `:492-497`, `:517-521`). Bounded SQLite connections stay.
- Multiplatform (iOS/web) is a **future** phase: do not plan it here. `commonMain` is already
  platform-neutral; keep new shared code there where possible.

### 0.3 Decisions already made (do not relitigate)

- No physical re-split of the 39 modules. Vendor/content-type DBs and their DBs stay intact.
- Unknown/unrecognized DBs get an honest metadata-only detail screen; no generic SQLite browser.
- Main-module grouping (`4b2d3ea`) and classifier refinement (`d7ec939`) are shipped.
- `DRUGS` and `GLOSSARY` groups are shipped; diseases stay under `Feature.Diseases`, gated by
  `hasClinical` (`Feature.kt:66`), because reference disease DBs are not clinical articles.
- `lib-books.zip` stays excluded. Only stale `modules/packs.json` / `SHA256SUMS.txt` entries are
  device hygiene, not an app change.
- Data-quality failures in `UpToDate` / `ref-sanford` / `qbank-mksap19` are a separate follow-up,
  not part of this blocker (see B5).
- Vendor scrub neutral identifiers are `SampleVendor` / `samplevendor` / `subject-alpha`. Working
  tree currently has **zero** hits for those two retired vendor IDs (verified). Commit `f9d8b77` still contains the
  old names in git history and **cannot be rewritten** — disclose only, do not rewrite history.

### 0.4 CEO addendum — structural detection (authoritative for Part A)

Use **structural detection, not a marker file**. Rebuilding 12 GB of containers to add a marker is
expensive and risks hash churn.

**Safety justification (why structural detection cannot misclassify a normal pack):** a MedOS pack
*always* has a root `manifest.json` — `JvmPacks.importZip()` requires it (`JvmPacks.kt:599-602`)
and `readManifest()` reads it from the zip root (`JvmPacks.kt:387-392`). Therefore a zip with **no
root manifest** is by definition not an installable MedOS pack; the only remaining zip shape in the
upload set is a container. Adding a marker is unnecessary and is explicitly rejected. A marker is
only to be reconsidered if a concrete zip is found that has no manifest and also has non-`.zip`
top-level entries — i.e. structural detection alone would be ambiguous. None is known; do not add
one preemptively.

---

## Part A — Make category-container zips importable

### A1. Detection rule (`JvmPacks`, new private helper near `JvmPacks.kt:387-392`)

Add `private fun isContainerZip(path: String): Boolean` using the central-directory reader already
used by `readManifestViaCentralDirectory()` (`JvmPacks.kt:395-400`), so no payload is decompressed:

1. If `readManifest(path) != null` → **not** a container (normal pack wins; this is the primary
   guard and matches the CEO rule).
2. Else enumerate top-level entry names with `ZipCrypto.entries(path) { ... }`
   (`JvmPacks.kt:396`). Ignore directory entries.
3. Let `top = entries.map { it.substringBefore('/') }.distinct()`. Container iff
   `top.isNotEmpty() && top.all { name -> name.endsWith(".zip", ignoreCase = true) && no traversal }`
   and there is no nested path segment at a level other than the file name (flat).
4. Empty zip, or any top-level entry that is not a flat `.zip`, → **not** a container. Return to the
   existing failure branch (converter / "not a pack") so behavior for unknown zips is unchanged.

Do not key on filename. Do not trust nested file names as identity — the nested member's own
manifest supplies id/version (see A4).

### A2. Member path validation (security gate, before any extraction)

A container member is a top-level entry named `<something>.zip` with no `/` and no `..`
(`path.contains("..") || path.contains('/') || path.startsWith('.')` → reject that member, keep the
rest). Reject absolute names and Windows separators too (`'\\'`). All member bytes are read from
the outer `ZipFile` entry stream into a scratch temp file **inside a temp dir**, never into the
installed store directly; `moveIntoPlace()` (`JvmPacks.kt:1267-1276`) remains the only writer into
`store.root`, preserving its canonical-path guard and atomic swap. Delete the temp dir in a
`finally`, mirroring `importZip()` (`JvmPacks.kt:1162-1164`).

### A3. Import flow — new branch in `importFile()` at `JvmPacks.kt:411-422`

Insert the container check **between** the root-manifest check and the encrypted/converter branch:

```
PackFileKind.Zip -> when {
    readManifest(path) != null      -> importZip(file, progress)          // existing, unchanged
    isContainerZip(path)            -> importContainerZip(file, progress) // NEW
    encrypted && secret.isNullOrBlank() -> ... Encrypted ...              // existing
    else                            -> convertOnDevice(...)               // existing
}
```

`importContainerZip()`:
- Compute the outer container SHA once with the existing `zipSha256(File)` (`JvmPacks.kt:709-716`).
- Iterate valid member entries in central-directory order. For each:
  - Extract the member `.zip` to the scratch temp dir.
  - Reuse the **existing single-member path**: call `importFile(memberPath, progress, secret)` — this
    routes the nested zip through `readManifest` → `importZip` → v3/compat/converter exactly as if
    the user had dropped that member zip directly. Do **not** reimplement v3/compat parsing.
  - Wrap progress: re-emit `ImportProgress` with `fileName = "$containerName: $memberName"` and
    offset byte counts (`A4` progress contract) so `ImportController.runOne()`
    (`ImportController.kt:373-416`) and the foreground notification show which member is running.
  - One `try/catch` per member: a failed member produces a failed `PackImportResult` line and the
    loop continues. The aggregate result's `ok` is true iff **every** member succeeded or was
    skipped; `message` summarises `"n installed, m skipped, k failed"` and `packId` is blank
    (a container is not a pack). Do not let one bad member abort the batch — that is the explicit
    "failures isolated per member" requirement.
  - `secret` is threaded through so a password-protected member can use the same prompt/resume
    path as a top-level encrypted zip.

Because `importFile()` is already called from `ImportController.runOne()` on `Dispatchers.IO`
(`ImportController.kt:378-383`), no new coroutine plumbing is needed. `repo.invalidate()` runs once
per batch at `ImportController.kt:327` (and again in `buildReport()` at `:427`), so all members are
visible after the batch with no restart.

### A4. Skip already-installed members (`JvmPacks.kt:737-750`)

`importFile()` → `importZip()` already calls `skipIfSame()` with the member zip's own SHA
(`JvmPacks.kt:622`, `:694`, `:997`, `:1060`). Reuse it unchanged; **do not** write a new dedupe
path. Re-importing a container is therefore idempotent: installed members report "already
installed … (same content, skipped)", and only new/changed members install. This also satisfies
"each part imports individually" — importing `refs-part1.zip` alone installs only `ref-uptodate`;
`refs-part2.zip` alone installs its 9 refs; order does not matter.

### A5. Waiting-list hygiene — keep a container from staying "waiting" forever

`pending()` (`JvmPacks.kt:371-384`) short-circuits a manifest-less zip as `return@filter true`, so a
container would remain "waiting" after a successful import. Fix without new persisted state files:

- Extend the private `InstallMeta` (`JvmPacks.kt:707`) with an optional
  `containerSha: String = ""`. kotlinx.serialization ignores unknown keys on decode and defaults
  missing ones, so old `.install.json` files keep loading (no migration needed).
- In `importZip()` / `importV3Zip()` / `importCompatZip()` write sites
  (`JvmPacks.kt:694`, `:873`, `:1060`) accept an optional `containerSha` parameter (default `""`)
  and store it. `importContainerZip()` passes the outer SHA from A3. `importFile()` passes `""` for
  standalone zips, so nothing changes for the 18 direct zips.
- In `pending()`'s `PackFileKind.Zip` branch, before the manifest read: if
  `store.installed()` has any pack whose `readInstallMeta(id)?.containerSha == sha256(file)`, filter
  the container out. Only hash a manifest-less zip that is actually a container (gate with
  `isContainerZip`), so the 18 direct packs are unaffected.
- On a **partial** failure, members that succeeded carry the outer SHA and the container leaves the
  waiting list; re-import is still possible explicitly from the picker and will retry only the
  failed members via `skipIfSame`. Log this clearly in the container summary.

Alternative if a no-schema-change solution is preferred: have `pending()` re-open the container and
check each member's SHA, but avoid it — nested zips are large and STORE-mode extraction at every
startup is wasteful. `containerSha` is the smaller, honest record.

### A6. Cold-start safety / composition

`classify()` (`ModuleGroups.kt:247-277`) and `detectSchema()` (`SchemaRegistry.kt:210-216`) stay
pure: they read the two in-memory snapshots only. Container import writes only via the existing
atomic `moveIntoPlace()` and `writeInstallMeta()` (`JvmPacks.kt:724-726`) during an explicit import,
never during composition. No new `data:`/`table:`/`file:` route; container members surface as
ordinary installed packs and generic DBs already classified by `ModuleGroups`.

### A7. Self-test (new `ContainerImportSelfTest`, registered in `desktopApp/.../Main.kt:43-65`)

Follow `ImportPathwaysSelfTest` (`ImportPathwaysSelfTest.kt:20-154`) exactly — temp dir, hand-built
zips, `JvmPackStore` + `JvmPackInstaller`, `check()`/PASS-FAIL report. Build a synthetic STORE-mode
container holding two member zips, each a v3 pack with a manifest and one payload file:
- `container` has **no root `manifest.json`**, two flat nested `.zip` entries.
- Import the container; assert both member ids are installed and their payload files are present at
  the stripped `data/...` paths.
- Assert `classify(store.installed(), emptyList())` places each member in the expected group (use a
  `qbank` member and an `uptodate` member → `QUIZ_BANKS` / `LIBRARIES`) with no restart.
- Import the same container again; assert both results are "skipped" and the installed set is
  unchanged.
- Assert a *second* container importing only one of the same members installs just that one.
- Unsafe-member rejection: add a nested member named `../evil.zip` and one non-zip top-level file;
  assert they are rejected, the valid member still installs, and no file escapes the temp dir.
- Assert `pending()` no longer lists the container after a successful import (A5).
- Assert the container's `ok` is false and the message reports the failure when one member is a
  corrupt zip, while the good member still installs.

Register it in `ciSelfTests()` as `"container-import" to { ContainerImportSelfTest.run() }`
(`Main.kt:43-65`) so `--ci-selftests` covers it.

### A8. Part A acceptance criteria

1. `refs-part1.zip` installs `ref-uptodate`; `refs-part2.zip` installs its 9 refs; both import
   alone, in either order.
2. All seven category containers import individually through the existing flow; v3 and compat
   members both install and appear in the catalog/classifier with no restart.
3. Re-import skips already-installed members (`skipIfSame`); no double import, no duplicate ids.
4. One failing member does not abort its siblings; the summary names the failure count.
5. Unsafe member paths are rejected; no writes outside the atomic store path.
6. Container leaves the waiting list after a successful import; progress shows member names.
7. Cold start performs no state writes during composition; FTS5 crash fix untouched.
8. `--ci-selftests` includes `container-import` and every check passes.

### A9. Likely changed files (Part A)

- `shared/src/jvmCommonMain/kotlin/com/medos/mobile/data/packs/JvmPacks.kt` — isContainerZip,
  importContainerZip, importFile branch, InstallMeta.containerSha, pending() filter, write-site
  signature plumbing.
- `shared/src/jvmCommonMain/kotlin/com/medos/mobile/data/packs/ContainerImportSelfTest.kt` — new.
- `desktopApp/src/main/kotlin/com/medos/desktop/Main.kt` — register `container-import`.
- `docs/COMPAT-IMPORT.md` / `docs/PUBLISHING.md` — document the 25-file set and container rule.

No change expected to `ImportController.kt`, `SchemaRegistry.kt`, `ModuleGroups.kt`, `Feature.kt`,
or the repository for Part A.

---

## Part B — Remaining known gaps: fix or explicitly defer

### B1. Search source filtering — **small fix + documented deferral**

Current state: `readableSearchSources()` (`SqliteMedRepository.kt:539-544`) returns only `utd` and
`drugs`; `search()` gates the FTS query with `e.source IN (...)` (`:562-572`) and `routeFor()`
(`:608-612`) maps only those two. This is deliberate ghost-hit prevention (`:535-537`) and is
**correct** — keep it. Glossary is searched separately with its own screen (`:585-604`).

Real inconsistency to fix (no behavior change for utd/drugs): `sourceFor()` (`:614-620`) has
branches for `utdddx`, `glossary`, `calc`, and an else → `QBank`, but those sources can never reach
it because `readableSearchSources()` and `routeFor()` only allow `utd`/`drugs`. Align the three
helpers to one explicit source→route table so there are no dead branches; add any reader source only
if a real openable route exists. Do **not** fabricate a route for hidden `idx-*` feeds — they stay
hidden from tiles (`ModuleGroups.kt:40-46`) and from search.

Deferral: broadening global search beyond UpToDate + Drugs (e.g. article docs, DDx, Lexicomp)
needs a verified reader route per source and a data-quality pass first; it is not part of the import
blocker. Reason to defer: no fabricated routes, and the audit target is importability, not search
coverage. Record as a follow-up in docs.

### B2. In-place re-import with same id/version — **fix (one-line-ish)**

Root cause is in `pending()` (`JvmPacks.kt:371-384`): a zip with a manifest is filtered out when
`store.find(id)` exists and `installed.manifest.version == version` — it compares **version only**.
A dropped zip with the same id/version but different content is therefore never queued, so
`rescan()`'s `before`/`after` set (`ImportController.kt:202,209,215`) sees no change and skips
`repo.invalidate()`.

Fix in `pending()`: when id+version match, also compare the incoming zip SHA with
`readInstallMeta(id)?.zipSha256` (`JvmPacks.kt:718-721`); only filter the file out when the SHA also
matches. Compute the SHA with `zipSha256()` (`:709-716`). Note the cost (hashing each matching zip at
scan); acceptable because it is needed for import anyway, and can be short-circuited later by a
size/mtime check if it ever matters.

Defensive second line: include the install-meta zipSha in `rescan()`'s identity key
(`"${id}:${version}:${meta?.zipSha256}"` at `ImportController.kt:202,209`). Once `pending()` queues
the changed zip, `runOne()` → `drain()` already calls `repo.invalidate()` at `:327`, so the
repository reloads without restart.

Acceptance: replacing an installed pack with same id+version but different bytes makes it appear
as "waiting", importing it replaces the pack atomically (`skipIfSame` no longer skips because the
SHA differs), and lists refresh. Re-importing identical bytes remains a no-op.

### B3. `tool-ao` asset/model screen — **fix with the smallest generic screen**

`tool-ao` ships ~8,784 asset files but has no destination: `Feature.kt:15-31` has `Anatomy3D` for
3D models but no generic Tools screen; `ModuleGroupKind.TOOLS` exists and `SchemaRegistry.kt:198-203`
recognises `assets`/`models`, and `ModuleGroups.kt:178-181` already detects media-only packs.
`ScreenCoverage.kt:80-83` currently covers Tools only via `Acls` and `Anatomy3D`.

Implement the minimal honest screen:
- Add `Feature.Tools("tools", "Tools", …)` to `Feature.kt:15-31`; gate it in `availableFeatures()`
  (`:60-71`) on an installed tool/model pack or a generic DB classified `TOOLS` (reuse
  `ModuleGroups.classify(...).groups` or the installed-id check pattern at `:69-70`).
- Add a `ToolsScreen` that lists installed `TOOLS` packs/DBs and their asset/model entries as a
  **metadata-only** list (name, type, size, pack) sourced from `RepoData`/installed manifests — no
  generic SQLite/file browser, no `file:` route. Reuse `Anatomy3DScreen`'s in-app glTF viewer for
  `.glb` models (route `glb:` already handled at `MedApp.kt:337-341`). For non-model assets, show the
  row only; opening in another app is a future enhancement, not required now.
- Wire dispatch in `MedApp.kt` near `:454-486`, add a tone in `screens/Shared.kt:78-87`, and add a
  `ScreenCoverage` row (`ScreenCoverage.kt:80-83`) with `ModuleGroupKind.TOOLS` so the coverage
  self-test (`ScreenCoverageSelfTest`) passes.
- No fabricated labels; use each pack's own title and file paths.

Acceptance: with a tool/model pack installed, Tools is visible, lists the installed assets/models,
opens a `.glb` in the existing viewer, and `ScreenCoverageSelfTest` passes. With none installed, the
destination is hidden. If this screen cannot be completed without broad new surface, defer with an
explicit doc note rather than shipping an empty shell — but the user's "all data UI" ask favors
implementing it.

### B4. Flashcard / Anki export destination — **defer, already sufficient**

`QBankScreen.kt:439-489` already exports one Anki deck and one PDF per bank into the shared MedOs
folder via `saveMedOsFile` (`:465`), with user guidance (`:452`) and logging (`:475`). That is a real,
working destination (pick up from a computer or share from the file manager). No new in-app
destination screen is needed for the blocker. Defer with reason; optionally note in docs that
exported files can be shared from the OS file picker. No code change.

### B5. Data-quality failures (`UpToDate` / `ref-sanford` / `qbank-mksap19`) — **defer**

These are content/schema-quality issues in specific packs, not importer defects. Fixing them changes
data, not app code, and needs a separate source-data investigation. Defer explicitly with reason;
do not block finalization on it. Track as a follow-up doc entry.

### B6. H3 real-device open-with / share-to gate — **external, still pending**

Cannot be run in this environment: needs a real device and a source app that offers "open with" or
"share to" MedOS with a synthetic mixed user-deck fixture. Keep as a final device gate with exact
steps: (1) install the release APK, (2) from a file manager share a synthetic zip containing one
valid member + one unsafe name to MedOS, (3) confirm it is routed to import, the valid member
installs, the unsafe name is rejected, and progress/summary are shown, (4) confirm no state writes
on cold start. Do **not** claim final device verification until this passes.

### B7. Device hygiene (no app change)

`modules/packs.json` / `SHA256SUMS.txt` may still list `library.zip` / `refs.zip` or other excluded
entries. That is a packaging/device-cleanup note for the upload set, not a code change; ensure the
published set is exactly the 25 files in §0.1.

### B8. Vendor scrub — **verify, no new change**

Working tree has zero hits for the two retired vendor IDs; keep the neutral IDs (`SampleVendor`, `samplevendor`,
`subject-alpha`) in any new test fixtures. Run the grep gate in Part C. Do not rewrite `f9d8b77`.

---

## Part C — Finalization: verification, docs, changed-file list

### C1. Full verification suite (all must pass before "final")

Run from `/root/.buddy/work/medos`:

```
./gradlew :desktopApp:run --args="--ci-selftests" --offline
./gradlew :desktopApp:run --args="--bugfix-selftest" --offline
./gradlew :desktopApp:run --args="--import-pathways-selftest" --offline
./gradlew :desktopApp:run --args="--container-import-selftest" --offline   # register in Main.kt
```

`--ci-selftests` already includes converter, repository, search-health, v3-pack, import-pathways,
encrypted-zip, module-groups, schema-registry, import-rewire, qbank-family, screen-coverage, etc.
(`Main.kt:43-65`). Add `container-import` to that list. All existing checks must stay green — in
particular `SchemaRegistrySelfTest`, `ModuleGroupsSelfTest`, `QBankFamilySelfTest`,
`ScreenCoverageSelfTest` and the FTS5/converter checks.

Grep gate (zero hits expected):

```
git -C /root/.buddy/work/medos grep -niE '[f]cps|[m]ingming' -- .   # empty
```

Android build (device/H3 gate):

```
./gradlew :androidApp:assembleDebug --offline -Pandroid.aapt2FromMavenOverride=/usr/bin/aapt2
```

### C2. Manual/device checks (H3)

Run the four steps in B6 on a real device. Also spot-check on-device: import `refs-part1.zip` then
`refs-part2.zip` alone, confirm the two screens show the expected refs, confirm re-import skips,
confirm a same-version different-content zip is re-imported (B2).

### C3. Doc updates

- `docs/FINAL-APP-REFINEMENT-PLAN.md` — this plan; mark items implemented/verified as work lands.
- `docs/COMPAT-IMPORT.md` — add the container rule (no root manifest + flat `.zip` members),
  the 25-file set, and that `library.zip`/`refs.zip` are excluded.
- `docs/PUBLISHING.md` — publish exactly the 25-file set; note container parts import individually.
- `docs/NEXT-APP-REFINEMENT-PLAN.md` — add a short "superseded by FINAL-APP-REFINEMENT-PLAN"
  pointer (its items are shipped in `d33c555`).
- New follow-up note listing B1 expansion, B4/B5 deferrals and H3 gate status.

### C4. Likely changed files (all parts, consolidated)

| File | Change |
|---|---|
| `shared/src/jvmCommonMain/.../data/packs/JvmPacks.kt` | A1-A5 container detection/import, pending, meta |
| `shared/src/jvmCommonMain/.../data/packs/ContainerImportSelfTest.kt` | A7 new self-test |
| `shared/src/jvmCommonMain/.../data/SqliteMedRepository.kt` | B1 source/route table alignment |
| `shared/src/commonMain/.../ui/ImportController.kt` | B2 rescan identity key (defensive) |
| `shared/src/commonMain/.../ui/Feature.kt` | B3 Tools destination + gating |
| `shared/src/commonMain/.../ui/MedApp.kt` | B3 Tools dispatch |
| `shared/src/commonMain/.../ui/ScreenCoverage.kt` | B3 coverage row |
| `shared/src/commonMain/.../ui/screens/ToolsScreen.kt` | B3 new metadata-only screen |
| `shared/src/commonMain/.../ui/screens/Shared.kt` | B3 tone |
| `desktopApp/src/main/kotlin/com/medos/desktop/Main.kt` | A7 / C1 register container self-test |
| `docs/COMPAT-IMPORT.md`, `docs/PUBLISHING.md`, `docs/NEXT-APP-REFINEMENT-PLAN.md` | C3 doc updates |

No changes expected to `SchemaRegistry.kt`, `ModuleGroups.kt`, `QBankFamily.kt`, or the FTS5 paths
beyond the B1 helper alignment. New DB shapes discovered later are added as rows to
`SCHEMA_SIGNATURES` only (`SchemaRegistry.kt:61-204`) — no hardcoded zip names.

### C5. Risks & mitigations

- **Large-container hashing cost** (A5/B2): gate SHA computation to manifest-less container zips
  and version-matching packs only; short-circuit later with size/mtime if needed.
- **Partial container import**: per-member isolation + `skipIfSame` make re-import safe; summary
  reports failures; container leaves waiting list only via successful members' `containerSha`.
- **InstallMeta schema change**: optional field with default is backward-compatible with existing
  `.install.json`; verify `SchemaRegistrySelfTest`/`V3PackSelfTest` still pass.
- **FTS5 native crash**: do not introduce `rank`/`bm25`; keep bounded connections.
- **Screen coverage self-test**: adding `Feature.Tools` requires a matching `ScreenCoverage` row and
  supply group or the self-test fails — update both in the same change.
- **Git history**: `f9d8b77` vendor names are immutable; disclosure only.

### C6. Definition of done

- All Part A acceptance criteria met, including synthetic container self-test in `--ci-selftests`.
- B1/B2/B3 fixed (or B3 explicitly deferred with reason); B4/B5 deferred with documented reasons.
- C1 suite green, grep gate empty, Android build succeeds, H3 device gate passed and recorded.
- Docs updated; every category part imports individually; no double import; no restart needed;
  FTS5 fix and no-fabrication/cold-start constraints intact.
