# Final refinement — follow-ups, deferrals and remaining gate

Companion to [FINAL-APP-REFINEMENT-PLAN.md](FINAL-APP-REFINEMENT-PLAN.md). This records what shipped,
what was deliberately deferred, and what still needs a real device. No code changes are implied by
this note.

## Shipped in this refinement

- **Part A — container imports.** Structural detection (root-manifest guard first, flat safe
  top-level `.zip` members, traversal rejection, no marker, no archive rebuild). Each member is
  extracted to a scratch dir and imported through the existing single-pack path with wrapped
  progress, per-member `try/catch`, `skipIfSame` dedupe and an outer `containerSha` in install
  metadata so imported containers leave the waiting list. `ContainerImportSelfTest` covers both
  members installing, no-restart classification, idempotent re-import, an overlapping second
  container, unsafe `../evil.zip` + non-zip rejection, waiting-list hygiene and one corrupt member
  isolated. Registered as `container-import` in `ciSelfTests()`.
- **B2 — same-version re-import.** `pending()` compares the incoming zip SHA with
  `readInstallMeta(id)?.zipSha256` when id + version match, and `rescan()` includes the installed zip
  SHA in its identity key. Identical bytes remain a no-op; changed bytes are queued and refreshed
  without restart.
- **B3 — Tools screen.** `Feature.Tools`, gated on a TOOLS-classified installed pack or generic DB;
  a metadata-only `ToolsScreen` (name/type/size/pack) reusing the existing `glb:` viewer for models,
  with `MedApp` dispatch, a theme tone and a `ScreenCoverage` row. No file browser, no `file:`/`data:`/
  `table:` route, no fabricated labels.
- **B1 — search helper alignment.** `readableSearchSources`, `routeFor`, `sourceFor` and `kindLabel`
  now read one explicit table of openable sources (currently UpToDate + Drugs). The dead
  `utdddx`/`glossary`/`calc`/`QBank` branches are gone; hidden `idx-*` feeds stay hidden and no route
  is fabricated.

## Deferred (documented, no code)

- **B1 expansion — broader global search.** Adding article docs, DDx, Lexicomp and other sources
  needs a verified openable reader route per source and a data-quality pass first. Deferred because
  the audit target is importability, and fabricating routes would violate the no-ghost-hit rule.
- **B4 — in-app Anki/PDF export destination.** `QBankScreen.kt` already exports one Anki deck and one
  PDF per bank into the shared MedOs folder via `saveMedOsFile`, with user guidance and logging.
  Exported files can be picked up from the OS file picker. Deferred as already sufficient.
- **B5 — data-quality failures** in `UpToDate`, `ref-sanford` and `qbank-mksap19`. These are
  source-data/schema issues, not importer defects; fixing them changes data, not app code, and needs
  a separate source-data investigation. Deferred rather than blocking finalization.

## Remaining external gate

- **H3 real-device open-with / share-to.** Cannot run in this environment (needs a device and a
  source app). On a release build: (1) install the APK, (2) from a file manager share a synthetic zip
  with one valid member and one unsafe name to MedOS, (3) confirm it routes to import, the valid
  member installs, the unsafe name is rejected, and progress/summary are shown, (4) confirm no state
  writes on cold start. Also spot-check `refs-part1.zip` then `refs-part2.zip` alone, re-import
  skipping, and a same-version/different-content zip re-importing. **Do not claim final device
  verification until these pass.**

## Device hygiene (no app change)

`modules/packs.json` / `SHA256SUMS.txt` may still list superseded `library.zip` / `refs.zip` or
`lib-books.zip`; remove stale entries before upload. Publish exactly the 25 files listed in
`COMPAT-IMPORT.md` / `PUBLISHING.md`.

## Disclosure

The vendor-neutral test identifiers are `SampleVendor` / `samplevendor` / `subject-alpha`. The grep
gate for the two retired vendor IDs is zero in the working tree. Commit `f9d8b77` still contains the old names
in git history and cannot be rewritten — disclosure only.
