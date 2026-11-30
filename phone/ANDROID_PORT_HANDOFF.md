# MedOS Android Port — Build Handoff

**Audience:** Google Antigravity / Android Studio AI agents (and any human dev) tasked with rebuilding the MedOS clinical reference app as a native Android APK.

**Source of truth (canonical app):** the working Windows web app at `D:\MedOS\app\` (Next.js 15 + FastAPI). Whenever the spec below is ambiguous, the MedOS web app's behavior is authoritative.

**This repo (Android target):** `E:\downloads 2\phone-data\` (Kotlin + Jetpack Compose, Material 3, package `com.example.myapplication`). An early scaffold exists. **Do not rewrite from scratch** — extend and refactor.

**Goal:** a personal-use APK installed on the owner's Android phone. No Play Store, no auth, no multi-user, no Anki. Portrait-first, touch-native, fast on a mid-range phone.

---

## 0. Quick triage — what's broken right now

The owner reported these concrete defects in the current `phone-data` build running on the AVD at `C:\Users\saran\AppData\Local\Android\Sdk\emulator\...`. Each is addressed in detail below.

| # | Defect | Section |
|---|--------|---------|
| 1 | First Aid feature missing; global search absent | [§5.6 First Aid](#56-first-aid-2026), [§5.1 Global Search](#51-global-search) |
| 2 | Search results irrelevant / weird ranking | [§5.1](#51-global-search) |
| 3 | AMBOSS articles don't open | [§5.2 AMBOSS reader](#52-amboss-reader) |
| 4 | UTD figures, tables, internal links non-functional | [§5.3 UpToDate reader](#53-uptodate-reader) |
| 5 | PDF reader primitive (no fullscreen, no index, no smooth scroll, can't handle Harrison's) | [§5.8 Library / PDF reader](#58-library--pdf-reader) |
| 6 | No calculators | [§5.7 Calculators](#57-calculators) |
| 7 | Q-Bank: step1/2/3 split, no 40-default, missing MedOS features | [§5.5 Q-Bank](#55-q-bank) |

---

## 1. Project intent & non-goals

**In scope**
- Native Android app, single APK (or APK + sideloaded data ZIP)
- Offline-first; everything that matters works with the phone in airplane mode
- Curated content: ~10 books bundled (incl. **First Aid 2026** and **Harrison's**), AMBOSS, UpToDate, Lexi/Drugs, UWorld Q-Bank
- Five primary tabs: **UpToDate / AMBOSS / Drugs / Q-Bank / Search** (plus Home, Calculators, Library)
- Reference popups (glossary, concept links) that float over any reader
- Touch-native UI, portrait-first, designed for ~6.5" phone screens

**Out of scope (do not port)**
- Anki cards (drop entirely — `D:\MedOS\app\app\anki\`, the `D:\MedOS\data\anki\` folder, `anki_progress.sqlite`)
- Auth / access codes (`auth.py`, `MEDOS_ACCESS_CODE`) — this is single-user
- Chrome extension (`D:\MedOS\app\chrome-extension\`)
- The FastAPI backend itself — Android talks to SQLite directly
- LLM chat / RAG (`D:\MedOS\app\backend\main.py` chat endpoint, FAISS vectorstore, NVIDIA NIM, Gemini proxy) — too heavy for personal phone use
- Multi-tester scoping / sessions

**Optional / Phase 2**
- AI chat (only if a small on-device LLM is added later; not part of this milestone)
- Anatomy / Z-Anatomy
- Lexi/WSA bundled DBs

---

## 2. Reference map — MedOS source → Android target

For every feature, **read the referenced MedOS files first** to understand the working behavior before reimplementing in Kotlin/Compose.

| Feature | MedOS backend reader | MedOS frontend | Android target file (create/extend) |
|---|---|---|---|
| Global search | `D:\MedOS\app\backend\main.py` (`/search` endpoint), `D:\MedOS\app\components\search\GroupedResults.tsx` | `D:\MedOS\app\app\page.tsx` (homepage search) | `data/SearchService.kt` (rewrite — see §5.1) |
| AMBOSS reader | `D:\MedOS\app\backend\amboss_reader.py`, `D:\MedOS\app\backend\amboss_crypto.py`, `D:\MedOS\app\backend\amboss_static\` | `D:\MedOS\app\components\amboss\AmbossReader.tsx`, `AmbossHtml.tsx` | `ui/AmbossScreen.kt`, `crypto/AmbossCrypto.kt`, new `ui/reader/AmbossWebView.kt` |
| UpToDate reader | `D:\MedOS\app\backend\utd_reader.py`, `D:\MedOS\app\backend\utd_crypto.py`, `D:\MedOS\app\backend\utd_static\` | `D:\MedOS\app\components\uptodate\UpToDateReader.tsx` | `ui/UtdScreen.kt`, new `ui/reader/UtdWebView.kt`, new `data/UtdGraphicResolver.kt` |
| Drugs / Lexi | `D:\MedOS\app\backend\routers\` (drug routes), `lib/` helpers | `D:\MedOS\app\app\drugs\page.tsx`, `lexi/page.tsx` | `ui/DrugsScreen.kt` (extend) |
| Q-Bank | `D:\MedOS\app\backend\qbank_reader.py` | `D:\MedOS\app\components\qbank\QuizEngine.tsx` (~1500 lines — read carefully) | `ui/QbankScreen.kt` (full rewrite — see §5.5) |
| First Aid | `D:\MedOS\app\backend\firstaid.py`, `D:\MedOS\app\docs\first_aid_plan.md` | `D:\MedOS\app\components\firstaid\FirstAidSnippet.tsx` | NEW `ui/FirstAidScreen.kt`, `ui/FirstAidSnippetSheet.kt` |
| Calculators | (frontend-only logic) | `D:\MedOS\app\components\calculators\CalculatorHub.tsx` | `ui/CalculatorsScreen.kt` (extend — port calc registry) |
| Library / PDF | `D:\MedOS\app\backend\routers\` (library routes), `D:\MedOS\app\backend\library_index.sqlite3` | `D:\MedOS\app\components\library\PdfViewer.tsx`, `BookLibrary.tsx` | `ui/LibraryScreen.kt` (full rewrite — see §5.8) |
| Glossary popup | `D:\MedOS\app\backend\reference_reader.py` | (cross-cutting reference layer) | `ui/GlossaryBottomSheet.kt` (already present — extend) |

Other useful MedOS docs to skim:
- `D:\MedOS\app\AGENTS.md` — Next.js conventions (mostly irrelevant for Android)
- `D:\MedOS\docs\PHASE1_HANDOFF.md`, `D:\MedOS\docs\PHASE1_COMPLETE.md`
- `D:\MedOS\docs\medos_improvement_roadmap_*.md`
- `D:\MedOS\docs\first_aid_plan.md`
- `D:\MedOS\medos_data_manifest.md` — describes the data layout

---

## 3. Current Android state audit

Existing files of interest under `E:\downloads 2\phone-data\app\src\main\java\com\example\myapplication\`:

```
MainActivity.kt                  — bottom-nav scaffold, deep-link dispatcher, SetupGuideScreen
crypto/AmbossCrypto.kt           — AMBOSS doc decryption (mirrors amboss_crypto.py)
data/DatabaseManager.kt          — singleton SQLite opener (READ_ONLY)
data/Models.kt                   — DTOs
data/SearchService.kt            — current search (LIKE-first, FTS fallback — REPLACE)
ui/HomeScreen.kt                 — dashboard
ui/AmbossScreen.kt               — TOC + decrypted HTML (renders as plain string today — REPLACE renderer with WebView)
ui/UtdScreen.kt                  — partial
ui/DrugsScreen.kt                — partial
ui/QbankScreen.kt                — single-Q runner, no block builder (REWRITE)
ui/CalculatorsScreen.kt          — stub
ui/LibraryScreen.kt              — uses android.graphics.pdf.PdfRenderer (REPLACE with PdfiumAndroid)
ui/GlossaryBottomSheet.kt        — works, keep
ui/MedOSWebView.kt               — present but NOT wired into Amboss/UTD (wire it in)
ui/BottomNavItem.kt              — nav enum
ui/theme/{Color,Theme,Type}.kt   — Material 3 dark theme
```

**The Android codebase is roughly 25% of the way there.** What's correct: package layout, DB opener, glossary sheet, navigation skeleton. What's wrong or missing is enumerated in §5.

---

## 4. Data layout

### 4.1 On-device path
DB files live under the path returned by `DatabaseManager.getDataDir(context)` — which is, in priority order:

1. `context.filesDir/data/...` (internal — used during dev / extract-from-assets)
2. `context.getExternalFilesDir(null)/data/...` (default — survives uninstall? No, it doesn't, but no permissions are needed)
3. `/sdcard/Android/data/com.example.myapplication/files/data/...` (ADB sideload)

Required tree (matches what `DatabaseManager` and screens expect today):

```
data/
├── amboss/
│   └── amboss.db                      # AMBOSS articles (encrypted blob col, see AmbossCrypto)
├── uptodate/
│   ├── utd_content.db                 # UTD topics (encrypted)
│   ├── unidex.en.sqlite               # UTD topic index (titles, FTS source)
│   └── utd_graphic_index.sqlite       # figure/table resolver  ← ADD (from D:\MedOS\app\backend\utd_graphic_index.sqlite)
├── drugs/
│   └── drug_reference.sqlite          # Lexi/drug DB (has drug_fts FTS5 table)
├── glossary/
│   ├── glossary.db                    # glossary.db (from D:\MedOS\data\glossary.db)
│   └── concept_links.sqlite           # concept_links.sqlite
├── qbank/
│   └── uworld.db                      # SINGLE unified DB — see §5.5
├── firstaid/
│   └── firstaid_index.sqlite          # from D:\MedOS\data\firstaid_index.sqlite
├── search/
│   └── global_search.sqlite           # from D:\MedOS\data\global_search.sqlite (cross-source FTS5)
├── reference/
│   └── reference_lookup.sqlite        # reference popups (Cliniccons-style)
└── library/
    ├── books/                         # PDF files
    └── book_chapter_index.sqlite      # outline / search-in-book index
