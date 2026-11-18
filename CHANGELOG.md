# Changelog

All notable changes to MedOS are documented here. Versions follow `0.1.<build>`, where `<build>`
is the GitHub Actions run number that produced the pre-release. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## Unreleased

### Fixed
- Dose screen no longer crashes after upgrading an install: `AndroidPilotRepository` fingerprints
  the bundled `pilot.db` with SHA-256 and replaces the on-device copy when it changes (also
  clearing stale `-wal`/`-shm` sidecars). The previous copy-once logic left a pre-drug schema in
  `filesDir`, causing `no such table: drugs` when opening the dose screen. Drug reads are also
  guarded so a bad DB shows a friendly empty state instead of crashing.
- Search now finds real bundled drugs (e.g. amoxicillin): `SearchScreen` merges `PilotRepository`
  results with the demo catalogue, adds a Glossary filter, and the Drugs list reads real drugs.
  Previously both screens searched only hardcoded `SampleData`.

### Added
- Phase 5 dose screen wired to real data: `PilotRepository.realDrugs()` maps the bundled drug subset
  (dosing rules, indications, renal adjustments and interactions) into the UI. Every dose shows its
  source and review status; unreviewed/parsed doses are marked `UNCONFIRMED — verify before use`
  and only `rxReady && reviewed` records can show `Reviewed · rx-ready`.
- Real-data pilot DB: `tools/build_pilot_db.py` rebuilds `pilot.db` as a verbatim subset of the real
  sources (20 glossary rows from `glossary.db`, 3 First Aid reader articles, 5 drugs with full
  dosing/indication/adjustment tables from `drug_reference.sqlite`). Every row carries provenance
  columns plus a `pilot_provenance` ledger; a post-build check asserts every cell matches its source.
  No hand-written medical content remains in the bundled DB.
- Phase 4 data prep: `tools/prepare_data.py` batch-converts every FTS4/spellfix1 source DB to
  FTS5, copies already-FTS5 DBs verbatim, enforces the single-global-index rule, and writes
  `data/manifest.json` with a SHA256/size/inventory for all 19 prepared files. All 6 Q-bank/DDx
  DBs converted losslessly; `global_search.sqlite::entries_fts` remains the only global index.
- Database documentation: `docs/DATABASES.md` catalogues all 19 source databases, their schemas,
  row counts and FTS types; `docs/DRUG_DATA.md` details the drug schema, dosing rules, quality
  gates and the dose-resolution contract.
- App icon: adaptive launcher icon (108dp, background/foreground/monochrome layers) for Android and
  full icon set for desktop (1024/512 PNG, multi-size ICO, ICNS). Shared `MedLogo` mark used in
  the mobile home header and desktop sidebar.
- Clean Kotlin Multiplatform base: all UI in `shared/`, thin `androidApp/` and `desktopApp/` shells.
- Gradle 8.11.1 wrapper and JDK 17 toolchain pinned for reproducible builds.
- Phase 2 pilot: bundled `pilot.db` read through a shared `PilotRepository` contract.
- Glossary screen backed by the pilot database, with FTS5 search and a single `LIKE` fallback.
- Reader article body loaded from the pilot database instead of hardcoded UI text.
- Cross-platform `edgeSwipeBack` modifier plus the existing system back handler.
- `.github/workflows/build.yml`: shared-code check, APK build on green checks, single pre-release
  per build with `SHA256SUMS.txt` and generated release notes.

### Changed
- APK size: CI now builds the release variant with R8 full mode, resource shrinking and
  `en`-only resources, signed with a fresh throwaway keystore per run. Unused icons are stripped
  from `material-icons-extended`. Each pre-release reports the APK size and largest entries.
- Build numbering: every CI run publishes version `0.1.<build>` as a pre-release tagged
  `v0.1.<build>`; older pre-releases and tags are retired automatically.
- Documentation refreshed for the clean restart and the phased roadmap.

### Fixed
- Missing `getValue`/`clip` imports in the design export that prevented a clean first compile.
- Theme-aware text colour: `MedTheme` now provides `LocalContentColor`, so headers, quick actions,
  book titles and reader text use the scheme's `onSurface` colour instead of falling back to black
  in Dark and AMOLED themes.
- Reader and Q-Bank option badge text now set explicit theme-aware colours.

## 0.1.1 — Phase 2 pilot

First published pre-release of the rebuilt app. Glossary and Reader are database-backed; all other
screens still use sample content until Phase 5.

---

### Phase notes (consolidated plan)

- **Phase 1 — clean restart ✅:** old history, releases and tags removed; fresh `kate` branch.
- **Phase 2 — mobile pilot ✅:** one screen and the reader wired to a small test DB; navigation back
  and swipe-back; CI and pre-release publishing.
- **Phase 3 — data layer ✅:** repository layer, module registry, one small FTS5 global index, drug
  dosing data improvements.
- **Phase 4 — data prep ✅ (pilot sample set):** converted all FTS4 tables in the 19 sample DBs to
  FTS5 and built a SHA256 manifest. The full 125-DB / 52.9 GB source needs its own audit — see the
  full-dataset section below.
- **Phase 5 — remaining screens (next):** wire each screen to its real repository one at a time,
  each verified before the next — drug dose screen first, then Q-bank, library, glossary, tools.
