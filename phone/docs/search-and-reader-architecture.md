# Search and reader architecture

This guide is the maintenance contract for MedOS Android `1.1.2`. It explains how installed data becomes a searchable, routable result and then a readable phone document. It is intentionally stricter than the desktop data model: a title is not useful on Android unless its exact destination can open.

## Design invariants

1. Content is offline and local. Android readers do not call the desktop API.
2. `global_search.sqlite` is an optional accelerator, not proof that a source or row is installed.
3. Search emits only installed, routable results whose concrete artifact satisfies the destination reader contract.
4. Work per query is bounded by source, page, candidate, file-depth, and discovered-bank limits.
5. A broken source is isolated. Healthy source results remain visible with a partial warning.
6. Unknown or desktop-only sources have no default route.
7. Reader semantics are derived once and shared by the visible outline and rendered HTML.
8. Clinical calculations fail closed. Missing context, unsupported formulas/units, stale asynchronous output, or ambiguous rules never become a copyable result.
9. Imports, downloads, and offloads close database handles and invalidate data-derived caches.

## Search request lifecycle

```text
SearchScreen
  -> background SearchGateway.prepare for installed snapshot/index warm-up
  -> SearchUiState generation
       -> 80 ms installed-source typeahead
       -> 180 ms ranked search
  -> SearchGateway
  -> installed SearchSourceRegistry set
  -> SearchRequest(query, sources, ALL or SOURCE)
  -> SearchCoordinator strict all-token pass
       -> LayeredSearchBackend
            -> paged global index + exact artifact validator
            -> bounded AndroidLocalArtifactGateway fallback
  -> empty source only: bounded relaxed any-token retry
  -> central SearchRanking
  -> SearchResponse.flat + totals + diagnostics + opt-in correction
  -> cards rendered in flat order
```

### UI ownership

`SearchUiState` is created once above destination `AnimatedContent` in `MainActivity.kt`. It owns:

- query;
- selected source;
- installed-source snapshot and totals;
- phase, suggestions, definition, response, and diagnostics;
- lazy-list index and pixel offset;
- a monotonically increasing request generation.

An empty or normalized one-character query becomes `Idle` synchronously. It does not start query disk work or show a spinner. Installed-source typeahead begins after 80 ms; definition lookup and ranked retrieval begin after 180 ms. `SearchGateway.prepare` warms the immutable installed snapshot, compatible global index, and exact First Aid PDF/index path on the IO dispatcher before the user needs them. Every completion is applied only when its generation still matches, so a late SQLite result cannot overwrite a newer query.

The saver persists only query, source, list index, and offset. Live response objects remain in the hoisted state while an article is open. Process recreation restores the small state and reruns the query rather than serializing database-derived objects.

### Installed-source ownership

`SearchSourceRegistry.kt` is the canonical mapping among:

- desktop/global-index keys;
- the Android `SearchSource`;
- the destination route;
- priority class;
- required installed artifacts;
- exact per-result capability rules.

Do not add a generic fallback from an unknown key to Books. If a source cannot route on Android, declare it unroutable. Source chips come from this registry's installed set, not from whichever source happened to return a row.

### Retrieval layers

`GlobalIndexSearchBackend` first accepts an exact title or a specific multi-token title prefix from the indexed `title_norm` range. Otherwise it pages through FTS body results. It performs exact artifact validation inside the pager transform. This placement matters: stale rows may occupy an entire early page, so filtering only after collection can hide valid deeper rows.

`LayeredSearchBackend` uses a nonempty valid global result when available. It queries the local artifact when the global layer is empty or fails. If the global layer executed successfully but had no result and the optional local reader is malformed, the empty global response remains a healthy no-hit. If both relevant layers fail, the coordinator records a per-source diagnostic.

First Aid is intentionally unsupported by the generated global layer and always goes through its PDF-validating repository. The global branch fails explicitly for First Aid so an index/PDF/query failure cannot be masked as a healthy empty result.

`SearchCoordinator` first requires all normalized tokens. Only a source with no strict hits receives one relaxed any-token retry. The retry is still bounded. First Aid passes the same match mode through both FTS and LIKE queries; edition filtering remains independently required.

### Ranking and result behavior

All global and local candidates are converted to the same `SearchCandidate` model. `SearchRanking` evaluates title, body, metadata, source/kind priority, curated weight, BM25 evidence, and stable source order. The UI does not regroup or locally re-sort `SearchResponse.flat`.

