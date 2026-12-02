# MedOS phased plan

This is the agreed working plan. Sequence matters: each phase is one big feature
plus two small fixes, independently committable and pushable. Each phase gets a
local commit, Checker review, and an explicit maintainer confirmation before its
push to `HikaruIchijyo/MedOsAndroid`. CI must go green on every push. No schema,
bundled-data, application-ID, versionCode, or build-output changes.

COMPLETE: Phase 0 — minified R8 prerelease CI.
COMPLETE: Phase 1 — calculator correctness and readability bundle, including the
parser/engine field fix and the bounded rejection-detail fix (see
`PENDING-CALCULATOR-FORMULA-FIX.md`).
PRIORITY NOW: the qbank UX fixes below, delivered on `features`. They are
independent of Phase 1 and Phase 2 and may land first.
Phase 2 is MingMing resource-pack support; its read-only discovery
slice is landed and unit-tested, while any content import still waits for the
maintainer to record the issue and data-policy approval.
After the priority fixes the working order is Phase 2 → Phase 3 → Phase 4 →
Phase 5 → Phase 6 → Phase 7 → Phase 8 → Phase 9 → Phase 10.

This branch delivers to `HikaruIchijyo/MedOsAndroid:features`; that push needs
maintainer confirmation, and CI must be green on it.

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

## Current priority — qbank study UX fixes (this branch)

These three defects are fixed first on `features`; they change no saved data
format and no schema.

- **FIX 1 — Hints stay hidden until asked for.** Submitted question and
  explanation text no longer shows pink term highlights by default. A
  `Show hints` / `Hide hints` button sits below the question card and above the
  answer options; toggling it reloads the current question with annotated
  references while the loaded answers and the explanation stay in place.
  Switching question resets hints to hidden.
- **FIX 2 — Embedded content stops jumping.** Question, explanation, answer, and
  reader WebViews accept a reported height only from the document that is
  currently loading, and only let the view grow after that document's first
  report. Stale reports from the previous document and oscillating reflow no
  longer collapse the view, which removes the random up/down `dancing` of the
  screen. Text-zoom changes and new documents start a fresh measurement, so a
  shorter page can still shrink.
- **FIX 3 — Review shows only answered questions.** A completed block lists,
  numbers, pages, and resumes across only the questions that were answered.
  Unanswered questions are not reachable from the navigator, Previous/Next, or
  the header count, so their answers cannot be revealed. A block that ended
  without answers shows an explicit empty-review message.
- **Verify:** JVM `StudySessionTest` review-filtering cases and
  `EmbeddedHeightTrackerTest`, then the full JVM suite and Android-test
  compilation in CI. No device, release, signature, or install claim.
- **Deferred:** Rescoring edited answers, changing saved session encoding, and
  deleting historical review records.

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

## Phase 1 — COMPLETE — Calculator correctness and readability bundle

Phase 1 is complete on `features`. The parser and engine execute the catalog's
executable field, and rejected formulas now explain themselves; both are recorded
in `PENDING-CALCULATOR-FORMULA-FIX.md`.

- **BIG:** NEWS2 conditional SpO₂ scale visibility/validation and readable
  calculator text for native and imported detail surfaces.
- **FIX 1:** Wells PE half-point score formatting.
- **FIX 2:** Anion-gap albumin optional; visible-field errors stay visible with
  field labels instead of being filtered out of the error card.
- **FIX 3:** Imported-formula rejections append the engine's message as one
  sanitised line (whitespace collapsed, control characters stripped, capped at
  160 characters) after the unsupported/static headline, so a parse rejection and
  a text-growth rejection read differently; blank or duplicate detail falls back
  to the headline, and every other reason stays headline-only.
- **Evidence:** `CalculatorTextTest`, `MdCalcFormulaEngineTest`,
  `ImportedCalculationStateTest`, `CalculatorRegistryValidationTest`,
  `CalculatorCatalogRepositoryTest`, and `RhinoCalculatorSmokeTest`; the full JVM
  suite and Android-test compilation run in CI.
- **Deferred:** New score datasets and schema changes; MingMing content import
  remains Phase 2.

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
  Question filtering for review is already delivered by the current priority
  fixes; this phase builds the review page around it.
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
  `LocalDarkTheme`; no new persisted theme key (Phase 8 adds only a boolean
  AMOLED display preference).
