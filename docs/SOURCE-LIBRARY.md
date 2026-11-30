# MedOS source library

Use this page to choose a development checkout, find development work available for review, or recover an older feature. Living-Book is private and invited contributors can open the repository links. The [project map](PROJECT-MAP.md) describes each MedOS component. The [version index](VERSIONS.md) records versions, APKs, Windows package checksums, and installer provenance.

## Start with the working source

| What you want to work on | Source and build inputs |
| --- | --- |
| Windows frontend and backend | The [Windows collaboration branch](https://github.com/sarangdoctor/Living-Book/tree/codex/windows-collaboration) contains Next.js, FastAPI, package and Python dependency declarations, source tests, and development instructions. Start with its [fresh-checkout guide](DESKTOP-DEVELOPMENT.md). |
| Windows setup and launch | Use `setup_center/`, the root launcher scripts, and `tools/release/` on the Windows collaboration branch. Use a disposable installation and synthetic accounts when testing setup, update, or rollback. |
| Android app | The [Android collaboration branch](https://github.com/sarangdoctor/Living-Book/tree/codex/android-collaboration/phone) has Kotlin and Compose source, the Gradle wrapper, tests, and safe SDK and signing configuration examples. See its [fresh-checkout guide](https://github.com/sarangdoctor/Living-Book/blob/codex/android-collaboration/phone/CONTRIBUTING.md#join-and-build). |

Both application baselines are in review. Until the required baseline lands, start your task on a new branch from the appropriate collaboration branch and target that same base in your pull request. Once it lands, fetch and start new tasks from `main`. Follow the [contributor workflow](../CONTRIBUTING.md) for issue ownership, testing, and reporting.

## Recently recovered work

| Reference | What contributors can review |
| --- | --- |
| [Desktop workspace reference](https://github.com/sarangdoctor/Living-Book/blob/codex/desktop-workspace-reference/docs/WORKSPACE-REFERENCE.md) | A screened source capture with Anki review, search, reference scanning, reader media, browser extension, graph, and QBank work. Its manifest lists each captured file. Use it for comparison and focused recovery. |
| [Desktop QBank layout](https://github.com/sarangdoctor/Living-Book/pull/10) | The reviewed layout, exam review, and hydration improvements carried forward into the Windows development branch. |
| [Mac frontend handoff](https://github.com/sarangdoctor/Living-Book/blob/codex/windows-collaboration/docs/MAC-FRONTEND-HANDOFF.md) | Source, documentation, and tests for preparing, sealing, and checking the Mac frontend build handoff. Native Mac release acceptance is separate. |
| [Earlier development checkpoints](https://github.com/sarangdoctor/Living-Book/blob/codex/prior-work-reference/docs/REFERENCE-CHECKPOINTS.md) | Curated checkpoints for Android reliability, older Windows setup, network settings, and installer work. Each checkpoint points back to its original commit and describes its source selection. |

To recover a feature, open an issue, inspect the historical file and its dependencies, and port the relevant behavior on a task branch. Keep the original branch or tag available for comparison. Record the source reference and test results in the pull request.

## Releases and local inputs

- Use the [upgrade guide](UPGRADES.md) for the current downloadable app. [GitHub Releases](https://github.com/sarangdoctor/Living-Book/releases) contains five signed Android APK versions. The [version index](VERSIONS.md) links Windows 1.1.4 and 1.1.5 source checkpoints and records the original commit mappings.
- The Android SDK and bundled Android Studio JDK are installed on each developer’s computer. For desktop development, use the Node and Python dependency manifests in the checkout. The examples describe machine-specific settings.
- Keep personal accounts, study progress, production credentials, signing keys, and authorized offline medical packs in local storage. Use synthetic fixtures in a development checkout. When a full app installation is required, use an approved package and its verification notes.
- The maintainer holds the original Windows setup and update executables and records their identities in the [version index](VERSIONS.md). The index lists their static verification. Reproducing the supplied executables requires the wrapper source and build instructions from their author.
