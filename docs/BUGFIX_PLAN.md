# MedOS rewrite/data-core — verified bug-fix & hardening plan (planning only)

Status: **implemented on `rewrite/data-core`** (items 1–5, 4a/4b, H1–H2); the H3 device gate
remains pending. The root-cause analysis and acceptance criteria below are the original approved
plan; see `CHANGELOG.md` for what shipped. Baseline tree was clean at `b95bb1b`.

Every root cause below was verified by reading the current source; none is a guess. "Fix" is written so a Worker can act without re-investigating. Standing constraints: no AI explanation/checker, no `INTERNET` permission, no medical data or keys committed, MedOS v3 canonical + compat normalization, fast atomic single-pass imports, never fabricate content, Android builds use `-Pandroid.aapt2FromMavenOverride=/usr/bin/aapt2`, self-tests via `./gradlew :desktopApp:run --args="--ci-selftests" --offline`.

---

## Item 1 — Q-banks need family/subcategory naming (`samplevendor` → `ethics` / `physiology`), not "Medical Databases"

**Verified root cause (three independent gaps):**
- `shared/src/jvmCommonMain/.../data/packs/JvmPacks.kt`, `importCompatZip()` (~line 641) and `inferFromFilename()`: id, title and vendor are derived only from the zip filename and manifest fields. The fixed vendor list has no SampleVendor, so an SampleVendor pack falls through to a generic label.
- `shared/src/commonMain/.../data/packs/ModuleFamilies.kt`, `ofPath()` (~line 37) and `ofPack()`: unmatched vendors collapse to `OTHER("medos-data", "Medical Databases")` (line 21). There is no subject layer.
- `shared/src/jvmCommonMain/.../data/SqliteMedRepository.kt`, `vendorLabel()` (lines 756–767), `folderLabel()`, `bankFamily()`, `bankName()`: vendor label is a fixed keyword list (AMBOSS/UWorld/NBME/Mehlman/BoardVitals/MKSAP) and family is the first word of the pack title. `ResourceV3.kt` (`ResourceManifestV3`) has no subject field, so `data/SampleVendor_Ethics/Ethics.db` can only ever render as "Medical Databases".

**Files / functions to change:**
- `JvmPacks.kt`: `importCompatZip`, `inferFromFilename`.
- `ResourceV3.kt`: add optional `subject`/`subcategory` metadata fields with defaults (backward-compatible).
- `ModuleFamilies.kt`: `ofPath`, `ofPack` — add a path-derived family label for unmatched vendors; keep `OTHER` as last resort.
- `SqliteMedRepository.kt`: `vendorLabel`, `folderLabel`, `bankFamily`, `bankName` — consume normalized metadata, keeping existing vendor fast paths.
- New/updated self-test registered in `desktopApp/.../Main.kt` `ciSelfTests()`.

**Fix:** Add a generic, path-driven subject/family extraction layer during compat normalization. Parse archive-relative path segments (`data/<FamilyOrVendor>/<Subject>/<file>.db`), preserve the original tokens verbatim (never invent labels), and store them in the normalized v3 manifest. Extend `inferFromFilename` to fall back to a path-derived label instead of "Medical Databases". Have the repository read those fields rather than guessing from the title's first word. Where a path has no subject token, keep today's behavior — no fabricated name.

**Acceptance criteria:**
- Importing a synthetic pack containing `SampleVendor_Ethics/Ethics.db` and `SampleVendor_Physiology/Physiology.db` shows family "SampleVendor" and subcategories "Ethics"/"Physiology" in the Q-Bank family/subject pickers.
- No UI string "Medical Databases" for that pack; existing AMBOSS/UWorld/NBME/MKSAP naming is byte-for-byte unchanged.
- A path with no recognizable subject token produces no invented label.
- Self-test covers the synthetic pack; no real medical data in fixtures.

---

## Item 2 — Recents Q-Bank opens empty

**Verified root cause:** `QBankScreen.kt` writes a recent route `"question:<bankId>:<subjectId>"`. `MainScreens.kt` `HomeScreen` renders `data.recentItems` and opens `r.route` directly. `MedApp.kt` parses that string into `activeQuizBankId` / `activeQuizSubjectId` and routes to `DetailScreens.kt` `QuestionScreen`. The empty state (`"No question is available for this subject"`) appears when the bank id is stale (DB removed, renamed or re-imported with a new id), the route is blank/legacy, or the subject has no questions — all of which are normal after a re-import.

