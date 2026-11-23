# Plan: fewer "main modules" in the UI

Status: **implemented** on `rewrite/data-core` (after `f1234f6`, which carried the earlier bugfix pass of path-derived naming, generic DB discovery and recents repair). The grouping is UI-only: the 39 original zips and the staged containers are untouched, and the H3 on-device gate remains pending.

---

## 1. How modules are listed today (verified)

**What the user sees as a "39" and why it is not the same as the visible tile count:**
- `ui/sheets/MoreSheet.kt:53-59` renders `"$installedModules content packs installed"`. Its argument comes from `ui/sheets/SheetHost.kt:106`: `env.import.installed.size`.
- `ImportController.installed` (`ui/ImportController.kt:45`) is assigned from `store.installed()` at lines 135 (refresh), 207 (rescan), 415 (after each import) and 465 (after remove).
- `JvmPackStore.installed()` (`jvmCommonMain/.../packs/JvmPacks.kt:53-67`) now returns `top + discovered`, where `discovered = top.flatMap { discoverNested(pack) }`. `discoverNested` (lines 203-263) registers nested manifests and loose SQLite files that no top-level manifest declares. **So "39" is the number of `InstalledPack` entries after generic discovery, not 39 zip files and not 39 UI tiles.**
- Separately, the "waiting" count is `import.found.size`: `ModulesSheet.kt:151` (`"Import all N waiting"`) and `:235` (`"Pending import · N"`). `found` is set at `ImportController.kt:156` (`scan`) and `:213` (`rescan`) from `JvmPackInstaller.pending(folder)`, implemented at `JvmPacks.kt:364-377`: a zip stays pending when it has no readable manifest **or** no installed pack with the same id/version. A source zip that was converted into a differently-id'd pack can therefore be both "installed" and "waiting". This is a distinct, pre-existing counting issue — flagged below as a follow-up, not part of this UI change.

**Tiles and grouping today (`ui/sheets/ModulesSheet.kt`):**
- `:62` `grouped = installed.groupBy { ModuleFamily.ofPack(it.id, it.title, it.manifest.source) }`; `:163-172` renders one `ModuleGroupCard` per enum value in `ModuleFamily` (`commonMain/.../packs/ModuleFamilies.kt:14-21`, seven values max). Header text at `:69` and `:99` uses `grouped.size`.
- `ModuleGroupCard` (`:274-352`): title from `family.title`, or `ModuleFamily.familyLabel(...)` for `OTHER` (`:290-293` using `manifest.family`); subtitle counts databases and packs (`:282-286`); tapping the card calls `onOpen(packs)` → `SheetPage.ModuleDetails` (`:302`); the chevron expands per-pack rows (`:331-349`) with per-pack `onOpen` and Remove. **Grouping key ignores `manifest.family`/`subject`**, so every unclassified/nested pack lands in one `OTHER` card even though its displayed title changes with the first member.
- `ModuleDetailsSheet` (`:367-526`) is metadata-only from in-memory manifest + disk size — never opens a DB, keeps the Phase 9 invariant.
- `:174-199` "Databases · N" is a **flat row per entry of `genericDbIndex`**, from `RepoData.genericDbIndex` (`ui/RepoData.kt:50-51`, loaded at `:110` via `repo.genericDbIndex()`). Each row taps to `SheetPage.GenericDb` → `GenericDbDetailSheet` (`:528-596`), also metadata-only. This flat list is the second source of visual clutter.
- `:233-253` pending rows are deliberately last (already fixed in the prior pass).
- `SheetHost.kt:29-52` owns the sheet stack: `ModuleDetails` (`:37`) and `GenericDb` (`:42`) are sheet pages, not routes, so no deep link can open a browser.

**What exists only for Search / cross-content index (verified):**
- `SqliteMedRepository.indexes()` (`jvmCommonMain/.../SqliteMedRepository.kt:94-95`) locates the DB with `entries` + `entries_fts` (or `entries`) with hint `global_search`; `search(query)` (`:552-604`) queries it; `searchSourceHealth()` (`:545-550`) exposes a "Global index" chip; `dataStatus()` adds the same check (`:1209-1211`).
- `JvmPacks.detectSchemaKind()` (`:974-995`) classifies a DB as role `search-index`/`search-index.v1` when the manifest type is `search`/`search-index`/`searchindex`/`index` or the path carries `idx-global`/`searchindex`; `:851-858` puts that role into `manifest.capabilities` and `ResourceManifestV3.type`.
- `isInternalTable()` (`SqliteMedRepository.kt:1252-1258`) filters SQLite bookkeeping and FTS5 shadow tables — these are search internals, not content.
- `ModuleFamilies.ofPath()` (`ModuleFamilies.kt:50-53`) routes `index`, `search`, `faiss`, `bm25`, `content_concepts`, `glossary`, `concept` to the `LIBRARY` family, so vector/BM25 index feeds currently appear as ordinary library modules.
- `RepoData.localSearchHits()` (`ui/RepoData.kt:148-185`) and `documentSearchHits()` (`:187-205`) also feed Search from calculators, quiz banks and library/disease documents without any module tile.
- `ResourceV3.kt:16-30` (`ResourceDbV3.family/subject`), `:54-76` (`ResourceManifestV3.type/capabilities/family/subject`) and `:81-114` (`toPackManifest`) carry all classification inputs into the in-memory `PackManifest` (`Packs.kt:52-88`) already read by the UI. **No new metadata needs to be written to disk for this plan.**

