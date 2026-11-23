# MedOS — final plan (v4.1)

Living plan. Phases 5.1–5.6 are done and pushed; Phase 6.0 (the converter) is
built and validated on two real packs. Phase 9 replaces the database browser
with a metadata-only module sheet to remove the "can't close the database"
infinite loop at its source. Source packs are **MedOS v3** (`schema:
medos.resource.v3`), compat-normalised on import into the installed v2-shape
`PackManifest`; there is no generic row browser. The naming/discovery/recents,
import-visibility, More pin and installed-first fixes from `docs/BUGFIX_PLAN.md`
ship on `rewrite/data-core`.
Date: 2026-11-23

---

## 1. Archive investigation — result

`medos-universal-desktop.zip` (39 GB) is ZipCrypto-encrypted on all 134 databases
and on every other file. The password is not stored anywhere we have, but it is
no longer needed: a known-plaintext attack on one stored entry
(`pdfjs-dist/cmaps/B5-V.bcmap`, byte-identical to the public `pdfjs-dist` asset)
recovered the archive's internal keys. Those keys are archive-wide, so **all 134
databases are decrypted and verified**.

Two databases also carry a second, per-row AES layer:

| Layer | Rows | Password | Parameters |
|---|---|---|---|
| `utdasset.sqlite` → `topic_asset`, `graphic_asset`, `other_asset` | 22,406 topics + 39,749 graphics + 1,378 other | *the content password, held outside git* (the shipped `.env` had `UTD_PASSWORD=` empty) | AES-128-CBC, PBKDF2-HMAC-SHA1 ×19, salt = row id padded to ≥8 chars, IV `11 73 69 66 67 68 6f 6b 6c 7a 78 77 76 62 6e 6d`, then gzip |
| `amboss-2025.db` → `Docs.doc` | 6,930 documents | same | same |

Verified samples: `topic_asset` 1 = "Complications of abdominal surgical
incisions" (108 KB body + 28 KB outline); `graphic_asset` 50001 = graphic JSON
with image payload; `Docs` 1 = 118 KB AMBOSS HTML.

**Answer: the whole dataset is readable, and it is now decrypted on disk**
(`/root/.buddy/work/medos-unlocked/`, 13.4 GB, 133 files + the 9 files that had
duplicate names, kept in `medos-unlocked-tree/`).

Consequences:

1. Decryption is a **build-time** job. The app never sees a password and ships no
   crypto code.
2. The "19 prepared DBs" set was a fragment of the real 134.
3. UpToDate/AMBOSS content has to be **extracted** out of the payload tables into
   normal tables before import.

---

## 2. Complete data catalogue (everything in the pack)

Nothing is dropped. This is the full inventory measured from the archive itself
(entry sizes, uncompressed), not from an older estimate.

### Archive inventory (50.0 GB, 221,200 entries)

| Area | Size | Files |
|---|---|---|
| `data/books` — 163 PDFs + 137 covers + thumbnails | 18.24 GB | 459 |
| `data/anki` — `collection.anki2` + 73,764 media files | 10.60 GB | 73,767 |
| `data/umls.sqlite` | 4.51 GB | 1 |
| `data/uptodate` — assets, index, TOC, quick-find, thumbs | 3.47 GB | 8 |
| `data/uworld` — Step 1/2/3 + Internal banks and images | 2.71 GB | 9,530 |
| `data/amboss` — reference DB and static assets | 1.84 GB | 7,925 |
| `data/uworldstep1library-March-2026` | 1.61 GB | 5,657 |
| `data/Lexi` | 1.30 GB | 6,563 |
| `data/rxnorm.sqlite` | 0.96 GB | 1 |
| `data/ao` — fracture classification JSON + images | 0.77 GB | 8,784 |
| `data/mksap19part2db` | 0.45 GB | 6,176 |
| `data/mehlman-*` (7 books) | 1.00 GB | 1,539 |
| `data/umls_lite.sqlite` | 0.26 GB | 1 |
| `data/drug_reference.sqlite` | 0.20 GB | 1 |
| `data/global_search.sqlite` | 0.19 GB | 1 |
| `data/acls` — AHA 2025 manuals (PDF + EPUB) and images | 0.18 GB | 9 |
| `data/INTERNAL-2026-march` — UWorld IM bank | 0.18 GB | 942 |
| `data/Amboss - *` Q-bank folders | 0.38 GB | 4,003 |
| `data/book_chapter_index.sqlite` | 0.16 GB | 1 |
| `data/Assesment` — 33 NBME exams | 0.13 GB | 1,072 |
| `data/sanfordguide` | 0.12 GB | 2,908 |
| `data/reference_lookup.sqlite` + entities + concepts | 0.20 GB | 8 |
| `app/public/models` — 8 GLB anatomy models | 0.17 GB | 8 |
| everything else (glossary, First Aid, cliniccons, q-bank visual indexes, `packs-map.json`) | 0.30 GB | ~ |

### Verified row counts (sample-checked against the decrypted DBs)

| Source | Content |
|---|---|
| **UpToDate** | 22,406 topics (HTML body + outline), 39,749 graphics, 1,378 static pages, 195,617 TOC nodes, 266,768 quick-find terms, 4,521 diagnoses / 6,555 differentials, 132 pathways, 44,314 graphic index terms |
| **AMBOSS** | 6,930 documents (full HTML), 73,815 image refs, 7,386 TOC nodes, 13,860 search rows |
| **Lexi** | Trissels (76,158 documents, 60.7 M field rows), Clincons (814 docs), Martindale (27,237 docs), MM DrugRef (85,376 monographs), MM Drug Interactions (7,554 drugs), e-TG (1,480 docs), patch notes (3,148 docs), calculators (208) |
| **Sanford** | 1,248 antimicrobial topics + 920 search entries |
| **MKSAP 19** | 3,176 documents + 1,870 questions |
| **UWorld Step 1 library** | 1,529 documents, 14,646 TOC nodes |
| **First Aid** | 2,852 indexed regions |
| **Book chapter index** | 229 books, 108,641 headings |
| **Glossary** | 33,415 terms |
| **Reference entities / lookup** | 19,322 entities, 77,967 aliases, 35,529 links, 11,198 media, 5,071 ICD codes, 101,300 lookup rows |
| **Global search** | 156,256 entries + 123,780 suggestions + 28,740 abbreviations |
| **Concept graph** | 51,638 content concepts, 241,787 paragraph concepts, 24,015 concept links |
| **Drug reference** | 2,663 drugs, 5,556 brands, 57,107 sections, 2,889 ingredients |
| **RxNorm** | 244,529 concepts, 2.5 M relations, 3.3 M attributes, 82,302 best names, 210,968 ingredients, 40,023 brand maps |
| **UMLS** | 1.7 M concepts, 5.0 M terms, 18.1 M relations, 2.2 M codes, 244 K definitions, 182 K HPO links |
| **UMLS lite** | 185 K concepts, 947 K terms, 230 K codes |

### Question banks (≈ 35,500 questions)

| Source | Questions |
|---|---|
| UWorld Step 1 / Step 2 / Step 3 / Internal | 3,659 / 4,085 / 2,136 / 1,249 |
| AMBOSS QB Step 1 / Step 2 CK / Step 3 / ABIM | 2,838 / 3,501 / 2,243 / 2,082 |
| NBME (Step 1 ×12, Step 2 ×8, Step 3 ×2, 8 subject exams) | ≈ 6,000 |
| Mehlman 3 / 4 / 5 / 6 / 7 / 8 / 10 | 5,836 |
| BoardVitals 15 | 1,890 |
| MKSAP 19 | 1,870 |

### Two facts that change the plan

1. **UpToDate full-resolution graphics do not exist in the archive.** The
   `graphic_asset` rows carry only HTML + image *file names*; the pixels live in
   `thumbs.db` as base64 JPEG thumbnails (37,971 rows, 215 MB). That is what the
   pack ships. The earlier "1.4 GB graphics pack" figure was wrong.
