# MedOs architecture map

Static map of the current tree. Derived from `git`/`grep`/`read` only: no network, no source/test/manifest/device edits, no commits. All paths are repo-relative; `L<n>` = 1-based line (approximate — verify against the source). `composeApp/` holds stale build output only — no source set, no module in `settings.gradle.kts:L1-4`.

## 1. Module / source-set map

| Unit | Declaration | Role | Key files |
|---|---|---|---|
| `:shared` KMP library | `settings.gradle.kts:L2`; `shared/build.gradle.kts` | All app logic + UI; Android `minSdk 26`/`compileSdk 35`, JVM 17 (`shared/build.gradle.kts:L12-13,55-57`) | `shared/src/{commonMain,jvmCommonMain,androidMain,desktopMain}` |
| `commonMain` | `shared/build.gradle.kts:L20-35` | Compose UI, contracts, models, settings, pack contracts; no filesystem/SQLite | `ui/MedApp.kt`, `ui/Feature.kt`, `ui/ImportController.kt`, `data/{Settings,MedRepository,AppData,RepoData}.kt`, `data/packs/Packs.kt`, `data/packs/ModuleGroups.kt` |
| `jvmCommonMain` | `shared/build.gradle.kts:L36-48` (JVM+desktop) | SQLite store, ZIP/DB conversion, manifest reads, on-device tests | `data/SqliteMedRepository.kt`, `data/packs/{JvmPacks,DeviceConverter,ModuleGroupsSelfTest,...}.kt`, `data/*SelfTest.kt` |
| `androidMain` | `shared/build.gradle.kts` | Android platform acts, services, UI platform text | `Platform.android.kt`, `ConverterService.kt`, `ImportService.kt`, `ui/components/PlatformSelectableText.android.kt` |
| `desktopMain` | `shared/build.gradle.kts` | Desktop platform acts | `Platform.desktop.kt`, `ui/components/PlatformSelectableText.desktop.kt` |
| `:androidApp` | `settings.gradle.kts:L3`; `androidApp/build.gradle.kts:L13-20,52` | Host app `com.medos.mobile`, intent intake, foreground services | `AndroidManifest.xml`, `MainActivity.kt` |
| `:desktopApp` | `settings.gradle.kts:L4` | JVM host `com.medos.desktop.MainKt`; CLI self-test flags | `desktopApp/src/main/kotlin/com/medos/desktop/Main.kt` |

`AndroidManifest.xml`: no `INTERNET` permission; `MANAGE_EXTERNAL_STORAGE`/`READ`/`WRITE_EXTERNAL_STORAGE` (`L6-8`), `POST_NOTIFICATIONS`/`FOREGROUND_SERVICE[_DATA_SYNC]` (`L11-13`), biometric (`L16-17`); `.MainActivity` has VIEW (`L28-38`) and SEND (`L40-47`) filters for shared zips; launcher alias is one of `.IconA/.IconB/.IconC` (`L21,49-69`); `.ConverterService` (`L72`) and `.ImportService` (`L77`) are non-exported.

## 2. Feature map

`Feature` enum (`ui/Feature.kt:L15-38`) → route/label/barLabel: `home`, `search`, `library`, `qbank`, `flashcards`, `stats`, `clinical`, `dose`, `calculators` ("Calc"), `acls`, `drugs`, `glossary`, `diseases`, `anatomy3d`. `Feature.visible` filters `Dose` unless `AppFlags.doseCalculatorVisible` (`L41`); `fromRoute` (`L43`); `pinnedFeatures()` maps `AppSettings.pinnedRoutes` (`L42`); `availableFeatures()` hides features with no installed content (`L50+`). Navigation dependencies: `Feature.kt:L46-49` (list) and `MedApp.kt:L273-279` (route availability).

