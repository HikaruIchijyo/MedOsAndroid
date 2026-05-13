# First Aid as an Indexed, Snippetable Source — Design Plan

## Context

First Aid for USMLE Step 1 2026 is the single highest-yield reference in MedOS. Today the only way to reach it is to open the 869-page PDF in the bookshelf and scroll. The user's intent:

1. **QBank flow** — when "asthma" appears in a question explanation, the First Aid asthma snippet should appear in the reference box alongside the existing AMBOSS/UTD/Drug entries.
2. **Global search** — searching "asthma" in the top bar should return the First Aid entry as a first-class result, ranked at or near the top.
3. **Universal closeable popup** — from anywhere in the app (Anki card, QBank explanation, AMBOSS article body, even a free-text hover), clicking a First Aid–indexed term should open a small floating panel showing just the relevant snippet of First Aid, **not** the whole PDF.

The user explicitly rejected lifting images out of AnKing cards as the affiliation mechanism: AnKing media filenames are random hashes (`paste-3424234.jpg`), there is no word→image alignment, and First Aid screenshots embedded in cards can't be reverse-indexed reliably. **First Aid must be its own indexed source**, with AnKing → First Aid linking as a downstream consumer once the source is solid — not the other way around.

## Core idea

Build a **topic-region index** of First Aid: every heading in the book gets a row that knows its page, its bounding rectangle on that page, the prose underneath it, and the figure references inside it. From that one table we drive every flow above.

```
firstaid_regions (
    id INTEGER PRIMARY KEY,
    heading_id INTEGER,         -- joins to existing headings table
    page INTEGER,               -- PDF page (1-based)
    page_end INTEGER,           -- snippet may span pages (e.g. table footer)
    x0 REAL, y0 REAL, x1 REAL, y1 REAL,   -- bounding rect of the region on `page`
    title TEXT,                 -- "Asthma", "Aspirin-induced asthma", ...
    hierarchy TEXT,             -- "SECTION III > Respiratory > Obstructive lung diseases > Asthma"
    body_text TEXT,             -- prose under this heading, OCR'd if necessary
    figure_refs TEXT,           -- JSON array: [{letter:"E", page:715, x0,y0,x1,y1}, ...]
    keywords TEXT,              -- distilled topic keywords for FTS
    edition TEXT                -- "2026" so future editions co-exist
);
CREATE VIRTUAL TABLE firstaid_fts USING fts5(title, hierarchy, body_text, keywords);
```

Snippets are rendered on demand from the bounding rect via PyMuPDF — `page.get_pixmap(clip=Rect(...), dpi=200)` produces a WebP that's cached at `data/_fa_snippet_cache/h_{heading_id}@2x.webp`. The image is what gets shown in the popup. **No new image storage at index time** — only the bounding rects are stored.

## Why image crops, not extracted text

First Aid's information **is** its layout — the tri-column tables (TYPE | PRESENTATION | PATHOLOGY | OTHER), the figure callouts with circled letters (E, F, G linking to images below), the typographic emphasis. Reflowing as HTML loses the meaning. A pixel-accurate crop preserves it, and a 200 dpi WebP of a 4×6-inch region is ~30 KB — cheap to cache.

## The three flows wired to one index

### Flow 1 — Global search

The existing unified search at [search.py](app/backend/routers/search.py) already groups results by source (AMBOSS, UTD, Books, Q-Bank). Add a new group **"First Aid"** that queries `firstaid_fts MATCH ?` and surfaces results with rank-bonus high enough to float them above generic Books matches. Each hit returns `(heading_id, title, hierarchy, page)` — the result card already has everything it needs to trigger Flow 3.

### Flow 2 — QBank reference box

QBank explanations already get span-tagged with `<span data-medos-term="asthma">…</span>` by the server-side tooltip preparer that feeds [DefinitionTooltip](app/components/common/DefinitionTooltip.tsx). We extend the preparer to also check `firstaid_fts` for term matches and, when found, emit a `data-medos-fa="{heading_id}"` attribute. The QBank reader's reference column ([components/qbank](app/components/qbank)) adds a "First Aid" pill alongside AMBOSS/UTD that, when clicked, opens the same popup as Flow 3.

### Flow 3 — Universal closeable popup

A new top-level overlay component, `<FirstAidSnippet />`, mounted once at the app root. It listens for a custom event `medos:open-firstaid` carrying `{heading_id}` (or `{page, x0, y0, x1, y1}` for direct-rect opens). It renders:

- Header: hierarchy crumb + edition pill (`FA 2026`)
- Body: the cached WebP crop of the region, click-to-zoom
- Footer: `Open full page →` (deep-links to PdfViewer at that page) and a copy-text button
- Close: X, Esc, or click outside