- **Phase 6 — content readability:** optimise the DB text for reading — split dense monograph/dosing
  prose (e.g. amoxicillin dosing) into short bullet points and structured sections, so long drug
  entries become scannable instead of a wall of text.
- **Phase 7 — polish, verify & ship (theming + mobile verification + ABI splits):** Monet/dynamic
  colour theming across **all** themes (Light, Dark, AMOLED) with a consistent accent palette that
  stays readable in each; then install the APK and walk every screen and gesture in every theme;
  finally split the release build in CI into separate `v8a` (`arm64-v8a`) and `v7a`
  (`armeabi-v7a`) APKs so each download carries only its own native libraries.
- **Phase 8 — other platforms:** enable the existing desktop target, then further thin shells.

### Full source dataset (the real thing)

- The real source is `medos-data-inbox/medos-universal-desktop.zip`: **37 GB compressed, 52.9 GB
  uncompressed, 211,256 files**. The earlier "974 MB / 19 DBs" was only the `samples/` subset
  pulled out for the pilot; `docs/DATABASES.md` and `data/manifest.json` describe that subset,
  **not** the whole dataset.
- Shippable data ≈ **49.7 GB**. The other ~3.2 GB is desktop runtime (`app/node_modules`,
  `tools/python`, `mac-tools`) and is never shipped as data.
- **125 database files, 13.5 GB** total. Beyond the samples: `umls.sqlite` 4.5 GB, `rxnorm.sqlite`
  958 MB, `umls_lite.sqlite` 259 MB, UpToDate `utdasset.sqlite` 3.1 GB (+6 more UpToDate DBs),
  `amboss-2025.db` 1.4 GB, UWorld Step 2/3, AMBOSS Step 2/3/ABIM, the Lexicomp/Martindale family
  (70+ files), Sanford, Anki, BoardVitals, and per-qbank media.
- **Books:** `data/books/` = 18.2 GB of PDFs. **Anki:** `data/anki/` = 10.6 GB (5.5 GB PNG,
  4.8 GB JPG, audio). Other images/video ≈ 7 GB.

### Data-prep extension (before distribution)

- The FTS4→FTS5 converter was verified on the 19 samples only. All 125 source DBs need an audit
  for Android-incompatible virtual tables (FTS4, spellfix1, others), conversion where needed, and
  the manifest extended to every shipped file.

### Module distribution (how you verify without the full data locally)

- Nothing large is bundled in the APK. Modules are downloaded on demand, verified against a
  per-module SHA256 manifest, extracted to private storage, then work offline.
- **Core pack (bundled, ~1–3 MB):** demo drug subset (a few hundred common drugs + dosing rules +
  renal/hepatic adjustments) plus the pilot DB, so the dose screen works right after install —
  test with amoxicillin.
- **Drug module:** `drug_reference.sqlite` (201 MB) + optional `rxnorm.sqlite` (958 MB) and
  `umls_lite.sqlite` (259 MB), zstd-compressed.
- **Q-bank modules (each separate/optional):** UWorld 2.7 GB, AMBOSS 1.6 GB, MKSAP 0.45 GB,
  Mehlman 0.66 GB, BoardVitals 0.09 GB — DB plus that bank's media.
- **Books module:** 18.2 GB PDFs + `book_chapter_index.sqlite`; ideally split per title so one
  book downloads at a time. **UpToDate:** 3.5 GB. **Anki:** 10.6 GB (defer — media-heavy).
  **UMLS full (4.5 GB):** desktop/server only; mobile uses the lite pack.
- Compression: zstd on text-heavy SQLite (~3–4×); PDFs/JPEG/PNG are already compressed so the gain
  is small — that is why modules must be optional rather than one big download.
- GitHub Releases act as the CDN: each module is a versioned asset under a stable data tag, with
  a manifest of SHA256/size/row counts; CI regenerates packs when sources change.
- Add a **Data status / self-test view** showing loaded modules, row counts and a sample query so
  you can confirm the data layer works at a glance.

### Pilot DB provenance (must fix)

- The current `pilot.db` is **hand-written placeholder content**, not extracted from any real source.
  Verified: none of its 20 glossary definitions nor its 4-section hyponatremia article appear
  verbatim in any sample DB; `global_search.sqlite` has real UpToDate hyponatremia topics with
  different titles, and `glossary.db` stores expansions (e.g. ABG → "Arterial blood gases") with
  mostly empty `definition` fields.
- Requirement: every bundled pilot row must be a **verbatim, traceable subset** of a real source DB,
  carrying `source` + `source_id` provenance, so it can be checked and later swapped for the full
  module. No hand-written medical content in any shipped DB.
- Practical notes: `glossary.db` has only ~2,668 rows with non-empty definitions, and common
  abbreviations (ABG, SIADH, eGFR) have expansions only — so a real-data glossary pilot must pick
  terms that do have definitions or pull them from another real source in the same DB (e.g. First
  Aid rows). Article sections should come from `book_chapter_index.sqlite` (367 hyponatremia FTS
  hits) or the UpToDate `utdasset.sqlite` in the full zip, with a real href/external_id from
  `global_search.sqlite`.