- **FIX 1:** JSON backup/restore limited strictly to existing `SessionStore`
  records and existing flag/usage keys.
- **FIX 2:** Calculator unit display from existing catalog metadata.
- **Verify:** JVM `ThemePaletteTest` and `CalculatorCatalogRepositoryTest`, the
  full JVM suite, and Android-test compilation.
- **Deferred:** AI walkthroughs, score prediction, new datasets or schemas.

## Phase 7 — Qbank study UI overhaul

- **BIG:** One coherent study surface for the existing qbank data: a calmer
  question card, consistent answer states (idle, selected, submitted, correct,
  incorrect), a compact sticky header with progress and timer, clearer hint and
  explanation blocks, and a navigator that reads at a glance on a phone.
- **FIX 1:** Keep the current pane layout rules (`qbankPaneLayout`) and all
  existing test tags and content descriptions so adaptive and accessibility
  behavior does not regress.
- **FIX 2:** Keep hint, review filtering, navigation, and saved progress
  behavior exactly as delivered by the priority fixes; only presentation
  changes.
- **Verify:** JVM layout/reducer tests plus Android-test compilation in CI; any
  new Compose behavior goes in `app/src/androidTest/`.
- **Deferred:** New question schemas, new filters, cloud sync, and any change to
  saved session encoding.

## Phase 8 — AMOLED display mode

- **BIG:** An opt-in AMOLED appearance that maps the existing theme tokens
  (`appBg`, `appSurface`, `appSurfaceVariant`, and text tokens) to true black
  while leaving contrast, accent colors, and readability intact.
- **FIX 1:** Add a single boolean display preference in the existing settings
  storage and pass it through `LocalDarkTheme`/theme selection; no new schema,
  no duplicate theme keys.
- **FIX 2:** Make embedded WebViews and qbank reader surfaces use the same
  background tokens so no gray boxes remain around black content.
- **Verify:** JVM palette mapping tests for light, dark, and AMOLED, the full
  JVM suite, and Android-test compilation; visual checks are described in the PR
  rather than claimed as automated screenshots.
- **Deferred:** Per-screen custom palettes, automatic sunset switching, and
  bundled theme packs.

## Phase 9 — Categorized Settings screen

- **BIG:** A dedicated Settings screen opened from the More sheet, grouped by
  category (Study/Qbank, Reader, Display, Storage & content packs, Data &
  backup, About). It replaces the loose settings entries currently stacked in
  the More sheet.
- **FIX 1:** Move the existing settings entries out of the More sheet into the
  new screen; keep the More sheet for navigation and shortcuts only.
- **FIX 2:** Reuse existing preference keys and dialogs (storage, content
  passwords, backup) so no setting is duplicated or silently reset.
- **Verify:** JVM navigation/state tests where the logic is pure, full JVM
  suite, and Android-test compilation; the screen's Compose behavior belongs in
  `app/src/androidTest/`.
- **Deferred:** Search inside Settings, per-category reset buttons, and remote
  settings sync.

## Phase 10 — In-app log screen

- **BIG:** A read-only log screen, in the spirit of MedOsApp's, showing recent
  app activity and errors from existing sources: sync results, content-pack
  problems, save failures, and calculator/evaluator errors.
- **FIX 1:** Add a small bounded in-memory log sink (no new database tables,
  no unbounded file growth) and route the existing error paths through it.
- **FIX 2:** Provide copy and clear actions, with no secrets, passwords,
  content-pack payloads, or patient data written to the log.
- **Verify:** JVM log-ring/redaction tests, the full JVM suite, and
  Android-test compilation.
- **Deferred:** Log upload, crash reporting services, and historical log
  persistence beyond the bounded buffer.

Explicitly deferred beyond these phases: AI walkthroughs, exam score prediction,
new bundled datasets, persisted favorites/recents, all 193 imported calculators,
and any new schema field. Each needs its own issue, approval, and data-policy
review. MingMing resource-pack support is Phase 2, not deferred beyond these
phases, and its content-import part starts only after the maintainer records the
issue and data-policy approval.
