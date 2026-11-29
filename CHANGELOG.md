# Changelog

All notable changes to MedOS. The installed app reports `0.2.0`, and CI tags and APK names use
`0.2.0.<build>` numbering. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## 0.2.0 - 2026-11-28

### Added

- **Q-Bank refresh** — clearer family, bank and subject screens with progress, breadcrumbs and honest install states.
- **Block sizing** — a `− / number / +` stepper with tap-to-type counts, no fixed-size chips, and a hard ceiling at the questions actually available.
- **Smarter blocks** — mixed-subject blocks plus a player navigator that jumps between questions by state, with clearer flags, explanations and review filters.
- **Review flow** — wrong answers appear as flashcards due immediately after a block, and a finished block no longer shows a "leave block?" prompt.
- **Origin backfill** (`3838012`) — a one-shot repair restores `first_party` on family packs an early migration mis-stamped as `imported`; v3 manifests are patched textually so no metadata is lost.
- **Second first-open timing** (`3838012`) — a duration-only `qbank_first_open` event joins the More-sheet timings; no content or new setting.

### Changed

- **Import and docs** — packs shared from other apps survive restart without removing earlier imports; `rewrite/data-core` builds only when triggered from the Actions tab; docs are reference-only with source names removed.
- **Family → bank → subject picker** (`1ae5df4`, `14447f6`) — the Q-Bank list shows one card per family, grouping every installed bank that names it regardless of source. Family titles stay verbatim except six shipped canonical labels; a bank title gains a source qualifier only when the same bank name appears in more than one source. Tapping a card opens its banks, then a bank's subjects; a remembered family that is no longer installed falls back to the family list.
- **Readable folders, stable ids** (`f0dccc6`) — installed packs migrate from `<id>` folders to readable titles with a v3-safe identity migration; bank ids, recents and deep links stay stable, and blocked renames are reported in `.folder-migration-warnings.log`.
- **Oldest-first logs** (`4cf7711`) — the timeline, log sheet and exports now read oldest → newest, with the latest event at the bottom.
- **Lighter More sheet** (`125bfa3`) — the first open and first scroll compose a bounded set of tiles instead of the whole sheet.
- **Lazy Modules scroll** (`9b29427`) — the nested-scroll body is composed lazily so large installs open without a long first frame.
- **Intent import UI** (`752f7b6`) — a pack opened or shared from another app raises the Import sheet in both the Android and desktop shells, with progress and a visible result.
- **Windows installer** — releases ship a raw `.exe` installer instead of a `.zip`; setup creates a **MedOS** Start Menu group and a Desktop shortcut, using the Android launcher icon.

### Fixed

- **Off-thread pack images** (`fcd42e6`) — Q-Bank icons and question/reader figures decode on the IO dispatcher at the size they are drawn, so scrolling no longer stalls the UI thread and a recycled row never paints another row's figure while its decode is pending.
- **Startup cache fingerprint** (`affc424`) — priming now waits for the installed-pack snapshot before reading the cache, so a complete snapshot is no longer judged against the empty seed. A mismatched cache paints only bank and drug titles for continuity, never stale clinical identities; this removes the stall on the first Q-Bank open.
- **Q-Bank origin and first-scroll cost** (`3838012`) — a missing publisher catalog no longer stamps `imported` into every manifest; unknown ids stay blank so the repository's id fallback decides. Q-Bank icons decode at card size and the family picker counts wrong answers per bank instead of scanning every record for every bank.
- **Question answer pill** — the question screen no longer repeats the source id as a prominent pill above the prompt; the header subtitle and glossary lookup still use it.

See the [README](README.md) for features and [data schemas](docs/SCHEMAS.md) to author your own packs.
