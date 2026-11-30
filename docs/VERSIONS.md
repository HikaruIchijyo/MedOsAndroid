# MedOS version index

Use this page to find the current source, compare past versions, and identify an installer before using it. For the current GitHub download and update steps, see [Download and upgrade MedOS](UPGRADES.md). [GitHub Issues](https://github.com/sarangdoctor/Living-Book/issues) is the shared task list. [Pull requests](https://github.com/sarangdoctor/Living-Book/pulls) show changes ready for review.

## Current source

| Area | Where to work | Owner |
| --- | --- | --- |
| Windows app and setup | [Windows collaboration branch](https://github.com/sarangdoctor/Living-Book/tree/codex/windows-collaboration). The app is in `app/`, and its Windows setup code is in `setup_center/` and the root launch scripts. | Sanjay decides release scope and merges reviewed work. |
| Android app | [Android collaboration branch](https://github.com/sarangdoctor/Living-Book/tree/codex/android-collaboration). App version 1.2.1, build 6, in `phone/`. | Android contributors claim one issue each. See the [Android contribution guide](https://github.com/sarangdoctor/Living-Book/blob/codex/android-collaboration/phone/CONTRIBUTING.md). |
| Contributor installer and updater | Use a Windows installer issue for wrapper source, build instructions, and isolated install and rollback tests. | Abdul Rahim can provide provenance for the supplied executables. |

Once reviewed source lands on `main`, start each new task from `main`. Put the owner, area, target version, and how to verify the result in its issue. Give an AI coding tool that issue and the task branch. Request one review before merging.

## Android builds

| Version | Signed APK | Source checkpoint |
| --- | --- | --- |
| 1.1.0 | [Release](https://github.com/sarangdoctor/Living-Book/releases/tag/android-source-v1.1.0) | [1.1.0 source](https://github.com/sarangdoctor/Living-Book/tree/android-source-v1.1.0) |
| 1.1.1 | [Release](https://github.com/sarangdoctor/Living-Book/releases/tag/android-source-v1.1.1) | [1.1.1 source](https://github.com/sarangdoctor/Living-Book/tree/android-source-v1.1.1) |
| 1.1.2 | [Release](https://github.com/sarangdoctor/Living-Book/releases/tag/android-source-v1.1.2) | [1.1.2 source](https://github.com/sarangdoctor/Living-Book/tree/android-source-v1.1.2) |
| 1.1.3 candidate | [Release](https://github.com/sarangdoctor/Living-Book/releases/tag/android-source-v1.1.3) | [1.1.3 source](https://github.com/sarangdoctor/Living-Book/tree/android-source-v1.1.3) |
| 1.2.0 | [Release](https://github.com/sarangdoctor/Living-Book/releases/tag/android-source-v1.2.0) | [1.2.0 source](https://github.com/sarangdoctor/Living-Book/tree/android-source-v1.2.0) |
| 1.2.1, build 6 | Maintainer distributes the signed APK directly. [Build and upgrade verification](https://github.com/sarangdoctor/Living-Book/pull/17). | [Exact build source](https://github.com/sarangdoctor/Living-Book/tree/22a0d4a985323c108a2c2623ed40200050618219) |

The [Android source history](https://github.com/sarangdoctor/Living-Book/tree/codex/android-source-history) records original commit IDs for comparisons. Historical source checkpoints are for review. The release notes record each retained APK's SHA-256. The GitHub APK entries above are historical pre-releases. Use the [upgrade guide](UPGRADES.md) for the current distribution instructions.

## Windows builds and supplied executables

| Version or lineage | Source or local artifact | Evidence |
| --- | --- | --- |
| Desktop 1.1.2 | Earlier local setup marker | Exact archive-to-source mapping is pending. |
| Desktop 1.1.4 | [Source checkpoint](https://github.com/sarangdoctor/Living-Book/tree/windows-source-v1.1.4) from `40b3802d` | The full universal package and September 16 NBME update are on the release SSD. |
| Desktop 1.1.5 candidate | [Source checkpoint](https://github.com/sarangdoctor/Living-Book/tree/windows-source-v1.1.5) from `57add922` | The universal package and cumulative update are on the release SSD. |
| Current Windows development | [Windows collaboration branch](https://github.com/sarangdoctor/Living-Book/tree/codex/windows-collaboration) | Production frontend and isolated source tests were checked before publication. |
| Supplied `MedOS-Setup.exe` | Product 1.1.5, file version 1.1.5.0 | Unsigned. Static audit. The supplied binary contains an embedded content credential. |
| Supplied `MedOS-Updater.exe` | File version 0.0.0.0, intended for desktop 1.1.4/1.1.5 | Unsigned. Static audit. The supplied payload contains legacy credentials in its bundled files. |

The [Windows source history](https://github.com/sarangdoctor/Living-Book/tree/codex/windows-source-history) retains the two verified source checkpoints. Each checkpoint records the original Git commit. Historical source selection excludes known credential-bearing files and local release data. Full desktop archives contain medical content. The older app-only update archives also contain legacy credentials, so their original copies remain on the SSD.

| Local artifact | SHA-256 |
| --- | --- |
| `MedOS-desktop-1.1.4-cumulative-update-NBME-fix.zip` | `4a8b7600707720482cebfa1cce1f06c0e9ca4808c015d30e165f3dfc0d6b676b` |
| `MedOS-desktop-1.1.5-cumulative-update.zip` | `b73af953c6782f1c997bd0efb36102ad673cfceb94facd54338756102e4893b4` |
| `MedOS-universal-desktop-1.1.5.zip` | `8669c1319bc1139662f38a9b538ce199702c2af180ff4311e40877d97a9a03b2` |
| Supplied `MedOS-Setup.exe` | `a29b82266da93f79ca1238d7c4fbd2cbfe76892ffa58c1cb7683801edb4dea4f` |
| Supplied `MedOS-Updater.exe` | `de5176ee80446222b4db0d68e9098972293a2caf9084f6cd453d59e8e9075dbe` |

## Record the next release

For each release, the maintainer records its platform, display version and build number where applicable, source commit, release owner, asset filename, SHA-256, and install or update checks. Put signed, app-only release assets in [GitHub Releases](https://github.com/sarangdoctor/Living-Book/releases). Keep the medical library, user progress, runtime credentials, and signing keys on the local machines or release SSD.
