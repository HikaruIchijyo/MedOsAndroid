# PC 1.1.5 → mobile parity / gap audit

Static, offline audit of the PC artifact **`MedOS-desktop-1.1.5-cumulative-update.zip`** against the
mobile/desktop-shared app in this repository (`rewrite/data-core`, audited at `5f3ef58`; earlier
baseline `2b05a21`). No network was used, no source/test/manifest file was changed, and no data or
original file on the phone was modified. This document is the only audit deliverable.

## 0. Artifact identity and handling

| Item | Verified value | Evidence |
|---|---|---|
| File name | `MedOS-desktop-1.1.5-cumulative-update.zip` | user-supplied phone artifact |
| Byte size | `260724532` | `stat -c %s` via `phone_phone_shell` |
| SHA-256 | `b73af953c6782f1c997bd0efb36102ad673cfceb94facd54338756102e4893b4` | `sha256sum` via `phone_phone_shell` |
| MD5 | `82f9561b8b890e27071b6e6ccd826542` | `md5sum` via `phone_phone_shell` |
| Integrity | `unzip -t` → `No errors detected` | `unzip -t` via `phone_phone_shell` |
| Contents | 2,565 files / 406,025,467 bytes uncompressed | `unzip -l` tally |
| Extraction | **read-only** to `/sdcard/Download/Buddy/pc-audit-1.1.5/MedOS Update/payload/` | `phone_phone_shell`; 42 GB free |
| Originals | `/sdcard/Download/ABDM/` and `/sdcard/MedOs/` were not touched | audit scope |

All PC-side line citations below are **relative to that extracted payload root**. All mobile-side
citations are **relative to this repository root**. Counts were produced with the shell commands
listed in Appendix A; they are static counts, not runtime measurements.

### 0.1 What this artifact actually is

It is an **update kit**, not a full data distribution. `DISTRIBUTION.md:25-27` says it is extracted
*into an existing complete MedOS folder*, applies code/build changes, and **preserves `data/`** —
so the canonical medical data is external to the kit. Confirmed in the payload:

- **0** `.db`, `.sqlite` or `.sqlite3` files (`find … -name '*.db' -o …` → 0).
- No `DEMO ONLY` string in `docs/` or `README.md` (`grep -ril` → empty).
- `DISTRIBUTION.md:32` claims 22,406 checked source records (22,376 readable + 30 verified empty),
  and `DISTRIBUTION.md:34` explicitly says desktop and Android have **different content sets**.
- `docs/MEDOS_COMPLETE_RELEASE_GUIDE_1.1.5.md:25` states MedOS is software, not a grant of rights to
  third-party content.

