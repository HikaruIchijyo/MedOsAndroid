# Data schemas — bring your own data

**MedOS is a viewer. This repository and the app ship no medical data, and no medical data is
stored here.** Every topic, question, drug, glossary term, image or 3-D model you see comes from a
content pack **you** supply and import. See `docs/ARCHITECTURE.md:95`,
`docs/DATABASES.md:3-7`, `shared/src/commonMain/kotlin/com/medos/mobile/data/MedRepository.kt:10-12`,
and `README.md:18-22`.

Use only content you have the right to possess and share: the PC 1.1.5 handbook states that MedOS
software is not a grant of rights to third-party books, articles, question banks, images or
databases (`MedOS-desktop-1.1.5` payload `docs/MEDOS_COMPLETE_RELEASE_GUIDE_1.1.5.md:25`).

This document tells you the **shapes the app recognises** so you can write your own packs. For the
ZIP container and manifest contract, see [PACK-SPEC.md](PACK-SPEC.md); for installation and
verification, see [PACKS.md](PACKS.md).

## 1. Pack container (required first)

Every distributable module is one `.zip` with `manifest.json` at the root and all content under
`files/`, original relative paths preserved (`docs/PACK-SPEC.md:3-16`). The manifest is
`schema: medos.resource.v3` and must list `path`, uncompressed `bytes` and `sha256` for every file
(`docs/PACK-SPEC.md:26-57`). `type`/`capabilities` tell the importer which reader to route to
(`docs/PACK-SPEC.md:63-77`).

```text
my-pack.zip
├── manifest.json          # schema: medos.resource.v3
└── files/
    ├── data/.../*.db
    └── data/.../media/*.jpg
```

The importer also accepts legacy v2 zips, external zips/folders with a known schema, and individual
folders/DBs (`docs/PACK-SPEC.md:79-85`). The on-device converter can build packs from source
databases without a computer (`README.md:44`).

## 2. Schema roles the app detects

`shared/src/commonMain/kotlin/com/medos/mobile/data/SchemaRegistry.kt:61-204` is the single ordered
list of recognised SQLite shapes. Detection uses table names, import role/hint and path tokens —
**no filename whitelist** (`SchemaRegistry.kt:9-12`, `:206-215`). Roles/versions are part of the
import vocabulary and must match byte-for-byte (`SchemaRegistry.kt:55-60`).

| Role / version | Evidence (SchemaRegistry.kt) | Required / indicative tables |
|---|---|---|
| `flashcard.v1` | `:63-67`, `:73-78` | `cards`, `flashcards`, or a questions-only deck |
| `qbank.v1` | `:68-72` | `questions` + `answers` |
| `uptodate.v1` | `:81-86` | `docs` + `toc` (+ `graphics`), hints `utd`/`uptodate` |
| `article.v1` | `:87-91` | `docs` + `toc` |
| `article.compat.v1` | `:92-100` | `docs` only, flat list, no TOC |
| `rxn-index.v1` | `:103-108` | `rxn_concepts`, `brand_map`, `ndc`, `atc`, `synonyms_fts` |
| `umls-index.v1` | `:109-117` | `umls_concepts`, `umls_terms`, `umls_codes`, `umls_relations`, `semantic_types`, `hpo_terms` |
| `book-index.v1` | `:118-123` | `books`, `headings`, `heading_fts` |
| `firstaid-index.v1` | `:124-129` | `firstaid_regions`, `firstaid_fts` |
| `concept-graph.v1` | `:130-134` | `concept_links`, `content_concepts`, `paragraph_concepts`, `reference_*` |
| `uptodate-aux.v1` | `:135-143` | `query`, `query_topic`, `replac`, `pathway_graph`, `pathways`, `specialties` |
| `search-index.v1` | `:144-150` | `entries`, `entries_fts`, `global_search`, `searchindex` |
| `lexidocs.v1` | `:153-158` | `document` + `field` (Lexicomp shape) |
| `drugs.v1` | `:159-168` | `drugs`, `drug_dosing_rules`, `openfda_labels`, `rxnorm_labels`, `sanford_topics` |
| `ddx.v1` | `:171-176` | `ddx`, `ddx_topics`, `ddx_differentials`, `diagnoses` |
| `glossary.v1` | `:177-182` | `glossary`, `glossary_fts` |
| `disease.v1` | `:183-187` | `diseases`, `disease_algorithms` |
| `visualdx.v1` | `:188-192` | `conditions` (+ `images`) |
| `topics.v1` | `:193-197` | `topics`, `topic_asset` |
| `tools.v1` | `:198-203` | `assets`, `models` (GLB files) |