Suggestions are top-level `SearchSuggestion` values owned by an installed source. Exact abbreviation planning reads only `abbr_suggestions`; it never invokes broad term completion as a precondition for ranked search. Definitions are displayed separately. Query correction is visible and opt-in. Partial diagnostics do not erase results. Error state requires no results and failure of every requested installed source.

## Local source contracts

The table below is both a routing contract and a stale-schema checklist. Optional columns can enrich search, but required destination columns must exist before a tappable result is emitted.

| Source | Local retrieval and route proof |
|---|---|
| AMBOSS | `amboss/amboss.db` or `amboss-2025.db`; `Docs(id,title,doc)` with a nonempty `doc`. TOC rows join back to a payload-bearing Docs row. |
| UpToDate | `unidex.en.sqlite` provides `topic(topic_id,title)` or `topics`; the exact ID must also exist in decrypted `topic_content(id,content)` or encrypted `topic_asset(id,...)`. |
| Drugs | `drug_quick_info(drug_id,generic_name,brand_names,drug_class,bbw_snippet)` and `drug_sections(drug_id,section_key,content_html,content_text)` must satisfy the monograph reader. Aliases/search text/dose snippets enrich retrieval. |
| QBank | Every discovered `qbank/<key>/` containing a `.db` is isolated and queried independently. A result ID is `<key>:<question-id>` and validation opens that exact bank; unknown keys never reuse Step 2. |
| Books | Installed PDFs are bounded to allowed book roots. Chapter enrichment requires `books(id,title)` and `headings(book_id,title,page,depth,position)`. `books.id` resolves to an exact normalized relative PDF path, not a basename. |
| First Aid | Canonical `firstaid_regions` or supported legacy heading schema plus the exact safe relative `book_id` PDF. Edition, coordinates, page bounds, and PDF readability are validated by `FirstAidRepository`. |
| UWorld Library | One DB under `uworld-library/`; `Docs(id,title,doc)` with nonempty payload. TOC rows must join to Docs. Images remain source-local. |
| Calculators | Built-in registry entries are installed by definition. Optional MDCalc compact JSON and Lexi `calc.sqlite` add catalog rows. Exact native IDs or installed catalog IDs are required. |
| Diseases | `diseases(document_id,disease_name,content_preview,clinical_synthesis_json,treatment_pearls_json)` and `disease_algorithms(disease_document_id,images_json,match_score)` match `DiseaseRepository`. Image results additionally require the exact local image. |

The local gateway does not fake image or article-body coverage. It returns only evidence available in the installed artifact and then lets central ranking operate on the bounded candidate set.

## Data roots and schema ownership

`DatabaseManager` probes, in order, app-specific external data, the two canonical emulated-storage spellings, and internal app data:

```text
<externalFilesDir>/data
/sdcard/Android/data/com.example.myapplication/files/data
/storage/emulated/0/Android/data/com.example.myapplication/files/data
<filesDir>/data
```

The desktop builder/import pipeline owns content schema and versioning. Android opens these databases read-only; it does not alter an old schema into a new one. Important builder owners include:

| Artifact | Builder/owner |
|---|---|
| `global_search.sqlite` | `app/backend/scripts/build_global_search_index.py` |
| `book_chapter_index.sqlite` | `app/backend/scripts/build_book_chapter_index.py` |
| `drug_reference.sqlite` base | `app/backend/scripts/build_drug_reference.py` |
| structured drug indications/rules | `app/backend/scripts/extract_clinical_structured.py`, with `build_epocrates_dosing.py` for that source |
| First Aid region/FTS index | `app/backend/scripts/firstaid/build_firstaid_index.py` |
| Clinic Consult disease reference | desktop Clinic Consult extraction/build pipeline; preserve the schema consumed by `DiseaseRepository.kt` |

When a schema changes, update the builder, Android reader, local search guard, exact validator, fixtures, and documentation in the same change. A permissive search query over fewer columns is not sufficient if the destination reader still selects more columns unconditionally.

## Import, replacement, and cache lifecycle

SQLite can keep reading the old inode after a file is replaced. The lifecycle is therefore:

```text
invalidateArtifactState()
  -> close every cached SQLiteDatabase
  -> clear the data-derived correction lexicon
  -> clear imported calculator catalog cache
mutate carried data groups
invalidateArtifactState() again
```

`DataImporter` performs this before deletion and after success or partial failure. ZIP entries must be rooted at `data/`; only carried top-level groups are replaced, and canonical-path checks block ZIP traversal.

`ContentManager.delete` invalidates around offload. Book downloads use a `.part` file. If replacement deletes an old target but rename fails, that still counts as an artifact mutation: the partial is cleaned and caches are invalidated even though the download returns false.