```

### 4.2 What to drop from MedOS `D:\MedOS\data\` (do NOT ship)

- `anki/` and `anki_progress.sqlite`
- `_fa_snippet_cache/`
- `bm25/`, `faiss/` (RAG vectorstore — not used on device)
- `Lexi/`, `WSA/` if not surfaced in UI for v1
- `qbank_state.sqlite3` (per-user state — generate fresh on device)
- `users.sqlite`
- `qbank_visual_index_step{1,2,3}.sqlite3` if collapsing to one Q-Bank (§5.5)
- `concept_links_build.log`, `*.sqlite-shm`, `*.sqlite-wal`

### 4.3 Packaging strategy
Because this is personal-use only and ~2–8 GB of clinical content is involved (Harrison's PDF alone is hundreds of MB), **do not try to inline everything in the APK**.

**Recommended:**
- Small DBs (<50 MB total: glossary, concept_links, firstaid_index, reference_lookup, unidex, utd_graphic_index, drug_reference, calc data) → ship in `app/src/main/assets/data/` and copy to internal `filesDir/data/` on first run.
- Large DBs and PDFs (amboss.db, utd_content.db, qbank uworld.db, library/) → distribute as a **separate `medos-data-bundle.zip`** sideloaded via ADB into `getExternalFilesDir(null)/data/`. The existing `MainActivity.SetupGuideScreen` already prompts for this; refine its tree-listing to match §4.1 above.
- Provide a `tools/build_phone_bundle.ps1` script (NEW — add under `E:\downloads 2\phone-data\tools\`) that selects the right files from `D:\MedOS\data\`, drops the excluded ones, and zips the bundle.

---

## 5. Per-feature specs

Each subsection is self-contained — an agent can jump in and execute one feature at a time.

### 5.1 Global Search

**Symptom today (defect #2):** results are wildly irrelevant because `data/SearchService.kt` queries each DB with `LIKE '%query%'` first and only falls back to FTS5; LIKE matches substrings without any relevance scoring, so noisy chapter titles drown out the right article.

**Target behavior:** mirror `D:\MedOS\app\backend\main.py` `/search` endpoint and `components/search/GroupedResults.tsx`. The MedOS app uses BM25 ranking from a precomputed cross-source FTS5 DB (`global_search.sqlite`) with per-source weight boosts.

**Implementation**

1. **Ship `data/global_search.sqlite`** (built on the desktop by `D:\MedOS\app\scripts\` — find the build script, port if missing). It's a single FTS5 table:
   ```sql
   CREATE VIRTUAL TABLE global_search USING fts5(
     source UNINDEXED,        -- 'amboss' | 'utd' | 'drugs' | 'qbank' | 'firstaid' | 'book'
     ref_id UNINDEXED,        -- string id to dispatch to the right reader
     title,
     body,
     tokenize = 'porter unicode61 remove_diacritics 2'
   );
   ```

2. **Rewrite `data/SearchService.kt::search()`** to issue ONE query:
   ```sql
   SELECT source, ref_id, title,
          snippet(global_search, 3, '<b>', '</b>', '…', 24) AS preview,
          bm25(global_search, 6.0, 1.0) AS rank        -- title weighted 6x body
   FROM global_search
   WHERE global_search MATCH ?
   ORDER BY rank
     + CASE source                                     -- per-source boost
         WHEN 'amboss'   THEN 0.0
         WHEN 'utd'      THEN 0.0
         WHEN 'drugs'    THEN 0.2
         WHEN 'firstaid' THEN -0.4   -- prefer First Aid for boards content
         WHEN 'qbank'    THEN 0.6
         WHEN 'book'     THEN 0.3
       END
   LIMIT 40;
   ```
   Tokenize the user query for FTS5 (`split, "phrase", trailing-wildcard*` — see `sanitizeFtsQuery` but FIX it: don't strip hyphens, don't blindly append `*` to numeric tokens, don't add `*` if the token starts with a quote).

3. **Group + dispatch in UI** like `GroupedResults.tsx`: list results grouped by source with colored badges matching `Color.kt`:
   - AMBOSS → `MedTeal`
   - UpToDate → `MedGreen`
   - Drugs → `MedPurple`
   - Q-Bank → `MedOrange`
   - First Aid → `MedPink` (add if missing)
   - Books → `TextSecondary`

4. **Replace `LIKE` fallbacks entirely.** They are the source of bad ranking. Only fall back to per-DB FTS5 if `global_search` is missing.

5. **Surface in a dedicated Search tab** (currently search is jammed into Home). Add `BottomNavItem.Search` with a `Search` icon between Home and AMBOSS.

**Acceptance**
- Typing "MI" returns "Myocardial infarction" / "STEMI" / "NSTEMI" as the top 5 results across sources, not random LIKE hits.
- Typing "metoprolol" returns the drug entry first, then related AMBOSS/UTD articles.
- Typing "First Aid: cardio" or just "cardio" surfaces First Aid sections.

---

### 5.2 AMBOSS reader

**Symptom today (defect #3):** clicking a search hit doesn't open the article, or opens it as raw escaped HTML.

**Root cause:** `ui/AmbossScreen.kt` sets `activeDocHtml = html` then never renders it through a real HTML engine. `ui/MedOSWebView.kt` exists but isn't wired in. AMBOSS articles use intra-document anchors, image refs into `amboss_static/`, and `amboss://<id>` style cross-links — none of which Compose `Text(annotatedHtmlString)` can handle.