Unknown-but-valid databases are still imported and listed in Modules as metadata only; there is
**no generic row browser** (`docs/ARCHITECTURE.md:96`, `README.md:45`, `README.md:64`).

## 3. Q-Bank schema (the most common one to author)

Canonical Q-Bank shape (`docs/DATABASES.md:56-76`):

| Table | Columns the readers use |
|---|---|
| `Questions` | `id`, `question`, `explanation`, `corrAns`, `subId`, `sysId`, `pplTaken`, `corrTaken`, `title`, `questionType`, `questionFormatType`, `mediaName`, `otherMedias`, `parentQId` |
| `Answers` | `qId`, `answerId`, `answerText`, `correctPercentage` |
| `Subjects` | `id`, `name`, `count` |
| `Systems` | `id`, `name`, `count` |
| `SubjectsSystems` | subject ↔ system links |
| `Refs` | per-question reference links |
| `Search` | FTS over question/answer text |
| `spell` | optional spellfix1 table (drop it on Android) |

Minimal authoring example (the shape used by the repository's own self-tests):

```sql
CREATE TABLE Questions(id INTEGER PRIMARY KEY, subId INTEGER, sysId INTEGER, question TEXT,
                       explanation TEXT, corrAns INTEGER);
CREATE TABLE Answers(id INTEGER PRIMARY KEY, qId INTEGER, answerId INTEGER, answerText TEXT,
                     correctPercentage REAL);
CREATE TABLE Subjects(id INTEGER, name TEXT, count INTEGER);
CREATE TABLE Systems(id INTEGER, name TEXT, count INTEGER);
```

Evidence: `docs/DATABASES.md:58-62`, `shared/src/jvmCommonMain/kotlin/com/medos/mobile/data/
RepositorySelfTest.kt:42-47`, `docs/PACK-SPEC.md:67`. Extra detail is optional and read verbatim when
present; nothing is invented or filled in (`docs/ARCHITECTURE.md:95`, `README.md:18-22`).

**Search conversion matters.** PC Q-Banks use FTS4 `Search` plus a `spell` (spellfix1) table. FTS4
must be built as FTS5 with the same columns, `tokenize='porter unicode61'` and, where useful,
`prefix='2 3 4'`; drop `spell` (spellfix1 is not loadable on Android)
(`docs/DATABASES.md:78-92`). Keep `entries_fts` in `global_search.sqlite` as the only global index
(`docs/DATABASES.md:11-16`, `:89`).

Encrypted vendor cells are decrypted **on device** from the source answers — UWorld legacy
PBKDF2 + AES-CBC, AMBOSS and NBME AES-GCM (`README.md:57`). You never send a password to us; the
converter asks for it in memory only (`README.md:57`, `docs/PACK-SPEC.md:3-16`).

## 4. Other data types you can author

| Data | Minimum shape | Evidence |
|---|---|---|
| Drugs | `drugs` (identity), `drug_quick_info` (card), `drug_sections` (verbatim HTML/text), `drug_dosing_rules` (structured dose), `drug_interactions_quick`, `drug_renal_adjust`, `drug_hepatic_adjust`, `drug_fts` (FTS5) | `docs/DRUG_DATA.md:8-18`, `:20-25`, `:27-43`, `:45-65` |
| Dose rules | `drug_dosing_rules`: `drug_id`, `indication_id`, `population`, `route`, `mg_per_kg_low/high`, `fixed_dose_low/high`, `dose_unit`, `dose_basis`, `divisions_per_day`, `max_mg_per_day`, `review_status`, `source_section_id` | `docs/DRUG_DATA.md:27-43` |
| Articles / UpToDate | `Docs(docName, title, content)` + `TOC` (MKSAP-style compat may omit `TOC`) | `docs/PACK-SPEC.md:68-70`, `SchemaRegistry.kt:81-100` |
| Glossary | `glossary(id, term, definition)` (+ optional `glossary_fts`) | `shared/src/jvmCommonMain/kotlin/com/medos/mobile/data/RepositorySelfTest.kt:277`, `SchemaRegistry.kt:177-182` |
| Diseases | `diseases(document_id, disease_name, source, primary_system, content_preview, clinical_synthesis_json, treatment_pearls_json)` + optional `disease_algorithms` | `RepositorySelfTest.kt:100`, `SchemaRegistry.kt:183-187`, `docs/DATABASES.md:42` |
| DDx | `ddx(id1, id2, id1diagnosis, id2diagnosis, signs, tests)`, `diagnoses(id, diagnosisName, ismain)` | `docs/DATABASES.md:74-76`, `SchemaRegistry.kt:171-176` |
| Global search feed | `entries(id, source, kind, external_id, title, subtitle, href, search_text, preview_json, weight)` + `entries_fts` (FTS5) | `docs/DATABASES.md:32-36`, `RepositorySelfTest.kt:240` |
| Anatomy / tools | `assets`, `models` table tokens plus real `.glb`/`.gltf` files; only GLB rows open the viewer | `SchemaRegistry.kt:198-203`, `README.md:48`, `README.md:64` |
| Books / PDFs | Real `.pdf`/`.epub` files under `files/`, optional chapter index (`books`, `headings`, `heading_fts`) | `docs/PACK-SPEC.md:75`, `SchemaRegistry.kt:118-123`, `README.md:37` |
| Calculators | No data needed — 55 formula specs, 22 score specs and a 191-entry catalog are built in | `CalcSpecs.kt:102-691`, `CalcScores.kt:29+`, `CalcSpecs.kt:965-1287`, `README.md:33` |

Review status is surfaced, not silently trusted: unreviewed drug doses stay `UNCONFIRMED`
(`README.md:32`, `README.md:56`, `docs/DRUG_DATA.md:41`).

## 5. Verify your own data

Run the offline self-tests before shipping a pack:

```sh
./gradlew :desktopApp:run --args='--ci-selftests'              # all offline gates
./gradlew :desktopApp:run --args='--converter-selftest'        # build + verify a real pack
./gradlew :desktopApp:run --args='--qbank-selftest=/path/to/qbank.db'
```

`--ci-selftests` already includes the schema-registry and screen-coverage checks
(`desktopApp/src/main/kotlin/com/medos/desktop/Main.kt:64`, `:67`).

Evidence: `docs/ARCHITECTURE.md:107`, `README.md:81-90`, `README.md:73`. The installer verifies
every `files[].sha256` and `bytes` after extraction, and a bad required DB or manifest fails the
install without touching the old resource (`docs/PACK-SPEC.md:87-90`).

## 6. Where to go next

- [PACK-SPEC.md](PACK-SPEC.md) — ZIP layout, compression rules and the full manifest example.
- [PACKS.md](PACKS.md) — installing and verifying packs.
- [DATABASES.md](DATABASES.md) — the 19 source database families and their row counts.
- [DRUG_DATA.md](DRUG_DATA.md) — the full drug schema and dose-resolution contract.
- [PC-1.1.5-PARITY-AUDIT.md](PC-1.1.5-PARITY-AUDIT.md) — what the PC 1.1.5 kit contains and why its
  data is deliberately not bundled here.