---

## 2. MAIN-MODULE grouping design

Add one pure classifier, `commonMain/.../data/packs/ModuleGroups.kt` (no Compose imports, no disk reads, no state writes). It takes the already-loaded `List<InstalledPack>` and `List<GenericDbRef>` and returns:

```kotlin
enum class ModuleGroupKind(val title: String) {
    QUIZ_BANKS("Question Banks"),
    LIBRARIES("Libraries & Reading"),
    TOOLS("Tools"),
    REFERENCE("Reference & Data"),
    OTHER("Other modules"),
    SEARCH_FEEDS("Search data"),   // hidden from main tiles by default
}

data class ModuleGroup(
    val kind: ModuleGroupKind,
    val packs: List<InstalledPack>,
    val dbs: List<GenericDbRef>,
) {
    val count get() = packs.size + dbs.size
    val bytes get() = packs.sumOf { it.bytesOnDisk } + dbs.sumOf { it.bytes }
}

data class ModuleIndex(
    val groups: List<ModuleGroup>,      // visible main modules, 5–8 expected
    val hidden: List<ModuleGroup>,      // search-only feeds
) {
    val mainModuleCount get() = groups.size
}
```

**Classification rule — first match wins, based only on existing metadata (no zip names, no fabricated labels, vendor/family/subject strings preserved verbatim):**

1. **SEARCH_FEEDS (hidden):** `manifest.capabilities`/`type` contains `search-index`, `searchindex`, `search` or `index`, **or** the pack's tables are only `entries`/`entries_fts` plus FTS shadow tables, **or** an entry path carries `idx-global`, `global_search` or `searchindex`. A pack must not be hidden if it also carries a reader capability (`qbank`, `article`, `uptodate`, `drugs`, `glossary`, `disease`) — reader modules win.
2. **QUIZ_BANKS:** `ModuleFamily.ofPack(...) == QBANK`, or capabilities contain `qbank`/`flashcard`, or a DB has `Questions`+`Answers`.
3. **LIBRARIES:** `ModuleFamily` ∈ {`UPTODATE`, `LIBRARY`, `DRUGS`}, or capabilities contain `article`/`uptodate`/`lexi-drugs`/`drugs`, or tables `TOC`+`Docs`.
4. **TOOLS:** manifest `type`/capabilities contain `tool`/`model`/`anatomy`/`3d`, or a module has no DB and only media/model files. This groups the vendor/content-type tools (e.g. the 3-D models and AO surgery reference) as Tools **without renaming or re-splitting them**.
5. **REFERENCE / OTHER:** remaining packs with DBs → "Reference & Data"; anything left → "Other modules". Keep each member's existing `familyLabel`/`family`/`subject` title untouched — known vendor names are byte-for-byte unchanged.

`GenericDbRef` rows are classified by their table names the same way: search-index-only DBs go to `hidden`; all others become members of "Reference & Data" (still opening the existing `GenericDbDetailSheet`). Nothing is deleted or moved; Search keeps reading the same DBs through `indexes()` and `search()` unchanged.

---

## 3. Exact change sites

1. **New file** `shared/src/commonMain/kotlin/com/medos/mobile/data/packs/ModuleGroups.kt` — the data classes and `fun classify(installed, genericDbs): ModuleIndex` above. Pure function; token sets are constants, with a short comment that the token vocabulary comes from `detectSchemaKind`/`ResourceManifestV3` and may be extended from the Data Integrity report (see §5).

2. **`ui/sheets/SheetHost.kt`**
   - Add `data class ModuleGroupDetail(val group: ModuleGroup, val back: Boolean = true) : SheetPage` next to `ModuleDetails` (`:37`) / `GenericDb` (`:42`).
   - Compute the index once in `SheetPageContent` (`:100-119`) from `env.import.installed` and `LocalRepoData.current.genericDbIndex`, using `remember(installed, dbs) { classify(...) }` — **no state writes in composition**, no disk reads, no repository calls.
   - Pass `moduleIndex.mainModuleCount` to `MoreSheet` instead of `env.import.installed.size` (`:106`); pass `moduleIndex` into `ModulesSheet` (`:111-119`).
   - Render the new page (`:120-129` pattern): `ModuleGroupDetailSheet` with `onBack = { onPage(SheetPage.Modules(p.back)) }`, `onClose = env.onClose`.

3. **`ui/sheets/MoreSheet.kt`**
   - Rename the `installedModules: Int` parameter (`:22`) to `mainModules: Int`; change `:55-59` to report main modules (e.g. `"5 main modules · 3 search feeds"`) so the "39 content packs" headline disappears. Exact wording is a user decision (§5).