**Files / functions to change:**
- `QBankScreen.kt`: the recent-write call site.
- `MainScreens.kt`: `HomeScreen` recent tap handler.
- `MedApp.kt`: route parsing / dispatch for `question:` and `activeQuizBankId` / `activeQuizSubjectId`.
- `DetailScreens.kt`: `QuestionScreen` empty state.
- Recent-item model in app data/settings (worker to locate the exact holder) if a typed target is added.

**Fix:** Stop persisting resolved numeric ids as the recent's identity. Store a stable key (normalized pack id + source path + subject token from Item 1) alongside the route, and resolve it through the repository at tap time. In `MedApp`, before opening `QuestionScreen`, validate bank+subject; if either is missing, fall back to the Q-Bank screen with family/subject preselected and prune the stale recent instead of showing the empty question state. Add a migration for legacy `"question:..."` strings so older installs keep working.

**Acceptance criteria:**
- Tapping a Q-Bank recent after a re-import/rename opens a populated list, or lands on Q-Bank with the correct family/subject preselected.
- A recent never produces the `"No question is available for this subject"` empty state.
- Stale recents are pruned; legacy routes from older installs still resolve; non-Q-Bank recents are unchanged.
- Self-test uses the synthetic fixture only.

---

## Item 3 — More needs pin/unpin to nav bar

**Verified root cause:** `Feature.visible` and `AppSettings.pinnedFeatures()` already exist, and `SettingsScreens.kt` `NavigationSettings` already implements pin/unpin/reorder. But `MoreSheet.kt` only lists unpinned features and offers no pin control — the capability exists but is unreachable from More.

**Files / functions to change:**
- `sheets/MoreSheet.kt`: per-row pin/unpin action, plus optional "Edit navigation" row.
- `AppSettings` pin helpers if a shared toggle is needed.
- `SettingsScreens.kt` `NavigationSettings`: extract/reuse the same toggle helper (single source of truth).
- Nav-bar composable consuming `pinnedFeatures()` (verify no second state store).

**Fix:** Add a pin/unpin toggle to each More row that mutates the same `AppSettings.pinnedFeatures()` state used by `NavigationSettings`, so the nav bar updates immediately and survives restart. Optionally add an "Edit navigation" More row that routes to the existing `NavigationSettings` screen instead of duplicating its logic. Respect `Feature.visible`.

**Acceptance criteria:**
- Pinning from More adds the feature to the nav bar and it persists across app restart; unpinning removes it.
- Ordering matches whatever `NavigationSettings` shows; no duplicated settings state.
- More still lists unpinned features; hidden features (`Feature.visible == false`) stay hidden.

---

## Item 4 — Intent-open imports silently; every installed DB needs a screen

### 4a. Intent-open import is silent
**Verified root cause:** `MainActivity.kt` stages the incoming file via `IncomingPack.stageIncomingPack`, waits for storage access, then sets `StartupImport.incomingPath`. `MedApp.kt` calls `import.importPath(path)` → `ImportController.kt` `importPath` → `importOne` → `tryBegin` sets `sheetOpen = true`. Only the shell-local effects in `PhoneApp` / `DesktopApp` turn `sheetOpen` into an Import sheet/drawer; the incoming path itself never navigates anywhere, and failure paths only call `line()`/log unless a sheet is already visible. Result: the import runs headless with no progress or result, and failures are invisible.

### 4b. Installed DBs are invisible (concrete: Micromedex)
**Verified root cause:** `JvmPackStore.installed()` scans only direct children of `<root>` and `read()` requires `<root>/<id>/manifest.json` **with `manifest.id == dir.name`**; `file()`, `remove()` and `verifyAndRepair()` assume `<root>/<id>`. The intact Micromedex data lives at `packs/medos-data/data/micromedex-pediatrics-2024/` (29 MB sqlite + `icon.png` + `manifest.json`, sha256 matches) — its manifest is nested, not at the pack root, so `read()` returns null and the store never registers it. Separately, `SqliteMedRepository` indexes only known schema shapes (`Questions+Answers`, `TOC+Docs`, `topics`, `drugs`, `glossary`, `diseases`), so even a registered unknown-schema DB would never appear in any list. `modules/packs.json` and `SHA256SUMS.txt` are publishing artifacts the app never reads — their missing Micromedex entry is not the app-side cause. `packs/.cache/repo-snapshot.json` being empty is a symptom of the same non-discovery.

