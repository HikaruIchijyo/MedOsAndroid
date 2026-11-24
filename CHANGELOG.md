# Changelog

All notable changes to MedOS. Versions are `0.1.<build>` — the CI run number.

## Unreleased

- **Q-Bank refresh** — clearer family, bank and subject screens with progress, breadcrumbs and honest install states.
- **Block sizing** — a `− / number / +` stepper with tap-to-type counts, no fixed-size chips, and a hard ceiling at the questions actually available.
- **Smarter blocks** — mixed-subject blocks plus a player navigator that jumps between questions by state, with clearer flags, explanations and review filters.
- **Review flow** — wrong answers appear as flashcards due immediately after a block, and a finished block no longer shows a "leave block?" prompt.
- **Import and docs** — packs shared from other apps survive restart without removing earlier imports; `rewrite/data-core` builds only when triggered from the Actions tab; docs are reference-only with source names removed.

### Next run

- H3 gate and the device acceptance checks in [WHAT_TO_TEST.md](WHAT_TO_TEST.md).
- Manual CI on `rewrite/data-core` — run it from the Actions tab.
- Deletion approvals stay behind explicit user confirmation.

See the [README](README.md) for features and [data schemas](docs/SCHEMAS.md) to author your own packs.