**Implementation**

1. **Ship the static assets folder** `D:\MedOS\app\backend\amboss_static\` to `data/amboss/static/` on device. Contains CSS, fonts, and images referenced by article HTML.

2. **Use `WebView` for rendering.** Create `ui/reader/AmbossWebView.kt`:
   ```kotlin
   @Composable
   fun AmbossWebView(html: String, baseUrl: String, onLink: (String) -> Unit, onTerm: (String) -> Unit) {
       AndroidView(factory = { ctx ->
           WebView(ctx).apply {
               settings.javaScriptEnabled = true
               settings.allowFileAccess = true
               settings.useWideViewPort = false
               settings.builtInZoomControls = false
               webViewClient = object : WebViewClient() {
                   override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                       val url = req.url.toString()
                       when {
                           url.startsWith("amboss://") || url.contains("/article/") -> onLink(url)
                           url.startsWith("utd://")    || url.contains("/topic/")   -> onLink(url)
                           url.startsWith("drug://")   -> onLink(url)
                           url.startsWith("term://")   -> onTerm(url.removePrefix("term://"))
                           url.startsWith("#")         -> return false   // let WebView jump to anchor
                       }
                       return true
                   }
               }
               addJavascriptInterface(JsBridge(onTerm), "MedOS")
           }
       }, update = { wv ->
           wv.loadDataWithBaseURL(baseUrl, wrapWithCss(html), "text/html", "UTF-8", null)
       })
   }
   ```
   - `baseUrl` = `file:///android_asset/data/amboss/static/` (or the extracted on-device path) so relative `<img src="figures/..">` resolve.
   - `wrapWithCss(html)` injects MedOS's article stylesheet + a tap-to-define JS shim that posts `MedOS.defineTerm(word)` on long-press.