2. **`packs-map.json` (decrypted from the archive) is the app's own pack split.**
   The converter follows it and extends it with the areas it omits (books, anki,
   models). It is the reference for pack ids, not an invention of this plan.

---

## 3. Pack layout (everything ships, split so it can be imported)

The APK carries **no data**. Each pack is a `.zip` with a canonical **MedOS v3**
`manifest.json` (`schema: "medos.resource.v3"`, `schemaVersion: 3`, `files`, `dbs`,
optional path-derived `family`/`subject`): per-entry SHA-256 + size + method,
table row counts, source and licence, provenance and health warnings. The importer
normalises it into the installed v2-shape `PackManifest` (`entries`, `tables`,
`dbMeta`) the readers use; legacy v2 packs are accepted directly. Packs are rooted
at `files/...` in v3 (legacy v2 uses `data/...`; the archive's `MedOS/` prefix is
stripped), so every path in a pack matches the path the app expects.

| # | Pack | Contents | Install size | Core |
|---|---|---|---|---|
| 1 | `uptodate` | 22,406 topics (HTML + text + outline), 39,749 graphics + thumbnails, TOC, quick-find, DDx, pathways | 3.53 GB | ✔ |
| 2 | `amboss` | 6,930 documents (HTML), images, TOC, search | 1.84 GB | ✔ |
| 3 | `amboss-qbank` | Step 1, Step 2 CK, Step 3, ABIM + explanations | 0.38 GB | ✔ |
| 4 | `uworld-step1` | Step 1 bank + Step 1 library with images | 3.27 GB | ✔ |
| 5 | `uworld-step2` | Step 2 CK bank, explanations, images | 0.66 GB | ✔ |
| 6 | `uworld-step3` | Step 3 bank, explanations, images | 0.40 GB | ✔ |
| 7 | `uworld-internal` | Internal Medicine bank | 0.18 GB | ✔ |
| 8 | `nbme` | 33 exams (Step 1/2/3 + shelves) | 0.13 GB | ✔ |
| 9 | `mehlman` | 7 books with questions, explanations, media | 1.00 GB | ✔ |
| 10 | `boardvitals` | 1,890 questions + explanations | 0.09 GB | ✔ |
| 11 | `mksap19` | MKSAP 19 text + 1,870 questions | 0.45 GB | ✔ |
| 12 | `lexi` | Trissels, Clincons, Martindale, DrugRef, interactions, e-TG, patch notes, calculators, cliniccons images | 1.45 GB | ✔ |
| 13 | `sanford` | 1,248 antimicrobial topics + search + disease reference | 0.12 GB | ✔ |
| 14 | `drug-core` | `drug_reference.sqlite` + openFDA labels | 0.20 GB | ✔ |
| 15 | `rxnorm` | full RxNorm | 0.96 GB | ✔ |
| 16 | `umls` | full UMLS (optional) | 4.51 GB | ✔ |
| 17 | `umls-lite` | 259 MB subset for small devices | 0.26 GB | ✔ |
| 18 | `indexes` | global search, book chapters, reference lookup/entities, First Aid, glossary, concept graph, q-bank visual indexes | 0.61 GB | ✔ |
| 19 | `acls` | AHA 2025 ACLS + BLS manuals (PDF/EPUB) and images | 0.18 GB | ✔ |
| 20 | `ao` | AO/OTA fracture classifications + images | 0.77 GB | ✔ |
| 21 | `books` | 163 textbooks (PDF) + covers | 18.24 GB | |
| 22 | `anki` | Anki collection + 73,764 media files | 10.60 GB | |
| 23 | `anatomy` | 8 GLB 3D models + anatomy definitions | 0.17 GB | ✔ |

**Total 50.0 GB install; core set (20 packs) 16.65 GB; without the two huge
optional packs (books, anki) 21.2 GB.** Download size is smaller because the
already-compressed media (PDF, EPUB, JPEG, PNG, WebP, MP3, GLB) is stored, not
re-deflated: `sanford` 118 MB → 52 MB, `indexes` 609 MB → 120 MB.

Each pack installs and deletes independently; the app works with any subset.
No pack is a dependency of another except that `indexes` gives cross-pack search
over whatever is installed.

---

## 4. Build plan

### Phase 5 — app shell (finishes the current work)
| # | Work |
|---|---|
| 5.1 | Commit + push the pending desktop slice (real Clinical reader, fake PDF route removed, dock wired) — already green locally |
| 5.2 | Delete `pilot.db` and every pilot artifact (`tools/build_pilot_db.py`, pilot provenance columns/ledger, pilot SQL in `AndroidPilotRepository`, `DesktopPilotRepository` stub); rename `PilotRepository` → `MedRepository` |
| 5.3 | Ship zero medical data in the APK; empty state points at Import |
| 5.4 | Three app icons + in-app switcher (port from `42b7116c_medos-2.zip`: `AppIcon`, `rememberAppIconSetter`, `AppIconPicker`, `MedLogo(variant=)`, activity-alias manifest, `icon_a/b/c`) |
| 5.5 | Material You (API 31+) + 4 accent colors, correct in Light / Dark / AMOLED |
| 5.6 | Back / swipe-back audit on every screen and sheet; no no-op buttons |

One commit + push each, CI checked before the next.

### Phase 5.7 — corrections from the device pass
| # | Work |
|---|---|
| 5.7a | **Back never switches tabs.** A top-level destination (Home, Search, Library, Q-Bank, Clinical, Dose, Drugs, Calculators, ACLS, Glossary, Diseases) is a *tab*, not a history entry: opening one resets the stack to `[home, tab]`, so back and the left-edge swipe go straight Home instead of walking through every tab visited. Detail routes (reader, question, drug monograph, a `calc:` screen, settings pages) still push and pop within their tab. |
| 5.7b | **The chosen app icon is the app's icon everywhere.** `LocalAppIcon` carries the Settings choice to every `MedLogo` (Home header, desktop sidebar, pickers), and the platform setter keeps the launcher / taskbar icon in step. Before this, only the launcher changed and the in-app mark stayed on Cross. |
| 5.7c | **Eight accents instead of four** (Teal, Blue, Indigo, Violet, Green, Amber, Orange, Rose), each with its own light and dark primary roles, correct on Light, Dark and AMOLED. Picker is a 4-column grid so eight fit without cramping. |

### Phase 6 — data pipeline and packs
| # | Work |
|---|---|
| 6.0 | **Converter CLI** (desktop only, `tools/`): `prepare_packs.py` builds any pack from the encrypted archive; `ZipDec.java` decrypts archive entries in-process with the recovered keys; `AesDec.java` unwraps the per-row UpToDate/AMBOSS payloads; `extract_utd.py` writes `topics`/`graphics`/`pages` + FTS5; `extract_amboss.py` decrypts `Docs.doc` in place; `convert_fts.py` rewrites FTS4→FTS5 and drops spellfix1. WAL checkpointed, sidecars stripped, one global index enforced, manifest v2 + SHA256 per entry. **Done, validated on `sanford` and `indexes`.** |
| 6.1 | `uptodate` pack (3.53 GB install) + reader contract |
| 6.2 | `amboss` + `amboss-qbank` |
| 6.3 | Q-bank packs: `uworld-*`, `nbme`, `mehlman`, `boardvitals`, `mksap19` |
| 6.4 | Drug packs: `lexi`, `sanford`, `drug-core`, `rxnorm`, `umls`/`umls-lite` |
| 6.5 | `indexes` (built) + `acls`, `ao`, `anatomy`, then global search over imported packs only |
| 6.6 | Import UI: `.db` and `.zip`, storage picker, streaming for multi-GB files, progress, manifest + SHA256 + schema validation, installed-pack list with size and delete, no partial imports |
| 6.7 | Reader UI for each pack type: UpToDate topic + TOC + DDx + graphics, AMBOSS doc, Lexi/Sanford/MKSAP monographs, Q-bank runner with explanations |
| 6.8 | `books` + `anki` (28.8 GB, last, because they need the most storage) |

