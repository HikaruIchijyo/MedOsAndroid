---
name: MedOS improvement roadmap
overview: "MedOS is a Next.js 16 + FastAPI unified clinical study stack (UpToDate/AMBOSS/library, Q-bank, 3D atlas, Lexi calculators, RAG chat). The new Drug Reference is a SQLite FTS5 layer ([`data/drug_reference.sqlite`](d:\\MedOS\\data\\drug_reference.sqlite)) built from Micromedex/UpToDate via [`app/backend/scripts/build_drug_reference.py`](d:\\MedOS\\app\\backend\\scripts\\build_drug_reference.py), served by [`app/backend/routers/drugs.py`](d:\\MedOS\\app\\backend\\routers\\drugs.py), and surfaced in [`app/components/drugs/*`](d:\\MedOS\\app\\components\\drugs) and global search. Below: scope, then prioritized improvements across data, API, UI, performance, and polish."
todos:
  - id: portable-build
    content: Refactor build_drug_reference.py paths to MEDOS_ROOT/config parity; document env and run command
    status: completed
  - id: drugs-by-class-sql
    content: Replace full-table scan for /drugs/by-class with indexed query or normalized class table at build
    status: completed
  - id: sqlite-read-conn
    content: Evaluate shared read-only SQLite connection pattern for drugs/search hot paths
    status: pending
  - id: home-drugs-scope
    content: Add /drugs to Clinical Tools MODULES fans; extend SCOPE_PILLS/tools scope to include drugs
    status: completed
  - id: drugs-ui-deeplink
    content: Sync DrugSearchBar with ?q=; persist ?compare= in router state; sanitise section HTML
    status: completed
  - id: related-links
    content: Populate related_links from utd_topic_id and/or CONCEPT_LINKS_DB
    status: completed
  - id: ui-motion-polish
    content: "Optional: consolidate drug components to Tailwind + light Framer Motion"
    status: pending
isProject: false
---

# MedOS scope and improvement roadmap

## Current architecture (high level)

```mermaid
flowchart LR
  subgraph client [Next app app/]
    Pages[App Router pages]
    DrugsUI[Drug Reference UI]
    SearchUI[Home / GroupedResults]
  end
  subgraph api [FastAPI main.py :8002]
    SearchR[search router]
    DrugsR[drugs router]
    Other[chat diseases library lexi ...]
  end
  subgraph data [Local data MedOS/data]
    DrugDB[drug_reference.sqlite]
    SourceMM[Lexi Micromedex DB]
    SourceUTD[UpToDate SQLite]
  end
  Pages --> SearchUI
  Pages --> DrugsUI
  DrugsUI -->|fetch :8002| DrugsR
  SearchUI -->|fetch :8002| SearchR
  SearchR --> DrugDB
  DrugsR --> DrugDB
  DrugDB -.->|build script| SourceMM
  DrugDB -.->|build script| SourceUTD
```

