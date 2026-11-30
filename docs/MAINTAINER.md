# Maintaining MedOS

Sanjay ([@sarangdoctor](https://github.com/sarangdoctor)) owns repository access, review, merging into `main`, and releases. Use [CONTRIBUTING.md](../CONTRIBUTING.md) for the contributor workflow and the [project map](PROJECT-MAP.md) to find current source and historical versions.

## Triage and keep `main` current

- Invite contributors by their individual GitHub accounts. Review collaborator access when responsibilities change. Use Issues as the work queue and PRs as the review record. During triage, check for unassigned issues, stalled PRs, overlapping changes, and features or fixes on task branches that are ready to bring into `main`.
- Keep each issue focused on one deliverable. Record its owner, branch, boundaries, affected platforms, expected result, dependencies, and verification. Record priority and target version where they affect delivery. Resolve overlapping file ownership or changes to shared data and sync contracts before implementation.
- While [Android #2](https://github.com/sarangdoctor/Living-Book/pull/2) and [Windows #3](https://github.com/sarangdoctor/Living-Book/pull/3) are open, review Android first. The Windows tip includes the Android baseline commits. Refresh the Windows draft against the new `main`, preserve or reconcile that shared history, and verify the resulting diff before review. Reconcile any overlap with the current root contribution guide and other governance docs. Ask owners of dependent drafts to retarget once their baseline is integrated and check each resulting file list.
- Once a baseline lands, point people to `main` for that area and update the project map and any contributor instructions that still refer to the transition. Keep new work on short-lived task branches and merge reviewed changes as they are ready. Keep historical source branches and tags available for comparison and releases traceable to their exact commits.
- Use a new issue and a branch from current `main` to recover old behavior. Compare the historic file or feature and bring forward the smallest compatible change with tests. For a regression already on `main`, review a revert or fix PR and record the rollback or recovery of any data that changed.

## Review and merge

1. Confirm that the PR links an issue with a human owner, that the task and base still match the issue, and that dependencies and overlapping changes are resolved. Inspect **Files changed** and **Commits**, including files the contributor did not mention. Double-check file additions for data, content licensing, and secrets even if they appear to be source code.
2. Read **Checks** and match the local verification record to the latest PR commit. **Contribution checks** reports **PR summary** and **Changed-file checks**. **PR summary** checks the handoff format when the PR is ready. **Changed-file checks** inspects changed paths and syntax. Check the job details for warnings or skips. Review test evidence and acceptance manually and get a second reviewer where another area or data contract is affected.
3. Review the changed path in a lab. Confirm expected behavior, old data compatibility, failure behavior and recovery where relevant, and what a user will observe. Ask for updated evidence after changes that affect an earlier result. For a genuinely inapplicable check, record the reason in the PR. For a blocked applicable check, identify the remaining risk and who will verify it before merge or release as appropriate.
4. Sanjay merges into `main` after review and applicable merge checks. Record the merge and follow-up in the linked issue. Check `main` after integration against the agreed acceptance steps where the merge could affect them. For a regression, hold the release, open a fix or revert PR and capture the affected build or users, the recovery steps, and verification.

### GitHub safeguards

Living-Book is a private repository on a personal GitHub Free account. Actions is enabled. GitHub returns a plan restriction for repository rulesets and branch protection on this repository. Today, use named assignees, PRs, review requests, and the workflow’s reported checks. Applying the merge policy is Sanjay’s responsibility.

If the repository later has eligible branch protection, Sanjay can require PRs and the reliable contribution checks on `main` after observing them on representative PRs. He can require review for contributor changes and restrict force pushes and deletions. Verify how the rule applies to the sole maintainer’s own PRs and emergency fixes before relying on it. [GitHub protected branch documentation](https://docs.github.com/en/repositories/configuring-branches-and-merges-in-your-repository/managing-protected-branches/about-protected-branches)

## Verify the changed component

Run commands from the lab checkout that contains the affected paths. Use the [contributor data boundaries](../CONTRIBUTING.md#4-use-the-lab-environment). A working branch may need different dependencies from `main`. Record the commit SHA (`git rev-parse HEAD`), OS and tool versions when relevant, fixture or environment, commands, and observed results. For manual steps, record the exact action and result. Keep screenshots and evidence free of secrets and private datasets.

### Desktop web and backend

For a frontend change, use the Node version appropriate for the checkout and install packages from its lockfile in `app/`. `npm run lint` runs ESLint and `npm run build` builds Next.js. If broad lint has existing failures, record the failures and check the changed files separately where possible.

```powershell
Set-Location app
npm.cmd ci
npm.cmd run lint
npm.cmd run build
```

Run the focused frontend and Python tests present on that revision. The Windows baseline includes, for example, the frontend status-bar test below. Run it from the repository root when improving status-bar or LAN display behavior.

```powershell
node --test app/tests/status-bar-lan-url.test.cjs
```

For a backend change, use a lab Python environment created for that revision. `app/backend/requirements.txt` is the development dependency list. For the newer desktop runtime and native packages, use the dependency guide described under **Version and release**. For changes without an applicable automated test on the revision, include focused manual reproduction and verification in addition to basic health.

In a VM or on a separate test host, start the lab services on their normal local ports. When testing individual services on a shared host, configure and verify unused frontend, backend, and status ports before starting them. Use those ports in the commands below. Check that the browser loads the frontend, the backend health endpoint responds, and the changed flow works using a fixture or a test account. If a packaged launch changes, exercise that package’s launcher and stop command in a VM or on a separate test host and verify both lab services exit. For missing optional content, check the expected empty or setup state. To record status without dumping private paths from the health payload, use these commands against the running lab services.

```powershell
(Invoke-WebRequest -UseBasicParsing 'http://127.0.0.1:3000').StatusCode
(Invoke-RestMethod 'http://127.0.0.1:8002/health').status
```

Expect HTTP `200` for the frontend and `ok` for backend status, then test the changed action end to end. A successful health check confirms service availability. Verify a reader by opening the intended synthetic article, PDF, or question. Verify progress or accounts by checking persistence after a restart. Include failure and recovery cases when changing data paths, migrations, or writes.

### Android

Use the Android checkout’s `phone/docs/testing.md` and `phone/README.md`. The pending baseline uses Android SDK Platform 37 and the Android Studio bundled JDK. From the repository root on Windows, run the JVM tests and debug assembly with the wrapper.

```powershell
Set-Location phone
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug --no-daemon
```

For Android framework behavior, run `:app:compileDebugAndroidTestKotlin` and the relevant `:app:connectedDebugAndroidTest` cases on a dedicated emulator. Verify the selected device before installing or testing. Report the emulator model, API level, configuration, and actual test outcomes. For UI or navigation changes, check the relevant phone and tablet widths plus Back and state restoration. For reader, pack, or progress changes, check fixture data, missing content, and reopen or resume behavior as applicable. For companion changes, test against the lab desktop and use a fresh test pairing.

### Setup Center, updater, extension, and macOS

| Area | What to verify |
| --- | --- |
| Setup Center and updater | On the Windows baseline, run focused fixture tests from the root. For install/update work, `python -m unittest tests.setup_center.test_install_update` is a starting point. Exercise clean install, update with existing synthetic progress, re-launch, and the failure or rollback path in a disposable target. Check version, services, and installer-created shortcuts or configuration when affected. |
| Browser extension | Load `app/chrome-extension/medos-reference-sidebar/` unpacked in a clean browser profile. Use a synthetic page and lab desktop to check permissions, the changed interaction, and signed-out or unavailable-backend behavior where relevant. The Windows baseline includes `node --test app/chrome-extension/medos-reference-sidebar/tests/study-capture.test.mjs` for capture logic. |
| macOS | Use the Mac launcher from the revision and test on the affected native architecture. Check the selected runtime, launch and stop, changed flow and preservation of synthetic data. Record Intel or Apple silicon separately from script-level or cross-platform checks. |

## Record a handoff someone else can reproduce

Fill in the [PR template](../.github/pull_request_template.md) for runnable work, documentation, and investigations that produce a PR. Start test evidence lines with `- PASS`, `- FAIL`, or `- SKIP`. Summarize the following in the PR and link a redacted verification record when more detail is needed.

- Issue, owner, branch, base, exact tested commit, what changed, and why. Record relevant files or commands to resume and point to unfinished work.
- Exact test commands or manual steps with environment and observed results. Show how the original problem was reproduced and how the expected behavior was verified when applicable. State what failed, was skipped, or needs a separate environment.
- Health and compatibility impact. Include affected platforms and versions, fixture use, any changed schema, data or permission boundary, and checks for existing-user state and recovery. Include screenshots or short clips for material UI changes with private details removed.
- Rollback and follow-up. Name a recoverable prior version or commit when relevant and describe whether data needs backup, repair, or a forward fix. Identify the next owner and unresolved issues. Record AI involvement and the human review, and move important decisions from chat into the shared issue or PR.

## Desktop update delivery

Use one stable [upgrade page](UPGRADES.md#desktop-updates) for Windows, Apple silicon, and Intel Mac. The app opens that page in the user's browser. For the private repository, the user's existing GitHub sign-in handles downloads. The app and installer should never ask for a GitHub token. Record an exact release link for each supported platform once its installer has passed acceptance. [GitHub Releases](https://docs.github.com/en/repositories/releasing-projects-on-github/about-releases)

For each platform, produce a clean app-only package from a reviewed source commit. Give recipients one installer to open. The installer must verify the payload and confirm the exact existing MedOS folder before staging changes. Protect existing library location, accounts, settings, study progress, and optional content. Test health and restart, interruption recovery, rollback, and upgrade from each listed starting version on a disposable installation. Include one case where the download and installed app are on the same drive, and one existing installation in a custom path.

- **Windows.** The current Setup Center wizard assumes an external setup drive for its volume selection. The recipient path needs a tested way to identify the existing installation on the same drive as the download, including a custom install folder. Use the reviewed Setup Center verification and install logic. Record the actual publisher signature status and installer checksum. [Windows update work](https://github.com/sarangdoctor/Living-Book/issues/11)
- **Mac.** Use the [Mac frontend handoff](https://github.com/sarangdoctor/Living-Book/blob/codex/windows-collaboration/docs/MAC-FRONTEND-HANDOFF.md) to prepare app-only program assets. Verify the native installer and upgrade for each advertised architecture. Sign with Developer ID and notarize the installer before release. [Mac update work](https://github.com/sarangdoctor/Living-Book/issues/15) · [Apple notarization](https://developer.apple.com/documentation/security/notarizing-macos-software-before-distribution)


## Version and release

1. Choose the scope and target version, then review the release changes in a PR. Use the [project map](PROJECT-MAP.md) and [version index](VERSIONS.md) to find historical tags, source checkpoints, and package records. Keep historic tags intact and identify the exact tested source commit for each new release.
2. **Android.** Update `versionName` (the visible version) and increment `versionCode` (Android’s update ordering) in `phone/app/build.gradle.kts`. The pending baseline’s `phone/tools/test_version_metadata.ps1` pins both values, so update that check and release documentation together. Preserve `com.example.myapplication`, its signing identity, and its data path contract. The maintainer builds the signed APK with local signing material, verifies certificate and APK SHA-256, and tests clean installation and an in-place update with synthetic data on the lab device. Read the platform test and release scripts before using them. The local release verifier can run connected tests when a device is present, so select the lab device and disconnect unrelated devices before running it. Keep phone data packs and signing material off GitHub.
3. **Desktop and Setup Center.** Record the intended product, version and build or release ID for every package. Use the reviewed builder and manifest for that revision. In the Windows baseline, start with `docs/RELEASE-SOURCE-INPUTS.md`, `docs/NATIVE-BACKEND-DEPENDENCIES.md`, `tools/release/release-inputs.json`, and `tools/release/runtime-lock.json`. Review which inputs are approved. `BUILD_UNIVERSAL_RELEASE.ps1` is for the private universal package and its `-Execute` mode can stop the running application. Keep its execution out of ordinary contributor work and arrange a lab run or planned release operation. An incoming installer or updater executable needs separate issue tracking for provenance, source or build instructions, signature, expected hash, and install/update/rollback evidence before use. The versions of `app/package.json` and the FastAPI API are internal identifiers. Record the actual desktop product version from the package’s reviewed metadata.
4. **Prepare and verify the package.** Use a clean checkout at the reviewed commit. On Sanjay’s workstation, stage builds under `F:\MedOS-ReleaseWork` and store final local packages in `F:\MedOS-Final-Releases`. Verify the package contents for licensed data, credentials, personal state, and signing material. Record filename, size, SHA-256, signature or signing status, tested platform and install/upgrade results. For a local Windows artifact with a known path, `Get-FileHash -LiteralPath $artifact -Algorithm SHA256` prints its checksum. Verify the artifact through the install or update path that users will actually take.
5. **Publish and record.** Sanjay tags the reviewed source commit and records version, build, full commit SHA, release owner, artifact names and hashes, evidence, installation instructions, and known limitations in the release notes and version record. Publish approved app-only assets through [GitHub Releases](https://github.com/sarangdoctor/Living-Book/releases) and keep private datasets, runtime secrets, and user backups on their authorized storage. After publication, download the actual released asset and verify its hash against the recorded SHA-256. Update only that platform’s entry in the [upgrade guide](UPGRADES.md) with the tested version and a link to its exact release tag and asset. Check the link while signed into an account with repository access. The guide stays the same URL when a new package is published. If a published release needs repair, preserve its recorded identity and publish a reviewed correction with its own build or release record.