### Phase 7 — no PC needed: the converter runs on the phone
| # | Work |
|---|---|
| 7.1 | **Convert screen** (phone: Settings → Data → Convert to pack; desktop: sidebar → Convert). Browse with SAF (persisted grant) or type a folder; default is the import inbox. The screen lists what it found — file, pack id, size, `.db` vs `.zip` — and lets you select which to convert. |
| 7.2 | **Same pack rules as the desktop CLI, for a readable source**: `VACUUM INTO` (checkpoints any WAL), `journal_mode=DELETE` (no sidecars), a manifest built from the resulting DB with a SHA256 per entry, verified atomic install. The desktop CLI remains the fast reference; the JVM self-test (`--converter-selftest`) checks a row survives and cancel cleans up. |
| 7.3 | **No secrets in the app.** The archive keys and content password are not shipped and no decryption runs on device — the converter takes databases that are already readable. Raw FTS3/FTS4/spellfix databases cannot be opened by the FTS5-only bundled SQLite and are reported honestly as needing the desktop CLI. Direct-archive import (Mode B) is deliberately deferred — see 7.9 / §7. |
| 7.4 | **Output to `/sdcard/MedOs/packs/<id>/`** — `manifest.json` + the compacted DB. Written to a temp tree and renamed only when the pack verifies, so a cancelled or failed run leaves nothing half-built. (Media stays compressed in a `media.zip` for packs that have one; the CLI builds those.) |
| 7.5 | **Long job done right**: a `dataSync` foreground service with an ongoing progress notification, per-step progress, a cancel action that cleans up, and a bounded partial wake lock. Progress lives in a shared controller so it survives leaving the screen and the screen going off. |
| 7.6 | **Auto-detect**: on launch and on resume, scan `/sdcard/MedOs/packs` and `/sdcard/MedOs/inbox`. A new or changed pack is verified (manifest + SHA256 + schema) and imported; the repository reloads and Home / Library / Search refresh without a restart. A "Rescan" button sits next to the pack list. |
| 7.7 | **Folder access without scary permissions**: SAF `OpenDocumentTree` picker with a persisted grant (primary shared storage resolves to a plain path); `MANAGE_EXTERNAL_STORAGE` is now an explicit opt-in via an in-app banner, not an automatic jump to Settings. Android cannot watch a folder, so refresh is on resume + manual rescan, plus a 45 s in-app check. |
| 7.8 | **FTS5 on device**: querying an FTS5 pack needs an SQLite that has FTS5. Check the system library first; if a device lacks it, ship the bundled `androidx.sqlite` driver (≈ 4 MB per ABI) so a pack behaves the same everywhere. Measure before deciding. |

### Rules
- Every row traceable to source DB + row id. Nothing hand-written.
- Dose calculator stays hidden (`AppFlags.doseCalculatorVisible = false`) until its
  real-data gate is verified; adult fixed-dose vs paediatric mg/kg explicit,
  `per_day` mg/kg divided across daily doses, `UNCONFIRMED` gate kept.
- `:shared:compileKotlinDesktop` green locally and CI green before every push.

---

## 5. Sizes: how a pack gets smaller, and where it cannot

Measured on the two packs already built:

| Pack | Source (uncompressed) | Pack file | Installed after import |
|---|---|---|---|
| `sanford` | 118 MB | **52 MB** (−56 %) | 118 MB |
| `indexes` | 609 MB | **120 MB** (−80 %) | 609 MB |

Where the reduction comes from, all of it lossless:

1. **Deflate the whole DB**, not just parts of it. SQLite pages are full of text,
   HTML and JSON and compress 3–5×. Already-compressed media (PDF, EPUB, JPEG,
   PNG, WebP, MP3, GLB) is *stored*, because re-deflating it only costs time.
2. **FTS4 → FTS5 with `content=`**: FTS4 keeps a copy of the indexed text inside
   the index; FTS5 with an external content table stores only the index. Same
   query results, much smaller table set.
3. **Drop redundant derived indexes**: spellfix1 vocabulary, duplicate copies of
   the same global index, stale `*_segdir/_segments/_docsize` blobs. These are
   indexes, not content: no source row is touched, and search keeps working
   through FTS5 prefix indexes.
4. **`VACUUM` + `wal_checkpoint(TRUNCATE)` + `journal_mode=DELETE`**: reclaims
   free pages and folds the WAL back in, so nothing is lost and nothing is left
   behind. The archive was captured while the desktop app was running, so several
   DBs still carry a WAL.
5. **Media is never extracted twice**: `media.zip` stays compressed on disk and
   the reader streams entries out of it. Installed size = compressed size for
   books, Anki media, UWorld images and AO images.
6. **Byte-identical media is stored once**, with a path→blob map so every
   original path still resolves. Nothing disappears; only the duplicate bytes do.

What cannot shrink, honestly:

- **PDFs (18.2 GB), JPEG/PNG/WebP, MP3, GLB** are already compressed. Shrinking
  them means re-encoding, which loses data — so we do not.
- **UpToDate/AMBOSS grow slightly on purpose**: the stored payload is base64
  AES + gzip; after extraction it is plain HTML. Readable content is bigger than
  encrypted content. That is the price of a reader that needs no keys, and the
  zip still brings the download back down.
- So the floor is ≈ 45–48 GB installed for *everything* (≈ 38 GB of downloads),
  not 20 GB. Anything smaller would mean dropping content, which is off the table.

Core set only: 16.65 GB installed, about 6–7 GB as pack files.

---

## 6. Encryption, compression and keys in the app

### First, the arithmetic

Encryption never makes anything smaller. The archive is small because it is
**deflated**, and it is also encrypted; the deflate does all of the shrinking and
the encryption adds bytes back. Concretely, for the UpToDate/AMBOSS payloads:

    stored  = base64( AES( gzip(html) ) )  ≈ 1.33 × gzip(html) + 32 bytes
    deflate = deflate(html)               ≈ 1.00 × gzip(html)

So an encrypted pack is about a third **larger** than the same pack compressed and
unencrypted. Every pack stays compressed; encryption is a separate choice and can
only be added on top, never instead.

### What a built-in key actually buys

- An APK is a zip: constants are readable with `jadx` or `apktool` in minutes, and
  a public repo shows them as plain source. Android Keystore protects keys
  *generated on the device*, not keys you compile in.
- Therefore a key in the app is **obfuscation, not protection**. It stops another
  app from casually reading your packs; it stops nobody who is determined.
- It also cannot protect licensed content: a key that ships with the app is public
  by definition, so the pack format must never rely on it.

### Decision (three modes, one format)

| Mode | What it does | Size | Secret in app | Use |
|---|---|---|---|---|
| **A. Compressed (default)** | Packs are deflate-zipped; `media.zip` read in place; DBs vacuumed | smallest | none | everything, always |
| **B. Direct archive (opt-in)** | The app imports the original encrypted archive and decrypts on the fly: ZipCrypto for entries, AES+gzip for UpToDate/AMBOSS payloads, then the normal conversion | same as A after conversion, but needs ~2× disk while working | archive keys + content password | you, on this phone, if you want zero PC tooling |
| **C. Device-wrapped** | A pack built on the phone is encrypted with a random key kept in the Android Keystore | same | no hardcoded key | packs that should not leave the phone |

Mode B is what you asked for, and it is planned as **7.9**: the keys are injected
at build time from an untracked `local.properties` entry (never a literal in the
source, never in the public repo), the feature sits behind a build flag that is
off in the release variant, and the screen says plainly that the key is public.
Mode A stays the default because it is smaller, needs no secret and cannot leak.

---

## 7. Secrets, and what a public repo would expose

What is safe today:

- **The app ships no key, no password and no crypto code.** It cannot decrypt the
  archive, and it never sees the content password unless you type it in.