- **Frontend**: [`app/package.json`](d:\MedOS\app\package.json) — Next 16, React 19, Tailwind 4, Radix, Framer Motion, Dexie (local), R3F for anatomy.
- **Backend**: [`app/backend/main.py`](d:\MedOS\app\backend\main.py) monolith + [`app/backend/config.py`](d:\MedOS\app\backend\config.py) for `MEDOS_ROOT` and paths; CORS for `localhost:3000`; [`getBackendUrl`](d:\MedOS\app\lib\api.ts) uses host + port `8002` (IPv4 `127.0.0.1` for localhost to avoid Windows delay).
- **Drug ref data path**: `DRUG_REF_DB` default `ROOT/data/drug_reference.sqlite` (aligned with runtime). **Build script now resolves paths through `MEDOS_ROOT`/config and environment overrides**, matching [`config.py`](d:\MedOS\app\backend\config.py).
- **Discovery**: Sidebar includes **Drug Ref** ([`Sidebar.tsx`](d:\MedOS\app\components\layout\Sidebar.tsx)); unified search can return a **drugs** group when scope enables it ([`search.py`](d:\MedOS\app\backend\routers\search.py)).
- **Archive**: [`d:\MedOS\archive\precursors\`](d:\MedOS\archive\precursors\) exists (older medical-learning-app); safe to exclude from active work unless mining UI ideas.

---

## Drug Reference — targeted improvements

| Area | Issue / opportunity | Direction |
|------|---------------------|-----------|
| **Build pipeline** | Completed: paths now resolve via config/env rather than absolute `d:/MedOS` | Keep README command/env docs current |
| **`/drugs/by-class`** | Completed for new builds: normalized `drug_class_tags` table; legacy DBs use a narrowed fallback | Rebuild `drug_reference.sqlite` to activate indexed class browsing |
| **SQLite usage** | New connection per request in `_conn()` | For read-only workload: single shared connection (or small pool) + `check_same_thread=False` with lock, or `aiosqlite` + dependency-injected pool; keep WAL + cache PRAGMAs |
| **`related_links`** | Always `[]` in profile response ([`drugs.py` ~523](d:\MedOS\app\backend\routers\drugs.py)) | Populate from `utd_topic_id` (in-app link to `/uptodate?...` if your reader supports topic IDs), [`CONCEPT_LINKS_DB`](d:\MedOS\app\backend\config.py), or disease index crosswalks |
| **FTS / search** | Sanitization strips punctuation; edge cases on short queries | Tune prefix tokenization, consider `snippet()`/`highlight()` for previews; expose `limit`/`offset` for pagination on large result sets |
| **Dose calculator** | Regex on free text ([`/calculate-dose`](d:\MedOS\app\backend\routers\drugs.py)) | UX: surface confidence prominently; optionally store structured dosing rows at build time for high-trust meds |
| **HTML rendering** | [`DrugSectionTab.tsx`](d:\MedOS\app\components\drugs\DrugSectionTab.tsx) uses `dangerouslySetInnerHTML` without sanitization | Add client-side sanitization (e.g. DOMPurify) for defense-in-depth even if sources are trusted |
| **Deep links** | `?q=` handled in comments only in [`DrugReference.tsx`](d:\MedOS\app\components\drugs\DrugReference.tsx); `DrugSearchBar` uses `initialQuery` without syncing when URL changes | `useEffect` to set query from `searchParams`; run search on mount when `q` present |
| **Compare URL** | Compare view from URL loads profiles but [`router.replace("/drugs")`](d:\MedOS\app\components\drugs\DrugReference.tsx) on class browse strips shareable compare links | Persist `?compare=id1,id2` when opening compare; sync state to URL |

---

## Whole-app improvements (beyond Drug ref)

1. **Home hub consistency** — Completed: “Clinical Tools” now includes Drug Ref and the Clinical Tools search scope includes `drugs`.

2. **Performance** — **Backend**: profiling hot paths (`/search`, RAG boot, PDF); consider lazy-loading heavy deps. **Frontend**: dynamic import for 3D/anatomy bundles; virtualization for long drug/class lists if needed; **`React.use` / streaming** where Next 16 helps.

3. **UI / motion** — Drug screens are mostly inline styles; align with Tailwind + existing Radix primitives used elsewhere for spacing, focus rings, and dark mode. **Framer Motion** is already a dependency ([`package.json`](d:\MedOS\app\package.json)): subtle transitions on modal/detail, staggered search results.

4. **Observability** — Structured `/health` already partially described in [`describe()`](d:\MedOS\app\backend\config.py); extend with `drug_reference` existence + counts for ops dashboards.

5. **Legal / licensing** — App integrates proprietary corpora (Micromedex, UpToDate, AMBOSS, etc.). Any “scrape/public mirror” suggestions belong behind **explicit user-supplied licensing** and local-only use documentation (not automation advice here); keep disclaimers visible in Drug ref and dosing tools (already partly present).

---

## Suggested implementation order

1. **Portable build script paths** + document env — unblocks collaborators and CI.  
2. **`/drugs/by-class` SQL fix** + optional connection reuse — biggest perf win per click.  
3. **Home + search scope UX** (`drugs` in Clinical Tools tile and scope pill).  
4. **Drug UI**: URL `q` sync, compare URL sync, HTML sanitization.  
5. **`related_links` v1** (UTD + concept_links).  
6. **Polish**: motion, list virtualization if profiling shows need.