3. **Decryption flow** is already correct in `AmbossCrypto.kt`. Confirm parity with `D:\MedOS\app\backend\amboss_crypto.py`.

4. **Wire into AmbossScreen.kt:** replace the current `Text(activeDocHtml)` render with `AmbossWebView(...)` inside the existing scaffold (keep the TOC drawer and breadcrumbs).

5. **Cross-article links**: when `onLink` fires an `amboss://<id>`, push the new doc id (no need to leave AMBOSS tab); maintain a back-stack of recently opened doc ids inside AmbossScreen state.

**Acceptance**
- Open AMBOSS tab → search "appendicitis" → tap a hit → full article renders with figures, headings, and formatted tables.
- Tap an inline cross-link → second article loads in place; back button returns to previous article (not previous tab).
- Long-press a medical term → glossary bottom sheet pops up (same behavior as `GlossaryBottomSheet.kt`).

---

### 5.3 UpToDate reader

**Symptom today (defect #4):** figures and tables don't render; intra-article links are dead.

**Root cause:** `utd_graphic_index.sqlite` (which maps `<img id="...">` placeholders to actual PNG blobs in `D:\MedOS\app\backend\utd_static\`) isn't shipped or queried; the reader uses Compose `Text`, not a WebView.

**Implementation**

1. **Ship `utd_static/` and `utd_graphic_index.sqlite`** to `data/uptodate/static/` and `data/uptodate/utd_graphic_index.sqlite`.

2. **Build `data/UtdGraphicResolver.kt`** that, given a topic_id, walks the decrypted HTML and replaces `<img graphicid="X">` (or whatever placeholder UTD uses — check `utd_reader.py`) with `<img src="file:///.../utd/static/X.png">`. Or serve via a custom `WebViewAssetLoader` content provider keyed by graphic id.

3. **Mirror §5.2** — create `ui/reader/UtdWebView.kt`, same shouldOverrideUrlLoading dispatch, baseUrl pointing into UTD static dir.

4. **Tables**: UTD tables are plain HTML — once WebView is in place they Just Work. CSS lives in `utd_static/` already.

5. **Decryption**: port `D:\MedOS\app\backend\utd_crypto.py` to a `crypto/UtdCrypto.kt` (alongside the existing `AmbossCrypto.kt`).

**Acceptance**
- Open a UTD topic → text + tables + figures all render.
- "See related topic X" → tap → second topic opens in place.
- "(see figure 3)" → tapping the inline figure ref scrolls to / opens the figure.

---

### 5.4 Drugs / Lexi

Mostly OK today (`ui/DrugsScreen.kt`). Improvements:
- Use `drug_fts` FTS5 (already present in `drug_reference.sqlite`) for ranking; current code already does.
- Render the long drug monograph through a WebView (same component as AMBOSS/UTD) for proper headings, lists, black-box callouts.
- Add a "Dosing" quick-card pinned at the top (use `drug_quick_info` table — schema already used in `SearchService.kt`).

---

### 5.5 Q-Bank

**Symptom today (defect #7):** UI splits Step 1 / 2 / 3 into separate DBs; no block builder; no 40-default; missing flagging, strikeout, lab values sheet, performance review.

**Target reference:** `D:\MedOS\app\components\qbank\QuizEngine.tsx` (~1500 lines — read it). Schema reference: `D:\MedOS\app\backend\qbank_reader.py` (note: the `Search_content` FTS table holds *plaintext* stem/explanation/choices; `Questions.question` and `Answers.answerText` columns are encrypted and must be ignored; correct answer is `Questions.corrAns`, 1-based).

**Implementation**

1. **Collapse to one Q-Bank.** Take the three UWorld DBs and merge into a single `data/qbank/uworld.db` with an added `step INTEGER` column on `Questions` (1/2/3) and on `Search_content` rows. Build script lives under `tools/` (NEW). Drop `qbank_visual_index_step{1,2,3}.sqlite3`.

2. **Block builder UI** (replaces current single-Q runner). Tabs/sections:
   - **Mode:** Tutor / Timed (default: Tutor)
   - **Step filter:** chips for Step 1 / 2 / 3 (multi-select; default all on)
   - **Subjects / Systems:** scrollable chip groups from `Subjects` and `Systems` tables; multi-select
   - **Question pool:** All / Unused / Incorrect / Marked / Wrong-once (track in local SharedPrefs or a small `data/qbank/state.sqlite` written on device)
   - **Count:** slider 1–40, **default 40**
   - **Start Block** button
3. **Runner UI**:
   - Header: timer (counts up in Tutor, down at 1:30/Q in Timed), question N/N, mark/flag toggle, lab-values icon, calculator icon, end-block
   - Body: stem (WebView for rich HTML), choices (tap to select; long-press to strikethrough)
   - In Tutor mode: "Submit" reveals correct answer + explanation immediately below
   - In Timed mode: choices lock on submit; explanations only on review
   - Bottom: prev / next / pause
4. **Review screen** (after end-block): correct %, time, per-subject breakdown, list of questions with explanation drawer.
5. **Lab values sheet** — port the reference table from MedOS (`ExamLabRow` struct in `QuizEngine.tsx`); render as a bottom sheet with 4 tabs (Serum / CSF / Blood / Urine).
6. **State persistence** — `data/qbank/state.sqlite` (writable, app-private), one row per (question_id, status, last_answer, time_ms, marked_at).

**Acceptance**
- Open Q-Bank tab → see block builder (not a question)
- Default block is 40 questions across all steps and subjects
- Mark a Q → it appears in "Marked" pool next time
- Finish a block → see review screen with stats
- Tap explanation figure → opens in zoom viewer

---

### 5.6 First Aid 2026

**Defect #1:** missing entirely.

**Implementation**

1. **Data:** ship `D:\MedOS\data\firstaid_index.sqlite` to `data/firstaid/firstaid_index.sqlite`. Ship the First Aid 2026 PDF in `data/library/books/first_aid_2026.pdf`. Read `D:\MedOS\app\backend\firstaid.py` and `D:\MedOS\app\docs\first_aid_plan.md` for the schema (headings table, page ranges, image snippets).

2. **`ui/FirstAidScreen.kt`** (NEW): hierarchical chapter index (Biochem → Cardio → ...) drawn from `headings` table. Tapping a heading shows the snippet card (use stored `image_url` snippet from the index — these are pre-cropped PNGs from the PDF) and a "Open in PDF" action that jumps to the right page in the Library/PDF reader (§5.8) with the page number.

3. **`ui/FirstAidSnippetSheet.kt`** (NEW): bottom-sheet variant for cross-cutting use. Mirror `D:\MedOS\app\components\firstaid\FirstAidSnippet.tsx`. Should be openable from:
   - First Aid tab itself
   - Search results with `source = 'firstaid'`
   - A "First Aid" chip on AMBOSS/UTD article headers when the article has a matching heading id

4. **Search integration:** First Aid is included in `global_search.sqlite` (§5.1) with `source='firstaid'`. Heading IDs are the `ref_id`.

**Acceptance**
- New "First Aid" entry in bottom nav (or under a "More" overflow if 8 tabs is too many — see §6)
- Tap a chapter → see snippet image of that page
- Tap "Open in PDF" → Library opens to that exact page in fullscreen
- Search "MEN syndromes" → top result is the First Aid heading; tap → snippet

---

### 5.7 Calculators

**Defect #6:** stub today.

**Implementation**

1. Read `D:\MedOS\app\components\calculators\CalculatorHub.tsx` — there is a calculator registry with field schemas (`Field` interface: number/select, units, defaults, hints) and `CalcDetails` (used-for, interpretation, cautions, formula, references).

2. Port the calculator registry to Kotlin as a list of data classes:
   ```kotlin
   data class CalcField(val id: String, val label: String, val type: FieldType, ...)
   data class Calculator(val id: String, val name: String, val category: String, val fields: List<CalcField>, val compute: (Map<String, Double>) -> CalcResult, val details: CalcDetails)
   ```

3. UI: `ui/CalculatorsScreen.kt` shows search + categorized list (Cardiology, ICU, Renal, OB, etc.). Tap a calc → form screen with chips for unit toggles, number keyboards for inputs, sticky result card at the bottom updating live.

4. Recently-used calcs pinned at top (SharedPrefs).

5. **First batch to port** (most-used; do these before fancy ones): CHA₂DS₂-VASc, HAS-BLED, MELD, MELD-Na, Wells PE, Wells DVT, GFR (CKD-EPI 2021), Corrected calcium, FENa, A-a gradient, Anion gap, Maintenance fluids, ABG interpreter, BMI, BSA (Mosteller), ASCVD risk, CURB-65, GCS, NIHSS, APACHE II.

**Acceptance**
- Calculators tab loads with grouped, searchable list
- Each calc has formula, interpretation, and "Uses" panel matching MedOS web
- Inputs accept unit toggles (e.g., creatinine mg/dL ↔ µmol/L)

---

### 5.8 Library / PDF reader

**Defect #5:** current reader uses `android.graphics.pdf.PdfRenderer` which is the **wrong** engine for large medical textbooks — no text layer, no outline, no smooth fling, render-per-page on the UI thread, breaks above ~200 MB PDFs.

**Implementation**

1. **Switch engine** to **PdfiumAndroid** (`com.github.barteksc:pdfium-android:1.9.0`) or — preferred — **PSPDFKit-Android-Free alternative**: use the [`barteksc/AndroidPdfViewer`](https://github.com/barteksc/AndroidPdfViewer) wrapper, which is built on Pdfium and provides outline, double-tap zoom, page-cache, and smooth scroll out of the box.
   ```gradle
   implementation 'com.github.barteksc:android-pdf-viewer:3.2.0-beta.1'
   ```

2. **`ui/LibraryScreen.kt` rewrite** with two modes:
   - **List mode**: cards for each book in `data/library/books/`, with cover (use first-page thumbnail, cached), title, page-count, last-read page.
   - **Reader mode**: full-screen `PDFView` (Android view) with:
     - **Immersive fullscreen** (hide system bars via `WindowInsetsController.hide(systemBars())`)
     - **Outline drawer** (left edge swipe) — built from Pdfium bookmarks (`PDFView.getTableOfContents()`); fall back to `book_chapter_index.sqlite` for books without bookmarks
     - **Pinch + double-tap zoom**, smooth fling scroll (Pdfium does this)
     - **Page jump** field in top bar; **page thumbnail strip** (bottom edge swipe-up) using `PdfiumCore.openPage(...).renderPageBitmap(...)` on IO dispatcher
     - **Last-page memory** per book in SharedPrefs (`book_<sha1(path)>_page`)
     - **Search-in-PDF** using `PdfiumCore.getPageText()` — for large books precompute & cache per-page text in a per-book sqlite (`data/library/textcache/<bookId>.sqlite`)
     - **Brightness slider** + dark-mode invert toggle

3. **Harrison's-sized books**: the current implementation loads the whole `ParcelFileDescriptor` on the main thread. Pdfium handles this via memory-mapped IO — works fine for 500+ MB. Disable `swipeHorizontal` (use vertical scroll), set `pageSnap = false`, `autoSpacing = false`, enable `enableAntialiasing = true`, `setNightMode(false)` (handle invert in app).

4. **Books to bundle** (10 max — owner to confirm). Suggested initial set:
   - Harrison's Principles of Internal Medicine, 21e
   - First Aid for the USMLE Step 1 2026
   - First Aid for the USMLE Step 2 CK
   - Kumar & Clark's Clinical Medicine
   - Davidson's Principles & Practice of Medicine
   - Robbins Basic Pathology
   - Sabiston Textbook of Surgery
   - Williams Obstetrics
   - Nelson Essentials of Pediatrics
   - DSM-5-TR (psychiatry reference)

5. **Cross-source jumps** — when a `book://<bookId>/<page>` URI is dispatched (from Search or First Aid), Library opens that book at that page in reader mode.

**Acceptance**
- Open Harrison's → reader is responsive, scroll is smooth, fullscreen works
- Tap menu → outline drawer with chapter hierarchy
- Search "myocardial infarction" inside the book → hit list with page numbers, tap to jump
- Pinch-zoom works; double-tap toggles 1×/2.5×
- Last page is remembered when you reopen the book

---

### 5.9 Reference popups (glossary, concept links)

`ui/GlossaryBottomSheet.kt` already works. Keep, but:
- Ensure it's invokable from inside the WebView reader (§5.2/§5.3) via the `term://` URL scheme.
- Show "Related concepts" using `data/glossary/concept_links.sqlite` (already queried by `SearchService.getConceptLinks`).
- Each related concept → tap → navigate via `handleLinkClicked` in `MainActivity.kt`.

---

## 6. UI / UX rules

- **Portrait-only** for v1. `android:screenOrientation="portrait"` on MainActivity. (PDF reader may allow landscape — opt in per screen.)
- **Material 3** dark theme; keep existing `Color.kt` palette (`MedTeal`, `MedGreen`, `MedPurple`, `MedOrange`, `DarkBg`, `DarkSurface`). Add `MedPink` for First Aid.
- **Bottom navigation**: 8 items is too many for a phone. Collapse to: **Home, Search, AMBOSS, UTD, Drugs, Q-Bank, More**. "More" opens a sheet with First Aid, Calculators, Library.
- **Touch targets ≥ 48dp.** Verify with the Layout Inspector.
- **No horizontal scrolling for body text.** WebView content must `width: 100% !important; max-width: 100vw; overflow-x: hidden;` in injected CSS.
- **Reader typography:** base font 16sp, line-height 1.55, reader max-width unset (use full screen width minus 16dp gutters).
- **Top bar in readers**: collapsing toolbar that hides on scroll-down, reappears on scroll-up.
- **Reference sheets** (glossary, lab values, First Aid snippet, calculator hint) are all `ModalBottomSheet`s with skim-handle, dismissable by tap-outside or swipe-down.
- **Edge-to-edge** already enabled via `enableEdgeToEdge()`. Make sure WebViews respect IME and system bar insets — apply `WindowInsets.systemBars.asPaddingValues()` to the parent column.
- **No splash animation** beyond Android's default; first-paint must be the Home tab inside 500 ms once databases are present.

---

## 7. Build environment

- **AGP**: 9.x (current `phone-data` project is on it; if not, the `agp-9-upgrade` skill applies)
- **Kotlin**: 2.x; **JDK 21** for AGP 9
- **Compose BOM**: latest stable
- **minSdk = 28** (Android 9 — covers >97% of devices, and gives access to `WebView` v74+, `PdfRenderer` for thumbnails, modern SQLite)
- **targetSdk = 35**
- **Emulator**: AVD at `C:\Users\saran\AppData\Local\Android\Sdk\emulator\...`. Owner runs on this AVD. Test the build there every iteration.
- **No network permissions** in `AndroidManifest.xml` — this is an offline app. Only declare what's truly needed (currently: nothing).
- **Permissions**: avoid `READ_EXTERNAL_STORAGE` — using `getExternalFilesDir(null)` is permission-free on Android 10+. If sideloading via ADB into that path, no runtime grant is needed.

### 7.1 First-run flow
1. Launch → `MainActivity.onCreate` checks `checkDatabasesExist(context)`.
2. If false → `SetupGuideScreen` shows the directory tree from §4.1 and the target path.
3. If small-DB assets bundled in APK exist → automatically extract from `assets/data/` to `filesDir/data/` (NEW — do this before falling through to `SetupGuideScreen`).
4. Large DBs / PDFs sideloaded via:
   ```
   adb push medos-data-bundle.zip /sdcard/Android/data/com.example.myapplication/files/
   adb shell "cd /sdcard/Android/data/com.example.myapplication/files/ && unzip -o medos-data-bundle.zip"
   ```
5. Tap "Retry Connection" → main UI loads.

---

## 8. Verification checklist (run before declaring any feature "done")

Manual smoke test on the AVD, top-to-bottom:

- [ ] App boots in <2 s on the emulator
- [ ] Bottom nav reaches all primary tabs
- [ ] **Search tab**: query "appendicitis" → top hits include AMBOSS appendicitis article, UTD appendicitis topic, First Aid GI section. Bad results (random LIKE hits) are gone.
- [ ] **AMBOSS tab**: pick any article → renders with figures, formatted tables, headings. Cross-link tap → second article. Long-press term → glossary sheet.
- [ ] **UTD tab**: pick a topic → figures render (not broken `<img>` placeholders). Tables render. "See topic X" → opens X.
- [ ] **Drugs tab**: search "warfarin" → monograph renders. Black-box callout visible.
- [ ] **Q-Bank tab**: shows block builder. Default block count is 40. Start block → Tutor mode question with stem + 5 choices. Submit → explanation appears. Mark a Q → end block → review screen shows stats. Reopen Q-Bank → "Marked" pool has the Q.
- [ ] **First Aid (under More)**: chapter list loads. Tap a heading → snippet image. "Open in PDF" → Library opens to that page.
- [ ] **Calculators (under More)**: list loads, search filters, CHA₂DS₂-VASc input form computes correctly.
- [ ] **Library (under More)**: Harrison's opens, scroll is smooth, outline drawer works, search-in-book returns hits, last page is remembered after close/reopen.
- [ ] **Glossary sheet** opens from inside any reader on long-press of a term.
- [ ] **Rotation locked to portrait** everywhere except optional PDF landscape.
- [ ] **No crashes / no logcat ANRs** during a 5-minute manual run.
- [ ] **App size**: APK under 100 MB (large content sideloaded). Bundle ZIP documented in README with `adb push` instructions.

---

## 9. Things to deliberately ignore

To prevent scope creep, do NOT spend time on:
- Account / login / sync
- Cloud backup, Drive integration
- Notifications, widgets
- Multi-window / foldable / tablet layouts (phone-portrait only for v1)
- iOS parity
- Anki / SRS
- AI chat
- Internationalization (English only)
- Analytics / crash reporting
- Play Store compliance (privacy policy, data safety, asset constraints)

---

## 10. Open questions for the owner (resolve before final polish)

1. Confirm the final list of 10 books to bundle (§5.8.4 is a suggestion).
2. Confirm collapsing Q-Bank step1/2/3 into a single unified DB is acceptable (it is required to drop the "step split" defect — owner already said yes).
3. Confirm packaging strategy: small DBs in APK + large content in sideloaded ZIP (§4.3).
4. Confirm "More" overflow nav (§6) vs. an 8-item bottom bar.

---

## 11. Suggested implementation order

Tackle in this sequence — each step leaves the app in a usable state:

1. **Data pipeline** (§4): write `tools/build_phone_bundle.ps1`, sideload to AVD, confirm `SetupGuideScreen` passes.
2. **Search rewrite** (§5.1): single BM25 query, kill LIKE fallbacks. Most impactful UX fix.
3. **AMBOSS WebView** (§5.2): unblocks the #1 reader.
4. **UTD WebView + graphic resolver** (§5.3): unblocks the #2 reader.
5. **PDF reader rebuild** (§5.8): unblocks Harrison's + First Aid jumping.
6. **First Aid screen** (§5.6): now possible because §5.1 and §5.8 are in.
7. **Q-Bank rebuild** (§5.5): largest piece, but isolated.
8. **Calculators** (§5.7): pure UI, can be parallelized.
9. **Drugs polish** (§5.4) and reference layer cleanup (§5.9).
10. **UX pass** (§6): nav consolidation, font sizes, edge-to-edge insets.
11. **Verification** (§8): run the full checklist on the AVD.

---

*End of handoff. If anything is unclear, the MedOS web app at `D:\MedOS\app\` is the source of truth — read its component or backend reader for the disputed feature, then mirror its behavior in Kotlin/Compose.*