Triggered from anywhere — search result click, QBank pill click, an inline `<a class="fa-link">` in any rendered content. This is the closeable window the user described.

## Build pipeline

A new builder `app/backend/scripts/firstaid/build_firstaid_index.py`:

1. **Walk First Aid PDF** with PyMuPDF (`fitz.open(FIRST_AID_PDF)`).
2. **Reuse heading data** from existing [book_chapter_index.sqlite](data/book_chapter_index.sqlite) `headings` table (2,852 rows already extracted for FA; spot-checked: Asthma → page 715, Asthma drugs → 726). No re-parsing of TOC needed.
3. **For each heading, compute the bounding region**:
   - Locate the heading text on its page via `page.search_for(title)`. Use the topmost match (TOC entries may repeat).
   - Find the next sibling or parent's-next-child heading using `position` + `parent_id`; clip region to top-of-this-heading → top-of-that-heading. If the next heading is on a later page, set `page_end` and store the full-page rect of the last page for now (Phase 2 will refine cross-page regions).
   - Snap the rectangle to the column boundary using `page.get_text("blocks")` so we don't slice a table mid-column.
4. **Extract body text** within the rect via `page.get_text("text", clip=rect)`. Falls back to Tesseract for image-heavy pages (Charcot-Leyden crystal page etc.). PyMuPDF + Tesseract are already used by `_generate_thumb` and `build_books.py`.
5. **Extract figure refs**: First Aid uses circled-letter conventions (E F G H) where the letter is rendered as a small glyph. Detect by scanning for single-character text spans inside coloured rectangles via `page.get_drawings()` correlated with `page.get_text("dict")`. Best-effort, store coordinates so the popup can highlight them. Acceptable to leave this for Phase 3.
6. **Write rows** to `data/firstaid_index.sqlite`. Idempotent: if `(heading_id, edition)` exists, replace.
7. **Build FTS5**: populate `firstaid_fts` from `(title, hierarchy, body_text, keywords)`. Keywords distilled by taking `title` + boldfaced terms from `body_text` (PyMuPDF span flags include `bold`).

Verification command bundled with the script: `--audit asthma` resolves "asthma" through the FTS, renders the crop, and dumps it next to the script for visual check.

## Snippet renderer

New endpoint in `app/backend/routers/library.py`:

```
GET /firstaid/snippet?heading_id=12345
  → { heading_id, title, hierarchy, page, page_end, image_url, body_text, figure_refs }

GET /firstaid/snippet/image?heading_id=12345&zoom=2
  → image/webp (cached on disk; conditional GET via ETag)
```

Image rendering reuses the PyMuPDF pattern from `library._generate_thumb`, just with `clip=Rect(x0,y0,x1,y1)`. Cache dir `data/_fa_snippet_cache/`. Cache key: `h_{heading_id}_{x0}_{y0}_{x1}_{y1}@{zoom}x.webp` so re-indexes that move a region also invalidate.

## Glossary integration (makes Flow 2 trivial)

Add First Aid as a new glossary source. Extend [build_glossary.py](app/backend/scripts/glossary/build_glossary.py) to ingest `firstaid_index.firstaid_regions` and emit rows of `(term, expansion, definition, source='firstaid', source_id=heading_id, source_rank=0)`. Rank 0 puts it above AMBOSS (1) and UTD (2), satisfying the user's "first result should come from First Aid" requirement.

The `definition` column holds the first 340 chars of `body_text`. The `source_id` (= heading_id) lets the tooltip dispatch `medos:open-firstaid` with the right ID when the user clicks "Read more".

