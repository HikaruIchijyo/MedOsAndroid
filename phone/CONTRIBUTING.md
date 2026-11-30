# Contributing to MedOS Android

Living-Book is the shared place for Android source, issues, and code review. The Android Studio project is [`phone/`](./).

## Who owns what

| Owner | Area | First task |
| --- | --- | --- |
| Sanjay | Maintainer, triage, integration, and releases | Review the Android baseline, agree on priorities, and merge reviewed pull requests. |
| Alex (suggested) | App navigation, screens, and accessibility | Test Home, Search, and Back on phone and tablet widths. File one reproducible issue and take the first fix. |
| Contributor 2 (to assign) | Search, readers, and offline content | Use synthetic content to check installation and search, including what happens when an optional index is missing. |
| Contributor 3 (to assign) | QBank, saved progress, and sync | Verify that a small fixture question block resumes after a restart. Log any progress or sync failure with steps to reproduce. |

Pick the work areas together based on experience and interest. Record each task's owner in its GitHub issue. For a change that crosses areas, choose one owner and request review from the other area.

## Join and build

1. Sign in to GitHub with the invited account and [accept the repository invitation](https://github.com/sarangdoctor/Living-Book/invitations).
2. Clone the repository. Git may open a browser to sign in. GitHub Desktop can also clone the repository after sign-in.

   ```powershell
   git clone https://github.com/sarangdoctor/Living-Book.git
   cd Living-Book
   ```

3. After the Android baseline is merged, use `main` for new tasks. For a first look before the merge, run `git switch --track origin/codex/android-collaboration`. Keep review of the baseline in its pull request.
4. Install Android Studio and open `Living-Book/phone`. In SDK Manager, install Android SDK Platform 37. Use Android Studio’s bundled JDK for Gradle and let Gradle sync. Android Studio records the SDK directory as `sdk.dir` in the Git-ignored `phone/local.properties`. See the [Android SDK setup guide](https://developer.android.com/about/versions/17/setup-sdk).
5. From a terminal at the repository root, set `JAVA_HOME` to the bundled JDK and run the Gradle wrapper. Adjust the example path to match your Android Studio installation. On macOS or Linux, enter `phone/` and use `./gradlew` with the same Gradle tasks.

   ```powershell
   Set-Location phone
   $env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
   .\gradlew.bat :app:testDebugUnitTest :app:assembleDebug --no-daemon
   ```

For command-line setup, set `ANDROID_HOME` to your installed SDK directory, or copy [`local.properties.example`](local.properties.example) to `phone/local.properties` and set `sdk.dir`. Use an unquoted absolute path with forward slashes in `local.properties` on Windows. See the [Android SDK environment variable reference](https://developer.android.com/tools/variables).

Gradle signs debug builds automatically with a local debug key. Install `phone/app/build/outputs/apk/debug/app-debug.apk` on a disposable emulator and use synthetic fixtures for smoke testing. Laptop pairing and its live TLS tests require a desktop build that supports the Android companion protocol. See the [Android README](README.md) and [testing guide](docs/testing.md) for details.

### Release signing for maintainers

For an approved release, the maintainer copies [`keystore.properties.example`](keystore.properties.example) to the Git-ignored `phone/keystore.properties` and fills in the four values locally. Set `storeFile` to the private keystore’s absolute path, using forward slashes on Windows. Gradle resolves relative paths from `phone/app`. If the `storeFile` property is omitted, Gradle defaults to `../medos-release.jks`, which resolves to `phone/medos-release.jks`. If `phone/keystore.properties` is absent, Gradle produces an unsigned release APK. Keep the production `.jks` and filled-in `keystore.properties` private.

## One task from issue to merge

1. **Claim an issue.** Search [GitHub Issues](https://github.com/sarangdoctor/Living-Book/issues) first. Each issue has one assignee, a clear outcome, and steps to verify it. If an issue is assigned, ask the owner in a comment before taking on overlapping work.
2. **Branch from current `main`.** Give each fix or feature its own branch. Replace `123` with the issue number.

   ```powershell
   git switch main
   git pull --ff-only
   git switch -c android/123-reader-back
   ```

3. **Commit and push.** Stage the files for this issue and review the staged diff. Replace the sample path with the file you changed.

   ```powershell
   git status --short
   git add -- phone/app/src/main/java/com/example/myapplication/MainActivity.kt
   git diff --cached
   git commit -m "Fix Android reader Back navigation"
   git push -u origin android/123-reader-back
   ```

4. **Open a pull request into `main`.** Put `Closes #123` in the description. Include the behavior changed, tests run, device or emulator used, and screenshots for UI changes. Open it as a draft if you need early feedback, then request one teammate to review when ready.
5. **Merge and sync.** The maintainer merges after review and the relevant tests. Delete the merged task branch on GitHub. Start the next task from a fresh `git pull --ff-only` on `main`.

## Manage the project on GitHub

Use **Issues** to see who is doing what and **Pull requests** to see what is ready for review. Git saves commits on your computer. A push copies the branch and its commits to GitHub, where the team can review them. The pull request shows exactly what that branch would add to the shared version on **main**.

As maintainer, keep one issue per task and one named assignee per issue. During a short weekly review, check unassigned issues, open pull requests, and blockers. Ask one person to review each finished change. If multiple tasks touch the same screen, database schema, or sync contract, agree on merge order in the linked issues.

### Working with AI

Each contributor signs in to GitHub and their AI tool using their own account. GitHub access is granted per person. Keep API keys, login codes, and Android pairing codes private.

Give the AI one claimed issue and a task branch. An example prompt is “Work on issue #123 in branch android/123-reader-back. Fix Back in the Android reader. Keep changes in the relevant reader and its tests. Run the applicable Android tests and summarize the result for the pull request.” Review the changed files before committing. Post the patch and the test results on the pull request so the next person can continue from the same work.

### Windows executables

Track Windows installer or executable work in its own issue. For the existing executables, ask Abdul Rahim to record each file's purpose, source repository or branch, version, build command, and expected SHA-256. Review the source and build instructions on a Windows pull request. Use the approved release channel for a tested executable. Record its source commit and checksum in the release notes.

### Recover an older Android feature

The [Android source history](https://github.com/sarangdoctor/Living-Book/tree/codex/android-source-history) branch holds older Android source revisions for reference. The history records the original local commit IDs. Use the [older Android source tags](https://github.com/sarangdoctor/Living-Book/tags) to start from a known version. These tags identify source snapshots for comparison. The version users see is versionName, and Android uses versionCode to order updates. The maintainer changes them for a release in app/build.gradle.kts.

For example, from the repository root, view the history for the Android app entry point and compare it with the 1.1.2 source snapshot.

```powershell
git fetch origin --tags
git log origin/codex/android-source-history -- phone/app/src/main/java/com/example/myapplication/MainActivity.kt
git diff android-source-v1.1.2 HEAD -- phone/app/src/main/java/com/example/myapplication/MainActivity.kt
```

Open an issue that describes the feature you want back. Start a task branch from current main, compare the old file against the current file, and bring back the needed behavior in a small pull request. This keeps current work and lets a reviewer check for missing dependencies.

## Communicate and ship

- Use the issue for scope, blockers, ownership changes, and decisions. Use the pull request for code review and verification. Copy a decision made in chat into the issue so the next person can find it.
- Post short updates when you start, get blocked, or request review. For example, “#123 in review. Passed JVM tests. Tablet Back behavior still needs a device check.” If someone is waiting on your change, link the dependency. If using an AI coding tool, give it the issue number, your existing branch, the files in scope, and the verification command.
- Each contributor can build a debug APK for local testing. For a shared test build, the maintainer builds from a named commit and records the app version, device or emulator, and test results in the issue or pull request. Capture the APK hash and known limits in the handoff.
- For an approved release, the maintainer signs the APK, tags its commit, and shares release notes and the package through the agreed release channel. Keep signing files, local configuration, medical libraries, content packs, and user progress out of commits and attachments.

See [GitHub flow](https://docs.github.com/en/get-started/using-github/github-flow) and [linking PRs to issues](https://docs.github.com/en/issues/tracking-your-work-with-issues/using-issues/linking-a-pull-request-to-an-issue).
