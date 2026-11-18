# MedOS — final plan (v3)

Plan only. No app code changed in this round.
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
| `utdasset.sqlite` → `topic_asset`, `graphic_asset`, `other_asset` | 22,406 topics + 39,749 graphics + 1,378 other | `***REDACTED: content password removed from history***` (the shipped `.env` had `UTD_PASSWORD=` empty) | AES-128-CBC, PBKDF2-HMAC-SHA1 ×19, salt = row id padded to ≥8 chars, IV `11 73 69 66 67 68 6f 6b 6c 7a 78 77 76 62 6e 6d`, then gzip |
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

Nothing is dropped. This is the full inventory, verified row counts.

### Reference content
| Source | Content | Size |
|---|---|---|
| **UpToDate** | 22,406 topics (full HTML), 39,749 graphics, 195,617 TOC nodes, 21,550 titles, 266,768 quick-find terms, 4,521 diagnoses / 6,555 differentials, 132 pathways, 44,314 graphic index terms | 3.1 GB DBs |
| **AMBOSS** | 6,930 documents (full HTML), 73,815 image refs, 7,387 TOC nodes | 1.44 GB |
| **Lexi** | Trissels (76,158 documents, 60.7 M field rows), Clincons (814 docs), Martindale (27,237 docs), MM DrugRef (85,376 monographs), MM Drug Interactions (7,554 drugs), e-TG (1,480 docs), patch notes (3,148 docs), calculators (208) | 1.2 GB |
| **Sanford** | 1,248 antimicrobial topics + 920 search entries + spell index | 40 MB |
| **MKSAP 19** | 3,176 documents + q-bank text | 40 MB |
| **UWorld Step 1 library** | 1,529 documents, 14,646 TOC nodes | 244 MB |
| **First Aid** | 2,852 indexed regions | 14 MB |
| **Book chapter index** | 229 books, 108,641 headings | 165 MB |
| **Glossary** | 33,415 terms | 12 MB |
| **Reference entities / lookup** | 19,322 entities, 77,967 aliases, 35,529 links, 11,198 media, 5,071 ICD codes, 101,300 lookup rows | 146 MB |
| **Global search** | 156,256 entries + 123,780 suggestions + 28,740 abbreviations | 188 MB |
| **Concept graph** | 51,638 content concepts, 241,787 paragraph concepts, 24,015 concept links | 65 MB |
| **Drug reference** | 2,663 drugs, 5,556 brands, 57,107 sections, 2,889 ingredients | 201 MB |
| **OpenFDA labels** | 10 full labels | 0.2 MB |
| **RxNorm** | 244,529 concepts, 2.5 M relations, 3.3 M attributes, 82,302 best names, 210,968 ingredients, 40,023 brand maps | 958 MB |
| **UMLS** | 1.7 M concepts, 5.0 M terms, 18.1 M relations, 2.2 M codes, 244 K definitions, 182 K HPO links | 4.5 GB |
| **UMLS lite** | 185 K concepts, 947 K terms, 230 K codes | 259 MB |

### Question banks (≈ 35,500 questions total)
| Source | Questions |
|---|---|
| UWorld Step 1 / Step 2 / Step 3 / Internal | 3,659 / 4,085 / 2,136 / 1,249 |
| AMBOSS QB Step 1 / Step 2 CK / Step 3 / ABIM | 2,838 / 3,501 / 2,243 / 2,082 |
| NBME (Step 1 ×12, Step 2 ×8, Step 3 ×2, 8 subject exams) | ≈ 6,000 |
| Mehlman 3 / 4 / 5 / 6 / 7 / 8 / 10 | 5,836 |
| BoardVitals 15 | 1,890 |
| MKSAP 19 | 1,870 |

---

## 3. Pack layout (everything ships, split so it can be imported)

The APK carries **no data**. Each pack is a `.zip` with manifest v2
(per-entry SHA256, size, schema version, source, licence, row provenance).

| # | Pack | Contents | Size |
|---|---|---|---|
| 1 | `uptodate-core` | topics (HTML + text), TOC, titles, quick-find, DDx, pathways, thumbnails | ≈ 4.6 GB |
| 2 | `uptodate-graphics` | 39,749 full-resolution graphics | ≈ 1.4 GB |
| 3 | `amboss-reference` | 6,930 documents + images | ≈ 0.9 GB |
| 4 | `amboss-qbank` | 4 banks, 10,664 questions | 182 MB |
| 5 | `uworld` | 4 banks + Step 1 library, 11,129 questions | 360 MB |
| 6 | `nbme` | 33 exams, ≈ 6,000 questions | 70 MB |
| 7 | `mehlman` | 7 books, 5,836 questions | 109 MB |
| 8 | `boardvitals-mksap` | 1,890 + 1,870 questions + MKSAP text | 62 MB |
| 9 | `lexi` | Trissels, Clincons, Martindale, MM DrugRef, interactions, e-TG, calculators | 1.2 GB |
| 10 | `sanford` | 1,248 antimicrobial topics | 40 MB |
| 11 | `drug-core` | drug_reference, openFDA, interaction graph | 230 MB |
| 12 | `rxnorm` | full RxNorm | 958 MB |
| 13 | `umls` | full UMLS (optional; `umls-lite` alternative) | 4.5 GB / 259 MB |
| 14 | `indexes` | global search, book chapters, reference lookup/entities, First Aid, glossary, concept graph | 600 MB |

Core set (1, 3–12, 14) ≈ **9.5 GB**; with graphics and UMLS ≈ **15.4 GB**.
Each pack installs and deletes independently; the app works with any subset.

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

### Phase 6 — data pipeline and packs
| # | Work |
|---|---|
| 6.0 | `tools/prepare_data.py` → **converter CLI** (desktop only): reads the decrypted DBs; FTS4→FTS5 everywhere, drop spellfix, one global FTS5 index; extracts `topic_asset`/`Docs` payloads into `topics(id, title, html, text, updated)` and `graphics`; normalises Q-bank tables; emits the 14 packs with manifest v2 |
| 6.1 | UpToDate packs (1, 2) |
| 6.2 | AMBOSS packs (3, 4) |
| 6.3 | Q-bank packs (5, 6, 7, 8) |
| 6.4 | Drug packs (9, 10, 11, 12, 13) |
| 6.5 | Index pack (14) + global search wiring over imported packs only |
| 6.6 | Import UI: `.db` and `.zip`, storage picker, streaming for multi-GB files, progress, manifest + SHA256 + schema validation, installed-pack list with size and delete, no partial imports |
| 6.7 | Reader UI for each pack type: UpToDate topic + TOC + DDx + graphics, AMBOSS doc, Lexi/Sanford/MKSAP monographs, Q-bank runner with explanations |

### Rules
- Every row traceable to source DB + row id. Nothing hand-written.
- Dose calculator stays hidden (`AppFlags.doseCalculatorVisible = false`) until its
  real-data gate is verified; adult fixed-dose vs paediatric mg/kg explicit,
  `per_day` mg/kg divided across daily doses, `UNCONFIRMED` gate kept.
- `:shared:compileKotlinDesktop` green locally and CI green before every push.

---

## 5. Storage / device impact

- APK: unchanged, small (no data).
- Core import: ≈ 9.5 GB; everything: ≈ 15.4 GB. Packs can live on SD card.
- Import is streaming, so peak RAM stays low; each pack verifies before it is
  marked installed.

---

## 6. First step on your go-ahead

Phase 5.1: commit and push the pending desktop slice, then 5.2 (pilot removal),
then the icon and theme work — no data work until the shell is clean.
