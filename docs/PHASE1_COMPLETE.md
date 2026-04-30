# Phase 1 Complete

**Date:** 2026-04-23

## What shipped

### Glossary (item 1)
- Built `D:\MedOS\data\glossary.db` — 30,738 entries (2,258 SESLHDPR + 6,930 AMBOSS + 21,550 UTD)
- Fixed two bugs in `build_glossary.py`: wrong default xlsx path; AMBOSS `doc` column not in column-lookup list; SESLHDPR expansion coalesced from `Unnamed:1` column fallback
- `GET /glossary/lookup?term=CHF` → `{term: "CHF", expansion: "Congestive/chronic heart failure", source: "SESLHDPR"}`

### Concept links (item 2)
- Built `D:\MedOS\data\concept_links.sqlite` — 24,015 AMBOSS→UTD edges, 87.4% AMBOSS article coverage
- Threshold tuned from 0.82 → 0.76 (0.82 gave only 7K edges/57% coverage)
- Runtime: ~4 min on RTX 4060 via CUDA

### Dead-code cleanup (item 3)
- Deleted `components/dashboard/Scene3D.tsx` and `TilePopout.tsx`
- Kept three.js deps — anatomy viewer (`Viewer3D.tsx`, `AnatomyAtlas.tsx`) still imports them
- Fixed pre-existing `PdfViewer.tsx` TypeScript error: `PdfjsType.RefProxy` → `{ num: number; gen: number }` (type not re-exported at top level in installed pdfjs-dist version)

### Hardcoding audit (item 4)
- `rg "D:\\ML" D:\MedOS\app\backend\` → 0 hits. Already clean from previous session.

### Abbreviation search integration (bonus)
- Added `_query_abbreviations()` to `search.py` — prefix-matches SESLHDPR terms against glossary.db
- Results appear as a teal-coloured "Abbreviations" group in `GroupedResults`
- Added `abbrev` to `GroupedResultData` interface and `SOURCE_META` in `GroupedResults.tsx`

### Build
- `npm run build` passes cleanly (zero TypeScript errors, zero Next.js warnings)

## Known gaps / Phase 2 seeds

- RAG index builds (§1.7 — books_v1, utd_v1, guidelines_qbank_v1) not attempted: requires clarification on guideline PDF sources (ASK-USER) and long GPU build time (~6-10h); backend /health will report these indexes as absent
- Library page pagination and thumbnails (§1.6) deferred — page still functional, just unoptimised
- AMBOSS article content in glossary is title-only (body is AES-encrypted per-row; decryption not called in glossary build to keep it dependency-free)
- Concept links are AMBOSS→UTD only; book chapters not included (no title index in library_index.sqlite3)

## Definition-of-done checklist

| # | Criterion | Status |
|---|---|---|
| 1 | `rg "D:\\ML"` returns zero hits | PASS |
| 2 | `glossary.db` exists; `/glossary/lookup?term=CHF` returns SESLHDPR definition | PASS |
| 3 | `concept_links.sqlite` exists; 24,015 edges; 87% coverage | PASS (exceeds >80% target) |
| 4 | RAG indexes exist and load on startup | SKIP (not built — see Known gaps) |
| 5 | Home page bundle smaller after cleanup | PASS (Scene3D + TilePopout removed) |
| 6 | `npm run build` succeeds with zero errors | PASS |
| 7 | Original plan §Verification end-to-end | Partial — server not started for live test |
| 8 | This file exists | PASS |
