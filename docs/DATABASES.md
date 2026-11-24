# MedOS database shapes (19 source families)

Reference for the SQLite **shapes** MedOS recognises in packs built on a computer. Filenames below
are generic placeholders — use your own names; detection is by table shape and import role, not by
filename. All sizes and row counts are from one illustrative sample build (see `build_meta` in
`<drug-reference>.sqlite`); the app bundles none of them. The desktop CLI converts these sources
into installable packs, and the user copies those packs onto the device. This document is the map
of what each source pack contains.

## Ground rules

- **One global index.** `<search-feeds>.sqlite::entries_fts` (FTS5) is the only cross-source index.
  Feature DBs keep their own local FTS for in-feature search; global search reads only `entries`.
- **Shipped packs use FTS5.** The authored DBs below are converted to FTS5 on the desktop. The app's
  bundled SQLite (3.46) also understands FTS3/FTS4, so an old *unconverted* source zip imports
  directly with its search index intact — no re-download or desktop step. Only `spellfix1` is
  unavailable and must be converted first. See "Conversions" below.
- **Read-only at runtime.** The app opens these files read-only. Mutable state (bookmarks, notes,
  logs, settings) is separate. The `Tests`/`flags`/`logs` tables in Q-bank files are not used.

## Inventory

### Search + reference (already FTS5)

| File (placeholder) | Size | Main tables | FTS | Purpose |
|---|---|---|---|---|
| `<search-feeds>.sqlite` | 180 MB | `entries` 156,256; `suggestions` 123,780; `abbr_suggestions` 28,740 | `entries_fts` (FTS5, prefix 2 3 4) | The single global index across all sources |
| `<glossary>.db` | 12 MB | `glossary` 33,415 | `glossary_fts` (FTS5) | Abbreviations + definitions |
| `<book-index>.sqlite` | 157 MB | `books` 229; `headings` 108,641 | `heading_fts` (FTS5) | Book chapter outline + headings |
| `<exam-review-index>.sqlite` | 14 MB | `exam-review_regions` 2,852 | `exam-review_fts` (FTS5, prefix 2 3 4) | Review-material page regions |
| `<drug-reference>.sqlite` | 192 MB | see `DRUG_DATA.md` | `drug_fts` (FTS5) | Drugs, dosing, interactions; the deepest schema |

`<search-feeds>.sqlite::entries` columns: `id, source, kind, external_id, title, title_norm,
subtitle, href, search_text, preview_json, weight`. A sample source mix: books 108,870; clinical 21,550;
qbank 13,177; drugs 2,663; review material 2,565; installed bank 1,629; drug 1,248; installed bank 1,176; calc 1,024;
diseases 1,000; differential 854; anatomy 500. `kind` values include chapter/topic/question/article/
region/drug/disease/differential/calculator/book/tool and more.

### Clinical content

| File (placeholder) | Size | Main tables | Notes |
|---|---|---|---|
| `<disease-reference>.sqlite` | 2.9 MB | `diseases` 591; `icd_codes` 5,210; `algorithms` 223; `disease_algorithms` 373; `aliases` 421 | Disease monographs, ICD codes, linked algorithms |
| `<pathways>.sqlite` | 7.2 MB | `pathways` 132; `pathway_graph` 132; `specialties` 19 | Clinical decision pathways; graph stored as `graph_json` |
| `<regulatory-labels>.sqlite` | 180 KB | `regulatory_labels` 10 | Raw label JSON payloads (small sample) |

### Concepts / knowledge graph

| File (placeholder) | Size | Main tables | Notes |
|---|---|---|---|
| `<reference-entities>.sqlite` | 36 MB | `entities` 19,322; `aliases` 77,967; `links` 35,529; `media` 11,198; `icd_codes` 5,071 | Canonical entities + aliases, outgoing links, media |
| `<reference-lookup>.sqlite` | 104 MB | `lookup` 101,300 | Term → primary entity resolution table |
| `<content-concepts>.sqlite` | 16 MB | `content_concepts` 51,638 | Terminology concepts linked to content items |
| `<paragraph-concepts>.sqlite` | 44 MB | `paragraph_concepts` 241,787 | Terminology concepts linked to paragraphs |
| `<concept-links>.sqlite` | 3.4 MB | `concept_links` 24,015 | Pairwise concept similarity edges |

### Q-banks (all need FTS4 → FTS5 conversion)

Each has the same core shape: `Questions`, `Answers` (`qId`, `answerId`, `answerText`,
`correctPercentage`), `Subjects`, `Systems`, `SubjectsSystems`, `Refs`, plus `Search` (FTS4),
and (except legacy banks) a `spell` (spellfix1) table. `Questions` columns include `id, question,
explanation, corrAns, subId, sysId, pplTaken, corrTaken, title, questionType, questionFormatType,
mediaName, otherMedias, parentQId`.

| File (placeholder) | Size | Questions | Search rows | spellfix1 |
|---|---|---|---|---|
| `<qbank-current>.db` | 37 MB | 3,659 | 30,528 | yes |
| `<qbank-previous>.db` | 45 MB | 2,838 | 24,409 | yes |
| `<qbank-legacy>.db` | 28 MB | 1,870 | 13,295 | no |
| `<vendor-a>.db` | 6.1 MB | 321 | 2,578 | yes |
| `<vendor-b>.db` | 900 KB | 199 | 1,663 | yes |
| `<differential>.db` | 8.2 MB | `differential` 6,555; `diagnoses` 4,521 | 4,521 | yes |

A legacy-style bank adds `SourceMetadata` (`qId`, `sourceId`, `sourceKind`, `tags`). Other banks
add `Tests`/`flags`/`logs` (runtime state, ignored). `<differential>.db` is a differential-diagnosis DB:
`differential(id1, id2, id1diagnosis, id2diagnosis, signs, tests)` plus `diagnoses(id, diagnosisName,
ismain)`; its `Search` is `fts4(id, diagnosis, diagnosisSearch, isMain, tokenize=porter)`.

## Conversions

The following virtual tables are **not Android-loadable** as-is and must be converted in the data
prep step (Phase 4), not ignored:

- FTS4 `Search` in all six Q-bank/differential files above → FTS5 with the same columns, `tokenize='porter
  unicode61'` (FTS5 has no bare `porter`; the equivalent is the trigram-free porter wrapper plus
  unicode61), `prefix='2 3 4'` where useful.
- `spell` (spellfix1) in five files → drop it. Spell suggestion can be rebuilt from `suggestions`
  in `<search-feeds>.sqlite` or from a local FTS5 "did you mean" over the same terms. No `spellfix1`
  ship path exists on Android.
- Keep `<search-feeds>.sqlite::entries_fts` as the only global index; per-feature FTS stays local.

Conversion must be lossless for the `contentId`/`type`/`typeText` columns used by Q-bank deep links
and by search-feed ingestion.