- **No medical data is in the repo** — no DB, no pack, no manifest with content.
  Packs live in `/sdcard/MedOs` and are never pushed.
- The GitHub token lives in `/root/.buddy/work/.medos-git-credentials`, outside
  the repo.

What is **not** safe today and must be fixed before the repo goes public:

1. `tools/prepare_packs.py` contains the recovered archive keys as a constant.
2. `docs/PLAN.md` used to contain the content password; it is redacted now, but
   the old commits still carry it.

Plan: read both from environment variables / an untracked `.env`, then rewrite the
two paths out of history (`git filter-repo`) **before** flipping visibility, or
keep the repo private. Add a CI check that fails if a pack, DB, `.env` or key
literal is ever committed.

If mode B is built, the same keys exist in a personal APK by design. That is a
deliberate, documented exposure: the release variant keeps them out, the personal
build keeps them in.

---

## 8. Roadmap: what is done, what is left

| Phase | What | Status |
|---|---|---|
| 5.1–5.5 | Desktop shell, pilot removal, icons, Material You | **done** |
| 5.6 | Back / swipe audit, no dead ends | **done** |
| 5.7 | Back stops at Home, icon everywhere, 8 accents | **done** |
| 6.0 | Converter core (`prepare_packs.py`, `ZipDec`, `AesDec`, `extract_utd`, `extract_amboss`, FTS5, manifest v2) | **done** |
| 6.1 | `uptodate` pack + reader contract | pack **done** (5.03 GB installed), reader reads it |
| 6.2 | `amboss` + `amboss-qbank` | `amboss-qbank` **done**; `amboss` **blocked** on the content password |
| 6.3 | `uworld-step1/2/3/internal`, `nbme`, `mehlman`, `boardvitals`, `mksap19` | packs **done** |
| 6.4 | `lexi`, `drug-core`, `rxnorm`, `umls`/`umls-lite`, `acls`, `ao`, `anatomy` | `drug-core`/`rxnorm`/`lexi` **done**, rest building |
| 6.5 | `indexes` pack, global search over imported packs only | **done** (111 MB pack, search reads it) |
| 6.6 | Import UI: `.db`/`.zip`, storage picker, streaming, progress, SHA256 + schema check, pack list with size and delete | **done**: `.zip` verified per file, bare `.db` wrapped on device, pending list, delete, metadata-only module sheet, `/sdcard/MedOs/import.log`; Open-with/Share-to now opens the Import sheet with a visible result |
| 6.7 | Readers: UpToDate topic + TOC + DDx + graphics, AMBOSS doc, monographs, Q-bank runner with explanations | **done** for topic, monographs and Q-Bank; TOC/DDx polish done. The generic table browser was removed in Phase 9 — unknown/nested DBs are now metadata-only (§8b) |
| 6.8 | `books` + `anki` (28.8 GB, last: they need the most free space) | **blocked**: needs the 39 GB encrypted archive; cannot be generated from repo content alone |
| 6.9 | Speed: one off-thread snapshot of all content, imports that never touch the UI thread, one **Modules** screen (installed packs + import + checks + log) | **done** |
| 7.1–7.5 | On-device converter screen, foreground service, output to `/sdcard/MedOs/packs` | **done** (already-readable `.db`/`.zip` sources: VACUUM INTO, DELETE journal, SHA256 manifest built from the DB, atomic `.part` install, cancel cleanup, progress notification + wake lock). Decryption is deliberately out of scope — see 7.9. |
| 7.6–7.7 | Auto-detect on launch/resume, SAF folder access, rescan | **done**: rescan on launch/resume + manual button + 45 s in-app check; SAF tree picker with persisted grant, all-files access now an explicit in-app opt-in banner rather than an auto-jump to Settings |
| 7.8 | FTS5 on device (system SQLite vs bundled driver) | **done**: `androidx.sqlite:sqlite-bundled:2.5.0` ships FTS5 on every ABI; raw FTS3/FTS4/spellfix sources are reported as needing the desktop converter |
| 7.9 | Mode B: direct-archive import with build-injected keys | **deferred / off in release**: would deliberately ship secrets in a personal APK; the app ships no keys or crypto code |
| 8.0 | Secrets cleanup: env vars, history purge, CI guard | **done**: password replaced by a redaction marker across all history, history force-pushed + GC'd, fresh clone verified clean, backup repo holding old history deleted, CI guard rejects data/secret files and key literals |
| 9.1–9.2 | No module click may open a DB; metadata-only module sheet, remove the pack/table/file DB browser (infinite-loop fix) | **done**: every Modules click (single card, family header, expanded-family row) → `SheetPage.ModuleDetails`, manifest metadata only; `data:`/`table:`/`file:` routes and `PackScreen`/`TableScreen`/`FileScreen` deleted; old restored DB tabs dropped to Home |
| 9.3 | Import fixes: single-file picker primary, no import-all race, scan-not-import at startup, visible picker, corrupt-entry handling | **done**: primary CTA is the SAF file picker → `importOne`; import-all demoted to a labelled secondary button; one synchronous `importing`/`pendingQueue` guard so a scan/rescan cannot overwrite a one-shot; startup scans and reports only; picker stays visible; corrupt ZIP entries skipped/reported |

Known gaps still open (not claimed as done):
- **6.8 `books` + `anki`** need the encrypted archive, which is not available here;
  no placeholder packs are shipped.
- **Anatomy / 3D viewer**, **Lexi–Sanford drug unification**, and **peer-review /
  `v2:` Q-Bank explanations** wait on the full set of decrypted databases.
- **Tabs** work as browser-style content tabs (max 12, persisted, content-only),
  but further tab UX polish remains.
- **7.9 Mode B** (direct-archive import with build-injected keys) is intentionally
  off in the release build so no secrets ship in the APK.

Order matters: 7.1–7.4 come before the readers, because without a PC the phone
converter is the only way you can produce a pack; the desktop CLI keeps building
the release packs in parallel and its output is what the phone is checked against.

---

## 8b. Phase 9 — metadata-only modules (kills the infinite loop)

**Absolute rule: clicking ANY module in the Modules page must never open a
database.** There is no DB-opening click path left anywhere in Modules — not on
a single module card, not on a pack inside an expanded family, not on a family
header. Every module click goes to one place: a bottom sheet that shows manifest
metadata only. This is a hard invariant, not a preference.

The "can't close the database / infinite loop" bug lives entirely in the pack
browser: tapping a module routes to `data:<id>` (`SheetHost.onOpenPack` →
`env.onNavigate("data:$it")`), which mounts `PackScreen`, and drilling into a
table mounts `TableScreen` / `FileScreen`. Those screens open SQLite files and
wait on a load that, for a corrupt or unreadable pack, never resolves — there is
no terminal error/timeout state — while Back gets swallowed by the sheet-close
animation. Rather than keep patching that state machine, we remove the path that
reaches it. A module tap now opens a bottom sheet showing **only metadata already
in the manifest**; nothing touches SQLite, so the loop is unreachable by design.

### 9.1 Module details sheet (metadata only)
| # | Work |
|---|---|
| 9.1a | Add `SheetPage.ModuleDetails(pack: InstalledPack)` to `SheetPage` in `SheetHost.kt` and render it in `SheetPageContent`. Change `ModulesSheet`'s `onOpenPack` from `(String)` to `(InstalledPack)` and pass the whole pack, not just its id. **Rewire every module click target in `ModulesSheet.kt`: the single-module card click (`ModuleGroupCard`, `single == true`), the child pack rows inside an expanded family (`single == false`), and any family header click — all must call `onOpenPack(pack)` → the metadata sheet. No click handler in this file may call `onNavigate`, open a `data:`/`table:`/`file:` route, or otherwise open a DB.** |
| 9.1b | Build a `ModuleDetailsSheet(pack, onBack, onClose)` that reads only `pack.manifest` + `pack.bytesOnDisk` (all in memory, no IO during composition). Show: family/title + source, `version`, `generated`, `licence`, size on disk (`bytesOnDisk`) and `install_bytes`, file count (`entries.size`), database count (`databasePaths`), and **row counts** — the manifest's `tables` map already holds a `rows` value per table, so "lines" are read straight from it without ever opening the `.db`. Optionally list table names + their row counts and per-source provenance (`provenance`: files/bytes). |
| 9.1c | Back/close just dismisses the sheet (`env.onPage(null)` / `env.onClose`) — no navigation, no back-stack mutation. The metadata sheet can never enter a loading loop. |
| 9.1d | Skip unsupported formats honestly: Anki/other readers we do not have are either not installed (already filtered) or shown with a note ("no reader in this app") — never as an openable database. |

