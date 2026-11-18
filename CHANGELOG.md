# Changelog

All notable changes to MedOS are documented here. Versions follow `0.1.<build>`, where `<build>`
is the GitHub Actions run number that produced the pre-release. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## Unreleased

### Added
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
- **Phase 4 — data prep ✅:** convert all FTS4 tables to FTS5, build module packs and a SHA256 manifest.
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

### Data distribution (how you verify without the full DBs locally)

- The APK ships only the tiny `pilot.db` (~48 KB); the full prepared set is ~974 MB and is **not**
  bundled — that is the point of the APK-shrink work.
- **Bundle a small demo drug pack** with the Phase 5 dose screen: a few hundred common drugs with
  dosing rules + renal/hepatic adjustments (~1–3 MB) inside the APK, so the screen works right
  after install and can be tested with a known drug (e.g. amoxicillin).
- **Add a Data status / self-test view** showing which packs are loaded, their row counts and a
  sample query result, so you can confirm at a glance that the data layer works.
- **Publish the full data as compressed module packs in a GitHub Release** under a stable data tag:
  compress each prepared DB with zstd (text-heavy SQLite shrinks ~3–4×), split by module (drugs,
  q-banks, books, search, concepts), and ship them alongside `data/manifest.json` (SHA256 + size).
- The app downloads only the pack a feature needs, verifies its SHA256 against the manifest,
  extracts it into its private files dir, and then works offline. CI refreshes the packs whenever
  the sources change.