Route → screen dispatch in `MedApp.kt:L432-527`: tabs `home/search/library/clinical/calculators/qbank/drugs/dose/...` (`L434-465`), detail `reader/question/glb:/calc:/drug:/egfr` (`L471-508`), tools `convert/logs/bookmarks/notes/highlights/help` (`L509-514`), settings hub + `settings/{data,profile,appearance,navigation,reader-toolkit,reading,experience,developer,about,licenses}` (`L516-526`). No `data:`/`file:`/`table:` route by design (`L467-469`).

## 3. Flow maps

### 3.1 Pack import (shared ZIP / bare DB → installed pack)
1. Android intake: `MainActivity.kt:L103-132` stages one VIEW/SEND zip via `stageIncomingPack`, sets `StartupImport.incomingPath`/`incomingError` (`ui/Startup.kt:L12`); startup flag at `MainActivity.kt:L139-159`. Menu picker reaches `ImportController.importPath` (`ui/ImportController.kt:L270`).
2. Orchestration: `ImportController` (`L37`) single-flight `tryBegin` (`L254`), `drain` (`L295`) → `runOne` (`L373`) → `buildReport` (`L423`); live log sink installed in `init` (`L122-126`); directory scan via `PackSources.findPacks` (`ui/PackSources.kt:L14`).
3. Store/installer: `JvmPackInstaller.importFile` (`data/packs/JvmPacks.kt:L395-416`) dispatches manifest zip → `importZip` (`L592`), encrypted/unknown → `convertOnDevice` (`L561`) → `DeviceConverter.convert` (`DeviceConverter.kt:L171-186`), bare DB → `importDatabase` (`JvmPacks.kt:L1093`). Legacy layouts use `importCompatZip` (`L748`), `importV3Zip` (`L998`).
4. Flat path-first conversion: `DeviceConverter.convertRawZip` (`L228+`), doc `L214-227`: copy every non-excluded entry to `<pack>/data/<original relative path>` in one streaming CRC+SHA pass, no VACUUM/staging for healthy DBs, per-entry skip/error with live log, only spellfix1 DBs use scratch staging (`L235-237`, `L237` temp outside pack tree); `relativePath` (`L588`), SHA-in-one-pass (`L668`), `convertDatabase` (`L712`), `needsDesktopConversion` (`L165`). Deterministic group/family routing `L248-259`, nested pack zips `L257`, unsupported/0-byte skip `L256,L258-259`.
5. Atomic install: `commitPack` (`JvmPacks.kt:L1182`) renames `<root>/.convert-*` → `<root>/<id>` via `moveIntoPlace` (`L1278`); `store.invalidate()` after install/remove; `ImportController.buildReport` (`L423`) emits `ImportReport`. Foreground Android import: `ConverterService.kt:L44`, `ImportService.kt:L26`.

### 3.2 Generic / compat DB discovery & classification
- `JvmPackStore.installed()` (`JvmPacks.kt:L53`) reads manifests (`read`, `L276`) and adds nested DBs from `discoverNested` (`L203-235`; walks ≤5 deep/6000 files, `nested-<slug>` stable ids, nested-manifest registration, canonical-path guard in `remove` `L173-182`). `isNested` default false (`Packs.kt:L176`).
- `SqliteMedRepository.genericDbIndex()` (`L1270-1294`) enumerates `manifest.tables` for every installed pack, bounded `MAX_GENERIC_DBS`, per-file `runCatching` around `genericDbRef` (`L1296+`, reads `sqlite_master`), skips corrupt/encrypted/unknown DBs with a warning; caches in `genericDbIndexCache` (`L1260`), resets at `L1170`; sorts unknown-schema first. Comment `L1262-1269` states this is the only path for an unknown DB to become visible in UI and no `data:`/`table:`/`file:` route is exposed.
- `RepoData` (`ui/RepoData.kt:L40+`) publishes `genericDbIndex`, `loaded`, `statusLoaded`, `revision` (`L53-68`); `availableFeatures()` gates on `loaded`.
- Classification: `ModuleGroups.kt` — `ModuleGroupKind` (`L16`), `ModuleGroup` (`L28`), `ModuleIndex` (`L45`), `kindOf(pack)` (`L145`), `kindOfDb(GenericDbRef)` (`L190`), `classify(installed, genericDbs)` (`L235-253`, `visibleKinds` → `groups` at `L253`). Compat/generic DBs are routed into their consumer sections (Tools/Drugs/Libraries) rather than a raw Databases bucket; search-only packs/DBs are `hidden`, not dropped (`ModuleGroupsSelfTest.kt:L82-97`).

