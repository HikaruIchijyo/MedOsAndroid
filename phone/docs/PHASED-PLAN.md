# MedOS phased plan

This is the agreed working plan. Sequence matters: each phase is one big feature
plus two small fixes, independently committable and pushable. Each phase gets a
local commit on `dev`, Checker review, and an explicit maintainer confirmation
before its push to `HikaruIchijyo/MedOsAndroid:dev`. CI must go green on every
push. No schema, bundled-data, application-ID, versionCode, or build-output
changes.

COMPLETE: Phase 0 — minified R8 prerelease CI.
IN PROGRESS: Phase 1 — calculator correctness and readability bundle.
PENDING: imported MDCalc formulas execute the wrong catalog field — recorded in
`PENDING-CALCULATOR-FORMULA-FIX.md`, intentionally not implemented yet.
PRIORITY NOW: finish Phase 1 before starting any later phase. No schema change
in Phase 1. Phase 2 is MingMing resource-pack support; its read-only discovery
slice is landed and unit-tested on the Phase 1 branch, while any content import
still waits for the maintainer to record the issue and data-policy approval.
After Phase 1, the remaining order is Phase 2 → Phase 3 → Phase 4 → Phase 5 →
Phase 6.

Rules for every phase:

- Fixture-independent or isolated-fixture tests only; never point a test at the
  developer's installed MedOS data pack.
- Pure logic in `app/src/test/`; Compose, SQLite, platform, and device behavior
  in `app/src/androidTest/`.
- No new DI, mocking, Robolectric, screenshot, coverage, or E2E framework.
- No connected-device, release, signature, APK hash, or installation claim
  without fresh observed command output.
- Keep signing files, passwords, credentials, licensed data, and build outputs
  out of Git and review material.

## Phase 0 — COMPLETE — Minified R8 prerelease CI

- **BIG:** New CI release pipeline producing a minified release APK and GitHub
  prerelease. It runs `check` → `android` → `publish`, rejects tracked
  data/signing files, compiles instrumentation tests, verifies the APK with
  `apksigner`, attaches `mapping.txt` and SHA256, and creates or edits a
  prerelease. It never deletes releases or claims a device install.
- **FIX 1:** Enable release minification in `phone/app/build.gradle.kts`
  (`isMinifyEnabled = true`). Application ID, signing paths, versionCode, and
  versionName are unchanged.
- **FIX 2:** Add scoped Rhino/R8 keep rules in `phone/app/proguard-rules.pro`
  for runtime-generated formula classes and Rhino's public reflective surface.
- **Signing:** Decode the maintainer's private keystore from repository secrets
  into `$RUNNER_TEMP`, write an untracked `phone/keystore.properties`, sign the
  release, and fail unless `apksigner verify --print-certs` reports the pinned
  certificate SHA-256. No key, password, or base64 material is committed.
- **Evidence:** `RhinoCalculatorSmokeTest.kt` parses a synthetic catalog and
  evaluates its formula through the real Rhino engine on the host JVM.
- **Verify:** `./gradlew :app:testDebugUnitTest --rerun-tasks --no-daemon` and
  `./gradlew :app:compileDebugAndroidTestKotlin --no-daemon` from `phone/`.
- **Deferred by CI/Buddy:** Connected/emulator runs, release installation, and
  release deletion.
- **Status:** CI run 46409787781 was green on commit
  `af982017119683b218b9168c7a1554f9a8c53bcc`. Prerelease `v1.2.1.6` was
  published with `MedOS-1.2.1.6.apk`, `mapping.txt`, and
  `MedOS-1.2.1.6.apk.sha256`. APK SHA256:
  `cbe8c5ff2bbcadabd461faebb7a96cbd47cab5ef709b530b4b74402bc774d321`. The
  user reported an install; Buddy and CI observed no installation and make no
  installation claim.

## Phase 1 — IN PROGRESS / PRIORITY NOW — Calculator correctness and readability bundle

Phase 1 is immediate next. Do not start Phase 3, Phase 4, Phase 5, or Phase 6
before it lands. Beyond the read-only pack-discovery slice already landed on this
branch, add no MingMing content import and no schema change here.

- **BIG:** NEWS2 conditional SpO₂ scale visibility/validation and readable
  calculator text for native and imported detail surfaces.
- **FIX 1:** Wells PE half-point score formatting.
- **FIX 2:** Anion-gap albumin optional; visible-field errors stay visible with
  field labels instead of being filtered out of the error card.
