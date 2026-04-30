# Phase 1 Handoff — Finish What's Left

You are a Claude Code agent picking up MedOS mid-Phase-1 from the VS Code workspace at **`D:\MedOS`**. A previous agent and the user have already completed most of Phase 1. Your job is to finish the remaining items, verify the whole thing works end-to-end, and leave the project ready for Phase 2 (Electron packaging).

**You have full autonomy within the scope below.** Don't ask permission for every small choice — read the code, make the call, explain in your commit messages. Only escalate to the user on the items explicitly flagged `ASK-USER`.

---

## Orientation (read first)

- **App root:** `D:\MedOS\app` — Next.js 16 (App Router) frontend + FastAPI backend under `app\backend`.
- **Config:** `app\backend\config.py` — single source of truth for paths; **use it, don't hardcode**.
- **Data root:** `D:\MedOS\data` — UpToDate (decrypted, 7.66 GB SQLite), AMBOSS (decrypted, 1.33 GB), UWorld STEP2/3, books, FAISS/BM25 output dirs (currently empty).
- **Models:** `D:\MedOS\models` — `bge-large-en-v1.5` (1024-dim, local) and `bge-reranker-v2-m3` already downloaded.
- **Starting the app:** `D:\MedOS\START.bat` (kills old procs, spawns backend on :8002, frontend on :3000). `STOP.bat` to kill.
- **Full plan context:** `C:\Users\saran\.claude\plans\d-ml-we-have-bult-snoopy-cat.md` — the original approved Phase 1 plan if you need deeper rationale.

## Verified status (as of handoff)

**DO NOT RE-DO OR "IMPROVE" THESE — they are working and any changes risk regression:**

| § | What's done | Key files |
|---|---|---|
| 1.1 | Workspace consolidation; `config.py` resolver | `app\backend\config.py` |
| 1.2 | Hero: 4 scope pills (`All / Databases / Q-Bank / Clinical Tools`); StatusBar mounted in `app\layout.tsx`; 5 tiles row | `app\app\page.tsx`, `app\app\layout.tsx` |
| 1.3 | **PDF Range fix fully working** — 206 Partial Content + ETag + Cache-Control | `app\backend\routers\library.py:243-334`, `app\components\library\PdfViewer.tsx:122` (`rangeChunkSize: 65536`) |
| 1.5 | Cross-source search code: `GroupedResults`, `RelatedRail`, `TabBar`/`TabBarClient`, `backend/scripts/concepts/build_links.py`, `/search?grouped=true` | `app\components\search\GroupedResults.tsx`, `app\components\reader\RelatedRail.tsx`, `app\components\layout\TabBar*.tsx`, `app\backend\routers\search.py` |
| 1.6 | Glossary code: SESLHDPR xlsx present, `/glossary/lookup` router, `DefinitionTooltip`, `build_glossary.py` script | `app\Clinical Abbreviations List - SESLHDPR 282.xlsx`, `app\backend\routers\glossary.py`, `app\components\common\DefinitionTooltip.tsx`, `app\backend\scripts\glossary\build_glossary.py` |
| 1.8 | Code quality: `main.py` split into routers (`library.py`, `search.py`, `glossary.py`); settings via `config.py` | `app\backend\main.py`, `app\backend\routers\` |

**Guardrails** — don't touch these without a concrete failing test:
- The `/library/pdf` endpoint and `PdfViewer.tsx` — Range support works; leave the pdf.js options alone.
- The router split in `backend/main.py` — don't re-monolithize.
- The 4 scope pills and StatusBar wiring on the home page.
- The TabBar client mount in `app/layout.tsx` (line 6, 33).

If you find a genuine bug in a working area, fix it narrowly and note it; don't refactor opportunistically.

---

## What's left (your scope)

Priority order matters. Items 1–2 are the highest leverage because UI is already wired but has no data.

### 1. Build `glossary.db` (unblocks tooltips + abbreviation search)

- **Script:** `app\backend\scripts\glossary\build_glossary.py`
- **Goal:** Produce `D:\MedOS\data\glossary.db` (or whatever path `config.py` defines — check `GLOSSARY_DB`).
- **Source precedence** already coded: SESLHDPR xlsx (rank 0, wins ties) → AMBOSS titles + meta-descriptions → UpToDate topic titles + first paragraphs → optional open lists.
- **Run it:** `cd D:\MedOS\app\backend && python -m scripts.glossary.build_glossary` (or whatever the script's `__main__` expects; read its top-of-file docstring).
- **Expected output:** ~30K+ rows in `glossary(term, expansion, definition, source, source_id)` with FTS5 for lookup.
- **Verify:**
  - `GET http://localhost:8002/glossary/lookup?term=CHF` returns an expansion + short definition with `source="SESLHDPR"`.
  - Hover on "CHF" in any rendered article → `DefinitionTooltip` popover shows content.
  - Search bar query "CHF" shows a definition chip above the grouped results.