### 3.3 Recents & routing
- `Router` (`MedApp.kt:L209+`): per-tab stacks, `currentTab`, `push` (`L234`), tab stacks; `closeTabRoute` scrubs a closed route from every tab (`L239-243`); `parentTab` (`L249-256`) maps `reader:`→clinical, `egfr/dose/calc:`→calculators, `drug:`→drugs, `search:`→search.
- `PhoneApp` (`L258`): restores route from `activeTabId` when `continueOnLaunch&&resumeScreens` (`L261-263`); stale DB routes dropped in `LaunchedEffect(route)` (`L328-336`); `question:` validation/resolution against live banks or `recentItems.targetKey` fallback (`L345-369`); `open` handles tab vs push vs browser tabs (`L381-398`); bottom bar from pinned `Feature`s (`L417-419`).
- Recents: `AppData.kt` `recentSearches`/`recentItems` (`L83-85`), `addRecent` dedupes by `recentKeyOf` and caps (`L339-346`), `removeRecent` (`L350`), restore/prune (`L354-367`); `question:` fallback uses `recentItems` (`MedApp.kt:L351`).

### 3.4 Search
- UI: `SearchScreen` (`ui/screens/MainScreens.kt:L200`) debounces 180 ms and ignores <2 chars (`L232-234`), calls `repo.search(query)` off-thread inside `try/catch` → error to Logs not crash (`L238-245`), merges `repo` hits with `rd.localSearchHits` and dedupes (`L246`), records query via `data.addSearch` (`L250`).
- Data: `MedRepository.search` contract (`data/MedRepository.kt:L102`, `SearchHit` `L97`); `SqliteMedRepository.search` (`L552-600`) builds `entries_fts MATCH ?` filtered by enabled `source` placeholders (`L565-567`) plus `glossary_fts MATCH ?` (`L587-589`), catching per-source failures. Glossary search `L482-530`; source health `L545`. FTS/fts4/fts5 index creation and rawzip-FTS covered by `Main.kt:L134,142`.

### 3.5 Settings / pinning
- `AppSettings` (`data/Settings.kt:L33`), `SettingsStorage` (`L10`), `AppViewModel` (`L83`); `pinnedRoutes` drives `AppSettings.pinnedFeatures()` (`Feature.kt:L42`), `PhoneApp` filters pinned to available routes (`MedApp.kt:L273-279`) and builds bottom bar (`L417-419`); `NavigationSettings` (`settings/navigation` route `MedApp.kt:L520`).
- `DeleteAllDataSettings` (`ui/screens/SettingsScreens.kt:L101-138`, route `settings/data` `MedApp.kt:L517`): typed `DELETE` confirmation, cancels converter work/foreground service, calls `deleteAllAppData(root)`, clears via open `SettingsStorage.clear()`, logs result, `restored()` → onboarding.
- `DeveloperSettings` (`SettingsScreens.kt:L484-527`, route `settings/developer` `MedApp.kt:L524`): "Verify & repair files" button calls `store.verifyAndRepair()` + `invalidate()` and reports `PackVerification` counts (`L504-525`).

## 4. Quick-reference symbol → file:L

