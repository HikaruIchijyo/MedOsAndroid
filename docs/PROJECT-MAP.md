# MedOS project map

This page is the starting point for code navigation and historical research. The [version index](VERSIONS.md) links release assets, source checkpoints, and the supplied Windows installer records. Use the [source library](SOURCE-LIBRARY.md) for development checkouts and recovered local work. The [contribution guide](../CONTRIBUTING.md) governs changes.

## Where the work lives

| Area | Start with | What to preserve |
| --- | --- | --- |
| Desktop screens and shared web UI | `app/app/`, `app/components/`, `app/lib/`, and `app/tests/` on the Windows baseline. Read `app/AGENTS.md` before changing this area. | Routes, accessibility, keyboard navigation, responsive layout, and safe handling of library content. Verify the affected journey and the production frontend build. |
| Desktop API, readers, accounts, and study | `app/backend/` and, on the Windows baseline, `app/backend/tests/`. Use `app/lib/` to find the frontend API callers. | Offline operation, account boundaries, existing progress, file formats, and response compatibility. Use fixtures for access, migration, and failure tests. |
| Android screens, search, QBank, and sync | `phone/`, `phone/AGENTS.md`, and `phone/docs/testing.md` on the Android or integrated baseline. | Package ID, signing and upgrade identity, installed data, state after restart, and device compatibility. Use JVM tests for pure behavior and an isolated emulator for platform behavior. |
| Windows setup and launch | Root `START*`, `STOP*` and `launch*.vbs`, `app/Set-MedOSNetworkAccess.ps1`, `setup_center/`, and `tests/setup_center/` on the Windows baseline. | One working installation, local progress, offline startup, repair, rollback, shortcuts, and private network defaults. Use a separate installation or disposable VM for install and rollback evidence. |
| Packaging, release, and Mac launch | `tools/release/`, `BUILD_UNIVERSAL_RELEASE.ps1`, `PACK_*.ps1`, `mac/`, and the platform launchers on the integrated baseline. | Source and runtime provenance, per-platform verification, stable version and signing identity, and checksums. Keep release binaries, bundled runtime outputs, and live content outside Git. |
| Browser reference extension | `app/chrome-extension/medos-reference-sidebar/` and its tests on the Windows baseline. | Browser permission scope, existing reader behavior, and isolated test accounts. Verify changes in the browser as well as the relevant tests. |

The older desktop entry point, app layout, and backend are already in `main`. The Android baseline adds the native phone project and contributor setup. The Windows baseline builds on it and adds newer web and backend work, portable setup, packaging and test tooling. The contributor-supplied EXEs have version records and static evidence. Review the wrapper source and an isolated install or rollback before approving a rebuild.

Earlier verification is recorded in the baseline pull requests. Android 1.2.0, build 5 passed 494 JVM tests and produced a debug APK whose metadata matched the release version. The Windows integration passed a production frontend build and targeted setup and release checks. Use the checks for the current commit before treating a new change or binary as verified.

## Published branches

