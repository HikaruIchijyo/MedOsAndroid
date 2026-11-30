# Android testing strategy

This is the required testing guide for changes under `phone/`. Read it before choosing a test layer or reporting Android verification.

## Current stack

The project intentionally uses a small, explicit stack:

| Concern | Current implementation |
|---|---|
| Local unit tests | JUnit 4.13.2 under `app/src/test/`; run on the host JVM |
| Instrumentation runner | `androidx.test.runner.AndroidJUnitRunner` |
| Compose behavior tests | `androidx.compose.ui:ui-test-junit4` under `app/src/androidTest/`, using `createComposeRule` or `createAndroidComposeRule<ComponentActivity>` |
| View/platform interoperability | Espresso Core 3.6.1; currently used for operations such as system Back |
| Android SQLite fixtures | Framework `SQLiteDatabase`, either in-memory or under an isolated temporary app-data root in `androidTest` |
| Test manifest/activity | `androidx.compose.ui:ui-test-manifest` in the debug configuration |

The application is Compose-first and does not have a legacy XML screen test stack. Some Compose screens host platform surfaces such as WebView and AndroidX PDF.

The project currently has:

- no Hilt, Koin, Dagger, or other dependency-injection framework;
- no Mockito, MockK, or other mocking framework;
- no Robolectric dependency, so Compose UI tests do not belong in the local `test` source set;
- no Room or SQLDelight test layer; source artifacts are opened with framework SQLite;
- no screenshot framework or golden-reference directory;
- no UI Automator/Appium end-to-end framework;
- no JaCoCo configuration.

Do not add a framework solely to make one test convenient. Prefer an existing interface and a handwritten deterministic fake. A production DI framework should be a separate architectural decision, not a hidden testing-only addition.

## Source sets and responsibilities

```text
phone/app/src/main/        production Kotlin, resources, and manifest
phone/app/src/test/        fast host-JVM JUnit4 tests
phone/app/src/androidTest/ device/emulator JUnit4, Compose, Espresso, and Android SQLite tests
```

Use `app/src/test/` for pure business logic and state machines that do not require Android framework behavior. Current examples include:

- search normalization, ranking, availability, paging, diagnostics, and saved UI state;
- calculator formula/evaluator/catalog contracts;
- dose-rule validation and stale-result generation guards;
- First Aid ranking/PDF resolution through fake boundaries;
- reader HTML preparation, text zoom math, and load coordination;
- ACLS engine, safety, voice grammar, and navigation guards;
- root navigation history, deep-link parsing, and Back-precedence functions.

Use `app/src/androidTest/` when the behavior requires:

- Compose semantics, gestures, focus, time control, or state restoration;
- `ComponentActivity`, Espresso, Android resources, or Android lifecycle behavior;
- the device SQLite engine, `Context`, `ContentResolver`, file APIs, or app-specific data roots;
- WebView/PDF/platform integration that cannot be represented by a pure seam.

Do not put a pure algorithm test in `androidTest` merely because its caller is a composable. Extract or use the state/controller seam and keep that test on the JVM.

## Fixture-aware rule

Every test must be clearly fixture-independent, isolated-fixture, or external-pack-aware.

### Fixture-independent

UI shell and state tests should inject fakes and assert behavior without depending on whatever medical pack happens to be installed. `SearchScreenTest`, `FirstAidSearchTest`, calculator tests, and the core destination smoke journey follow this principle. A test of the drug shell may assert the empty/search prompt; monograph content assertions require a deliberate drug fixture.

### Isolated Android fixture

SQLite/import tests must create only the smallest schema and rows needed for the contract. Use `SQLiteDatabase.create(null)` for a genuinely in-memory database, or create files below a unique test cache directory and wrap the application context so `getExternalFilesDir()` points there.

For code that uses `DatabaseManager` singleton handles:

1. call `DatabaseManager.invalidateArtifactState()` before opening the fixture;
2. never place fixture files in the user's real MedOS data root;
3. use unique directories, for example with `java.lang.System.nanoTime()`;
4. invalidate again in teardown before recursively deleting the fixture root;
5. assert exact destination schemas and IDs, not only search titles.

`SearchServiceLocalFallbackAndroidTest` and `DataImporterRefreshTest` are the reference patterns. Corrupt or stale databases should be represented directly; do not mock an exception that SQLite itself can produce cheaply.