- **If the script errors:** fix it. Common likely issues: openpyxl missing (`pip install openpyxl`), SESLHDPR sheet has unexpected column names (adapt, don't redesign the schema), AMBOSS/UTD DB paths needing `config.py` values.

### 2. Build `concept_links.sqlite` (unblocks RelatedRail)

- **Script:** `app\backend\scripts\concepts\build_links.py`
- **Goal:** Populate the DB at the path `config.CONCEPT_LINKS_DB` points to.
- **Approach** already specified: embed every AMBOSS doc title + first-paragraph and every UTD topic title + first-paragraph with `bge-large-en-v1.5` (local at `D:\MedOS\models\bge-large-en-v1.5`), pairwise cosine match top-5, accept similarity > 0.85, store as `concept_links(source_a, id_a, source_b, id_b, similarity)` edges.
- **Compute:** runs on whatever GPU/CPU the user has. No deadline — this can run for 20–60 min. Print progress.
- **Verify:**
  - Table has >15K rows.
  - Open an AMBOSS article for "Heart failure" → RelatedRail shows ≥1 UpToDate link and ≥1 book chapter.
  - Open a UTD topic → RelatedRail populated likewise.
- **Freedom:** if you find the similarity threshold too strict or too loose after a spot-check of 10 concepts, adjust it. Document the choice in the script.

### 3. Dead-code cleanup from §1.2

The home page no longer imports these, but the files and dependencies linger — they bloat the bundle and confuse future readers.

- Delete `app\components\dashboard\Scene3D.tsx`.
- Delete `app\components\dashboard\TilePopout.tsx` **only if** grep confirms nothing imports it (check both `app\` and `components\`). If anything still uses it, leave it.
- In `app\package.json`, remove `three`, `@react-three/fiber`, `@react-three/drei`, `@react-three/postprocessing` **only if** nothing in `app/anatomy/` or `components/anatomy/` imports them. ⚠️ The 3D anatomy viewer at `/anatomy` uses three.js — **keep these deps if `Viewer3D.tsx` still imports them**. Grep before you delete.
- Run `npm install` after any `package.json` change; commit the updated `package-lock.json`.
- Run `npm run build` to confirm no broken imports.

### 4. Purge legacy `D:\ML` hardcoding

- Grep: `rg "D:\\\\ML" D:\MedOS\app\backend\` — audit expects ~28 hits in `scripts/utd_*.py`, `scripts/amboss_*.py`.
- **Rule:** replace every hardcoded `D:\ML\...` path with a `config.py` attribute. If the path doesn't exist in config yet, add it (names like `UTD_CORPUS_V2`, `UTD_BM25_TEXTS`, etc. — match the existing naming convention).
- Don't touch paths under `D:\MedOS\archive\` — that's cold storage.
- **Verify:** `rg "D:\\\\ML" D:\MedOS\app\backend\` returns zero hits after your pass. Run any affected script once to confirm it still works (or at least imports without error).

### 5. RAG index builds (§1.7) — three indexes

- **Scripts:** `app\backend\scripts\rag\build_books.py`, `build_utd.py`, `build_guidelines.py`.
- **Output folders:** `D:\MedOS\data\faiss\{books_v1, utd_v1, guidelines_qbank_v1}` and `D:\MedOS\data\bm25\{...}`.
- **Order** (smallest → largest, so the smallest one unblocks UI integration fastest):
  1. `guidelines_qbank_v1` — ~80K chunks, ~1h. This index needs source PDFs of clinical guidelines that may not yet be on disk. **ASK-USER** before scraping anything if the script depends on specific guideline files — confirm which societies/years they want and where to put the PDFs.
  2. `books_v1` — ~450K chunks, ~6h on GPU. Uses PyMuPDF + Tesseract OCR fallback. If Tesseract isn't installed, skip OCR and emit a warning so the user can install it later (`choco install tesseract` on Windows).
  3. `utd_v1` — ~381K chunks, ~5h. There's a partially-built index (14K done, 3.7%) — **decide**: resume from checkpoint `data\utd_embed_checkpoint.json` if the new build script supports it, or start fresh. Prefer resume if viable; otherwise a clean rebuild is safer and not that much slower.
- **Spec** already defined in the plan: bge-large embeddings, FAISS `IndexFlatIP` normalized (or HNSW for >500K), rank-bm25 in pickles, metadata in parquet, 512-tok chunks with 64 overlap (guidelines use 384/48).
- **Verify each index:**
  - `index.faiss`, `metadata.parquet`, `bm25.pkl`, `config.json` all present.
  - Load test: from a Python REPL, load and run a sample query (e.g., "heart failure management") — top-3 hits should look relevant.
  - Backend `GET /health` reports the new indexes as loaded.
- **Freedom:** you can run these in series or parallel, foreground or background. Use `run_in_background` for long builds and poll when ready. If you hit OOM, fall back to smaller batch sizes; if the user's box is actually big enough, feel free to crank batch size up.

### 6. §1.4 Library page speed — LAST, lowest priority

Only do this after 1–5 ship. The library page works today; this is polish.

- **`components/library/BookLibrary.tsx`:** add pagination (24 books per page, infinite-scroll or paged).
- **Thumbnails:** generate once at index time, store as WebP in `data/books/_thumbs/`. Never regenerate on request. New one-shot script: `app/backend/scripts/library/rebuild_thumbs.py` (uses PyMuPDF + Pillow).
- **Shelf state (user's custom grouping):** move to IndexedDB via Dexie (already a frontend dep). Backend endpoints for shelf state can stay but become a backup/sync path, not the primary store.
- **Backend `/library/books`:** add `?page=&limit=` params; default `limit=24`. Return `Cache-Control: max-age=3600` + ETag on the index timestamp.
- **Verify:** 137-book list paints in <200 ms. Network tab shows no thumbnail regeneration on reload.

---

## Operating principles

- **Small commits, clear messages.** One feature or fix per commit. Branch name: `phase1-finish` or similar.
- **Don't invent scope.** If you notice something tempting outside this list (e.g., "the calculator UI would look better with X"), write it down in `docs/PHASE2_IDEAS.md` — don't build it. Phase 2 will scope packaging; anything else waits.
- **Verify after each item, not just at the end.** Each section has a Verify block — run it before moving on.
- **If blocked, document and move on.** If glossary build fails on an AMBOSS quirk you can't resolve in 30 min, commit what works (e.g., SESLHDPR-only glossary), note the limitation in `docs/KNOWN_GAPS.md`, and proceed to item 2. Perfect is the enemy of shipped.
- **ASK-USER triggers:**
  - Where to source clinical guidelines PDFs for `guidelines_qbank_v1` (item 5.1).
  - Any destructive git action (force-push, branch delete, history rewrite).
  - Any dependency upgrade that crosses a major version (e.g., Next.js 16→17, FastAPI major).
  - Any licensing question (shipping AMBOSS/UTD content outside the user's personal install).

## Final definition-of-done for Phase 1

All of these must be true before declaring Phase 1 complete:

1. `rg "D:\\\\ML" D:\MedOS\app\backend\` returns zero hits.
2. `glossary.db` exists and `/glossary/lookup?term=CHF` returns a SESLHDPR-sourced definition.
3. `concept_links.sqlite` exists and RelatedRail shows cross-source links on at least 80% of UTD/AMBOSS articles tested.
4. All three RAG indexes exist on disk and load into the backend on startup; `/health` reports them ready.
5. Home page bundle smaller than pre-cleanup (`npm run build` and compare `.next` stats).
6. `npm run build` succeeds with zero errors; `ruff check D:\MedOS\app\backend\` has zero errors.
7. The original Verification block in the Phase 1 plan (step 1–9 in `d-ml-we-have-bult-snoopy-cat.md` §Verification) passes end-to-end.
8. A single `docs/PHASE1_COMPLETE.md` exists listing what shipped and any known gaps.

When all eight hold, write a brief PR description and stop. Phase 2 (Electron) starts in a fresh plan.

---

## If something seems wrong with this handoff itself

The previous audit may have missed state. Before starting, spend 5 minutes spot-checking:
- Does `config.py` have the attributes the scripts expect?
- Does `SETUP_DATA.ps1` still describe the current data layout?
- Is `D:\MedOS\data\*` populated or are some folders still empty symlinks?

If you find a material discrepancy, update this handoff doc in place (it's `D:\MedOS\docs\PHASE1_HANDOFF.md`) and mention it in your first commit.

Good luck. The foundation is solid — you're filling in the last gaps, not fighting a broken system.