| Symbol | Anchor | Symbol | Anchor |
|---|---|---|---|
| `MedApp` | `ui/MedApp.kt:53` | `Router` | `ui/MedApp.kt:209` |
| `parentTab` | `ui/MedApp.kt:249` | `PhoneApp` | `ui/MedApp.kt:258` |
| route table | `ui/MedApp.kt:432-527` | `Feature` | `ui/Feature.kt:15` |
| `pinnedFeatures` | `ui/Feature.kt:42` | `availableFeatures` | `ui/Feature.kt:50` |
| `AppSettings` | `data/Settings.kt:33` | `AppViewModel` | `data/Settings.kt:83` |
| `ImportController` | `ui/ImportController.kt:37` | `tryBegin` | `ui/ImportController.kt:254` |
| `importPath` | `ui/ImportController.kt:270` | `drain` | `ui/ImportController.kt:295` |
| `runOne` | `ui/ImportController.kt:373` | `buildReport` | `ui/ImportController.kt:423` |
| live log sink | `ui/ImportController.kt:122-126` | `PackSources` | `ui/PackSources.kt:14` |
| `PackStore` | `data/packs/Packs.kt:159` | `PackVerification` | `data/packs/Packs.kt:147` |
| `PackInstaller` | `data/packs/Packs.kt:225` | `InstalledPack` | `data/packs/Packs.kt:98` |
| `JvmPackStore` | `data/packs/JvmPacks.kt:37` | `JvmPackInstaller` | `data/packs/JvmPacks.kt:323` |
| `installed` | `data/packs/JvmPacks.kt:53` | `discoverNested` | `data/packs/JvmPacks.kt:203` |
| `read` (manifest dir) | `data/packs/JvmPacks.kt:276` | `readManifest` | `data/packs/JvmPacks.kt:380` |
| `importFile` | `data/packs/JvmPacks.kt:395` | `convertOnDevice` | `data/packs/JvmPacks.kt:561` |
| `importZip` | `data/packs/JvmPacks.kt:592` | `importCompatZip` | `data/packs/JvmPacks.kt:748` |
| `importV3Zip` | `data/packs/JvmPacks.kt:998` | `importDatabase` | `data/packs/JvmPacks.kt:1093` |
| `commitPack` | `data/packs/JvmPacks.kt:1182` | `moveIntoPlace` | `data/packs/JvmPacks.kt:1278` |
| `verifyAndRepair` | `data/packs/JvmPacks.kt:143` | `setLogSink` | `data/packs/JvmPacks.kt:331` |
| `DeviceConverter` | `data/packs/DeviceConverter.kt:30` | `convert` | `data/packs/DeviceConverter.kt:171` |
| `convertZip` | `data/packs/DeviceConverter.kt:189` | `convertRawZip` | `data/packs/DeviceConverter.kt:228` |
| `convertDatabase` | `data/packs/DeviceConverter.kt:712` | `relativePath` | `data/packs/DeviceConverter.kt:588` |
| `needsDesktopConversion` | `data/packs/DeviceConverter.kt:165` | `ModuleGroupKind` | `data/packs/ModuleGroups.kt:16` |
| `kindOf` | `data/packs/ModuleGroups.kt:145` | `kindOfDb` | `data/packs/ModuleGroups.kt:190` |
| `classify` | `data/packs/ModuleGroups.kt:235` | `ModuleIndex` | `data/packs/ModuleGroups.kt:45` |
| `SqliteMedRepository` | `data/SqliteMedRepository.kt:27` | `genericDbIndex` | `data/SqliteMedRepository.kt:1270` |
| `search` | `data/SqliteMedRepository.kt:552` | `searchGlossary` | `data/SqliteMedRepository.kt:482` |
| `searchSourceHealth` | `data/SqliteMedRepository.kt:545` | `MedRepository` | `data/MedRepository.kt:102` |
| `GenericDbRef` | `data/MedRepository.kt:218` | `RepoData` | `ui/RepoData.kt:40` |
| `AppData` | `data/AppData.kt` (`recentItems:85`, `addRecent:339`) | `SearchScreen` | `ui/screens/MainScreens.kt:200` |
| `DeleteAllDataSettings` | `ui/screens/SettingsScreens.kt:101` | `DeveloperSettings` | `ui/screens/SettingsScreens.kt:484` |
| `deleteAllAppData` expect/actual | `Platform.kt:142`, `Platform.android.kt:280`, `Platform.desktop.kt:137` | `MainActivity` | `androidApp/.../MainActivity.kt:27` |
| `StartupImport` | `ui/Startup.kt:12` | `ciSelfTests` | `desktopApp/.../Main.kt:39` |