4. **`ui/sheets/ModulesSheet.kt`**
   - Replace `:62` `grouped = ...groupBy ...` with the supplied `moduleIndex.groups`; header text at `:69`/`:99` uses `moduleIndex.mainModuleCount` (single source of truth with More).
   - `:163-172` render one card per `ModuleGroup`; `ModuleGroupCard` (`:274-352`) becomes group-aware: title = `group.kind.title`, subtitle = member count + total size; the card row and chevron drill into `SheetPage.ModuleGroupDetail(group, back)`. Keep its local `expanded` as `remember { mutableStateOf(false) }` if the inline expansion is retained; do not write settings/app state.
   - `:174-199` "Databases" section: render only `dbs` from visible groups; add a compact, collapsed "Search data (N)" row listing `hidden` entries with a "Used by Search" badge. No standalone tiles for internal feeds; no change to `onOpenDb`.
   - New `ModuleGroupDetailSheet(group, onBack, onClose, onOpenPack, onOpenDb)`: member packs use the existing `ModuleDetailsSheet` path (`onOpenPack(listOf(pack))`), member DBs use the existing `GenericDbDetailSheet` path (`onOpenDb(db)`), hidden entries listed with an explanatory line. Nothing opens a SQLite browser.
   - `:233-253` pending section and `:255-259` import log stay as they are.

5. **`ui/ImportController.kt` / `jvmCommonMain/.../JvmPacks.kt`** — **no functional change** to `found`, `pending()`, `scan()` or `rescan()`. Document in `ModuleIndex` comments that search feeds are hidden from tiles only, not from import/integrity/search. The raw "waiting" count remains honest; fixing double-counted source zips is a separate follow-up (§5).

6. **`ui/RepoData.kt`** — no change: `genericDbIndex` (`:50-51`, loaded at `:110`) is already the input. Do not touch `search()`, `indexes()` or `searchSourceHealth()`.

7. **Test (recommended)** `ModuleGroupsSelfTest.kt` in `jvmCommonMain` with in-memory synthetic `InstalledPack`/`GenericDbRef` values: verify (a) 5–8 visible groups from ~39 mixed packs, (b) search-index packs/db land in `hidden` and are absent from `groups`, (c) no pack or DB is dropped (`groups + hidden` covers all inputs), (d) known vendor/family/subject titles unchanged, (e) `classify` is deterministic and side-effect free. Register in `desktopApp/.../Main.kt` `ciSelfTests()` (`:38-56`, currently 16 entries — this would be the 17th). Run `./gradlew :desktopApp:run --args="--ci-selftests" --offline`.

---

## 4. Acceptance criteria

- More and the Modules header report **~5–8 main modules** (group count), not 39; both show the same number.
- Internal/search-only feeds are **not standalone tiles** in the main list or the Databases section, but `indexes()`, `search()`, `searchSourceHealth()` and `RepoData.localSearchHits()` are unchanged and a search hit still resolves; a "Search data (N)" disclosure remains available in Modules.
- Every user-facing module is still openable: group → member pack → existing `ModuleDetailsSheet`; group → member DB → existing `GenericDbDetailSheet`; pending rows still import individually. No `data:`/`table:`/`file:` route is introduced.
- Known vendor/family/subject names are unchanged (`ModuleFamily.familyLabel`, `subjectTokens`, `ofPack` untouched); grouping adds container labels only.
- `classify` is pure: no `AppSettings`/`AppData`/`ImportController` state writes during composition, no new `store.installed()` calls in composables, no disk reads in composition beyond the existing snapshot reads.
- No `INTERNET` permission; no medical data, keys, zips or generated fixtures committed; no physical re-split or copying of installed DBs; no fabricated labels when metadata is blank.
- Offline CI self-tests pass (16 existing + new grouping test).

---

## 5. Dependencies and decisions needed

**Dependency — Data Integrity agent (running in parallel):** its classification report should supply, per pack/DB, the *evidence field* (manifest `type`, `capabilities`, detected `schemaKind`/role, entry-path token, table names), not a hardcoded list of zip names. Plug those tokens into the constants in `ModuleGroups.kt`; do not hardcode ids, move files or re-split data. The rule in §2 is designed so the report can refine token sets without changing the grouping UI. Worker should implement the classifier with the current tokens now and adjust the token set when the report lands.

**Decisions needed from you:**
1. Final group set and labels (proposed: Question Banks, Libraries & Reading, Tools, Reference & Data, Other modules — 5 main modules) and whether "Other modules" should be folded into Reference & Data to keep it at 4.
2. Whether hidden search feeds get a collapsed "Search data" row in Modules (recommended) or are fully invisible there, remaining only in Search and integrity Checks.
3. Exact More label wording — `"5 main modules · 3 search feeds"` (recommended) vs keeping a raw pack count as secondary text.
4. Whether the "waiting" double-count (`JvmPacks.pending()` at `:364-377` keeps converted source zips pending) should be a separate follow-up ticket — recommended, since it is a data-side fix, not part of this UI change.
5. Whether generic DB rows should stay a separate compact section (recommended for minimal risk) or become members of "Reference & Data" only.
