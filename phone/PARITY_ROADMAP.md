# MedOS Android Phone → Desktop Parity Roadmap

Generated from a 7-agent comparison of `D:\MedOS\app` (desktop) vs `D:\MedOS\phone`.
Phone files live under `app\src\main\java\com\example\myapplication\` (`…/` below).

**Foundations that unblock most items:** (A) writable session/activity store, (B) expanded
`SearchResult`/`SearchSource` model (bank, kind, preview, cui), (C) shared WebView reference/accordion JS.

## P0 — owner-named, highest impact
- **P0-4 (do first, correctness)** Search deep-link loses the qbank bank: `refIdFromGlobal` strips
  `step1:` → opens wrong bank. Add `bank/href/kind` to `SearchResult`; thread bank to `getQbankDb`.
- **P0-3 (correctness)** AMBOSS subject/system filtering broken — AMBOSS `subId/sysId` are CSV lists +
  synthetic subsystem tokens; phone uses plain `subId IN (?)`. Add CSV-membership + token decode.
- **P0-1** QBank end-of-block **Review/results page** (score, per-subject/system breakdown, time,
  per-question list reopening explanations). New `QuizResultsView.kt` + `QbankAnalytics.kt`.
- **P0-2** Local **session store** + previous-blocks history + resume + Incorrect pool.
- **P0-3 (UI)** Hierarchical **System+Subject+subtopic picker** (tri-state groups). New `SystemTreePicker.kt`.
- **P0-5** Search **source-grouped rendering** with badges/counts + AMBOSS↔UWorld matched-article bank pick.
- **P0-6** Search **inline expandable qbank tables / disease images** (thumbnail strip → collapsible box).
- **P0-7** **Underlined-term hover boxes** inside article + explanation HTML (LITE: paragraph_concepts →
  WebView term-underline JS → glossary/UMLS sheet). New `DocTermsRepository.kt`; extend `MedOSWebView.kt`.
- **P0-8** Hover box → cross-DB **concept card** (one ranked link per source). New `ConceptCardRepository.kt`.

## P1 — high value
- P1-1 ActivityStore + real Home recents/resume + search history.
- P1-2 Drugs 8-tab monograph + browse-by-class default.
- P1-3 First Aid rendered region-image (PdfRenderer) with zoom.
- P1-4 QBank pools (Unused/Incorrect/Marked/All) + real Tutor/Timed + strikeout.
- P1-5 Search ranking nuance layer (variant passes, intent ordering, per-source caps, book priority, did-you-mean).
- P1-6 Readers in-article accordion (collapsible sections) + outline nav.
- P1-7 Calculators ResultBand interpretation + Rhino JS-eval for the 830 MDCalc corpus.
- P1-8 Figure tap-to-zoom overlay + AMBOSS data-content popups + image hydration.
- P1-9 Per-article scroll persistence + grouped Related rail.
- P1-10 Library indexed shelf + covers + gold-standard ★ priority.

## P2 — polish
FULL live whole-text term scan; drug quick-popup + dose engine + Compare; calc units/recents/favorites/references;
anchored Popup quick-look; cross-block analytics + lab SI units; reader UMLS chips + TOC tree; drug-card hover; library pinch-zoom.

## Build order
1. P0-4 bug fix → 2. Foundations A/B/C → 3. P0-1/P0-3/P0-5/P0-6 → 4. P0-8 + P1 → 5. P2.
Full agent detail: workflow run `wf_835e3f64-15f`.