**Files / functions to change:**
- `MainActivity.kt`, `StartupImport` definition, `IncomingPack.kt` (visible failure), `MedApp.kt`, `ImportController.kt`, `PhoneApp.kt` / `DesktopApp.kt` (sheet effect).
- `JvmPacks.kt`: `installed`, `read`, `file`, `remove`, `verifyAndRepair` + a nested-DB registration pass.
- `Packs.kt`: `PackStore` interface additions (default no-ops where possible).
- `SqliteMedRepository.kt`: generic DB descriptor/index via `sqlite_master` (reuse `packTables()` at line ~1224).
- `MedRepository.kt`: new query + no-op default (as `dataStatus`/`packTables` do at lines ~261–262).
- `ModulesSheet.kt` and a new DB detail screen in `DetailScreens.kt`; route registration in `MedApp.kt`.

**Fix:**
- **4a:** When `StartupImport.incomingPath` is set, invoke the same UI effect the shells use so the Import sheet/drawer opens as `importPath` runs, and keep the sheet open on completion/failure with a visible result. Add a visible failure notice even when no sheet is open. Retain the `stageIncomingPack` 4 GB cap and zip validation; nothing installs without the user seeing it.
- **4b:** Add generic discovery that finds SQLite files below each pack root (including nested `data/<name>/` folders with their own manifest) and registers them with a stable id derived from the path and a title from the DB's own metadata (never invented). Relax `read()` to accept a registered nested manifest while keeping the canonical `<root>/<id>/manifest.json` path for normal packs; dedupe ids and keep the canonical-path guard already in `file()`. Add a generic DB index (path, size, table names + row counts from `sqlite_master`) in `SqliteMedRepository`, exposed via `MedRepository`. Add a **metadata-only** detail screen: file, size, tables, row counts, plus an existing reader only when the schema genuinely matches one we support. Do **not** create any `data:` / `table:` / `file:` SQLite browser route (Phase 9 invariant). Wire it from Modules and the Q-Bank list where applicable. This is generic — Micromedex is the concrete case, not a special case.

**Acceptance criteria:**
- Opening a `.zip`/`.db` via Android "Open with"/share (Files, Telegram) shows the Import sheet with progress and a final success/failure message; failures are visible, no silent no-op, no install without user visibility.
- A synthetic unknown-schema DB at `<root>/<id>/data/<name>/` with its own manifest appears in the Modules/DB list and opens a metadata detail screen showing its tables and row counts; **no** browser route exists.
- Concretely, Micromedex at `packs/medos-data/data/micromedex-pediatrics-2024/` is discoverable and openable (device check pending).
- Known-schema DBs are unchanged; no `INTERNET` permission; no real medical data committed.

---

## Item 5 — Installed DBs at top, pending at bottom

**Verified root cause:** `sheets/ModulesSheet.kt` renders `import.found` (pending) rows above the "Installed modules" section. Installed grouping uses `groupBy` insertion order with no installed-first sort.

**Files / functions to change:** `ModulesSheet.kt`; `ImportController.found` only if ordering needs normalizing.

**Fix:** Render the installed section first (using `JvmPackStore.installed()`, already title-sorted) and the pending/`found` section at the bottom, with clear headers. No import-behavior change.

**Acceptance criteria:** With both groups populated, installed modules appear first and pending at the bottom; headers and counts correct; empty states correct; tap/open behavior unchanged.

---

## Addendum items integrated

**Micromedex / generic discovery** — covered by Item 4b's registry pass + generic DB screen and Item 1's metadata layer. No Micromedex-only code path.

**39 modules — no physical re-split.** `ModuleFamily` and `DeviceConverter` show these are vendor/content-type tools (`tool-anatomy` = 3-D models, `tool-ao` = AO Surgery Reference); vendor packs span many subjects. Regrouping/renaming zips by subject would require re-splitting DBs by topic tags — real data-loss risk. **Explicitly out of scope:** no physical re-split. Optional, later, low-risk: a metadata subject layer (`subject -> member module ids`) and subject container zips that store existing zips verbatim. Neither is in this pass.

**lib-books.zip (18 GB)** — previously excluded by the user and skipped by `DeviceConverter`. Do **not** plan an 18 GB copy. Because the app never reads `modules/packs.json` / `SHA256SUMS.txt`, removing their stale lib-books entries is device hygiene, not an app fix: document a one-step manual removal of those two entries so no phantom pending pack is shown. No app-code change.