For DefinitionTooltip rendering, add `firstaid` to `SOURCE_COLORS` in [DefinitionTooltip.tsx](app/components/common/DefinitionTooltip.tsx) — proposed colour `#c6362a` (First Aid red) so the underline is immediately recognisable across surfaces (matches AnKing's First Aid hint accent).

## Build phases (each phase usable on its own)

**Phase 1 — Index + snippet renderer (foundation).**
Build `firstaid_index.sqlite` with bounding-box regions for all ~2,852 headings. Implement `/firstaid/snippet` + `/firstaid/snippet/image` endpoints. Audit by spot-checking 30 random topics across all 18 sections of the book. Success criterion: a topic resolves to a snippet image where the topic's heading is visible at the top of the crop.

**Phase 2 — Universal popup component.**
Build `<FirstAidSnippet />`, mount at app root, listen for `medos:open-firstaid`. Wire one trigger first — a manual dev button — verify open/close/Esc/zoom behaviour. No integration yet.

**Phase 3 — Global search integration.**
Extend `search.py` unified search to include `firstaid_fts`, with rank bonus. New "First Aid" result group renders a card whose click dispatches `medos:open-firstaid`. Verify "asthma" → top result is First Aid p. 715.

**Phase 4 — Glossary + DefinitionTooltip integration.**
Extend the glossary builder. Rebuild `data/glossary.db`. Verify hovering "asthma" anywhere in app shows the First Aid definition with the red FA badge, and clicking "Read more" opens the popup.

**Phase 5 — QBank reference box.**
Extend the QBank explanation preparer to surface a First Aid pill when a `data-medos-fa` term is present. Wire pill click → popup.

**Phase 6 — AnKing → First Aid backlinks (now sound, because FA is indexed).**
Now that First Aid is searchable, we can attach the right FA heading to each AnKing card via deck tag + heading FTS (the layered approach from the earlier draft, but built on top of the trusted FA index instead of guessing from AnKing media). Card UI gets the same pill that opens the same popup.

**Phase 7 — Figure-letter resolver.**
If a card or reference says "see figure E", and figure E is in `figure_refs`, the popup highlights/scrolls to it.

## Critical files

- Create: `app/backend/scripts/firstaid/build_firstaid_index.py` — the builder.
- Create: `data/firstaid_index.sqlite` — output.
- Modify: `app/backend/config.py` — add `FIRSTAID_PDF`, `FIRSTAID_INDEX_DB`, `FIRSTAID_EDITION="2026"`, `FA_SNIPPET_CACHE_DIR`.
- Modify: `app/backend/routers/library.py` — add `/firstaid/snippet` and `/firstaid/snippet/image` endpoints (reuse `_generate_thumb` PyMuPDF pattern).
- Modify: `app/backend/routers/search.py` — fold First Aid group into unified search with rank bonus.
- Modify: `app/backend/scripts/glossary/build_glossary.py` — ingest FA index as a new source (rank 0).
- Create: `app/components/firstaid/FirstAidSnippet.tsx` — the popup overlay.
- Modify: `app/app/layout.tsx` (or root provider) — mount the popup once globally; expose `openFirstAid(heading_id)` helper.
- Modify: `app/components/common/DefinitionTooltip.tsx` — add `firstaid` to `SOURCE_COLORS`, route "Read more" clicks via `medos:open-firstaid` instead of full-page nav.
- Modify: QBank explanation renderer (`app/components/qbank/...`) — render First Aid pill when `data-medos-fa` present.
- Modify: `app/components/library/PdfViewer.tsx` — accept `?page=N` so the popup's "Open full page →" deep-links correctly.

## Verification

- **Phase 1**: After `build_firstaid_index.py` runs, `firstaid_index.sqlite` has ≥ 2,500 rows with non-null bounding rects. `GET /firstaid/snippet/image?heading_id=<asthma_id>` returns a WebP showing the Asthma row of the obstructive-lung-diseases table from page 715. Spot-check: Cardiac tamponade, Wernicke encephalopathy, Glycogen storage diseases — all return correct snippets.
- **Phase 2**: Dispatching `window.dispatchEvent(new CustomEvent('medos:open-firstaid', {detail:{heading_id:<asthma>}}))` from dev console anywhere in the app opens the snippet popup. Esc closes. Click outside closes.
- **Phase 3**: Searching "asthma" in the top bar — First Aid group appears at top with at least the Asthma heading. Clicking the result opens the popup (no full-page nav).
- **Phase 4**: Hover "asthma" in any AMBOSS or UTD article — DefinitionTooltip shows FA-red underline + FA badge + 340-char definition. "Read more" → popup.
- **Phase 5**: Open a QBank question with "asthma" in the explanation — First Aid pill appears in the reference column. Click → popup.
- **Phase 6**: Open the Asthma AnKing card — same First Aid pill appears in the card UI.
- **End-to-end golden path**: User searches "asthma" → clicks → popup with FA page-715 asthma crop opens → user clicks "Open full page →" → bookshelf opens FA at page 715 with the correct content visible. User closes popup with Esc, scrolls, never had to scroll inside the 869-page PDF themselves.

## Out of scope (called out so we don't scope-creep)

- Reflowing First Aid as accessible HTML — image crops preserve the layout; reflow loses the table semantics.
- Annotations / highlights persisted on FA pages.
- Word-level highlighting inside the FA image (the original user concern with AnKing screenshots).
- Auto-extracting First Aid images from AnKing cards — explicitly dropped per user feedback.
- Editions before 2026 — schema supports the `edition` column for later, but only one edition is indexed now.