A raw ADB push cannot notify a running process. After direct replacement, force-stop/relaunch the application before validating:

```powershell
& $adb -s $device shell am force-stop com.example.myapplication
& $adb -s $device shell monkey -p com.example.myapplication 1
```

## Reader pipeline

```text
source repository / database row
  -> source HTML assembly
  -> ArticleHtmlProcessor.prepare
       -> semantic/pseudo-heading recognition
       -> UpToDate heading-level and lead-paragraph classification
       -> stable unique IDs and ArticleOutlineItem list
  -> ReaderChrome
       -> compact sheets or expanded outline
       -> installed-source topic switcher and tools
  -> MedOSWebView
       -> phone CSS, safe local routing, table/image behavior
       -> text zoom × system font scale
       -> per-document scroll restore
```

### Heading and outline rules

`ArticleHtmlProcessor` recognizes real `h1`–`h6`, supported source heading classes, and ARIA heading semantics. Existing valid IDs are preserved; generated slugs are stable and duplicates receive suffixes. UpToDate `headingAnchor` paragraphs are classified as either section headings or heading-plus-body lead paragraphs from their nested `h1`–`h6` span and ARIA level. The nested span owns accessibility semantics when body text follows, preventing TalkBack from announcing the whole paragraph as a heading. Clinical paragraph text is preserved.

The outline and the HTML anchor must come from the same preparation pass. Never create a Compose-only heading list that points to IDs absent from the rendered document.

Drug monographs are assembled from ordered sections into one document with semantic headings. Since local databases are content rather than executable code, drug HTML is sanitized: executable elements, unsafe attributes/protocols, and unsafe image routes are removed while supported structural/table/image/link markup is retained.

### WebView and presentation rules

`MedOSWebView` supplies theme-aware typography and distinct hierarchy, normalizes source desktop widths, allows only wide table containers to scroll horizontally, and constrains images to the viewport. UpToDate paragraph bullets receive bounded level-specific indentation; section headings receive dividers; lead headings become block labels; standalone source dash marks are suppressed visually. Tables become keyboard/accessibility-labeled regions with sticky headers and an overflow hint, and figures use bounded `object-fit: contain` sizing plus readable captions. Link interception handles known MedOS topic/image/resource routes. Reader font size is:

```text
clamp(user reader zoom 80..150 × Android fontScale, 50..300)
```

Scroll storage uses `ReaderPositionKey(source, documentId)` to avoid collisions among readers with the same numeric ID.

UpToDate topic parsing also retains `relatedGraphics`. `UtdScreen` exposes them only from Reader tools as a grouped `Graphics (N)` sheet, keeping compact article chrome to one row. Selecting an item decrypts the exact local `graphic_asset` row and opens its table or image in the shared full-screen reader. Missing or corrupt assets remain unavailable rather than routing to the network.

### Cross-source topic switching

`TopicResolver` and `ReaderChrome` derive a topic identity from the current source, ID, and title, then search only installed reader sources. Resolution may:

- open one strong match directly;
- show multiple plausible candidates;
- report a miss and offer a source-focused query.

Do not route a rough title guess automatically when multiple candidates are plausible. Do not display switches to databases that are absent.

## Calculator and dosing boundaries

`CalculatorRegistry` owns native executable calculators. `CalculatorCatalogRepository` adds installed external catalog entries and classifies each as validated executable, reference, or unavailable. `MdCalcDefinitionParser` and `MdCalcFormulaEngine` support only the local definition/formula subset they validate. Runtime failure must call `effectiveStatus` and fall back to reference content.

An UpToDate calculator link is upgraded to a native calculator only when its local title exactly matches a registered native tool. Otherwise the link remains an UpToDate topic. This prevents an unrelated similarly named calculator from receiving patient inputs.

`DoseEngine` requires a single exact indication/route/population rule and explicit patient context. It validates units, dose form, positive finite values, integral frequency, adjustment factors, and all supported ceilings. Only `DoseResolution.Exact` exposes `prescriptionOrNull`; every other resolution is noncopyable. `DoseResolutionUiState` generation-checks asynchronous work against all raw input fields.

## Adaptive shell and state ownership

`MainActivity.kt` owns the saved destination, reader targets, and one hoisted search state. Below 600 dp it renders bottom navigation; at 600 dp it uses a rail; at 840 dp it enables expanded centered content. Reader chrome chooses compact sheets versus expanded outline from the layout slot it receives.

Local Back precedence belongs to each feature state before root navigation:

- Library closes PDF/detail state before leaving Library.
- Calculators close selected detail before leaving Calculators.
- Reader sheets/dialogs dismiss before the destination changes.
- ACLS active-code navigation remains guarded.

When adding a detail surface, define and test its Back precedence rather than relying only on root destination history.

## Adding or updating a searchable source

Use this order:

1. Define the desktop artifact and schema owner. Produce stable IDs and a deterministic relative layout.
2. Add exact file discovery to `DatabaseManager`; do not map arbitrary keys to an existing database.
3. Add or update `SearchSourceRegistry` with index keys, route, installed-artifact groups, and per-result capability rules. Unknown keys remain unroutable.
4. Implement a bounded reader in `AndroidLocalArtifactGateway`. Validate the destination reader's complete required schema before emitting rows.
5. Add exact row/file validation for generated-index candidates. Put validation inside global paging so stale pages can be skipped.
6. Convert local rows to `SearchCandidate` and let central ranking order them. Do not create a UI-only ranking path.
7. Implement the destination reader and deep-link ID grammar.
8. Update `build_global_search_index.py` only as an accelerator. Search must still behave honestly when it is absent or stale.
9. Invalidate handles and caches after pack/import/download changes.
10. Add pure JVM tests for contracts/ranking/failure isolation and Android SQLite fixtures for paths, schemas, stale rows, and exact routes.

For an existing source update, treat a renamed column, ID grammar, or media location as a cross-layer change. Search and reader changes that land separately can create dead results.

## File map

| Responsibility | Files |
|---|---|
| Search model/API | `data/SearchContracts.kt`, `data/Models.kt` |
| Normalization/suggestions | `data/MedicalQueryNormalizer.kt`, `data/SearchSuggestions.kt` |
| Availability and routes | `data/SearchSourceRegistry.kt` |
| Bounded retrieval/ranking/coordinator | `data/SearchRanking.kt`, `data/SearchService.kt` |
| Local installed fallback | `data/LocalArtifactSearchBackend.kt`, `data/AndroidLocalArtifactGateway.kt` |
| Search UI state/rendering | `ui/SearchUiState.kt`, `ui/SearchScreen.kt`, `MainActivity.kt` |
| Database/cache lifecycle | `data/DatabaseManager.kt`, `data/DataImporter.kt`, `data/ContentManager.kt` |
| Article semantics | `data/ArticleHtmlProcessor.kt`, `data/ArticleOutline.kt` |
| Shared reader UI | `ui/ReaderChrome.kt`, `ui/MedOSWebView.kt` |
| Reader coordination/topic switch | `data/ReaderLoadCoordinator.kt`, `data/TopicResolver.kt`, `data/ReaderPrefs.kt` |
| Source readers | `ui/AmbossScreen.kt`, `UtdScreen.kt`, `UworldLibraryScreen.kt`, `DrugsScreen.kt`, `DiseaseScreen.kt`, `FirstAidScreen.kt`, `LibraryScreen.kt` |
| Calculator execution | `data/CalculatorRegistry.kt`, `CalculatorCatalogRepository.kt`, `ClinicalToolEvaluator.kt`, `MdCalcDefinitionParser.kt`, `MdCalcFormulaEngine.kt` |
| Drug calculation | `data/DoseEngine.kt`, `ui/DrugsScreen.kt` |
| ACLS runtime | `data/AclsEngine.kt`, `AclsStore.kt`, `AclsVoiceLogger.kt`, `AclsCodePosture.kt`, `ui/AclsCodeScreen.kt` |

## Verification commands

No Gradle command is run as part of documentation-only maintenance. When production code or data contracts change, use fresh evidence:

```powershell
cd D:\MedOS\phone
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'

.\gradlew.bat :app:testDebugUnitTest --rerun-tasks --no-daemon
.\gradlew.bat :app:compileDebugAndroidTestKotlin --no-daemon
.\gradlew.bat :app:assembleDebug --no-daemon

$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
& $adb devices -l
# Only with an authorized device:
.\gradlew.bat :app:connectedDebugAndroidTest --no-daemon
```

Relevant fixtures include `SearchServiceTest`, `SearchRankingTest`, `SearchSourceRegistryTest`, `SearchUiStateTest`, `SearchScreenTest`, `SearchServiceLocalFallbackAndroidTest`, `DataImporterRefreshTest`, `ArticleHtmlProcessorTest`, `DrugDocumentAssemblerTest`, `FirstAidRepositoryTest`, `ReaderTextZoomTest`, adaptive Back/accessibility tests, calculator tests, dose tests, and ACLS safety tests.