**Quality flag (follow-up, not a blocker):** 30 UpToDate topics failed JSON parse in `ref-uptodate`; exclusions in `ref-uptodate-ddx` (1), `ref-sanford` (3), `qbank-mksap19` (2). Track as a separate data-quality ticket. Do not fabricate or auto-patch missing content in this pass.

---

## Hardening

**H1 — 16th CI self-test for SRS/progress.** `desktopApp/.../Main.kt` `ciSelfTests()` registers 15 tests; none covers `QuizProgress.kt`, which implements record/due/legacy 3-part decode/cap eviction/clearWrong/reset/exportText/importText. Add `QuizProgressSelfTest` (next to `QuizProgress`) covering record, due ordering, legacy decode, cap eviction, clearWrong, reset, export/import round-trip, and persistence across a fresh instance over the same in-memory storage. Register it as the 16th entry. Acceptance: the offline CI command passes with 16 tests, synthetic data only.

**H2 — Docs reconciliation.** Reconcile `docs/PACKS.md` (v2/table-browser → v3 manifest, installed layout, Phase 9 no-browser invariant, generic DB discovery), `README.md` (stale roadmap), `CHANGELOG.md` (Unreleased predates v3 rewrite), `docs/PLAN.md`, `docs/CROSS_PLATFORM.md` (resolve contradictions), `design/DESKTOP.md` (remove references to absent `TODO(agent)` markers), and `WHAT_TO_TEST.md`. Acceptance: no doc presents the v2 table browser as current, no stale markers, all docs agree on v3 layout and Phase 9, and the new device checklist is present.

**H3 — Open-with / Share-to device-test checklist.** Add to `WHAT_TO_TEST.md`: from a real device, share/open the synthetic `tools/testdata/user-deck-fixture.zip` from Files and Telegram → Import sheet appears with progress and a visible result; installed unknown DB appears in Modules/DB list and opens a metadata screen; Q-Bank recent opens populated; More pin persists; installed-first ordering. Never use real medical data. Acceptance requires a device + source app; this is a pending gate, not a blocker for code merge.

---

## Ordered Worker execution pass (one pass, with dependencies)

1. **Item 1 — naming/metadata layer.** Foundation: Items 2 and 4b depend on stable bank/subject identity.
2. **Item 4b — generic installed-DB discovery + metadata DB screen.** Depends on 1's metadata fields; resolves Micromedex generically.
3. **Item 2 — Recents route repair.** Depends on 1 and 4b (stable ids + repository resolver).
4. **Item 4a — intent import visible sheet/result.** Independent of 1–3, but shares `MedApp`/sheet plumbing with 4b, so do it after step 2 to avoid two edits to the same files.
5. **Item 3 — More pin/unpin.** Independent, low risk.
6. **Item 5 — installed-first ordering.** Tiny; after step 2 so discovered DBs are in the list.
7. **H1 — 16th self-test.** After behavior changes are complete; add coverage for 1, 2, 4 where feasible.
8. **H2 + H3 — docs reconciliation + device checklist.** Last, so docs describe final behavior.
9. **Device gate.** Execute H3 on a real device with a source app; pending user/device availability.

**Risks / mitigations:**
- Changing identity metadata can invalidate existing recents and `QuizProgress` keys (`bankId:questionId`) → include legacy migration and verify progress keys in H1.
- Relaxing `JvmPackStore.read()` id/folder equality can mis-register nested folders or duplicate ids → stable path-derived ids, dedupe, keep the canonical-path guard, self-test.
- Opening unknown SQLite files can hit corrupt/encrypted DBs → all opens via `runCatching`, never crash the list; read only `sqlite_master`, cap scanning.
- More/nav pin state is persisted user state → preserve existing settings, never reset.
- Data-quality failures are data-side → do not auto-patch or fabricate; separate ticket.

**Decisions needed before/during execution:**
1. "Each DB should at least show its screen" — confirm **metadata-only detail screen** (safe, Phase 9-compatible; recommended) vs. a real schema-aware generic reader (higher risk, larger scope).
2. Micromedex device verification — provide a device + source app, and confirm registering the existing installed folder in place (recommended) vs. re-importing.
3. Optional subject metadata layer / subject container zips — confirm **out of scope this pass** (recommended).
4. lib-books stale catalog cleanup — confirm manual removal of the two publishing-artifact entries is acceptable (recommended) vs. a one-time app cleanup routine.
5. Quality follow-up (30 UTD parse failures, 6 exclusions) — confirm separate ticket, not this pass.
