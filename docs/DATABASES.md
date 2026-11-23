# MedOS databases (19 files)

Reference for the source SQLite files that MedOS packs are built from on the desktop. All sizes
and row counts below are from the sample build delivered 2026-05/06 (see `build_meta` in
`drug_reference.sqlite`). The app bundles none of them: the desktop CLI converts these sources
into installable packs, and the user copies those packs onto the device. This document is the map
of what each source pack contains.

## Ground rules

- **One global index.** `global_search.sqlite::entries_fts` (FTS5) is the only cross-source index.
  Feature DBs keep their own local FTS for in-feature search; global search reads only `entries`.
- **Shipped packs use FTS5.** The authored DBs below are converted to FTS5 on the desktop. The app's
  bundled SQLite (3.46) also understands FTS3/FTS4, so an old *unconverted* source zip imports
  directly with its search index intact — no re-download or desktop step. Only `spellfix1` is
  unavailable and must be converted first. See "Conversions" below.
- **Read-only at runtime.** The app opens these files read-only. Mutable state (bookmarks, notes,
  logs, settings) is separate. The `Tests`/`flags`/`logs` tables in the Q-bank files are not used.

## Inventory

### Search + reference (already FTS5)

| File | Size | Main tables | FTS | Purpose |
|---|---|---|---|---|
| `global_search.sqlite` | 180 MB | `entries` 156,256; `suggestions` 123,780; `abbr_suggestions` 28,740 | `entries_fts` (FTS5, prefix 2 3 4) | The single global index across all sources |
| `glossary.db` | 12 MB | `glossary` 33,415 | `glossary_fts` (FTS5) | Abbreviations + definitions |
| `book_chapter_index.sqlite` | 157 MB | `books` 229; `headings` 108,641 | `heading_fts` (FTS5) | PDF/book chapter outline + headings |
| `exam-review_index.sqlite` | 14 MB | `exam-review_regions` 2,852 | `exam-review_fts` (FTS5, prefix 2 3 4) | exam review 2024 page regions |
| `drug_reference.sqlite` | 192 MB | see `DRUG_DATA.md` | `drug_fts` (FTS5) | Drugs, dosing, interactions; the deepest schema |

`global_search.sqlite::entries` columns: `id, source, kind, external_id, title, title_norm,
subtitle, href, search_text, preview_json, weight`. Source mix: books 108,870; clinical 21,550;
qbank 13,177; drugs 2,663; exam-review 2,565; installed-qbank 1,629; drug 1,248; installed-qbank 1,176; calc 1,024;
diseases 1,000; differential 854; anatomy 500. `kind` values include chapter/topic/question/article/
region/drug/disease/differential/calculator/book/tool and more.

### Clinical content

| File | Size | Main tables | Notes |
|---|---|---|---|
| `cliniccons_disease_reference.sqlite` | 2.9 MB | `diseases` 591; `icd_codes` 5,210; `algorithms` 223; `disease_algorithms` 373; `aliases` 421 | Disease monographs, ICD codes, linked algorithms |
| `pathways.sqlite` | 7.2 MB | `pathways` 132; `pathway_graph` 132; `specialties` 19 | Clinical decision pathways; graph stored as `graph_json` |
| `regulatory_labels.sqlite` | 180 KB | `regulatory_labels` 10 | Raw FDA label JSON payloads (small sample) |

### Concepts / knowledge graph

| File | Size | Main tables | Notes |
|---|---|---|---|
| `reference_entities.sqlite` | 36 MB | `entities` 19,322; `aliases` 77,967; `links` 35,529; `media` 11,198; `icd_codes` 5,071 | Canonical entities + aliases, outgoing links, media |
| `reference_lookup.sqlite` | 104 MB | `lookup` 101,300 | Term → primary entity resolution table |
| `content_concepts.sqlite` | 16 MB | `content_concepts` 51,638 | terminology concepts linked to content items |
| `paragraph_concepts.sqlite` | 44 MB | `paragraph_concepts` 241,787 | terminology concepts linked to paragraphs |
| `concept_links.sqlite` | 3.4 MB | `concept_links` 24,015 | Pairwise concept similarity edges |

### Q-banks (all need FTS4 → FTS5 conversion)

Each has the same core shape: `Questions`, `Answers` (`qId`, `answerId`, `answerText`,
`correctPercentage`), `Subjects`, `Systems`, `SubjectsSystems`, `Refs`, plus `Search` (FTS4),
and (except legacy bank) a `spell` (spellfix1) table. `Questions` columns include `id, question,
explanation, corrAns, subId, sysId, pplTaken, corrTaken, title, questionType, questionFormatType,
mediaName, otherMedias, parentQId`.

| File | Size | Questions | Search rows | spellfix1 |
|---|---|---|---|---|
| `installed-qbankSTEP1-2026-march.db` | 37 MB | 3,659 | 30,528 | yes |
| `installed-qbankqb-USMLE Step 1 2025.db` | 45 MB | 2,838 | 24,409 | yes |
| `medos-legacy-bank19-qbank.db` | 28 MB | 1,870 | 13,295 | no |
| `vendor-5-2025.db` | 6.1 MB | 321 | 2,578 | yes |
| `vendor-1-21.db` | 900 KB | 199 | 1,663 | yes |
| `clinicaldifferential.db` | 8.2 MB | `differential` 6,555; `diagnoses` 4,521 | 4,521 | yes |

legacy bank adds `SourceMetadata` (`qId`, `sourceId`, `sourceKind`, `tags`). Other banks
add `Tests`/`flags`/`logs` (runtime state, ignored). `clinicaldifferential` is a differential-diagnosis DB:
`differential(id1, id2, id1diagnosis, id2diagnosis, signs, tests)` plus `diagnoses(id, diagnosisName,
ismain)`; its `Search` is `fts4(id, diagnosis, diagnosisSearch, isMain, tokenize=porter)`.

## Conversions

The following virtual tables are **not Android-loadable** as-is and must be converted in the data
prep step (Phase 4), not ignored:

- FTS4 `Search` in all six Q-bank/differential files above → FTS5 with the same columns, `tokenize='porter
  unicode61'` (FTS5 has no bare `porter`; the equivalent is the trigram-free porter wrapper plus
  unicode61), `prefix='2 3 4'` where useful.
- `spell` (spellfix1) in five files → drop it. Spell suggestion can be rebuilt from `suggestions`
  in `global_search.sqlite` or from a local FTS5 "did you mean" over the same terms. No `spellfix1`
  ship path exists on Android.
- Keep `global_search.sqlite::entries_fts` as the only global index; per-feature FTS stays local.

Conversion must be lossless for the `contentId`/`type`/`typeText` columns used by Q-bank deep links
and by `global_search` ingestion.