Therefore PC "data" claims are treated as **claims about the user's own external dataset**, never as
content we should copy into the app. This matches our invariant `docs/ARCHITECTURE.md:95` ("App ships
no medical data") and `shared/.../data/MedRepository.kt:10-12`.

## 1. Full inventories

### 1.1 PC 1.1.5 surface

| Dimension | Count | Evidence |
|---|---|---|
| Next.js page routes | 26 | `find app -name page.tsx` list in Appendix A |
| Navigation groups / leaves | 5 groups, 32 leaves | `app/components/layout/navigationModel.ts:43-114` |
| TSX components | 122 | `find app -name '*.tsx' \| wc -l` |
| Python backend files | 128 | `find app/backend -name '*.py' \| wc -l` |
| Unique Python HTTP route paths | 198 (`@(app\|router).(get\|post\|put\|delete\|patch)`) | `grep -rhoE … \| sort -u \| wc -l`, Appendix A |
| Next.js API handlers | 2 | `app/app/api/lexi-calc/list/route.ts`, `app/app/api/anki/media/[...path]/route.ts` |
| Bundled calculator definitions | 61 built-ins | `app/components/calculators/CalculatorHub.tsx:164-1330` (`id/name` pairs) |
| Runtime calculator definitions | 35 | `app/public/calc-runtime.js:17-500` (`name:` entries) |
| Bundled JSON data files | 4 of consequence | `app/public/cliniccons_disease_database.json` (2.9 MB), `anatomy_defs.json` (127 KB), `harrisons_database.json`, `harrisons_source.json` |
| 3-D models | 7 GLB, ~162 MB | `app/public/models/{skeletal,cardiovascular,joints,lymphoid,nervous,visceral,muscular}.glb` |
| Bundled images | 701 JPG | `find payload -iname '*.jpg' \| wc -l` |

**PC navigation leaves** (`navigationModel.ts:43-114`), used as the comparison spine:

- Q-Bank (`:45-65`): Step 1 / Step 2 CK / Step 3 (UWorld + AMBOSS each), Mehlman HY, NBME
  Assessments, CMS / Subject.
- Databases (`:68-79`): UpToDate, AMBOSS, UWorld Library, Bookshelf, Diseases, Drug Reference,
  Sanford Guide, UTD DDx.
- 3D Atlas (`:82-87`): 3D Anatomy, Orthopedics (`?ortho=1` filter).
- Emergency (`:90-97`): Cardiac arrest, Bradycardia, Tachycardia, Post-Arrest Care
  (`/acls?algo=…`).
- Tools (`:100-112`): UpToDate Pathways, Calculators, Lexi, Chat, UMLS Lookup, Flashcards/Anki,
  Differential, Lab Panels, Concept Graph.

Extra PC screens beyond the nav: `/admin`, `/login`, `/content`, `/graph`, `/help`,
`/library/uworld`, `/sanford`, `/utdddx`, `/pathways` (26-route list, Appendix A).

### 1.2 Mobile surface (this repository)

| Dimension | Count | Evidence |
|---|---|---|
| Top-level features | 15 | `shared/src/commonMain/kotlin/com/medos/mobile/ui/Feature.kt:17-34` |
| Explicit route cases | ~40 | `shared/.../ui/MedApp.kt:432-527` |
| Kotlin UI files | 57 | `find shared/.../ui -name '*.kt' \| wc -l` |
| Settings fields | 22 | `shared/.../data/Settings.kt:33-65` |
| Schema signatures | 19 | `shared/.../data/SchemaRegistry.kt:61-204` |
| Source DBs documented | 19 | `docs/DATABASES.md:1` |
| Runnable calculator specs | 55 formula + 22 score | `data/CalcSpecs.kt:102-691`, `data/CalcScores.kt:29+` |
| Calculator catalog entries | 191 | `data/CalcSpecs.kt:965-1287` (`Calculator(` rows) |
| Anki/PDF export | yes | `data/AnkiExport.kt:4-12`, `data/PdfExport.kt` |

UI destinations beyond the 15 features: bookmarks, highlights, notes, logs, help, settings pages,
modules, backup/restore (`ui/sheets/MoreSheet.kt:43-72`, `ui/MedApp.kt:511-527`).

Our app **ships no medical data** (`docs/ARCHITECTURE.md:95`, `data/MedRepository.kt:10-12`,
`docs/DATABASES.md:5-7`). It is a **viewer/player for content the user brings**: packs are verified
files the user copies in, not bundled rows (`docs/PACK-SPEC.md:3-16`, `docs/PACKS.md`).

## 2. Parity matrix

Legend: **PRESENT** = equivalent user-facing capability; **PARTIAL** = adjacent capability exists but
brand-specific screen, data shape or depth differs; **MISSING** = no screen and no data path;
**DEFER** = deliberately not shipped (see §4).

| PC item | Status | Mobile evidence (file:line) | Minimal change / decision |
|---|---|---|---|
| Q-Bank — Step 1/2/3, UWorld/AMBOSS/NBME/CMS/Mehlman (`navigationModel.ts:45-65`) | **PRESENT** | `Feature.kt:23`; `MedApp.kt:445-455`; `SchemaRegistry.kt:68-72`; `docs/DATABASES.md:56-76` | None. All named banks are schema-detected and routed by family. |
| Bookshelf / library (`navigationModel.ts:74`) | **PRESENT** | `Feature.kt:22`; `MedApp.kt:439-444`; `SchemaRegistry.kt:87-100`, `193-197` | None. |
| PDF / EPUB reader (route `/library`, guide `:504+`) | **PRESENT** | `MedApp.kt:441-444`; `ui/screens/PdfReaderScreen.kt:92-94`; `PdfExport.kt` | None. |
| Diseases (`navigationModel.ts:75`) | **PRESENT** | `Feature.kt:32`; `MedApp.kt:464`; `SchemaRegistry.kt:183-187` | None. |
| Drug Reference (`navigationModel.ts:76`) | **PRESENT** | `Feature.kt:30`; `MedApp.kt:460`, `501-505`; `SchemaRegistry.kt:152-168`; `docs/DRUG_DATA.md:8-65` | None. |
| 3D Anatomy / Orthopedics (`navigationModel.ts:85-86`) | **PRESENT** (cosmetic: no `?ortho=1` URL) | `Feature.kt:33`; `MedApp.kt:465-466`, `489-499`; `SchemaRegistry.kt:198-202` | Optional: add an Ortho filter chip; no new screen. |
| ACLS — cardiac arrest live mode (`navigationModel.ts:93`) | **PRESENT** | `Feature.kt:29`; `MedApp.kt:461`; `ui/screens/DetailScreens.kt:1230-1343` | None. |
| ACLS — Bradycardia / Tachycardia / Post-Arrest (`navigationModel.ts:94-96`) | **PARTIAL** | Only `AclsScreen` rhythm-based arrest clock exists (`DetailScreens.kt:1298-1330`); no `algo=` route in `MedApp.kt:432-527` | Add three algorithm tabs to `AclsScreen`, using user-installed AHA PDFs (`DetailScreens.kt:1260-1280`). |
| Calculators — 61 built-ins (`CalculatorHub.tsx:164-1330`) | **PARTIAL** (59/61; see §3) | 55 specs `CalcSpecs.kt:102-691`, 22 scores `CalcScores.kt:29+`, 191 catalog `CalcSpecs.kt:965-1287` | Port 2 missing formulas (Winter's, Glasgow-Blatchford). |
| Calculator live Lexi/MDCalc catalog (`app/api/lexi-calc/list/route.ts:34-85`) | **DEFER** | Source file `data/WSA/mdcalc-live/catalog/mdcalc-live-catalog.compact.json` is **not in the kit**; our fixed catalog `CalcSpecs.kt:965-1287` is complete for what we ship | Cannot count or port from this artifact; no network allowed. |
| Flashcards / Anki (`navigationModel.ts:108`) | **PARTIAL** | `Feature.kt:24`; `MedApp.kt:479`; `data/AnkiExport.kt:4-12` (export only); `data/QuizProgress.kt` | PC reviews an Anki collection; ours reviews wrong answers and **exports** text decks. Add `.apkg` import only if users ask. |
| Search + concept linking (guide `:21`) | **PRESENT** (search) / **DEFER** (graph UI) | `Feature.kt:21`; `MedApp.kt:435-438`; `SchemaRegistry.kt:144-150` | Global FTS present; graph is data-only. |
| Settings (`navigationModel.ts` app section, guide `:1377-1387`) | **PRESENT** except accounts | `Settings.kt:33-65`; `MedApp.kt:517-527`; `ui/screens/SettingsScreens.kt` | PC login/admin/API-key settings are desktop-server concerns. |
| UpToDate reader (`navigationModel.ts:71`) | **PARTIAL** | Generic `article`/`uptodate` readers `SchemaRegistry.kt:81-90`, `MedApp.kt:472-477`; no `/uptodate` route | Brand-specific shell not needed; content is readable verbatim. |
| AMBOSS reader (`navigationModel.ts:72`) | **PARTIAL** | Same generic reader + `SchemaRegistry.kt:87-91` | Cosmetic branding difference only. |
| UWorld Library (`navigationModel.ts:73`) | **PARTIAL** | Q-Bank handles UWorld banks (`Feature.kt:23`); no separate library route | Cosmetic separation; same content reachable. |
| Sanford Guide (`navigationModel.ts:77`) | **PARTIAL** | `sanford_topics` + `sanford` path token in drug schema `SchemaRegistry.kt:162,165`; no screen | Add a Sanford filter to Drugs if data is present. |
| UTD DDx (`navigationModel.ts:78`) | **PARTIAL** | `ddx.v1` schema recognized `SchemaRegistry.kt:171-176`; no route in `MedApp.kt:432-527` | Add a small DDx reader over `ddx` tables; data comes from user packs. |
| UpToDate Pathways (`navigationModel.ts:103`) | **PARTIAL** | `pathways`/`pathway_graph` recognised as aux/search feed `SchemaRegistry.kt:135-143`; no screen | Same as DDx; keep hidden until a reader exists. |
| UMLS Lookup (`navigationModel.ts:107`) | **MISSING** | `umls-index` is a *hidden search feed* `SchemaRegistry.kt:109-117`; no screen | Defer: needs UMLS data the user must supply; no UI in `Feature.kt:17-34`. |
| Lab Panels / LOINC (`navigationModel.ts:110`, guide `:698`) | **MISSING** | No `labs` role in `SchemaRegistry.kt:61-204`; no route | Defer: no canonical LOINC data in kit. |
| Differential builder (`navigationModel.ts:109`) | **MISSING** | No `differential` route; `ddx.v1` is data-only `SchemaRegistry.kt:171-176` | Defer with UTD DDx reader; requires user DDx data. |
| Concept Graph UI (`navigationModel.ts:111`) | **MISSING** | `concept-graph` feed hidden `SchemaRegistry.kt:130-134`; no screen | Defer: graph DBs are search feeds, not readers. |
| Chat / AI Tutor (`navigationModel.ts:106`, guide `:712`, `:1386`) | **MISSING** | No route; our hard rule forbids network (`docs/ARCHITECTURE.md:94`) | Deliberate defer: needs online provider key/account. |
| Lexi reader (`navigationModel.ts:105`) | **PARTIAL** | `lexi-drugs` schema `SchemaRegistry.kt:153-158` | Drug content readable through Drugs; no brand shell. |
| Content Manager / torrent / LAN sync (`app/app/content/page.tsx`, guide `:494`, `:706`) | **MISSING** | No route; no network permission (`docs/ARCHITECTURE.md:94`) | Deliberate defer: local viewer only. |
| Login / Admin / accounts (`app/app/login/page.tsx`, `admin/page.tsx`, guide `:1377-1383`) | **MISSING** | Only local `profileName` + device lock `Settings.kt:55-59`, `MedApp.kt:519` | Deliberate defer: no server, no accounts. |
| Help (`app/app/help/page.tsx`) | **PRESENT** | `MedApp.kt:515`; `MoreSheet.kt:71` | None. |
| Print (guide HTTP checks, `DISTRIBUTION.md:35`) | **DEFER** | `data/PdfExport.kt` produces files; no print dialog in `MedApp.kt:432-527` | Cosmetic/platform defer; export covers the use case. |
| PC bundled JSON (cliniccons/harrisons/anatomy defs) | **DEFER** | No JSON is shipped in our APK (`docs/ARCHITECTURE.md:95`); anatomy defs consumed from user packs (`README.md:60`) | Do not copy: third-party content + user-owned data (guide `:25`). |
| PC 7 GLB models | **DEFER** | `data/Glb.kt`, `ui/screens/Anatomy3DScreen.kt`, `MedApp.kt:489-499` viewer exists; models come from user packs | Do not copy 162 MB of third-party models. |

## 3. Calculator cross-check (the 61 PC built-ins)

The 61 PC built-in `id/name` pairs were extracted from `CalculatorHub.tsx:164-1330`. Each was checked
against our runnable spec titles (`CalcSpecs.kt:102-691`, `CalcScores.kt:29+`) and the 191-entry
catalog (`CalcSpecs.kt:965-1287`). **59 of 61 are present.** The two exceptions:

| PC calculator | PC source | Mobile status | Minimal change |
|---|---|---|---|
| Winter's Formula | `CalculatorHub.tsx` `id:"winters"`, `calc-runtime.js` name | **MISSING** — no string `Winter` anywhere in `shared/`/`docs/` | Add one formula spec beside A-a Gradient (`CalcSpecs.kt:191-198`): `PaCO2 ≈ 0.7×HCO3 + 20 ± 2`. |
| Glasgow-Blatchford Score | `CalculatorHub.tsx` `id:"glasgow_blatchford"` | **MISSING** — no string `Blatchford` anywhere in `shared/`/`docs/` | Add one score spec in `CalcScores.kt` beside `score(...)` entries. |

Aliases counted as present (same calculator, different wording): `eGFR (CKD-EPI)` →
`Glomerular Filtration Rate by CKD-EPI (2021)` (`CalcSpecs.kt:851`); `TIMI Score (STEMI)` →
catalog `TIMI Risk Score (STEMI)` (`CalcSpecs.kt:1129`, generated worksheet); `Carboplatin Dose
(Calvert)` → `Carboplatin:  Calvert Formula`; `Maintenance Fluids` → `Maintenance Fluid Calculation
for Children` (`CalcSpecs.kt:623`); `Parkland Formula` → `Parkland Formula for Burns`
(`CalcSpecs.kt:354`); `PERC Rule` → `PERC Rule for PE` (`CalcSpecs.kt:361`). These are cosmetic
title differences, not functional gaps.

Our app additionally ships 191 catalog entries and specialties such as Fomepizole, osmolal gap,
lean/adjusted body weight and SI-unit variants (`CalcSpecs.kt:965-1287`) that are absent from the PC
built-in list — parity here is not a one-way deficit.

## 4. Genuine gaps vs cosmetic differences vs deliberate deferrals

- **Genuine, small (worth doing):** 2 calculator formulas (§3), 3 ACLS algorithm tabs, a DDx/Pathways
  reader over already-recognised schemas, a Sanford filter. All need only UI/spec code; no data is
  copied.
- **Cosmetic:** brand-specific shells for UpToDate/AMBOSS/UWorld/Lexi, the PC `?ortho=1` URL, PC
  `algo=` URLs, calculator title aliases, PC print dialog vs our PDF export. The underlying content
  is already read verbatim from user packs.
- **Deliberate deferrals (not gaps):** UMLS graph UI, LOINC labs, Anki collection review, Chat/AI,
  Content Manager/torrent/LAN, login/admin/API keys. They need either network/accounts (forbidden by
  `docs/ARCHITECTURE.md:94`) or third-party data the kit does not contain
  (`DISTRIBUTION.md:25-27,34`, guide `:25`). Our app is intentionally a **bring-your-own-data
  viewer**: this repository and the APK contain no medical data, and no such data is stored here.

## 5. Limitations

- The live Lexi/MDCalc catalog file is external to the kit; its item count is **unavailable**, so no
  claim is made about it (`app/api/lexi-calc/list/route.ts:34-85`).
- No calculator was executed; parity is by definition/name inspection only.
- Backend route counts are static decorator counts; mapped aliases and middleware are not resolved.
- PC docs describe the user's full installation, not this update kit; doc claims were not treated as
  shipped data.

## Appendix A — reproducible counts (offline)

```
# PC payload root P='/sdcard/Download/Buddy/pc-audit-1.1.5/MedOS Update/payload'
find "$P/app" -name 'page.tsx' | wc -l                      # 26
find "$P/app" -name '*.tsx' | wc -l                         # 122
find "$P/app/backend" -name '*.py' | wc -l                  # 128
grep -rhoE '@(app|router)\.(get|post|put|delete|patch)\("[^"]+"' "$P/app/backend" \
  | sed -E 's/^.*\("//;s/"$//' | sort -u | wc -l            # 198
find "$P" -type f \( -name '*.db' -o -name '*.sqlite' -o -name '*.sqlite3' \) | wc -l  # 0
find "$P" -type f -iname '*.jpg' | wc -l                    # 701
grep -o 'id: "[^"]*", name: "[^"]*"' "$P/app/components/calculators/CalculatorHub.tsx" | wc -l  # 61

# Mobile repo root R='/root/.buddy/work/medos'
find "$R/shared/src/commonMain/kotlin/com/medos/mobile/ui" -name '*.kt' | wc -l          # 57
awk 'NR>=965 && NR<=1290 && /^    Calculator\(/ {c++} END {print c}' \
  "$R/shared/src/commonMain/kotlin/com/medos/mobile/data/CalcSpecs.kt"                  # 191
```