## 5. Invariants / hard rules

- No `INTERNET` permission (`AndroidManifest.xml:L1-80`); no network calls; CI runs `--offline`.
- App ships no medical data: packs live as plain files under `<root>` (`Packs.kt:L143-146`), never in the APK.
- No row browser: `data:`/`file:`/`table:` routes absent (`MedApp.kt:L467-469`) and stale routes removed on restore (`L328-336`); `genericDbIndex` surfaces metadata only (`SqliteMedRepository.kt:L1262-1269`).
- Atomic install: temp pack is a direct child of packs root; interrupted/cancelled conversion leaves no half-built pack (`DeviceConverter.kt:L232-237`, `JvmPacks.kt:L1182,1278`).
- Nested DBs are inspectable but not removable (`JvmPacks.kt:L173-182`, `Packs.kt:L171-176`).
- Flat/media files are real on disk after import; no lazy source-ZIP extraction needed (`DeviceConverter.kt:L217-220`, `JvmPacks.kt:L164-167` repair path).
- Delete-all-data deletes generated data only; source ZIPs/books untouched (`SettingsScreens.kt:L95-98`, `Platform.android.kt:L280-294`, `Platform.desktop.kt:L137-150`).
- Search failures degrade to Logs/empty results, never crash (`MainScreens.kt:L238-245`).
- One bad DB never aborts the others (`SqliteMedRepository.kt:L1276-1287`).
- Browser tabs off by default; enabling and auto-open are separate explicit choices (`SettingsScreens.kt:L478-481`).

## 6. Self-test inventory

CLI flags parsed in `desktopApp/src/main/kotlin/com/medos/desktop/Main.kt`: `--ci-selftests`:73, `--bugfix-selftest`:77, `--converter-selftest`:81, `--repo-selftest`:85, `--disease-selftest`:89, `--search-health-selftest`:93, `--search-ui-selftest`:97, `--user-pack-selftest`:101, `--import-pathways-selftest`:106, `--external-qbank-check`:110, `--anki-export-selftest`:115, `--pdf-export-selftest`:119, `--pdf-export-dump`:123, `--utd-selftest`:130, `--fts-selftest`:134, `--rawzip-selftest`:138, `--rawzip-fts-selftest`:142, `--rawzip-grouping-selftest`:146, `--rawzip-folder-selftest`:150, `--lazy-media-selftest`:154, `--spellfix-selftest`:158, `--encrypted-zip-selftest`:162, `--v3-pack-selftest`:166, `--calc-selftest`:170, `--backup-selftest`:174, `--qbank-selftest=<path>`:178 (prefix match), `--glb-selftest`:182, `--highlight-selftest`:186, `--appdata-selftest`:190, `--glb-file=<path>`:194 (prefix match).

`ciSelfTests()` registry (`Main.kt`) = 22 tests: converter, repository, diseases, search-health, user-pack, v3-pack, import-pathways, encrypted-zip, calculators, backup, anki-export, pdf-export, highlights, search-ui, appdata-restore, quiz-progress, module-groups, schema-registry, import-rewire, qbank-family, screen-coverage, container-import. CI command `.github/workflows/build.yml:L64-69`: `./gradlew :desktopApp:run --args="--ci-selftests" --no-daemon`; docs variant adds `--offline`. Compile gate: `:shared:compileKotlinDesktop :desktopApp:compileKotlin --no-daemon`.

