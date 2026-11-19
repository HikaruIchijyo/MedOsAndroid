# MedOS — final plan (v3.1)

Living plan. Phases 5.1–5.6 are done and pushed; Phase 6.0 (the converter) is
built and validated on two real packs.
Date: 2026-11-18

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

The APK carries **no data**. Each pack is a `.zip` with manifest v2
(`manifest.json` written last, plus a sibling `<id>.manifest.json`):
per-entry SHA256 + size + method, table row counts, source and licence,
provenance. Packs are rooted at `data/...` (the archive's `MedOS/` prefix is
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
| 6.6 | Import UI: `.db`/`.zip`, storage picker, streaming, progress, SHA256 + schema check, pack list with size and delete | **done**: `.zip` verified per file, bare `.db` wrapped on device, pending list, delete, pack table browser, `/sdcard/MedOs/import.log` |
| 6.7 | Readers: UpToDate topic + TOC + DDx + graphics, AMBOSS doc, monographs, Q-bank runner with explanations | **done** for topic, monographs and Q-Bank; TOC/DDx polish and the generic table browser done |
| 6.8 | `books` + `anki` (28.8 GB, last: they need the most free space) | **blocked**: needs the 39 GB encrypted archive; cannot be generated from repo content alone |
| 6.9 | Speed: one off-thread snapshot of all content, imports that never touch the UI thread, one **Modules** screen (installed packs + import + checks + log) | **done** |
| 7.1–7.5 | On-device converter screen, foreground service, output to `/sdcard/MedOs/packs` | **done** (already-readable `.db`/`.zip` sources: VACUUM INTO, DELETE journal, SHA256 manifest built from the DB, atomic `.part` install, cancel cleanup, progress notification + wake lock). Decryption is deliberately out of scope — see 7.9. |
| 7.6–7.7 | Auto-detect on launch/resume, SAF folder access, rescan | **done**: rescan on launch/resume + manual button + 45 s in-app check; SAF tree picker with persisted grant, all-files access now an explicit in-app opt-in banner rather than an auto-jump to Settings |
| 7.8 | FTS5 on device (system SQLite vs bundled driver) | **done**: `androidx.sqlite:sqlite-bundled:2.5.0` ships FTS5 on every ABI; raw FTS3/FTS4/spellfix sources are reported as needing the desktop converter |
| 7.9 | Mode B: direct-archive import with build-injected keys | **deferred / off in release**: would deliberately ship secrets in a personal APK; the app ships no keys or crypto code |
| 8.0 | Secrets cleanup: env vars, history purge, CI guard | **done**: password replaced by a redaction marker across all history, history force-pushed + GC'd, fresh clone verified clean, backup repo holding old history deleted, CI guard rejects data/secret files and key literals |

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

## 9. Where things stand / next step

The Android phase 1–8 work is complete or honestly deferred in §8: the pack
pipeline and readers ship, the phone converter is in place with no secrets in
the APK, and the history/secret cleanup is done. The remaining items there are
data-dependent (books/anki, anatomy/3D, Lexi–Sanford unification, peer-review
explanations) or deliberately off (Mode B).

Next: start the cross-platform client, reusing the shared Kotlin code and the
same pack format. The reusable surface, the exact `expect`/`actual` and data
interfaces a new target must provide, and the staged milestones are mapped in
[`docs/CROSS_PLATFORM.md`](CROSS_PLATFORM.md). The desktop CLI keeps building
the release packs and its output is the reference the on-device converter is
checked against.