`UtdReaderTest` runs on Android because platform `JSONObject` behavior is part of the topic payload contract. Keep pure trimming, deduplication, and validation in `normalizeUtdRelatedGraphics` for fast JVM coverage; do not pretend a local JVM Android stub validates real JSON parsing.

### External pack aware

A test that requires the large MedOS pack must say so in its class/name and validate prerequisites up front. It must not silently turn missing data into a passing empty-state assertion. Keep pack-aware tests separate from the default fixture-independent smoke suite so a clean emulator remains reproducible.

Never mutate, import over, offload, or delete the developer's real medical data from an automated test.

## Test seams and fakes

The project uses narrow interfaces instead of a DI container or mocking library. Reuse these before inventing a parallel seam:

| Boundary | Typical fake/use |
|---|---|
| `SearchGateway` | Compose search timing, response, correction, diagnostics, and source-mode behavior |
| `SearchBackend`, `SearchAvailabilityProvider`, `LocalArtifactGateway`, `ArtifactProbe` | pure layered-search/ranking/availability fixtures |
| `FirstAidGateway`, `FirstAidIndexDataSource`, `FirstAidPdfResolver` | First Aid UI, ranking, edition, PDF, and diagnostics |
| `DrugDocumentRepository` | assembled monograph loading and stale-request behavior |
| `TopicRepository` | exact/rough/missing cross-reader topic resolution |
| State/controller classes | `SearchUiState`, `CalculatorDetailSelectionState`, `DoseResolutionUiState`, `MainNavigationState`, and Back-target functions |

Prefer constructor or parameter injection of one of these interfaces. Keep fakes in the relevant test file unless several suites share an identical behavioral contract. Fakes should record requests and return immutable values; they should not reproduce production ranking or parsing logic.

## Compose behavior conventions

- Use `createComposeRule()` for an isolated composable that does not need an activity handle.
- Use `createAndroidComposeRule<ComponentActivity>()` when the test needs an activity, resources, or `StateRestorationTester`.
- Wrap content in `MyApplicationTheme` when theme tokens or contrast affect behavior.
- Prefer text, content descriptions, roles, selection state, headings, live regions, and other semantics. Add a stable `testTag` when a semantic query would be ambiguous or excessively complex.
- Do not expose colors, font sizes, or shapes through custom semantics solely for testing.
- Control debounce/animation time with `mainClock`; do not add real sleeps.
- Use `StateRestorationTester.emulateSavedInstanceStateRestore()` for `rememberSaveable` state. Calculator detail tests are the current reference.
- Use `Espresso.pressBack()` only when the Android Back dispatch itself is part of the contract. Prefer a pure Back-target function for ordering all internal states.

## Window-size and font-scale coverage

Current component tests commonly constrain content with a `Box(width/height)` and override `LocalDensity` to exercise large text, for example a 320 dp reader at `fontScale = 1.6f`. This is useful for a small isolated component but is not a complete device-configuration override.

For new full-screen adaptive tests, prefer Compose's test-only `DeviceConfigurationOverride` so window and font configuration are localized and independent of the physical test device:

```kotlin
composeRule.setContent {
    DeviceConfigurationOverride(
        DeviceConfigurationOverride.ForcedSize(DpSize(400.dp, 500.dp)) then
            DeviceConfigurationOverride.FontScale(1.5f)
    ) {
        MyApplicationTheme(darkTheme = true) {
            ScreenUnderTest()
        }
    }
}
```

At minimum, adaptive behavior should cover:

- compact phone around 400 dp width;
- medium/rail width around 610 dp;
- expanded width around 900 dp;
- a short landscape-like height;
- system font scale 1.5 or higher;
- both themes when theme-dependent behavior changes;
- 48 dp interactive targets, selected semantics, readable long titles, and no loss of the final navigation action.

If the current Compose test dependency does not expose the needed override API, update the dependency in a separately reviewed production/testing change. Do not claim the override is active merely because a child `Box` was constrained.

There is no screenshot test framework today. Behavioral assertions do not constitute visual golden testing. If screenshot testing becomes a requirement, choose and configure the framework explicitly, define reference-file ownership, and add compact/medium/expanded plus theme/font-scale baselines in a separate change.

## Navigation and saved-state coverage

Navigation changes require both a pure state test and, when Android dispatch matters, one instrumented behavior test.

Existing coverage includes:

- `MainNavigationStateTest`: destination history, reader-to-search Back path, target clearing, and compact versus expanded primary navigation;
- `GuardedSearchNavigationTest`: PROCESS_TEXT/deep-link acceptance and the active-ACLS leave guard;
- `AdaptiveBackStateTest`: Library internal-surface precedence and Calculator detail precedence;
- `SearchUiStateTest`: query/source/scroll restoration and stale generation handling;
- `CalculatorDetailTest`: Compose saved-state restoration;
- `AclsCodeScreenTest`: Android Back behavior during an active code;
- reader and QBank screens' feature-local Back handlers, which should gain focused tests when their precedence changes.

For a new detail surface, test Back from every visible internal layer. For a new deep link, test parsing, exact target selection, stale sibling-target clearing, saved-state round trip, and unknown/invalid input.

## Commands

Run commands from `D:\MedOS\phone` with the Android Studio JBR:

```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
```

### Focused host-JVM tests

```powershell
.\gradlew.bat :app:testDebugUnitTest `
  --tests com.example.myapplication.data.SearchServiceTest `
  --tests com.example.myapplication.ui.SearchUiStateTest `
  --no-daemon
```

Use a class or `ClassName.method_name` filter while iterating. Before completion, run the applicable whole suite.

### Full host-JVM suite

```powershell
.\gradlew.bat :app:testDebugUnitTest --no-daemon

# Force fresh task execution for release evidence
.\gradlew.bat :app:testDebugUnitTest --rerun-tasks --no-daemon
```

### Lint and debug build

```powershell
.\gradlew.bat :app:lintDebug --no-daemon
.\gradlew.bat :app:assembleDebug --no-daemon
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk` relative to `phone/`.

### Compile instrumented tests without a device

```powershell
.\gradlew.bat :app:compileDebugAndroidTestKotlin --no-daemon
```

Compilation proves only that the test sources build. It does not prove that Compose, SQLite, WebView, notifications, or Back behavior passed on Android.

### Run instrumented tests on an authorized device or emulator

```powershell
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
& $adb devices -l
.\gradlew.bat :app:connectedDebugAndroidTest --no-daemon
```

Run one instrumented class:

```powershell
.\gradlew.bat :app:connectedDebugAndroidTest `
  -Pandroid.testInstrumentationRunnerArguments.class=com.example.myapplication.ui.SearchScreenTest `
  --no-daemon
```

Do not report a connected-test pass unless `adb devices -l` showed the intended authorized serial and Gradle returned success for that run.

### Start a clean emulator

```powershell
$sdk = "$env:LOCALAPPDATA\Android\Sdk"
$emulator = Join-Path $sdk 'emulator\emulator.exe'
$adb = Join-Path $sdk 'platform-tools\adb.exe'
& $emulator -list-avds
$avd = '<configured-avd-name>'
Start-Process -FilePath $emulator -ArgumentList @('-avd', $avd, '-no-snapshot-save') -WindowStyle Hidden
& $adb wait-for-device
& $adb shell getprop sys.boot_completed
.\gradlew.bat :app:connectedDebugAndroidTest --no-daemon
```

The repository does not provision an AVD automatically. Record the AVD/API, serial, orientation, and font/display overrides when device-specific behavior matters.

### Companion TLS integration

The ordinary connected suite skips the external TLS test. Start the isolated Python fixture
with `python app/backend/tests/companion_android_fixture.py <empty-test-directory>`. Read the generated
`pairing-code.txt` into `$pairingCode`. In a second terminal,
pass its fresh code to the dedicated test on the named synthetic emulator. An explicitly selected
integration run fails if its pairing code is missing.

```powershell
.\gradlew.bat :app:connectedDebugAndroidTest `
  '-Pandroid.testInstrumentationRunnerArguments.class=com.example.myapplication.data.CompanionLiveTlsAndroidTest' `
  '-Pandroid.testInstrumentationRunnerArguments.companionLiveTls=true' `
  "-Pandroid.testInstrumentationRunnerArguments.pairingCode=$pairingCode"
```

### Private highlight replica backup

`CompanionStoreAndroidTest` uses private per-test database paths and Keystore aliases.
After assembling both debug APKs, run the host-driven backup test against the sole
booted disposable `medos_parity_20261119` emulator on port 5580. Set
`ANDROID_AVD_HOME` to the audit's SSD `android-avd` directory. From `phone/`, use the
fixture's backend Python runtime to run
`python -B tools/verify_replica_backup.py --sdk "$env:ANDROID_HOME" --avd-home "$env:ANDROID_AVD_HOME"`.
The driver creates a new synthetic Android user, claims its original preferences and
kills the app during database initialization. After a cold restart, it kills the app
again after a WAL-only commit, uses the local Android Backup Manager transport, clears that fixture
user's app, restores it and checks fresh pinned TLS pairings against the synthetic
loopback service before displaying the recovered original preferences and record.
The driver disables Play Services and Play Store within its generated user for this
LocalTransport test. It runs that user in the foreground, switches back to the emulator's
original user and removes the generated user after the test. The default connected suite
skips the separately invoked host-driven stage.

