# Reader, Calculator, and Search Consolidation Design

Date: 2026-08-10

## Problem statement

On compact phones, article chrome consumes too much of the viewport and stays visible while the user reads. Native calculator cards do not measure predictably with long titles, and their result model is capable of rich clinical output but is populated mostly with a number. Search repeats installation probes and searches sources serially, so useful results arrive late. Dedicated First Aid search also stops after a strict all-token query, which can report no matches even when relevant installed headings exist.

## Product goals

- Give the article itself most of the phone screen while keeping Back, source switching, outline, and tools reachable with accessible touch targets.
- Make calculator cards stable at compact widths and large font scales.
- Turn a calculator result into a structured clinical explanation: meaning, implications, next considerations, input breakdown, limitations, and references.
- Correct the known FRACTURE Index scoring defects without silently changing unrelated formulas.
- Show search results sooner, cancel stale work, and avoid repeated storage scans during one query.
- Let installed First Aid return a clinically useful relaxed match when strict multi-token matching is empty.

## Non-goals and safety boundaries

- Do not copy MDCalc prose, proprietary content, or scraped web calculators. Native guidance is independently written from primary or authoritative sources.
- Do not claim a calculator replaces clinician assessment, local policy, or validated disease-specific tools.
- Do not add network dependencies to article switching, search, or calculators.
- Do not change the package ID, signing identity, or installed data layout.
- Do not clear, overwrite, or re-import the physical phone's data.

## Reader design

### Compact layout

The current two-row title/action block plus a separate FilterChip source row is replaced by one 48 dp action rail:

1. Back action, when available.
2. A horizontally bounded installed-source switcher using short visual labels: `UT`, `AB`, `UW`, and `Rx`. The current source is omitted because opening it again has no action; accessibility semantics expose the full destination name.
3. Outline action.
4. Reader tools action.
5. A 2 dp reading-progress line.

The article's own accessible `h1` remains the visible title. The full article title and source remain available in the tools sheet and accessibility descriptions. Fullscreen, find-in-article, text size, related content, and drug-only tools remain in the tools sheet.

### Scroll-aware visibility

A pure hysteresis reducer consumes WebView scroll positions. At the top the rail is visible. A meaningful downward movement after leaving the top collapses it; upward movement or returning near the top restores it. Find-in-article pins the rail visible. Changes are emitted only when visibility changes, so ordinary pixel scrolling does not recompose the article.

Expanded layouts retain the title and persistent outline pane, but source switching is integrated into the same top chrome instead of receiving an extra full-width row.

### Accessibility and adaptive behavior

- Every action keeps a minimum 48 dp target even though source labels are visually compact.
- Full source names are exposed to TalkBack.
- The compact rail must fit at 320 dp and font scale 1.6 without losing Outline or Tools; source destinations may scroll inside their allocated region.
- Reader state, outline navigation, find state, and saved scroll position remain unchanged across chrome collapse.

## Calculator design

### Stable list cards

Native and imported calculator cards share a compact measurement policy:

- 40 dp visual icon inside a 48 dp touch/semantic region.
- category/source badge on its own metadata line rather than competing horizontally with the title;
- title limited to two lines with ellipsis;
- description limited to two lines with ellipsis;
- tighter, consistent padding on compact phones and the existing readable width on larger devices.

This specifically prevents Absolute Neutrophil Count, Fracture Index without known BMD, and Revised Cardiac Risk Index from expanding unpredictably.

### Rich result contract

`ClinicalToolEvaluator` will populate the already-existing `ClinicalResult` fields:

- `band`: clinically meaningful band label and color when supported;
- `interpretation`: a direct sentence explaining the value;
- `implications`: what the band commonly indicates;
- `suggestedActions`: bounded next considerations, phrased as context rather than orders;
- `breakdown`: the actual visible inputs and point contributions;
- `limitations`: population, outcome, and judgment caveats;
- `references`: local citations for the formula/guidance.

The result surface uses the band color when present and a smaller adaptive result type size. All explanatory sections render below the value; suggested actions, currently dropped by the UI, become visible.

### Initial enriched calculators

- Absolute Neutrophil Count: conventional mild/moderate/severe bands, infection-risk context, fever warning, population/reference-range limitation, and formula breakdown.
- FRACTURE Index without known BMD: correct age scoring (including age 85+), 2 points for needing arms to rise, higher-score interpretation, intended population and five-year outcome limitations, and recommendation to integrate contemporary fracture assessment/BMD when appropriate.
- Revised Cardiac Risk Index: factor-count banding, perioperative cardiac-risk context, factor breakdown, and explicit limitation that score alone does not decide testing or surgery.

All other native calculators receive a deterministic input breakdown, computed-label interpretation when supplied, their existing explanation and references, and a concise default limitation. Additional tool-specific guidance can be added through a keyed registry without changing formulas.

## Search and First Aid design

### Query execution

- Probe installed sources once per UI query and reuse that snapshot for suggestion and search calls.
- Return the core ranked response before optional definition/suggestion enrichment.
- Run independent selected-source retrieval through a bounded worker (maximum four) while preserving deterministic collection/ranking and per-source failure isolation.
- Execute blocking work through an interruptible IO boundary so a new query cancels obsolete work.
- Keep candidate limits, artifact validation, installed-only routing, and deterministic ranking unchanged.

### First Aid fallback

Dedicated First Aid search performs the existing strict all-token query first. If it is empty, the query contains multiple effective tokens, and the index is healthy, it performs one bounded any-token retry. Relaxed hits are still ranked by the authoritative First Aid ranker and must pass exact-PDF/page/region validation. Missing index/PDF/schema diagnostics stay distinct from a genuine no-match state.

The UI explains when broader matching was used rather than silently pretending it was an exact match.

## Verification

- Pure JVM tests for scroll hysteresis, calculator guidance/scoring, compact card policy, installed-source snapshot reuse, bounded concurrent retrieval, cancellation-safe state, and First Aid strict-to-relaxed fallback.
- Compose tests at 320 dp/1.6x for the single reader rail and stable calculator cards/results.
- Existing full JVM suite, lint, AndroidTest compilation, debug/release builds.
- Non-destructive install-over-current-package and physical-phone smoke when ADB is available; no data clear or uninstall.

## Source basis for enriched calculator guidance

- Black DM et al., *An Assessment Tool for Predicting Fracture Risk in Postmenopausal Women*, Osteoporosis International (2001), plus the U.S. Surgeon General's reproduced FRACTURE Index scoring table.
- Lee TH et al., *Derivation and Prospective Validation of a Simple Index for Prediction of Cardiac Risk of Major Noncardiac Surgery*, Circulation (1999), contextualized by the 2024 AHA/ACC perioperative cardiovascular guideline.
- European Hematology Association/EuNet-INNOCHRON consensus guideline on neutropenia classification (2023), with conventional ANC severity cutoffs and population-specific reference-range caveats.