| Ref | Role | Where to start |
| --- | --- | --- |
| `main` | Shared review target and repository home | Use this as the default for an area whose baseline has merged. |
| `codex/android-collaboration` | Native Android baseline in [PR #2](https://github.com/sarangdoctor/Living-Book/pull/2) | [Android project and setup](https://github.com/sarangdoctor/Living-Book/tree/codex/android-collaboration/phone) |
| `codex/windows-collaboration` | Integrated Windows and Android baseline in [PR #3](https://github.com/sarangdoctor/Living-Book/pull/3) | [Windows and shared source](https://github.com/sarangdoctor/Living-Book/tree/codex/windows-collaboration) |
| `codex/android-source-history` | Archived Android source history with original commit IDs | [Android history](https://github.com/sarangdoctor/Living-Book/tree/codex/android-source-history) |
| `codex/windows-source-history` | Archived Windows 1.1.4 and 1.1.5 source checkpoints with original commit IDs | [Windows history](https://github.com/sarangdoctor/Living-Book/tree/codex/windows-source-history) |
| `codex/pre-release-hardening` | Older development history for release hardening and torrent packaging | [Historical branch](https://github.com/sarangdoctor/Living-Book/tree/codex/pre-release-hardening) |
| `codex/universal-media-export` | Older development history for universal packaging and media export | [Historical branch](https://github.com/sarangdoctor/Living-Book/tree/codex/universal-media-export) |
| `claude/focused-bouman-edcea1` | Early deployment scripts and hosting runbook | [Historical branch](https://github.com/sarangdoctor/Living-Book/tree/claude/focused-bouman-edcea1) |

Review the Android baseline before the dependent Windows baseline. While a baseline is pending, branch from the corresponding collaboration branch and use that same base for review. After the baseline merges, create new task branches from the latest `main`. Refer to [all GitHub branches](https://github.com/sarangdoctor/Living-Book/branches) for newly published task branches.

## Version checkpoints

| Platform | Versions with source tags | What is available |
| --- | --- | --- |
| Android | `android-source-v1.1.0`, `android-source-v1.1.1`, `android-source-v1.1.2`, `android-source-v1.1.3`, `android-source-v1.2.0` | Five signed APKs, release checksums, and corresponding source checkpoints. The development baseline reports 1.2.0, build 5. |
| Windows | `windows-source-v1.1.4`, `windows-source-v1.1.5` | Filtered historical source checkpoints. The older local 1.1.2 setup marker still needs an exact source and artifact match. |
| Supplied Windows installer | `MedOS-Setup.exe` product 1.1.5 and file 1.1.5.0. `MedOS-Updater.exe` file 0.0.0.0 for desktop 1.1.4 and 1.1.5. | The version index records identity, checksums, and audit status. The maintainer retains credential-bearing packages locally. |

Use [GitHub Tags](https://github.com/sarangdoctor/Living-Book/tags) and the [version index](VERSIONS.md) for exact archive and release links. Historical branches can contain older credential handling and distribution assumptions. Use them for comparison with synthetic data and current per-user configuration.

## Local branches and archived work

These refs were observed in the maintainer’s Git history while preparing this guide. Their tips may move. Branch names and commit IDs are references for locating work. The maintainer reviews local changes and private content before publishing any new source.

| Local refs | Observed tip | Work to look for |
| --- | --- | --- |
| `claude/adoring-taussig-7733ec`, `claude/competent-mendeleev-afb315`, `claude/nice-einstein-f8ae7d` | `5e3fead` | Phone data preparation and safeguards |
| `claude/elated-goldstine-5baba3`, `claude/great-bohr-a588cc` | `ecc49f3` | Early installer packaging |
| `claude/thirsty-agnesi-7c6815` | `481eb81` | Early access-code settings |
| `medos-android-port-rebuild` | `46edd2f` | Original Android port starting point |
| `codex/android-reliability` | `f09f5c4` | Android indexed search and content reliability |
| `codex/fast-self-contained-installer` | `260f82e` | Early self-contained installation and cleanup |
| `codex/installers-content-study` | `57a941d` local tip, `d869f00` archived checkpoint | Integrated setup, readers, study, and private content work |
| `codex/release-reliability` | `cb6967b` | Desktop 1.1.5 and Android 1.1.3 release candidate records |
| `codex/ssd-setup-center` | `e3c82ba` | Offline SSD setup and verification |
| `codex/task10-network-settings` | `35f539c` | Network settings implementation |
| `codex/task10-network-settings-review` | `2a4968f` | Private network defaults and review |
| `codex/task11-fast-planning` | `2fbc009` | Installer planning and accessibility |

The maintainer keeps release records and an interrupted worktree archive on the external SSD. The registered copies are still locked on the laptop. Preserve both copies, their locks, and uncommitted work. Verify the archive before treating it as the canonical copy. Use the maintainer’s archive manifests to locate a specific revision before copying or publishing it.

## Recover an earlier feature

1. Open an issue that describes the behavior you want, where it appeared, and how to test it.
2. Fetch the published history and compare the old file with the same path in your current task branch.

   ```powershell
   git fetch origin --tags
   git diff android-source-v1.1.2 HEAD -- phone/app/src/main/java/com/example/myapplication/MainActivity.kt
   ```

3. Recreate the needed behavior in the current code, check its dependencies and data contracts, and open a focused PR. Include the source tag or original commit ID and what you verified.

Some earlier experiments exist only in the maintainer’s local Git history and archived worktrees. Ask the maintainer to locate a specific feature when the published branch and tag inventory does not contain it. Record the reviewed source ref in the issue before importing code.