### Offline outbox process death

With the sole booted `medos_parity_20261119` SSD emulator on port 5580 and both debug APKs assembled, run
`python -I -B -u tools/verify_outbox_restart.py --sdk "$env:ANDROID_HOME" --avd-home "$env:ANDROID_AVD_HOME"`
from `phone/` using the audit's backend Python. The driver checks the running userdata and cache paths, creates
a fresh Android user, and waits until that user's app has committed an uncertain submission and its successor.
It matches the barrier PID to the app in that user, force-stops it, observes its exit, then starts a new app
process and checks the original request digest, attempt, receipt and successor base. The driver removes the
generated user after verification. The ordinary connected suite skips this host-controlled stage.

### Durable highlight history

Use `HighlightHistoryRulesTest` on the JVM and `HighlightHistoryAndroidTest` on the named disposable SSD emulator.
Run the host restart driver above with `--history` for the three-process history fixture. The host waits for the partial
conflict scan and lost-ack barriers, checks the generated user, nonce and process identity, and observes each process exit.
The final process verifies the same pending ack and both conflict variants before confirming durable progress.
Run the separate LocalTransport restore driver to verify that conflict history survives backup while an excluded secure
tenure prevents reuse of its old transport checkpoint.

### Release candidate commands

```powershell
.\gradlew.bat :app:testReleaseUnitTest --rerun-tasks --no-daemon
.\gradlew.bat :app:lintRelease --no-daemon
.\gradlew.bat :app:assembleRelease --no-daemon
```

Release signing uses local `keystore.properties`. Without it, release output is unsigned. Do not report release installation, signature compatibility, APK hash, or device behavior until each is observed directly. This documentation task does not establish a connected-device or release pass.

## Extending tests

For a feature or bug fix:

1. Write the smallest failing contract first.
2. Put pure transformation/state/ranking/safety behavior in `test`.
3. Add or reuse an interface when Android I/O prevents a deterministic JVM test.
4. Put real framework SQLite, Compose behavior, and platform dispatch in `androidTest`.
5. Make UI input state explicit and inject a fake gateway/repository.
6. Add stable semantics before resorting to a tag.
7. Test stale asynchronous completion and state restoration when the feature saves state or launches I/O.
8. For data-backed routes, assert the destination-required schema and exact artifact, plus missing/stale/corrupt cases.
9. For adaptive UI, test compact, rail, expanded, short-height, and large-font behavior proportionate to the change.
10. Run focused RED/GREEN, then full JVM, lint, Android-test compilation, debug assembly, and connected tests when a device/emulator is available.

Keep test names behavioral and specific. A regression test should fail for the original defect, not merely execute the changed function. Preserve unrelated user fixtures and never make a clean test run depend on the workstation's installed MedOS pack.

## Verification status

### Protected offline readers

Run `ContentReadTest` and `QbankMediaAssetCacheTest` on the JVM. The Android suites
`ProtectedReadersAndroidTest`, `ContentCredentialsAndroidTest`, `QbankMediaAndroidTest` and
`ContentPasswordsDialogAndroidTest` use generated values and isolated fixtures. They cover the
reader buttons' SQLite loaders, import, password resolution, key loss, atomic writes, private
media and the masked editor. Keep test output free of passwords, document bodies and UI trees.

The optional host stage is scoped to the integration SSD emulator. With the frozen app and test
APK pair in the audit's `android-content-candidate` directory, run
`python -I -B tools/verify_content_passwords.py --stage focused --receipt-sha256 <verified-receipt-hash>`.
Run `restart` and `restore` as separate stages on newly generated Android users. The driver verifies
the exact frozen and installed packages, userdata, cache, serial, guest memory and foreground user.
The restore stage uses Android LocalTransport. The ordinary connected suite skips the host stage.

This file documents commands and policy; it does not record release evidence. Connected instrumentation, emulator execution, release assembly/signature, APK size/hash, and device installation remain unclaimed until a release owner records fresh observed output.