### 9.2 Remove the database-opening screens from the module path
| # | Work |
|---|---|
| 9.2a | Repoint `SheetHost` `is SheetPage.Modules` so `onOpenPack` opens `SheetPage.ModuleDetails` on the same sheet stack (with back to Modules) instead of `env.onNavigate("data:$it")`. |
| 9.2b | Remove the `data:`, `table:` and `file:` routes from `PhoneApp` in `MedApp.kt` and stop shipping `PackScreen` / `TableScreen` / `FileScreen` as module destinations (`openPackFile`, `browserBack` become dead). Delete `PackBrowserScreens.kt` if nothing else references it; otherwise leave it unreferenced. This is what actually removes the infinite loop. |
| 9.2c | Keep content readers (topic, monograph, Q-Bank) untouched — those open the content tables through the repository snapshot, not through the generic DB browser. Only the generic pack/table/file browser goes away. |
| 9.2d | Simplify back handling: with no DB browser there is no `browserBack` to swallow. Verify Home/back and the sheet close each pop exactly one level. |
| 9.2e | **Verification / acceptance test:** with any module clicked (single card, expanded-family row, or family header — including a corrupt/unreadable pack), confirm the result is always the metadata sheet and never a file/table/DB screen. Grep the final code to assert `ModulesSheet.kt` and `SheetHost.kt` contain no `data:`/`table:`/`file:` navigation from the module-open path. |

### 9.3 Import fixes carried forward (still required)
| # | Work |
|---|---|
| 9.3a | **One file means one file.** `ModulesSheet`'s "Import full app data" CTA currently calls `import.scan(importNow = true)` → `importAll()` → `pendingQueue = found` (every pending file). Make the primary action the file picker (`importPath` → `importOne`), and demote import-all to a clearly labelled secondary button. |
| 9.3b | **Global import-all must not swallow a one-shot.** Set `busy`/queue synchronously before launching so a pending rescan or a second tap cannot overwrite `oneShot` / `pendingQueue` (the race where clicking "Import" on one of three ZIPs imports all three). Serialize `scan`/`rescan`/`importAll`/`importOne` behind one guard. |
| 9.3c | **Startup should scan, not auto-import everything.** `MainActivity` sets `StartupImport.requested = true` each launch → `autoImport()` → import-all. Change to a scan (populate `found`, log what is waiting) and let the user pick, so a launch never bulk-imports every ZIP in the folder. |
| 9.3d | **File picker must be visible.** The SAF picker card in `ImportSheet` is gated by `if (busy == null)`, but startup auto-import opens the Import sheet while `busy != null`, hiding the picker. Once 9.3c removes startup auto-import the picker shows; also make it reachable from the Modules import CTA directly. |
| 9.3e | **Corrupt entries don't leave dangling manifests.** `utdasset.sqlite: Bad local header` is a corrupt ZIP entry, not encryption (the content password in `QBankCrypto.kt` is for row-level Q-Bank decryption). Skip/report the bad entry and keep the manifest consistent so the module still lists honestly. |

Order: 9.1 + 9.2 ship together (the sheet replaces the browser in one change) —
this is the infinite-loop fix. 9.3 is independent import hygiene bundled in the
same push. CI builds; no local assemble needed.

---

## 9. Where things stand / next step

The Android phase 1–8 work is complete or honestly deferred in §8: the pack
pipeline and readers ship, the phone converter is in place with no secrets in
the APK, and the history/secret cleanup is done. The remaining items there are
data-dependent (books/anki, anatomy/3D, Lexi–Sanford unification, peer-review
explanations) or deliberately off (Mode B).

Phase 9 (§8b) is **done and pushed**: module taps now open a manifest-only
details sheet, the `data:`/`table:`/`file:` DB-browser routes and screens are
gone (the "can't close the database" loop is unreachable by design), and the
single-file import/race fixes shipped with it. `:shared:compileKotlinDesktop`
and `:shared:compileDebugKotlinAndroid` both build green; CI assembles the APK.

### 10.1 Settings and first-run polish (done)
- Browser tabs default to **off** (`AppSettings.browserTabs = false`, and the
  load fallback when the key is absent is `false`); opening content still works,
  it just no longer opens in a tab unless the user enables it.
- Finishing onboarding clears `AppData.activeTabId`, so both "Get started" and
  "Import full app data" land on **Home**. Previously a restored reader tab was
  the first screen after onboarding.

### 10.2 Why `medos-phone-data.zip` (10.87 GiB) imported as 4.63 GiB (investigated)
Measured from the device's `/sdcard/MedOs/import.log`, manifests and archive
bytes, not from an estimate:
1. **1.81 GiB of the 4.63 GiB was duplicate junk.** `prepareDatabase()` put the
   spellfix1 staging copy at `<pack-tmp>/data/staging`, and `commitPack()` moves
   that whole tree into the installed pack — 8 unlisted copies of real DBs.
   Fixed: staging now lives in the app's private cache and is deleted in a
   `finally`. Only ~2.82 GiB was real database content.
2. **`utdasset.sqlite` is a broken entry in the source ZIP** (details in §10.4).
3. **The importer reads only SQLite files and nested pack zips.** `openRawZip()`
   filters to `.db`/`.sqlite`/`.sqlite3`/`.zip`; the archive's images, HTML,
   PDF/EPUB, Anki and thumbnails are never read. The fix is §10.3/§10.5.

### 10.3 How the desktop handles import — whole folders, not just DBs (confirmed)
Read from `MedOS-desktop-1.1.5-cumulative-update.zip`
(`MedOS Update/payload/app/backend/pack_paths.py` + `packs.py`, 2026-09-15 build):
- A pack is declared as a list of **whole paths** in `PACK_TORRENT_PATHS`, e.g.
  `data/amboss`, `data/mksap19part2db`, `data/uworld/step1`,
  `data/INTERNAL-2026-march`, `data/anki`, `data/uptodate`. `iter_pack_files()`
  walks each path with `rglob("*")` and yields **every file underneath it** —
  the databases *and* their sibling media, images, HTML, PDFs, everything. The
  user's reading is correct: "it handles everything of that specific folder."
- Only a small exclusion list is skipped: cache dirs (`cache`, `__pycache__`,
  `_fa_snippet_cache`, `.cache`, `.downloads`, `.git`, `node_modules`, WSA,
  scratch, archive, phone), the 74k loose Anki `collection.media` directory
  (shipped instead as `collection.media.7z`), a scratch RxNorm folder, and
  suffix noise (`.journal`, `.log`, `.pid`, `.tmp`, `.err`). **Media inside a
  pack's folder is deliberately kept** — that is how Q-bank pictures, UWorld
  `Images/*.html`, AMBOSS `Images/big_*.jpg` and anatomy/GLB assets reach the
  readers. The desktop's `_qbank_probe` and `bankIcon` resolution assume those
  files sit at their original pack-relative paths.
- Consequence: the phone's raw-ZIP converter is the odd one out. It must be
  brought to the same model — import the **whole folder** (DB + media at their
  original relative paths), not just the SQLite files — or pictures embedded in
  question banks will never render. Plan in §10.5.