- **Verify:** `CalculatorTextTest`, focused JVM evaluator/registry tests, then
  the full JVM suite and Android-test compilation.
- **Deferred:** New score datasets and schema changes; MingMing content import
  remains Phase 2. Imported MDCalc formulas run the wrong catalog field — see
  `PENDING-CALCULATOR-FORMULA-FIX.md` (recorded, not implemented).

## Phase 2 — GATED (discovery slice landed) — MingMing resource packs

> MingMing ships SQLite *resource packs* (`local-databases/<id>/` with an
> optional `manifest.json` and a primary database), not calculator catalog
> content. Read-only pack discovery is implemented and unit-tested; any content
> import stays blocked until the maintainer records the issue **and** the
> explicit data-policy approval.

- **BIG:** Read MingMing-format packs as qbanks alongside the existing
  `qbank/<key>/` layout, through seams the app already uses.
- **FIX 1:** Keep the pack's manifest display name and publisher attribution
  readable without adding schema fields or committing licensed content.
- **FIX 2:** Preserve existing bank ordering, availability state, and media
  resolution for packs and native folders alike.
- **Landed:** `MingMingPack.kt` manifest parsing and scanning, pack-aware
  `DatabaseManager`, manifest display names in `QbankRepository`, the
  pack-aware setup gate in `InstalledContentDiscovery`, and synthetic-fixture
  JVM tests. `qbank/` wins over `local-databases/`; a bad manifest degrades to
  name sniffing instead of failing.
- **Verify:** `MingMingPackTest` and the full JVM suite, then Android-test
  compilation in CI. CI is the only build proof here; no device, release,
  signature, or install claim.
- **Gate:** Maintainer-recorded issue and data-policy approval before content
  import, copying, bundling, library/flashcard readers, media serving, or ZIP
  import.
- **Preparation:** `PHASE2-MINGMING-PREP.md` (pack contract, landed slice,
  known `-wal` limitation, data-policy checklist, issue draft, deferred
  slices).

## Phase 3 — QBank review page + incorrect pool/resume

- **BIG:** Q-Bank review surface derived from existing saved answers/progress.
- **FIX 1:** Keep study filters across navigation.
- **FIX 2:** Incorrect-only/marked/timer controls using existing `StudySession`
  fields.
- **Verify:** JVM `StudySessionTest`, the full JVM suite, and Android-test
  compilation.
- **Deferred:** New question schemas and cloud sync.

## Phase 4 — ResultBand + Rhino calculator rendering

- **BIG:** Render Rhino-generated `ResultBand` labels/colors using the existing
  `ResultBand` model.
- **FIX 1:** Reuse the Phase 1 `CalculatorText` helper for Rhino/preview text.
- **FIX 2:** Preserve calculator catalog filters across navigation.
- **Verify:** `RhinoResultBandTest`, `CalculatorTextTest`, the full JVM suite,
  and Android-test compilation.
- **Deferred:** New formula corpora and score prediction.

## Phase 5 — PDF highlight and in-session annotation UX

- **BIG:** PDF/reader highlights using the existing `HighlightOutbox` contract.
- **FIX 1:** Long-press text selection/copy in reader surfaces.
- **FIX 2:** In-session related topics / flashcard / notebook shortcut via
  existing seams.
- **Verify:** JVM highlight protocol/settlement tests, the full JVM suite, and
  Android-test compilation.
- **Deferred:** Cloud annotation sync and shared highlights.

## Phase 6 — Runtime themes, existing-key backup, units display

- **BIG:** Runtime theme palette switching using existing `Theme.kt` tokens and
  `LocalDarkTheme`; no new persisted theme key.
- **FIX 1:** JSON backup/restore limited strictly to existing `SessionStore`
  records and existing flag/usage keys.
- **FIX 2:** Calculator unit display from existing catalog metadata.
- **Verify:** JVM `ThemePaletteTest` and `CalculatorCatalogRepositoryTest`, the
  full JVM suite, and Android-test compilation.
- **Deferred:** AI walkthroughs, score prediction, new datasets or schemas.

Explicitly deferred beyond these phases: AI walkthroughs, exam score prediction,
new bundled datasets, persisted favorites/recents, all 193 imported calculators,
and any new schema field. Each needs its own issue, approval, and data-policy
review. MingMing resource-pack support is Phase 2, not deferred beyond these
phases, and its content-import part starts only after the maintainer records the
issue and data-policy approval.