`BugfixSelfTest.run()` = 19 checks (`shared/src/jvmCommonMain/kotlin/com/medos/mobile/data/BugfixSelfTest.kt`; header prints `BUGFIX SELFTEST OK · ${lines.size} checks` at L152-153). `ModuleGroupsSelfTest.run()` prints `ModuleGroups OK · $checks checks` (`ModuleGroupsSelfTest.kt:L229-230`). Runtime count from the test header = **46** (30 direct `check(...)` call sites + 12 `routedDbs.forEach` cases + 4 `visibleOnlyDbs.forEach` cases). The 32 `check("` lines include the two in-loop call sites, so adding 12 and 4 to all 32 double-counts them. `ScreenCoverageSelfTest.run()` prints `ScreenCoverage OK · $checks checks` (`shared/src/jvmCommonMain/kotlin/com/medos/mobile/ui/ScreenCoverageSelfTest.kt:L92-93`); current count = **178**.

Self-test files: `commonMain` — `AnkiExportSelfTest.kt`, `PdfExportSelfTest.kt`, `SearchUiSelfTest.kt`, `HighlightSelfTest.kt` (under `ui/`); `jvmCommonMain` — `AppDataRestoreSelfTest.kt`, `BackupSelfTest.kt`, `BugfixSelfTest.kt`, `CalcSelfTest.kt`, `GlbSelfTest.kt`, `ModuleGroupsSelfTest.kt`, `QBankCryptoSelfTest.kt`, `QuizProgressSelfTest.kt`, `RepositorySelfTest.kt`, `packs/{DeviceConverter,EncryptedZip,ExternalQbank,ImportPathways,UserPack,V3Pack}SelfTest.kt`.

## 7. Kate regression verification (current tree)

Base: `git merge-base kate rewrite/data-core` = `deff58f3d15988478799390f56bcf94d007dd363` (`v4.1: flat path-first import, live logs, delete-all-data, verify & repair`). Branch `kate-calculators-old-local` exists locally (`git branch --list`), alongside `dev`, `kate`, `* rewrite/data-core`. Verification is static grep/read of the current tree, not a runtime run.

| Kate feature (`deff58f`) | Status | Current-tree anchors |
|---|---|---|
| Flat path-first import | PRESENT | `DeviceConverter.kt:L214-228` (flat model doc), `L228+` `convertRawZip` (verbatim `<pack>/data/<rel path>`, one-pass CRC+SHA `L668`, `relativePath` `L588`); `JvmPacks.kt:L395-416` `importFile` → `L561` `convertOnDevice`; `L1182` `commitPack`, `L1278` `moveIntoPlace` |
| Live logs | PRESENT | `Packs.kt:L262` `PackInstaller.setLogSink` default; `JvmPacks.kt:L325-333` process-wide `liveLog` + `MAX_LOG_BYTES = 512*1024`; `ImportController.kt:L122-126` installs sink on init; `LogsSheet`/log UI via `data.log(LogLevel.Warn,"Import",text)`; draggable sheets and long-press-to-copy are UI-side (not verified statically here) |
| Delete-all-data | PRESENT | `Platform.kt:L142` expect; `SettingsScreens.kt:L101-138` typed `DELETE`, cancels work, logs, onboarding; `Platform.android.kt:L280-294` / `Platform.desktop.kt:L137-150` actuals remove pack children + `import.log`/`pdf-notes`; `MedApp.kt:L517` route |
| Verify & repair | PRESENT | `Packs.kt:L147-157` `PackVerification`, `L184-189` `PackStore.verifyAndRepair()` default; `JvmPacks.kt:L143-171` per-entry check/materialise with canonical-path guard `L156-159`; `SettingsScreens.kt:L484-527` developer button/report; `MedApp.kt:L524` route |
| Self-tests for flat media / tabs-off default | PRESENT | `Main.kt:L39-58` includes converter/import-pathways/rawzip variants; `DeviceConverterSelfTest.kt`, `ImportPathwaysSelfTest.kt`, `SearchUiSelfTest.kt` present; `ciSelfTests()` runs 22 entries |

Net: all four named Kate features plus the calculators branch are present in the current tree; self-test counts in §6 now match the current tree: 22 CI entries, 19 bugfix checks, 178 screen-coverage checks and 46 module-groups checks.