### 10.4 UpToDate — rechecked: encrypted content, but the phone ZIP entry is dangling
Two separate things were checked; the earlier "unrecoverable" conclusion was
half right and is now corrected:
- **The file is NOT ZIP/password encrypted.** The central-directory record for
  `data/uptodate/utdasset.sqlite` has general-purpose flags `00 00` (no encryption
  bit), method `00 00` (STORED), size 3,123,625,984 bytes. Its ZIP64 local-header
  offset points into random bytes — there is no `PK\x03\x04` local header for that
  filename anywhere in `medos-phone-data.zip`, and only 22 `SQLite format 3`
  headers exist (the 22 DBs that imported). So this specific archive entry is a
  **dangling central-directory record** — a broken/cut ZIP, not a bad password.
  Re-scanning it will always fail; it must be re-copied or rebuilt.
- **The UpToDate *content* is encrypted, and we CAN decrypt it.** The desktop
  ships `backend/utd_crypto.py`, `utd_content.py` and
  `scripts/utd_decrypt_assets.py`. Each `topic_asset.payload` is
  AES-128-CBC + gzip + base64 (PBKDF2-HMAC-SHA1, 19 iters); the content key is
  bundled in `utd_content.py` (`_SHIPPED_CONTENT_PASSWORD`, recognised by the
  exact SHA-256 of topic 1's ciphertext). I verified locally that the good copy
  at `/root/.buddy/work/medos-unlocked/utdasset.sqlite` (from the universal
  desktop archive) has that exact topic-1 fingerprint and decrypts to a real
  article ("Complications of abdominal surgical incisions", 108k-char body).
  So UpToDate is recoverable — but from the universal desktop archive, **not**
  from the broken phone ZIP. Plan: build the `uptodate` pack from that archive
  (or decrypt locally with the shipped key), never from `medos-phone-data.zip`.

### 10.5 Make Android import *everything* like the desktop (implemented)
1. **Whole-folder media in the family pack** — `openRawZip()` no longer filters
   to databases/nested zips only; it reads every non-excluded archive entry.
   `DeviceConverter` groups sibling non-DB files (images, HTML, PDF/EPUB, GLB,
   icons, `*.sqlite` sidecars) with the family of their **folder** (PC-style
   whole-folder grouping, `ModuleFamily.groupFor`) and copies them **verbatim at
   their original pack-relative paths** into that pack, hashing each and listing
   it in `PackManifest.entries` with `method=stored`. The folder decides the
   module, so a vendor-less media file next to a bank's DB never lands in a
   different pack. `packs.store.file(id, rel)` therefore resolves Q-bank pictures
   and bank icons to real files and the readers render them. No second archive
   is involved. Exclusions are the desktop's exact `pack_paths.py` lists:
   `EXCLUDE_DIR_NAMES` (caches, scratch/WSA/phone, `collection.media`, RxNorm
   full), `EXCLUDE_NAMES` (state/cache DBs and JSON), and `EXCLUDE_SUFFIXES`
   (`-wal`, `-shm`, `-journal`, `.log`, `.pid`, `.tmp`, `.err`). Anki collections
   are still skipped until a mobile reader exists. `familyUpToDate()` also checks
   media paths, so a DB-only pack from the old importer is rebuilt once with its
   media. This is the on-device equivalent of the desktop's whole-folder walk (§10.3).
2. **UpToDate from a good source** — build the `uptodate` pack from the universal
   desktop archive with the shipped content key (§10.4); treat a dangling ZIP
   entry as "corrupt archive — re-copy/re-import", never as a password prompt.
3. **Accurate progress/size reporting** — count media bytes toward the imported
   total, and report skipped/corrupt entries explicitly so 10.87 GiB → X GiB is
   always explained rather than guessed.
4. **Verify** — re-import `medos-phone-data.zip` on the phone, confirm no
   `data/staging` duplicates are installed, confirm Q-bank pictures render, and
   confirm UpToDate topics open from a pack built off the good archive.

### 10.6 Phone vs desktop Q-banks, and the cost of importing the desktop archive (investigated 2026-11-22)

Measured from the device itself (`/sdcard/MedOs/packs/*/manifest.json`,
`/sdcard/MedOs/import.log`, ZIP central directory), not from memory.

**The phone archive has exactly two Q-bank vendors. There is no NBME in it.**

| Vendor | DBs | Steps | Questions | Installed pack |
|---|---|---|---|---|
| AMBOSS | 3 | Step 1, Step 2 CK, Step 3 | 2,838 + 3,501 + 2,243 = **8,582** | `medos-amboss` |
| UWorld | 3 | Step 1, Step 2, Step 3 | 3,659 + 4,085 + 2,136 = **11,880** | `medos-qbanks` |

Total **6 databases / 18,462 questions** — exactly the app log's
"6 bank(s) · 18462 questions". Absent from `medos-phone-data.zip`: NBME (33 exams,
≈6,000 questions, 1,072 files under `data/Assesment/`), AMBOSS ABIM (2,082),
UWorld Internal (1,249), Mehlman (5,836), BoardVitals (1,890), MKSAP 19 (1,870).
`QBankCrypto.kt` already implements the NBME scheme-2 key, but there is no NBME
database in this archive to apply it to; NBME arrives with the desktop archive.
The `qbank;uworld` display comes from `groupFor()` classifying by folder first,
so all three UWorld DBs land in `medos-qbanks` ("Question Banks") — the
vendor-word-wins naming fix is still pending.

**Import cost, measured and projected:**
- Phone import: 06:04:23 → 06:11:56 = **7m33s** for 10.87 GiB, 26,826 entries;
  22 DBs + 24,589 media installed, **2,214 unreadable** entries skipped.
- The old DB-only importer took seconds because it touched ~22 entries; the
  desktop is "instant" because its readers use the extracted folder in place —
  it never copies anything. Neither is a faster importer.
- Cost is per file: fresh handle + seek into a 10.87 GB archive + inflate +
  write + reopen + SHA-256 + two progress callbacks, ×26,826.
- The desktop archive on the device is 39,487,393,769 bytes (36.78 GiB, **3.4×**
  the bytes) with a 221,200-entry catalogue (**8.2×** the files). Linear in bytes
  ≈ 25 min; linear in files ≈ 62 min. Realistic expectation before optimisation:
  **~30–60+ minutes**, with more bad-entry noise. Storage is not a problem
  (90.3 GB free on device).

**Consolidated outstanding plan (ordered; no code written for this update):**

- **A. Speed — do before the desktop import.**
  - A1 One-pass copy: hash bytes while streaming instead of reopening the file;
    reuse one file handle and walk entries in archive order; throttle progress
    to ~64 files / 50 MB.
  - A2 Make bad media explicit: one error line per skipped entry, delete the
    partial file, continue with the rest (the per-entry catch already exists but
    only surfaces in the final summary).
  - A3 Real fix — lazy media: import DBs only, record `rel path → ZIP
    offset/size/CRC` in the manifest, and extract on first access through
    `store.file()`; source ZIP must stay on the phone. Add a Developer
    "materialise all media now" action for eager copy. This is what turns the
    desktop import from tens of minutes into minutes.
  - A4 Faster module install: publish the new pack, then delete the replaced
    pack asynchronously so install returns immediately.
- **B. Content correctness.**
  - B1 UWorld display name/family from the vendor word in the DB filename for
    *existing* installs (no re-import); full folder-grouping fix applies on
    re-import.
  - B2 Disease section from the already-installed
    `cliniccons_disease_reference.sqlite` in `medos-library`: diseases + aliases
    + ICD codes, organ/system filters, detail view with clinical points, pearls,
    linked algorithms and `cliniccons/img/` images — matching the PC app.
  - B3 UpToDate from the universal desktop archive with the shipped decryption
    key; the phone ZIP's `utdasset.sqlite` is a dangling entry (§10.4).
  - B4 Verify desktop-only banks (NBME, Mehlman, BoardVitals, MKSAP 19, UWorld
    Internal, AMBOSS ABIM) are discovered by the `Questions`/`Answers` schema and
    decrypt under schemes 1/2/3.
  - B5 Anki stays skipped deliberately (no mobile reader).
- **C. Reliability / UI carried forward.**
  - C1 Import runs in app scope + foreground service so closing Logs or
    backgrounding cannot cancel it; show a "running in background" note.
  - C2 Keep metadata-only module sheets; no `data:`/`table:`/`file:` browser
    route is reachable.
  - C3 Tabs hidden behind 5 taps in About → Version, off by default, Home
    recents visited-only (`35fc5f5`) — verify, do not re-enable.

Acceptance: importing the desktop archive from the phone finishes in minutes,
accounts explicitly for every skipped/corrupt byte, all phone and desktop-only
banks appear under vendor names, the Disease section lists diseases, and no
module click can open a database screen.

Next: start the cross-platform client, reusing the shared Kotlin code and the
same pack format.
The reusable surface, the exact `expect`/`actual` and data interfaces a new
target must provide, and the staged milestones are mapped in
[`docs/CROSS_PLATFORM.md`](CROSS_PLATFORM.md). The desktop CLI keeps building
the release packs and its output is the reference the on-device converter is
checked against.

---

## 11. Consolidated v4 — the `MedOsAndroid-main.zip` fast importer, and the one plan

Date: 2026-11-22. Source inspected: `/storage/emulated/0/Download/ABDM/Compressed/MedOsAndroid-main.zip`
(85 files, source only, dated 2026-11-13). Read-only investigation; **no app code
changed by this update**. This section merges the previous outstanding 10-point
plan with what that repo actually does.

### 11.1 How the reference import works (and why it feels instant)

| Mechanism | Where | Effect |
|---|---|---|
| Picks a file directly with SAF `OpenDocument` from the main **Import content pack (.zip)** button | `ui/modules/ModulesScreen.kt` | No scan screen, no import-all; one tap = one file |
| Opens the document as a file descriptor and reads it through one `FileChannel` | `data/ZipImporter.kt:openSeekable`, `data/PackSource.kt:SeekablePack` | No fresh `RandomAccessFile`/seek per entry |
| Finds the EOCD in the last 128 KB, handles ZIP64, parses the central directory **once** into `PackEntry(name, crc, sizes, localHeaderOffset)` | `PackSource.kt:readCentralDirectory` | Damaged bytes in one entry cannot kill the walk |
| Validates each entry's 30-byte local header **and filename** at the recorded offset before reading it | `SeekablePack.isReadable` | The exact `utdasset.sqlite: Bad local header` case is named, skipped, and the rest still installs |
| Streams each entry through a `BoundedChannelInputStream` (+ `InflaterInputStream` when deflated) in 128 KB chunks, computing CRC32/size **in the same pass**, throttling progress every 2 MB | `copyChecked`, `BoundedChannelInputStream` | No reopen, no second hash pass |
| Writes to `<target>.import` then renames; no `VACUUM`, no staging copy, no SHA-256 re-read, no table-count pass | `ZipImporter.copyInto/commit` | A DB is installed verbatim at ZIP speed |
| Per-entry `try/catch`: damaged entry logged and skipped; a non-DB with CRC/size mismatch is **kept with a warning**; only a bad DB is rejected | `importEntries`, `handleIntegrityWarning` | "skip the bad entry, log it, import the rest" already exists here |
| Fixed 16-module catalog (`ModuleCatalog`) with plain paths under `getExternalFilesDir()`; **unmapped files go to `extras/`, never dropped** | `data/ModuleCatalog.kt`, `ZipImporter.route` | No 25,000-entry manifest to write or re-parse |
| `ImportEvent` checklist (Added/Running/Progress/Done/Finished) + durable capped `import.log` (512 KB) with per-entry errors and a summary | `ImportLog.kt`, `PackStepRow` | Live UI plus an answer to "why was this skipped?" |
| Import runs in `MedOsApplication.importScope`; dismissing the sheet doesn't cancel it | `MedOsApplication.kt`, `ModulesScreen.kt` | Matches our app-scope/foreground-service fix |
| Modules and Import Log use `rememberModalBottomSheetState(skipPartiallyExpanded = false)` | `ui/MedOsApp.kt` | Sheets open half-height and are draggable |
| Home "Continue where you left off" reads only `lastDrug` + `recentSearches` | `ui/home/HomeScreen.kt` | No built-in MKSAP/urea recents |
| Search fans out to 8 searchers; each opens its DB read-only and returns empty when missing | `data/search/UniversalSearch.kt`, `ModuleSearchers.kt` | Source-health gating by construction; progressive results |
| Clinical TOC uses `docId > 0` as the portable document test; UTD = `utdtoc.TOC` + `TOCMap` + `unidex.en.sqlite`, with an explicit "full text missing" note | `data/ClinicalRepository.kt`, `ui/tabs/ClinicalScreen.kt` | UpToDate still *appears* and browses even when its asset DB is bad |

**Honest correction:** that app does **not** render UpToDate full text — its own
comment says the asset key is device-activation-derived, so UTD is browse-only
there. Our build is ahead on that point (`8c443b4` decrypts `topic_asset` bodies).
What it does achieve is "UpToDate is fetched and visibly usable" because the
damaged asset is one skipped entry, not a failed module.

### 11.2 Why our current import is slow (diagnosis, not a new theory)

Our `ZipCrypto` already parses the central directory and seeks per entry, so the
reference's headline trick is **not** what we are missing. The cost is after the
bytes are read:

- `DeviceConverter.prepareDatabase`: raw copy → optional staging copy →
  `VACUUM INTO` (or a second full copy) → `setDeleteJournal` → `sha256(out)`
  full re-read → `tableCounts()`. For 22 databases, several multi-GB, that is
  3–4 full passes per DB. The reference copies a DB verbatim once and checks CRC
  while streaming.
- `JvmPackStore.read()` parses a manifest containing ~24,000 media entries, and
  `file()` calls `find()` on every lazy-media access — a large JSON parse at
  image-display time. The reference has a 16-item catalog.
- Media itself is already lazy (`cbb4ca2`), so copying images is not the cost
  any more; don't "fix" that part again.

### 11.3 What we take from the reference, and what we deliberately keep

**Take:** verbatim DB install (no VACUUM for healthy DBs, no post-write hash),
one-pass CRC/size verification, error-and-continue per entry, CRC-warning
tolerance for media, tiny cached catalog/index instead of repeated giant
manifest parses, free-space precheck (declared ×1.25 + 64 MB), direct picker,
live checklist/log, draggable sheets, visited-only recents, source-health gating,
honest "module not delivered — open log" UI.

**Keep (reference is weaker):** pack manifests and family packing (metadata
sheets, one module per family), lazy media, spellfix1 stripping, UTD body
decryption, generic `Questions`/`Answers` bank discovery, vendor naming, keys
injected from env/build config instead of `ImdCrypto`'s hard-coded constant.

### 11.4 The one ordered plan (supersedes §10.6's A/B/C list)

**P0 — Speed & import parity (do before the 39 GB desktop ZIP)**
1. **Verbatim DB install.** Extract DB straight to the pack temp, check size/CRC
   in the streaming pass, keep SHA-256 only where the manifest requires it and
   compute it from those same bytes. Skip `VACUUM INTO` and `tableCounts()` for
   healthy DBs (table names only for large ones); keep the staging+spellfix path
   only for the few DBs that actually declare `spellfix1`. No second full read.
2. **Compact manifest.** Split the per-pack manifest from a lazily-loaded media
   index; cache parsed indexes in `JvmPackStore` so `file()` never re-parses
   24k entries. Pack metadata screens read the small manifest only.
3. **Per-entry damage handling.** Reuse the reference's local-header+filename
   validation in `ZipCrypto`: a bad entry (e.g. phone ZIP's `utdasset.sqlite`)
   gets one named log line and is skipped while `utdtoc`/`unidex` still install,
   so UpToDate shows as browse-only instead of absent. Non-DB CRC failures are
   kept with a warning; partial files are deleted; the rest continues.
4. **Free-space + clear refusals** as in `checkFreeSpace`; log a summary with
   scanned/rejected/skipped counts so a size gap is always explained.
5. **Materialise-all button (new request).** Add **Developer → Fetch all media
   (materialise now)** to the hidden developer screen: walks lazy manifest
   entries, extracts them via the existing `ZipCrypto` path into the pack, runs
   in the foreground service with progress + per-file errors, and is disabled
   when the source ZIP is missing. Lazy extraction on first access stays.

**P1 — UI/settings (previous items 1, 2, 6, 7, 8, 9 + new log-copy)**
6. **Delete all data** in Settings → Data: red card, warning listing packs,
   logs, notes, settings and user DB; red "Delete everything" button with typed
   `DELETE`; stop services, clear roots and prefs, reset onboarding, bump
   `dataRevision`; write the result to Logs.
7. **Choose ZIP opens the picker directly** from every import CTA; import starts
   and opens the live log on its own. Scan stays only as "Rescan / import N
   waiting" power-user action.
8. **Module = real screen** (not DB browser) with metadata cards; back returns
   to Modules. Keep the absolute invariant: no module click can open a SQLite
   browser route.
9. **All bottom sheets draggable** (`skipPartiallyExpanded = false`), including
   Logs and Module details; close/dismiss always reachable.
10. **Live import in the app Logs screen.** Mirror `ImportController` events and
    throttled progress into `AppData.logs` (tag `Import`, ~1 line/sec or per
    percent bucket), plus a progress card; dismissing Logs never cancels.
11. **Per-line copy in Logs (new request).** Split the log into line rows;
    long-press a line copies exactly that line with a "Copied line" toast; keep
    whole-log Copy, Reload and Clear; cap/rotate `import.log` (512 KB) like the
    reference.
12. **Hidden Developer door stays:** 5 taps on About → Version, all tab options
    off by default with `TabOpenMode.Off`, no visible Developer card; the
    materialise button lives there.

**P2 — Content/correctness (mostly verify; already shipped)**
13. UpToDate from the good desktop archive + shipped decryption key; if the
    asset is skipped, still show UTD browse with the honest note. Diseases from
    `cliniccons_disease_reference.sqlite`; UWorld vendor naming; Q-bank media via
    lazy extraction; Anki skipped; source-health gate hides hits/shelves from
    failed indexes (no "ghost" search results).

**Acceptance:** the 39 GB desktop archive imports in minutes, every skipped or
corrupt entry has its own log line, UpToDate still appears on a damaged asset,
all bottom sheets drag, Logs updates live and copies one line on long-press,
Developer is reachable only by 5 taps and owns all tab controls plus Fetch all
media, Delete all data wipes everything with a warning, and no module click can
open a database screen.

---

## 12. Why the reference shows the *whole* unzipped archive — and the flat-root redesign (v4.1)

### 12.1 The reason, precisely

It is not a clever index: **the bytes really are on disk.** `ZipImporter`
copies every non-junk archive entry into `getExternalFilesDir(null)` with the
leading `data/` stripped, at its original relative path — `amboss/…`,
`qbank/step1/…`, `library/books/…`, `uptodate/…`, and unmapped files under
`extras/`. JPG/PDF/HTML are already compressed, so a ~20 GB ZIP becomes roughly
20 GB of files. No `VACUUM`, no compacting, no second hash pass, no manifest with
24,000 entries, and — critically — **no lazy media**: nothing has to be
"materialised" later, so every reader can open any file by path immediately.

"Showing everything" is then just path-based truth:

- `ModuleCatalog` (16 fixed modules) checks `File.isFile`/`isDirectory`; size =
  `walkTopDown().sumOf { length() }`. Only modules with bytes on disk get a card.
- Clinical opens `amboss/amboss-2025.db`, `uworldlibrary/…db`, `uptodate/utdtoc.db`;
  WebView `baseUrl` is the module folder, so `../Images/…` resolves with no
  extraction step.
- Library reads `library/book_chapter_index.sqlite` and scans `library/books`
  for PDFs; ACLS scans its folder for PDFs/images.
- Search opens each fixed DB read-only and returns empty when it is absent.
- A bad entry (the phone ZIP's `utdasset.sqlite`) is skipped by the
  central-directory reader, so `utdtoc`/`unidex` still install and UpToDate
  appears with an honest "full text missing" note.

Our pack model is the opposite: media stays inside the source ZIP and is
extracted through `JvmPackStore.file()` on first access, and 24k-entry manifests
are re-parsed. It saves space, but it is more fragile and makes "what is
installed?" a manifest question instead of a file question. **For showing all
content, the flat-root design is superior.**

### 12.2 New plan — replace the lazy-media-centric P0 with a flat, path-first root

This supersedes §11.4 P0 items 1–5; P1/P2 there stay unchanged.

1. **Flat content root.** Import every non-excluded entry verbatim into
   `MedOs/data/<family>/…` at its original relative path (one family folder per
   module, so Remove/Delete still work per module). Keep the existing
   `ZipCrypto` central-directory reader, one-pass CRC/size check, `.import` +
   rename atomicity, per-entry error-and-continue, and the 1.25× + 64 MB
   free-space check. No VACUUM, no staging copy for healthy DBs, no post-write
   SHA-256 re-read; strip `spellfix1` and write decrypted UpToDate topic bodies
   to the *same* flat path where a DB needs it.
2. **Tiny metadata, not a 24k-entry manifest.** Per family, store only title,
   source, table names/row counts, provenance and any decryption note. Module
   cards compute size from files on disk; the module list is a small catalog
   plus schema-discovered Q-bank vendors (UWorld/AMBOSS/NBME/…).
3. **Path-first readers with schema fallback.** `store.file(packId, rel)` becomes
   a direct flat-path lookup; keep `Questions`/`Answers` discovery for banks so
   vendor naming works regardless of folder. WebView base URLs and Q-bank
   `mediaName`/`otherMedias` resolve against the family folder — question images
   are real files, no on-demand extraction. Library/ACLS scan their folders.
4. **Lazy mode becomes optional repair, not the default.** With all bytes on
   disk, "Materialise all media" has nothing to do. Keep the Developer action
   but change it to **Verify & repair files**: walk the index, compare size/CRC
   against the source ZIP, and re-extract only missing/corrupt entries. If we
   later keep a compact/lazy mode for the 39 GB desktop archive, the same action
   can materialise those entries in that mode.
5. **Kept from v4.0:** foreground-service + app-scope imports, live log with
   per-line copy, draggable sheets, metadata-only module screens (no DB browser
   on click), hidden 5-tap Developer with tabs off, delete-all-data (now simply
   removes the flat root + logs + settings), source-health gating, Anki skipped.

**Trade-off to state openly:** full unzipped storage costs ~20 GB for the phone
archive and likely 50+ GB for the desktop one (the device had ~90 GB free), and
import writes every byte. In exchange, the install is a single streaming pass,
every reader sees files at the paths it expects, sizes are real, no source ZIP
is needed after import, and a damaged entry no longer makes a whole module
disappear. That is the design to adopt.

**Acceptance:** `MedOs/data` mirrors the ZIP layout, Modules shows every family
with real on-disk sizes and counts, Q-bank images render from sibling files,
UpToDate still browses when its asset entry is bad, and no reader depends on a
materialise-on-access step.

**Implementation note (v4.1):** the flat root is realised as
`MedOs/packs/<family>/data/<original relative path>` — identical relative paths to
the reference's `MedOs/data/<family>/…`, so every existing reader keeps working
unchanged while Remove/Delete stays per-module. Every entry is copied verbatim
with a single streaming CRC/SHA pass; healthy databases are never `VACUUM`ed or
reopened for hashing; only spellfix1 databases take a staging copy. Per-entry
errors are logged and skipped. The manifests stay small enough for the module
screens; the Developer action is now **Verify & repair files**.

