## Decisions (confirmed with user)

1. **Data location:** server-only. Build `data/reference_lookup.sqlite` on disk, served via `/reference/tooltip`. No client-side SQLite-WASM in this phase.
2. **Coverage:** all four reading surfaces — QBank tutor explanations, AMBOSS reader, UTD reader, drug reference + library readers.
3. **First Aid priority:** below AMBOSS, above UTD. AMBOSS wins when both have an entry; FA fills gaps. SESLHDPR remains top *only* for pure-abbreviation expansions (its different role).
4. **Gating:** global app-wide toggle in preferences. QBank tutor mode becomes one consumer of the shared component, not the gate.

### Source priority resolved

| Tier | Source | When it wins | Notes |
|---|---|---|---|
| 0 | SESLHDPR | When term matches an abbreviation expansion | Narrow role — sets `expansion` field, not the body. Doesn't compete for definition slot. |
| 1 | AMBOSS | Default definition source | Highest-ranked definition body |
| 2 | First Aid | When AMBOSS has no entry | Fills gaps, esp. for Step 1 content |
| 3 | UpToDate | Last fallback | Title-only entries in glossary; FA still beats it |
| 4 | Drug reference | Only when term is a drug name | Inline drug card overrides standard tooltip body |

The `lookup` build script applies this order when picking `primary_source` / `primary_def`. Other sources still appear as `source_links[]` buttons at the base of the box.

---

## Execution order

### Phase A — backend & data (1 builder + 1 endpoint)
1. Write `app/backend/scripts/reference/build_reference_lookup.py`. Joins:
   - `reference_entities.sqlite` (entity → aliases → media URLs)
   - `glossary.db` (definitions per source with new priority order)
   - `concept_links.sqlite` (related_ids)
   - `firstaid_index.sqlite` (FA definitions; ignore `figure_refs` — empty for now)
   - Writes `data/reference_lookup.sqlite` with the schema above.
2. Refactor `GET /reference/tooltip` in `app/backend/reference_reader.py` to read from `reference_lookup.lookup` in one indexed SELECT. Preserve current response shape so the extension keeps working.
3. Verify `POST /reference/scan` still uses the existing first-token-bucket index (no change needed). Confirm with a curl test.

### Phase B — shared frontend component
4. Create `app/components/common/ReferenceLayer.tsx`. Responsibilities:
   - Accepts `html: string` and renders into a contained div.
   - On mount and on prop change, schedules a scan in `requestIdleCallback` (fallback `setTimeout 0`).
   - Single linear pass replaces the O(matches × ranges) loop in `AmbossHtml.tsx:466`.
   - Caches TreeWalker output by content-hash (`React.useMemo`).
   - IntersectionObserver gate for long content (>20 KB text).
   - Inline tooltip: portal-mounted, fetches `/reference/tooltip` only on first hover per term, in-memory LRU (~500 entries).
   - `matchPriority()` rewrite with explicit cases for FA (between AMBOSS and UTD).
5. Reference-box UI:
   - Source badge (top-right) using canonical color palette from memory.
   - Definition body (max 340 chars).
   - Up to 3 thumbnail images from `image_urls`. Click → opens origin source.
   - Source action buttons at the base: `[A AMBOSS]`, `[FA First Aid]`, `[U UpToDate]`, `[D Drug]`, etc. — only rendered if `source_links[]` has an entry for that source.
6. Create `app/components/common/useReferenceLayerEnabled.ts` — reads the global toggle (new app preference `referenceLayer.enabled`, default `true`).

### Phase C — wire into readers
7. `components/qbank/QuizEngine.tsx`: replace `<AmbossHtml>` usage with `<ReferenceLayer>`. Remove the structural unmount in exam mode — the global toggle controls visibility now. Tutor/exam toggle keeps controlling whether explanations are *shown*, just not whether they get underlined.
8. `components/amboss/AmbossReader.tsx`: wrap rendered article HTML in `<ReferenceLayer>`.
9. `components/uptodate/UpToDateReader.tsx`: same.
10. `components/drugs/DrugReference.tsx`: same (skip wrapping drug-name terms in their own page; the layer handles self-references).
11. Library/book viewers (anywhere we render extracted PDF text): wrap.
12. Settings UI: add a single toggle "Reference hover tooltips" tied to `referenceLayer.enabled`.

### Phase D — retire old code
13. Delete `app/components/common/DefinitionTooltip.tsx` once nothing imports it. Keep `useDefinitionTooltips()` only if still used; otherwise remove.
14. Remove the inline match-application code from `AmbossHtml.tsx`; it stays as an HTML renderer if needed but loses the hover responsibility. If nothing else uses it after migration, delete the file.

---

## Verification / test plan

1. **Build artifact check.** Run `build_reference_lookup.py`, confirm `data/reference_lookup.sqlite` is created with non-zero row count (expected ~20 K rows). Spot-check 5 terms across sources.
2. **Endpoint check.**
   - `curl -X POST http://localhost:8000/reference/scan?db=step2 -d '{"text":"Patient has CHF and CKD","limit":50}'` → returns match ranges.
   - `curl http://localhost:8000/reference/tooltip?term=CHF` → JSON with `primary_def`, `source_links` (at least AMBOSS + FA), `image_urls`.
3. **Perf check.**
   - Open a QBank explanation with the worst current case (long explanation, many terms). Compare TTFB and time-to-underline-rendered before/after. Target: text visible immediately, underlines applied within 200 ms on warm cache, 500 ms cold.
   - Confirm no nested loops in `ReferenceLayer.tsx` via inspection.
4. **First Aid priority check.** Hover a term where both AMBOSS and FA have entries (e.g. "Wolff-Parkinson-White"). Confirm definition body is AMBOSS, FA button still appears at base.
5. **Coverage check.** Open AMBOSS reader, UTD reader, drug reference, and library reader — confirm underlines render on each.
6. **Toggle check.** Flip preference off, confirm underlines disappear across all surfaces. Flip on, confirm they return.
7. **Extension regression.** Open the Chrome extension on the same content. Confirm it still works — endpoint signature was preserved.

---

## Critical files

- `app/backend/scripts/reference/build_reference_lookup.py` — **new**
- `data/reference_lookup.sqlite` — **new** artifact
- `app/backend/reference_reader.py` — refactor `/reference/tooltip`
- `app/components/common/ReferenceLayer.tsx` — **new**
- `app/components/common/useReferenceLayerEnabled.ts` — **new**
- `app/components/qbank/QuizEngine.tsx` — swap component, remove structural gate
- `app/components/amboss/AmbossReader.tsx` — wrap
- `app/components/uptodate/UpToDateReader.tsx` — wrap
- `app/components/drugs/DrugReference.tsx` — wrap
- Library/book reader components — wrap
- Settings UI — add toggle
- `app/components/common/DefinitionTooltip.tsx` — delete after migration
- `app/components/amboss/AmbossHtml.tsx` — strip hover logic, possibly delete

---

## Out of scope (deferred)

- Client-side SQLite-WASM cache (Phase 2 if profiling shows network is the bottleneck).
- First Aid image extraction — `figure_refs` stays empty until a separate PDF-figure extraction job is run. Image thumbnails come from AMBOSS / QBank / Cliniccons only for now.
- Aho-Corasick scan rewrite — current first-token bucket scan is fine at 30 K terms.
- Annotation persistence (highlights the user makes) — different feature.
