# Reader, Calculator, and Search Consolidation Implementation Plan

> Execute test-first. Preserve the physical installation, application ID, signing identity, and data roots.

## 1. Reader chrome regression contracts

- Add a pure `ReaderChromeVisibilityReducer` test for top, downward-collapse threshold, jitter, upward restore, and document reset.
- Update adaptive Compose tests to require one compact action rail, 48 dp Outline/Tools/source targets, short source labels, and absence of the former secondary row.
- Run the focused tests and record the expected RED.

## 2. Implement compact scroll-aware reader chrome

- Rebuild compact `ReaderChrome` as one rail and integrate `ReaderSourceSwitcher(compact = true)`.
- Change `UTD` to `UT`, retain full semantic labels, and move title/source/fullscreen details into Reader tools.
- Expose a visibility callback from `PersistedReaderWebView` and `MedOSWebView` using the pure reducer.
- Wire UpToDate, AMBOSS, UWorld Library, and Drugs readers; pin chrome while find is open.
- Run focused JVM and Compose compilation/tests to GREEN.

## 3. Calculator card and result RED contracts

- Add pure tests for compact card line policy.
- Add evaluator tests for ANC bands, FRACTURE scoring/bands and corrected point contributions, RCRI bands, generic breakdown, suggested actions, limitations, and references.
- Add Compose assertions that the three named cards remain bounded at 320 dp/1.6x and that rich result sections render.
- Run focused tests and record the expected RED.

## 4. Implement calculator consolidation

- Introduce a keyed native clinical-guidance registry that enriches `ClinicalResult` without altering unrelated formulas.
- Correct FRACTURE age/arms point options and add authoritative references/explanation for the three named tools.
- Populate generic visible-input breakdown and render `suggestedActions`.
- Use band colors safely and tighten adaptive result/list-card layout.
- Run focused calculator unit and Compose tests to GREEN.

## 5. Search and First Aid RED contracts

- Add tests proving one installed-source snapshot is reused across one UI load.
- Add a bounded-runner test proving selected sources can execute concurrently while deterministic output/failure isolation remains intact.
- Add state tests proving core results can complete before optional enrichment and stale enrichment is ignored.
- Add First Aid tests for strict success (no retry), strict empty -> bounded relaxed retry, relaxed diagnostics, and missing-artifact failure preservation.
- Run focused tests and record the expected RED.

## 6. Implement faster search and resilient First Aid

- Add installed-snapshot-aware SearchService overloads used by `DeviceSearchGateway`.
- Split Search UI core loading from optional enrichment and use interruptible IO from Compose.
- Add bounded concurrent selected-source retrieval to the Android SearchCoordinator wiring.
- Add dedicated First Aid strict-to-relaxed fallback and visible broader-match notice.
- Run focused JVM/AndroidTest compilation and fixture tests to GREEN.

## 7. Full verification and physical-device validation

- Run full forced JVM unit tests and count XML results.
- Run lint, `compileDebugAndroidTestKotlin`, `assembleDebug`, and `assembleRelease` with fresh outputs.
- Verify version metadata, package ID, signer, APK size, and SHA-256.
- Recheck ADB. If available, install in place with `adb install -r`, confirm package data survives, and smoke readers/calculators/search/First Aid without data-mutating fixtures.
- Capture device logs/screenshots for failures only; fix test-first and repeat focused/full gates as needed.

## 8. Documentation and APK publication

- Update phone user/testing/architecture docs for compact reader chrome, enriched calculator output, search execution, and First Aid fallback.
- Publish the verified release APK to `D:\MedOS\MedOS.apk` only after signer/package/version checks pass.
- Commit only scoped Android/docs/APK files, leaving unrelated workspace changes untouched.

