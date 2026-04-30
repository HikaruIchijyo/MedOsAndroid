# MedOS Reference Sidebar

Build-free Chrome MV3 extension for MedOS reference boxes.

## What v1.5 does

- Scans ordinary web pages with the local MedOS `/reference/scan` endpoint.
- Adds one-line source-colored underlines:
  - Gray: Drug Reference
  - Blue: AMBOSS
  - Yellow: UWorld/QBank
  - Green: UpToDate
  - Orange: Clinic Consult algorithms/images
- Prioritizes Drug Reference when a generic or brand medication name exists in `drug_reference.sqlite`.
- Opens Chrome's side panel when an underlined term is clicked.
- Shows a compact hover reference card over underlined terms.
- Clicking the hover card or an underlined term opens the side panel and loads the selected concept.
- Selecting text on the current page auto-fills the side-panel search box when the panel is open, and is remembered for the next panel open.
- Uses `/reference/tooltip` to show connected Drug Reference, AMBOSS, UTD, UWorld/QBank, Clinic Consult, image/table, and algorithm entries.
- Uses a sidebar-native layout rather than embedding whole MedOS app pages:
  - one search box
  - left mode rail: Ref, Q, Img, Calc, DB
  - compact source cards
  - boxed article/table previews
  - inline image previews
  - in-panel QBank question solving
  - native sidebar calculators for common scores/tools, including NIHSS, GCS, eGFR, MELD, CURB-65, SOFA, APGAR, NEWS2, and APACHE II
- Search suggestions are fed by AMBOSS, UpToDate, calculator, and Lexi calculator indexes.
- The single search combines:
  - central connected references,
  - AMBOSS article search,
  - UpToDate topic search,
  - Drug Reference search,
  - MedOS calculator search,
  - suggested UWorld/QBank questions.
- Renders source content in the panel when possible:
  - Drug Reference medication profile with class, indications, dose/frequency, and black-box warning
  - AMBOSS article HTML
  - UpToDate topic HTML
  - Clinic Consult disease/algorithm HTML
  - QBank exhibits/media
  - QBank question JSON as an in-panel question view with answer reveal

UpToDate, AMBOSS, QBank exhibits, and Clinic Consult HTML is fetched from the backend and rendered into an isolated responsive reader iframe. This avoids the narrow Chrome side panel clipping wide source layouts and gives wide tables/images a usable in-panel scroll path.

## Local requirements

Start MedOS first. The extension expects:

```text
Backend:  http://127.0.0.1:8002
Frontend: http://127.0.0.1:3000
```

The frontend is only used as a fallback. The main v1 path is direct API calls to the backend.

## Load in Chrome

1. Open `chrome://extensions`.
2. Enable `Developer mode`.
3. Click `Load unpacked`.
4. Select this folder:

```text
D:\MedOS\app\chrome-extension\medos-reference-sidebar
```

## Notes

- The content script skips MedOS app pages to avoid double-underlining the existing in-app renderer.
- The scan is debounced after DOM changes so delayed page content is rechecked automatically.
- Packaging with a native host can be added later so the extension can start/attach to the MedOS backend automatically.
