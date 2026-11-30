# MedOS Android 1.2.1

MedOS is a native Kotlin/Jetpack Compose Android application that reads installed medical content directly from local SQLite databases, PDFs, images, and JSON catalogs. Article reading, search, calculators, drug tools, QBank, First Aid, and ACLS do not depend on the MedOS desktop backend.

This document describes the `1.2.1` application behavior. Deeper implementation and schema notes are in [`docs/search-and-reader-architecture.md`](docs/search-and-reader-architecture.md).

When an Android release is available, sign in with a GitHub account that has repository access and download the maintainer-signed APK from [GitHub Releases](https://github.com/sarangdoctor/Living-Book/releases). Obtain your authorized content pack and its passwords separately. To build and test from source, follow the [Android contributor setup](CONTRIBUTING.md#join-and-build).

## Passwords for installed content

Encrypted items need a password on this device after this update. Open **Content passwords**
in the Setup Guide before import or under **More** afterward. Enter the password supplied for
your pack, return to the item and reopen it. Installing in place preserves existing content,
study progress and companion accounts. Prepared articles, search and other offline features
remain available while encrypted items await setup.

The AMBOSS and legacy library field corresponds to `AMBOSS_CONTENT_PW`. The QBank field
corresponds to `UWORLD_CONTENT_PW`. Each overrides the shared legacy field `IMD_CONTENT_PW`.
Version 2 uses `MEDOS_CONTENT_V2_PASSPHRASE`. UpToDate uses `UTD_PASSWORD`. Enter exact
characters, including meaningful spaces. Saving records the input. Opening an item verifies it.

Content passwords apply across MedOS accounts on this Android installation. Add, replace or
remove individual entries in the editor. Removing a legacy override permits the configured
shared password to apply. The phone encrypts these settings with Android Keystore and keeps
them out of backup. If the editor reports unreadable settings, confirm **Reset content settings
on this device** and re-enter your pack's passwords. A restored device requires fresh entry.

## Identity and upgrade warnings

- Application ID and namespace: `com.example.myapplication`
- Version: `1.2.1` (`versionCode 6`)
- Minimum Android version: API 28
- Target API: 35; compile API: 37
- Primary data root: `/sdcard/Android/data/com.example.myapplication/files/data`

Do not change the application ID casually. Android derives the data directory from it, so a renamed package will not see the existing content. Do not uninstall before backing up the data directory: Android may remove app-specific external storage during uninstall. Use `adb install -r` for an update.

A release update must be signed with the same key as the installed build. `phone/keystore.properties` and the keystore are local secrets and must not be committed. When `keystore.properties` is absent, the Gradle release task produces an unsigned release; it is not an installable update for an existing signed app.

## What users can do

### Search installed content

Search presents one globally ranked stream. Cards remain in the exact `SearchResponse.flat` order and carry source badges and useful snippets. The stable source chips represent installed, routable sources; selecting one performs a real source-scoped search rather than filtering an old result list.

- Results are limited to content that is installed and has a valid Android destination.
- Installed-source autocomplete begins after 80 ms, while full ranked retrieval waits 180 ms; both use generation guards so stale work cannot replace newer typing.
- Suggestions, abbreviations, definitions, and a visible **Did you mean** correction are separate. A correction is never applied without a tap.
- Search accepts spelling variation through normalization, installed-source suggestions, correction evidence, and a bounded relaxed retry when strict all-token matching has no hits.
- Exact and specific title prefixes use the compact indexed title path before body FTS. Abbreviation expansion uses its exact indexed table instead of running broad autocomplete during every short query.
- A missing or stale `global_search.sqlite` no longer disables search. The app falls back to bounded readers over installed AMBOSS, UpToDate, Drugs, every discovered QBank, local books, First Aid, UWorld Library, calculators, and Diseases data.
- One broken source produces a warning without hiding results from healthy sources. A full error is shown only when every requested installed source fails and there are no results.
- First Aid results require both a usable index row and the exact indexed PDF. An unrelated PDF never makes a dead First Aid result appear.
- First Aid search uses its installed region index directly and broadens multi-token matching only after a strict miss, so an installed edition is not hidden merely because one query token differs.
- Search prepares installed-source metadata and cold indexes in the background when the screen opens. First Aid validates each exact PDF once per result set rather than once per heading.
- The query, selected source, and list position survive article navigation and Back. Small saved state also restores them after process recreation, then safely reruns the query.

Search never exposes known desktop-only or unknown source keys as fake book results. Results whose exact article, question, PDF, calculator, image, or database row is missing are rejected before display.

### Read articles and books

AMBOSS, UpToDate, UWorld Library, drug monographs, disease pages, and other HTML surfaces use a common phone reader contract:

- semantic `h1`–`h6` headings and recognized source/ARIA headings receive stable anchors;
- compact phones open the outline and tools in sheets, while expanded layouts can keep the outline beside the article;
- headings, paragraphs, lists, callouts, links, figures, captions, and tables have distinct readable styling instead of uniform capitalized text;
- wide tables scroll horizontally without forcing the whole article off-screen;
- images fit the screen and can open through the local image route where supported;
- internal topic, image, calculator, and concept links are routed to installed native destinations; unsafe or unknown routes are not silently treated as books;
- reader text size combines the in-app 80–150% preference with Android system font scale, with a safe final bound;
- article scroll position is saved per source and document;
- the reader header supports long titles without crowding Back, outline, related-content, and tool actions.
- while an article is open, global navigation and large source tabs yield to a stable compact title/section strip with Back and Tools; contextual tools appear over the article without resizing its WebView;
- UpToDate major sections, lead-in subheadings, paragraph bullets, and nested pointers are normalized from their source-specific markup into distinct phone hierarchy without altering clinical text;
- UpToDate Reader tools exposes the topic's installed tables, pictures, and diagnostic images in a grouped **Graphics (N)** sheet; wide tables get a labeled horizontal region and sticky headers, while full-resolution pictures and algorithms open in a native pinch/zoom viewer with a gesture-safe caption and attribution footer.

The source switcher searches the same topic in other installed readers. An exact match opens directly; a rough match presents candidates; a miss offers a focused search. This avoids retyping a topic when moving among UpToDate, AMBOSS, UWorld Library, and Drugs.

PDF books use AndroidX PDF for rendering, selection, copy, page control, and search highlighting. An open PDF hides global navigation while retaining its reader tools; closing it restores navigation. Fullscreen remains a separate option. Pdfium is retained only to read embedded outlines when a book is not covered by the chapter index.

### Use calculators

The calculator library combines built-in native tools with installed MDCalc and Lexicomp catalog content.

- Native calculators keep browse cards compact and move long descriptions into detail. Results show the value and risk band plus dedicated Interpretation, About, Clinical implications, Next considerations, How calculated, Limitations, and References sections when supported by the validated definition.
- Imported MDCalc entries are executable only when the local definition contains supported fields and a validated formula. Input and runtime failures downgrade the entry to reference-only instead of displaying a clinical result.
- Lexicomp catalog entries remain clearly labeled reference-only unless a native executable implementation exists.
- UpToDate calculator links open a native calculator only on an exact stable local title match. Otherwise the original local UpToDate topic remains available. Topics explicitly identified as calculators can run their original self-contained local scripts; ordinary articles do not run embedded scripts. Missing or external calculator runtimes remain visibly reference-only with disabled inputs.
- Calculator detail selection is saved and system Back closes detail before leaving the calculator screen.

Calculator output is clinical reference material, not an independent prescribing or treatment decision. Unsupported formulas are not promoted to validated tools.

### Read drugs and calculate a supported dose

Drug search opens a single assembled monograph with quick information, black-box warning, ordered semantic sections, outline navigation, links, images, and related-topic tools. Horizontal title carousels are not the primary monograph navigation.

The selected-drug tools include dose, renal, and hepatic context. The dose engine is deliberately fail-closed:

- it requires one exact indication, route, and source-specific local rule, plus a patient population when the source rules are population-specific;
- weight is required for weight-based rules;
- enabled renal or hepatic context requires the corresponding CrCl or Child-Pugh input;
- only supported units and finite positive source values are accepted;
- per-dose, per-day, and weight-based ceilings are applied when present;
- ambiguous, malformed, unsupported, or stale requests produce clarification/error text and no copyable prescription;
- an asynchronous result is shown or copied only if it still belongs to the current inputs.

Always verify every dose against the complete prescribing information, the current patient, institutional policy, and appropriate specialist/pharmacy guidance. CrCl or Child-Pugh class alone does not determine a drug dose.

### Run ACLS tools

The ACLS section includes algorithm maps, walk-throughs, provider-manual PDFs, adult and pediatric code sessions, timers, cycle/rhythm prompts, medication and shock logging, metronome, event review/export, and guarded navigation around an active code.

Voice logging is fail-closed. A final top recognition hypothesis must begin with the wake verb `log` or `record`, followed by a supported exact command such as `log epinephrine`, `record shock`, or `record nonshockable rhythm`. Ambient speech, partial hypotheses, unsupported phrases, and command substrings without the wake verb do not create clinical events. Offline recognition is requested, but availability depends on the device speech recognizer.

The ongoing ACLS notification and device posture are composition-owned. They operate only while the visible code screen composition is active and permission/channel state allows them. This is not a foreground service and does not claim background survival; leaving or pausing the code screen stops the notification, audible reminders, voice logging, and metronome until the code is resumed.

### Adaptive navigation and Back behavior

- Width below 600 dp: bottom navigation and compact reader/tool sheets.
- Width 600 dp and above: navigation rail.
- Width 840 dp and above: centered, width-capped content and expanded reader structure.
- Landscape is supported.
- Primary destinations are Home, Search, Qbank, Clinical, and More. Calculators remain available from Home and More.
- An active question block hides global navigation; expanded windows can keep the question navigator and reference search beside the question.
- Controls are designed for at least 48 dp touch targets where crowded toolbars previously used smaller actions.
- Back closes the most local state first: calculator detail, library/PDF detail, article tools or reader state, then the destination. Active Qbank blocks offer Continue, Save and leave, or End; an active ACLS code retains its explicit leave guard.

### Study and connect to a laptop

Qbank discovers installed UWorld, AMBOSS, ABIM, NBME, and CMS banks. Build a random block from selected subjects/systems and All, Unanswered, Incorrect, or Marked questions. Choose a count or all matching questions; there is no fixed 40-question cap. Tutor and timed sessions keep submitted answers, drafts, marks, elapsed time, and current question in local history. Creating a block does not mark its questions as solved.

On the desktop, open Settings → Android connection and create a pairing code. On the same private Wi-Fi, open Laptop connection from Home or More on the phone. Paste the code, confirm the displayed account, and tap Pair phone. Check connection verifies the secure link on TCP 8043. Progress stays on each device. To allow this connection on Windows, run `.\app\Set-MedOSNetworkAccess.ps1 -Mode companion` on the host and approve the Windows prompt. The rule admits devices on the Private profile and local subnet.

## Install and load data

Set the Android SDK ADB path, confirm the device serial, and update without uninstalling:

```powershell
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
& $adb devices -l
$device = '<device-serial>'
& $adb -s $device install -r D:\MedOS\MedOS.apk
```

For a full USB data load:

```powershell
pwsh D:\MedOS\phone\tools\pack_phone.ps1 -Mode adb -Device $device
```

For an on-device import, build or obtain a ZIP whose entries begin with `data/`, copy it to the phone, and choose **Import data (.zip)** in the app. The importer:

- rejects archives without a `data/` root;
- guards against ZIP path traversal;
- replaces only top-level groups carried by the ZIP, so a `data/drugs/` update does not erase QBank or books;
- closes SQLite handles and invalidates search/calculator caches before and after mutation, including partial failure.

An import is group replacement, not a transactional merge. Keep a backup and enough free space; a failed extraction may leave the carried group partially updated, but stale open database handles will not be reused.

## On-device data layout

The preferred root is:

```text
/sdcard/Android/data/com.example.myapplication/files/data/
```

The app uses Android's external-files directory and its internal `files/data/` fallback. The usual `/sdcard` and `/storage/emulated/0` paths refer to the same external pack. Keep each source together under one root; do not split a database from its media casually.

| Relative path | Reader-owned artifacts |
|---|---|
| `amboss/` | `amboss.db` or `amboss-2025.db`, including `Docs(id,title,doc)` and optional TOC/media |
| `uptodate/` | `unidex.en.sqlite`; `utd_content.db` or `utdasset_decrypted.sqlite`, or encrypted `utdasset.sqlite`; optional `utdtoc.db` and graphics index/media |
| `uworld-library/` | one local `.db` with `Docs(id,title,doc)` and optional TOC, plus its `Images/` content |
| `qbank/<key>/` | the bank's `.db` and `media/` or `media-E/`; IDs are routed as `<key>:<question-id>` |
| `drugs/` | `drug_reference.sqlite`; reader tables include `drug_quick_info` and `drug_sections`; executable dosing additionally uses structured indication/rule/ceiling tables |
| `firstaid/` | `firstaid_index.sqlite`; every region's `book_id` must resolve to the matching PDF below an allowed data root |
| `library/` | `books/**/*.pdf` and optional `book_chapter_index.sqlite`; chapter rows resolve by exact relative book ID, not filename alone |
| `cliniccons/` | `cliniccons_disease_reference.sqlite` and `img/` algorithm images |
| `search/` | optional `global_search.sqlite` accelerator, suggestions, and correction evidence; never the authority that content is installed |
| `lexi/calc/` | optional `calc.sqlite` reference catalog |
| `calculators/` or `WSA/mdcalc-live/catalog/` | optional compact MDCalc JSON catalog/definitions |
| `glossary/`, `reference/`, `umls/`, `concepts/` | definitions, reference lookup, UMLS-lite, and related-content indexes |
| `acls/` | provider manuals and optional `img/` algorithm posters |

Database schemas are owned by the desktop builder/import pipeline, not migrated by the phone at runtime. The Android app opens content databases read-only and validates the columns required by the destination reader. A search schema that can return a title but cannot open the destination is treated as stale and does not emit a tappable result.

## Updating content safely

Rebuild the complete desktop FTS5 index after source content changes, then derive the Android FTS4 accelerator. The phone artifact keeps every desktop search row but stores source ownership on completions so Android can filter it against the currently installed readers:

```powershell
python D:\MedOS\app\backend\scripts\build_global_search_index.py
python D:\MedOS\phone\tools\build_phone_search_index.py `
  --input D:\MedOS\data\global_search.sqlite `
  --output D:\MedOS\data\search\global_search.sqlite
python -m unittest phone.tools.test_build_phone_search_index -v
```

Do not replace the desktop database with the phone database: desktop ranking uses FTS5/BM25, while Android framework SQLite uses the separately generated FTS4 artifact. The generated SQL is an accelerator, not installation authority; Android still requires an installed, routable, exact reader target before showing a result or suggestion.

The current generated phone artifact contains 156,256 desktop search entries, 152,839 source-owned suggestions, and 28,740 abbreviation rows. Imports, downloads, and offloads invalidate the five-second installed snapshot, exact-route cache, correction lexicon, and background-preparation generation so the active source set follows the files actually present on the device.

To build a ZIP or push the full data tree:

```powershell
pwsh D:\MedOS\phone\tools\pack_phone.ps1 -DryRun
pwsh D:\MedOS\phone\tools\pack_phone.ps1 -Mode zip -Out F:\MedOS-ReleaseWork\android\medos-phone-data.zip
```

For a targeted update, preserve the same relative path. Close the destination reader first, push the new artifact, then relaunch the app. Prefer the in-app importer because it performs handle/cache invalidation around the mutation. Content Manager offload and book download paths also invalidate handles and derived search/catalog state.

See the architecture guide before adding a new source or changing a schema. At minimum, update the desktop builder, `DatabaseManager`, the source registry, the local search gateway, exact route validation, the destination reader, and fixtures together.

## Build and test

From `D:\MedOS\phone`:

```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'

# Full JVM suite
.\gradlew.bat :app:testDebugUnitTest --no-daemon

# Re-run every JVM test/task instead of accepting cached outputs
.\gradlew.bat :app:testDebugUnitTest --rerun-tasks --no-daemon

# Compile device/Compose/SQLite instrumentation tests
.\gradlew.bat :app:compileDebugAndroidTestKotlin --no-daemon

# Debug APK
.\gradlew.bat :app:assembleDebug --no-daemon

# Run instrumentation only when `adb devices -l` shows an authorized device
.\gradlew.bat :app:connectedDebugAndroidTest --no-daemon

# Release; signed only when local keystore.properties is configured
.\gradlew.bat :app:assembleRelease --no-daemon
```

Useful focused JVM example:

```powershell
.\gradlew.bat :app:testDebugUnitTest `
  --tests com.example.myapplication.data.SearchServiceTest `
  --tests com.example.myapplication.data.FirstAidRepositoryTest `
  --no-daemon
```

Default Gradle output is under `phone/app/build/`. On this laptop, use the build-directory override in `F:\MedOS-ReleaseWork` for builds and caches; final packages belong in `F:\MedOS-Final-Releases`. Installation is an explicit signed `adb install -r` step, not part of `assembleDebug`.

## Architecture map

| Area | Primary files |
|---|---|
| App navigation and saved destination/search state | `MainActivity.kt`, `ui/SearchUiState.kt` |
| Search contracts, availability, ranking, layered retrieval | `data/SearchContracts.kt`, `SearchSourceRegistry.kt`, `SearchRanking.kt`, `SearchService.kt` |
| Direct installed-artifact fallback | `data/LocalArtifactSearchBackend.kt`, `AndroidLocalArtifactGateway.kt` |
| Database discovery and refresh lifecycle | `data/DatabaseManager.kt`, `DataImporter.kt`, `ContentManager.kt` |
| Shared article semantics and WebView | `data/ArticleHtmlProcessor.kt`, `ui/MedOSWebView.kt`, `ui/ReaderChrome.kt` |
| Cross-reader topic matching | `data/TopicResolver.kt`, `ui/ReaderChrome.kt` |
| Calculators | `data/CalculatorRegistry.kt`, `CalculatorCatalogRepository.kt`, `MdCalcDefinitionParser.kt`, `MdCalcFormulaEngine.kt`, `ClinicalToolEvaluator.kt`, `ui/CalculatorsScreen.kt` |
| Drugs and dosing | `ui/DrugsScreen.kt`, `data/DoseEngine.kt`, `ArticleHtmlProcessor.kt` |
| First Aid | `data/FirstAidRepository.kt`, `ui/FirstAidScreen.kt` |
| ACLS | `data/AclsEngine.kt`, `AclsStore.kt`, `AclsVoiceLogger.kt`, `AclsCodePosture.kt`, `ui/AclsCodeScreen.kt` |

## Historical 1.1.2 verification

Release candidate observed on 2026-08-10:

- Source commit: `544dab9` (`release(android): prepare 1.1.2 search update`)
- Version: `1.1.2` (`versionCode 4`), application ID `com.example.myapplication`
- APK paths: `D:\MedOS\MedOS.apk`, `D:\MedOS\MedOS-1.1.2.apk`, and `phone/app/build/outputs/apk/release/app-release.apk`
- APK size: `73,509,411` bytes
- SHA-256: `C058FE830CE5DFA0009CC29366854A9E42EA884D2E6A46196AD59BE1D62ABDB6`
- Signature: APK Signature Scheme v2, one signer; certificate SHA-256 `DE04AC5E4CB531E223431ACABEE2A77CD48DCC93A9C465F8F58A5A07E76DD6F1`
- JVM tests: `404/404` passed across 34 suites in a forced no-cache run, with no failures, errors, or skips
- Lint: passed with 0 errors; Android-test compilation, debug/test assembly, and forced no-cache release assembly passed
- Connected instrumentation: 81 tests ran on the API 36 `medos_api36_test` emulator with 0 failures/errors and one expected offline-fixture smoke skip. The separate complete-index performance gate passed 3/3: after background preparation, observed AMBOSS search was 21 ms and First Aid search was 361 ms.
- Search data pack: `D:\MedOS\MedOS-search-1.1.2.zip`, `153,407,650` bytes, SHA-256 `F4630C31976AE6456A4AFA877E7FD06DD9D7F157231A2339F24000985487177A`; it contains `data/search/global_search.sqlite` with all 156,256 desktop entries.
- Release installation: the signed APK installed and launched on the clean API 36 emulator and reported `1.1.2` / code `4`. No physical device was visible to ADB at final handoff, so no physical-phone data was altered and the update install remains pending.
