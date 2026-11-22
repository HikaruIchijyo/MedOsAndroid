# MedOS v3 Plan — .zip modules, MedOS main + compat import adapter

## Locked decisions

- **No UI rewrite.** Keep current UI; wire screens one area at a time.
- **Rewrite data/import/storage/discovery core** on `rewrite/data-core`.
- **MedOS v3 is main/canonical.** External/third-party formats are supported via compat import adapters.
- **All modules are `.zip`.** No `.pack`.
- **Smart high compression:** Deflate level 9 for DB/text; Stored for already-compressed media (jpg/png/pdf/mp4/etc.).
- **Whole folder in every ZIP:** DB + images + html + pdf + icons + side files, original relative paths preserved. No silent drops.
- **I build packs here** from `/root/.buddy/work/medos-data-inbox/medos-universal-desktop.zip` into `/root/.buddy/work/medos-packs-v2/`. No PC needed.

## Import speed rules

- Single-pass extract + SHA-256 (no reopen-to-hash).
- No VACUUM, no import-time full `count(*)` scans.
- Reuse ZIP handle, sequential reads, 256 KB buffers.
- Cache created dirs; throttled progress/log.
- Foreground service + app-scope job; closing Logs never cancels.
- Same id+version+hash = instant skip.
- Verify & repair is explicit Developer action.

## Phases

### Phase 0 — Foundation & pack builder
- Freeze v3 manifest spec (`docs/PACK-SPEC.md`) and compat import mapping (`docs/COMPAT-IMPORT.md`).
- Build `tools/build_v3_packs.py`.
- Generate Q-Bank ZIPs from PC zip into `medos-packs-v2/qbanks/`.
- Emit `packs.json`, `SHA256SUMS.txt`, coverage reports.
- **Exit:** Q-bank ZIPs verified, whole-folder, images included.

### Phase 1 — Data core + Q-Banks screen
- ResourceStore, ImportManager, Catalog, foreground-safe import.
- Importers: MedOS v3/v2 zip, external qbank format, single qbank folder/db.
- QBankRepo by schema capability; wire existing QBank UI.
- Media resolver: `media/`, `Images/`, `media-E/`, `base/`, sibling paths.
- **Exit:** all PC qbank packs install fast; questions/images/progress/resume work; external qbank imports.

### Phase 2 — Library / Reader
- Build library ZIPs: AMBOSS lib, UWorld Step 1 lib, UpToDate, books, ACLS, AO.
- Article/UpToDate/PDF/book importers; external article/uptodate compat adapter.
- Wire Library/Reader UI.
- **Exit:** books, articles, UpToDate, images open correctly.

### Phase 3 — Clinical / Drugs / Disease / Glossary
- Build ref ZIPs: drugs, Lexi, Sanford, disease/glossary, rxnorm/anatomy as needed.
- Wire Clinical/Drugs/Disease/Glossary UI.
- Source-health gating (no ghost hits).
- **Exit:** clinical data usable; missing sources explicit.

### Phase 4 — Search / Home / Modules / Logs
- Unified search over capabilities; source health gate.
- Modules metadata/health/verify/repair/delete-all-data.
- Live logs, per-line copy, per-entry skip reasons, draggable sheets.
- Home recents from real visits only.
- **Exit:** app coherent and trustworthy.

### Phase 5 — Advanced compatibility & publishing
- External flashcard/lexi-drugs/visualdx formats: store/verify; readers when scoped.
- User pack spec/tooling; publish `medos-packs-v2/` with checksums/index.
- Migration for old installs. Optional Anki archive.
- **Exit:** publishable ecosystem, user-made ZIPs supported.

## Guardrails

- `.zip` only, no `.pack`.
- Smart compression only (no recompressing JPEG/PDF/MP4).
- MedOS main, compat import adapter.
- No UI rewrite.
- No silent drops.
- No normal-path 37 GB raw import on phone.
- No destructive install (temp + verify + atomic swap).
