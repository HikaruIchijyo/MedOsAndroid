# AO Surgery Reference + Ortho Mode — Implementation Handoff

**Status:** plan approved 2026-04-25, not yet implemented.
**Source plan:** `C:\Users\saran\.claude\plans\https-surgeryreference-aofoundation-org-federated-anchor.md`
**Owner of next step:** implementing agent.

---

## What you're building

1. A **scraper** that mirrors `https://surgeryreference.aofoundation.org/` (full site — Orthopedic Trauma, CMF, Spine, Vet, Reconstruction) into `D:\MedOS\data\ao\` so MedOS can serve it offline.
2. A **FastAPI router** (`/ao/*`) that exposes the scraped tree, per-page JSON, figures, and a mesh→region lookup.
3. An **Ortho Mode toggle** inside the existing `/anatomy` 3D atlas. When on:
   - Only `skeletal` + `joints` GLB layers render; other layer toggles are disabled.
   - Right pane swaps from `StructurePanel` to a new `OrthoPanel` showing the AO content tree (region → fracture → AO/OTA classification → leaf) and tabbed sections (Diagnosis, Indications, Approach, Reduction, Fixation, Aftercare, Further reading).
   - Clicking a 3D mesh jumps the panel to the matching AO region. Clicking an AO leaf focuses the camera on the matching mesh(es).
4. A sidebar quick link "🦴 Ortho" that routes to `/anatomy?ortho=1`.

## Important constraints

- **Personal/educational use only.** AO content is copyrighted; do not redistribute the scraped corpus or commit `data/ao/` to git. Add `data/ao/` to `.gitignore` if not already covered.
- **Read `D:\MedOS\app\AGENTS.md` first.** This Next.js install is non-standard — APIs may differ from training data. Per AGENTS.md, read the relevant guide in `app/node_modules/next/dist/docs/` before writing new Next code.
- **Backend is local-only.** No auth on `/ao/*`. Match patterns in `app/backend/main.py` and the existing routers (`glossary.py`, `library.py`, `search.py`).

## Files to create / edit

| Path | Action | Notes |
|---|---|---|
| `app/scripts/ao_scrape.py` | Create | One-shot crawler, idempotent, `--refresh`, `--only <path>` flags |
| `app/backend/routers/ao.py` | Create | ~120 lines, four GET endpoints |
| `app/backend/main.py` | Edit | Register `ao` router; load `AO_DATA_PATH` from config |
| `app/backend/config.py` | Edit | Add `AO_DATA_PATH = Path(os.getenv("AO_DATA_PATH", r"D:\MedOS\data\ao"))` |
| `app/backend/requirements.txt` | Edit | Add `selectolax`, `Pillow` if missing |
| `app/components/anatomy/AnatomyAtlas.tsx` | Edit | Ortho Mode toggle, layer lock, panel swap, URL param boot, localStorage persist |
| `app/components/anatomy/OrthoPanel.tsx` | Create | Tree + tabs + figures + cross-link nav |
| `app/components/anatomy/orthoMeshMap.ts` | Create | Client wrapper for `/ao/mesh` and reverse lookup |
| `app/components/layout/Sidebar.tsx` | Edit | Add "🦴 Ortho" entry → `/anatomy?ortho=1` |

Reuse — do not reimplement:
- `cleanName()` from `app/components/anatomy/Viewer3D.tsx`
- `meshRegistry` already populated in `AnatomyAtlas.tsx` via `onMeshesLoaded`
- `Viewer3D` highlight/focus props (`focusMesh`, `highlightState`, `hiddenMeshes`)
- `getBackendUrl()` from `app/lib/api.ts`

## Scraper spec (Phase A)

- `httpx` async client, 1 req/sec throttle, exponential backoff on 5xx/429.
- Persistent on-disk cache keyed by URL (cache raw HTML so re-runs don't re-fetch).
- BFS from `/`, restricted to paths starting with `/orthopedic-trauma`, `/cmf`, `/spine`, `/vet`, `/reconstruction`. Skip `/news`, `/login`, `/search`, fragment/query variants, external hosts.
- For each leaf:
  - Breadcrumb chain → canonical hierarchy.
  - Section blocks keyed by H2/H3 (`Diagnosis`, `Indications`, `Approach`, `Reduction`, `Fixation`, `Aftercare`, `Further reading`).
  - `<img>` URLs + captions → download → re-encode webp (max 1200 px wide, q=78) into the page folder.
  - In-scope `<a href>` rewritten to internal `/ortho/<slug>`.
  - HTML sanitized to allowlist: `p, ul, ol, li, b, i, strong, em, br, h3, h4, table, tr, td, th, sub, sup, a`.
- Output layout:
  ```
  data/ao/
    tree.json
    mesh_map.json
    pages/<slug-path>/index.json
    pages/<slug-path>/fig-XX.webp
  ```
- `mesh_map.json` built by string-matching breadcrumb anatomy terms against `meshRegistry` cleanNames (skeletal + joints layers only). Log unmatched to `data/ao/_unmatched.txt`.
- Run report on stdout: pages fetched, bytes on disk, unmatched regions, broken in-scope links.

## Backend spec (Phase B)

`app/backend/routers/ao.py` — four endpoints:

- `GET /ao/tree` → `tree.json`
- `GET /ao/page?slug=...` → per-page JSON
- `GET /ao/figure?slug=...&fig=...` → stream the webp (`FileResponse`)
- `GET /ao/mesh?name=<cleanName>` → `{slugs: [...]}` from `mesh_map.json`

Validate slugs against a path-traversal-safe normalizer. 404 if file missing. Cache `tree.json` and `mesh_map.json` in module-level vars on first read.

## Frontend spec (Phase C)

### Toggle behavior in `AnatomyAtlas.tsx`
- New state: `const [orthoMode, setOrthoMode] = useState(false)`.
- When `orthoMode`:
  - Override `visibleLayers` to `new Set(["skeletal", "joints"])`.
  - In the left rail, render non-skeletal/joints layer rows with `opacity: 0.4`, `pointerEvents: "none"`, and a small badge "Locked — Ortho Mode".
  - Replace `<StructurePanel>` with `<OrthoPanel>`.
- Top-bar button next to "Cut" / "Reset": `<button>🦴 Ortho</button>`, active state styled like the Cut button when on.
- URL: read `ortho` and `slug` from `useSearchParams` on mount; if `ortho=1`, set `orthoMode=true` and pass `slug` to `OrthoPanel` as initial selection.
- Persist `orthoMode` to `localStorage["medos.orthoMode"]` and rehydrate on mount.
- On 3D mesh click while Ortho on: `getRegionForMesh(cleanedName)` → if hit, push selection into `OrthoPanel`.

### `OrthoPanel.tsx`
- Props: `{ initialSlug?: string; selectedMesh: string | null; onFocusMesh: (name: string) => void; onClose: () => void }`.
- Fetch `/ao/tree` once (cache in module scope or React Context).
- Left mini-rail: collapsible tree, scroll-to-current.
- Body: tab strip for the seven sections; tab is hidden if the page lacks that section.
- Render `section.html` via `dangerouslySetInnerHTML` (already sanitized at scrape time).
- Figures: `<img src={\`${getBackendUrl()}/ao/figure?slug=...&fig=...\`}>` with caption + click-to-zoom modal.
- Internal `<a href="/ortho/...">` clicks: `e.preventDefault()`, update internal `slug` state, no route change.
- When a leaf opens, call `getMeshesForRegion(slug)`; if any mesh matches, call `onFocusMesh(meshes[0])`.

### `orthoMeshMap.ts`
- Two functions: `getRegionForMesh(cleanName)` and `getMeshesForRegion(slug)`.
- In-memory `Map` cache keyed by input.
- Network hits go through `getBackendUrl()`.

## How to run

```bash
# 1. Install scraper deps
cd D:\MedOS\app\backend
pip install -r requirements.txt

# 2. Smoke-test on one region (~ a few minutes)
python ../scripts/ao_scrape.py --only /orthopedic-trauma/adult-trauma/proximal-humerus --out D:/MedOS/data/ao

# 3. Full scrape (long — leave overnight)
python ../scripts/ao_scrape.py --out D:/MedOS/data/ao

# 4. Boot the stack
cd D:\MedOS
START.bat
```

## Verification checklist

- [ ] `data/ao/pages/orthopedic-trauma/adult-trauma/proximal-humerus/index.json` exists after smoke test, with non-empty `sections` and `figures`.
- [ ] `curl http://localhost:8002/ao/tree | jq '.children | length'` > 0.
- [ ] `curl 'http://localhost:8002/ao/page?slug=orthopedic-trauma/adult-trauma/proximal-humerus'` returns JSON with title + sections.
- [ ] `/anatomy` loads. Top bar shows the Ortho button.
- [ ] Toggling Ortho Mode hides every layer except skeletal + joints; other layer rows are disabled.
- [ ] Clicking a humeral-head mesh opens OrthoPanel on Proximal humerus.
- [ ] Clicking a section tab renders text + figures.
- [ ] An in-panel cross-link updates the panel and re-focuses the camera.
- [ ] Refreshing `/anatomy?ortho=1&slug=...` while offline still renders the page (figures included).
- [ ] Toggling Ortho off restores the prior `visibleLayers`.

## Open items / follow-ups

- AO/OTA classification code → fracture lookup (search by code).
- Pediatric / Periprosthetic mesh-map curation (the auto-matcher will leave gaps; review `_unmatched.txt`).
- Wire AO content into the existing `/search` (powered by `app/backend/routers/search.py`) once the corpus is stable.
- Bundle `data/ao/` into the eventual Electron build.

## Don'ts

- Don't commit `data/ao/` to git.
- Don't redistribute the scraped corpus.
- Don't add a separate `/ortho` route — Ortho Mode is a toggle on the existing `/anatomy` page.
- Don't bypass the HTML allowlist; rendering raw AO HTML is unsafe.
- Don't rebuild what already exists in `Viewer3D`/`AnatomyAtlas` — extend, don't fork.
