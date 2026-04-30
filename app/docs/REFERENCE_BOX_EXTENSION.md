# Reference Box Extension Architecture

This document explains the MedOS hover reference box: what it does, how each database is mapped, how encrypted source bundles are decoded, how the SQL indexes work, how the frontend connects everything, and the main issues already encountered.

Use this as the starting point when replicating the same system for another app or another medical database.

## Final Product

The reference box is a native hover layer for question stems, answer choices, explanations, tables, and other rich text inside MedOS.

Current behavior:

- Underlined terms are detected automatically from local databases.
- Underline color indicates source type:
  - Gray: Drug Reference
  - Blue: AMBOSS
  - Yellow: UWorld/QBank visual exhibit or image
  - Green: UpToDate
  - Orange: Clinic Consult algorithms/images
- Hovering opens a compact reference card.
- Clicking the card body opens the primary source for that card.
- UWorld tables/images open as same-screen overlays.
- AMBOSS and UpToDate articles open in the QBank side panel.
- The `Q` control opens the source QID as a transient reference question in a new tab without adding it to `Continue Tests`.
- Duplicate primary links are hidden from the suggestion area.
- Related sources appear as compact tiles, capped to avoid crowding.

Primary frontend files:

- `app/components/amboss/AmbossHtml.tsx`: scan, underline, hover-card rendering, tooltip fetch/merge, image/table overlay.
- `app/components/qbank/QuizEngine.tsx`: QBank side panel, article iframe routing, transient source-question behavior.
- `app/app/globals.css`: underline colors, tooltip styling, compact suggestion tiles, modal styling.

Primary backend files:

- `app/backend/reference_reader.py`: central app-wide scan/tooltip endpoint backed by `data/reference_entities.sqlite` with source-reader fallback only when the entity DB is unavailable.
- `app/backend/qbank_reader.py`: UWorld/QBank reader, visual index, media/exhibit routes.
- `app/backend/amboss_reader.py`: AMBOSS reader, CRX phrase dictionary, tooltip/article/image routes.
- `app/backend/amboss_crypto.py`: AMBOSS HTML decryptor.
- `app/backend/utd_reader.py`: UpToDate topic/graphic reader, topic/graphic matching, tooltip routes.
- `app/backend/utd_crypto.py`: UpToDate payload decryptor.
- `app/backend/cliniccons_reader.py`: Lexicomp 5-Minute Clinical Consult disease/algorithm reader and image routes.
- `app/scripts/build_reference_entities.py`: builds the starter persistent entity graph at `data/reference_entities.sqlite`.

## Normalized Frontend Contract

Every source should expose the same conceptual tooltip shape:

```ts
interface TooltipMatch {
  id: number;
  title: string;
  href: string;
  source: "amboss" | "qbank" | "utd" | "cliniccons" | string;
  kind?: string;
}

interface TooltipData {
  term: string;
  title?: string;
  source?: "drug" | "amboss" | "qbank" | "utd" | "cliniccons";
  kind?: string;
  expansions?: string[];
  matches: TooltipMatch[];
  abstract?: string;
  media?: Array<{ title?: string; url: string }>;
  html?: string;
}
```

For another database, implement the same shape. The frontend can then merge it without caring about the source internals.

Required backend endpoints per source:

- `POST /<source>/scan`: returns text spans `{start, end, term, source, kind?}`.
- `GET /<source>/tooltip?term=...`: returns `TooltipData`.
- Optional article/media endpoints:
  - `GET /<source>/article/{id}` for iframe-ready HTML.
  - `GET /<source>/image/{name}` or equivalent for image bytes.
  - `GET /<source>/exhibit/{id}` for standalone tables/exhibits.

Current production scan entrypoint:

- `POST /reference/scan?db=<step1|step2|step3>` returns normalized spans across the local sources in one request.
- `GET /reference/tooltip?term=...&db=<step1|step2|step3>&source=<source>` returns the cross-source related card payload from `data/reference_entities.sqlite`.

Drug Reference is first-class in the central route. When `data/drug_reference.sqlite` can resolve a generic or brand name, `/reference/scan` returns `source: "drug"` and `/reference/tooltip` returns the drug card before article matches. The card title resolves to the generic drug with brand names in parentheses and the abstract summarizes class, indications, dose/frequency, and black-box warning content from the local drug database.

The source-specific scan/tooltip routes are retained for diagnostics and rich primary payloads, but frontend hover rendering should prefer `/reference/scan` and use `/reference/tooltip` first. Source-specific tooltips then enrich the card with rich HTML/table previews. This prevents one source-specific matcher from dominating, timing out, or hiding the other databases.

## Chrome Side Panel V1.5

The first Chrome-wide implementation lives at:

```text
app/chrome-extension/medos-reference-sidebar
```

It is intentionally a thin Manifest V3 extension with no build step. Load it from `chrome://extensions` with `Load unpacked` and select:

```text
D:\MedOS\app\chrome-extension\medos-reference-sidebar
```

V1 expects the normal MedOS backend to be running at:

```text
http://127.0.0.1:8002
```

The extension does not duplicate source databases. It calls the same central app-wide endpoints used by the in-app renderer:

- `POST /reference/scan?db=step2` from the content script to underline terms on ordinary web pages.
- `GET /reference/tooltip?term=...&db=step2&source=...` from the side panel to load source-balanced connected entries.
- `GET /search?q=...&scopes=drugs,amboss,uptodate,calc&grouped=true` from the side panel for universal drug/article/calculator search.
- `GET /drugs/{drug_id}` from the side panel to render a native compact medication profile.
- `GET /lexi/calc/list?q=...` from the side panel for calculator suggestions.
- `GET /qbank/list?db=step2&q=...` from the side panel for suggested source questions.
- `GET /qbank/random?db=step2&valid_only=true` from the side panel for quick practice questions.

The side panel can render or open the existing backend source routes:

- `/amboss/article/{doc_id}`
- `/utd/topic/{topic_id}/html`
- `/qbank/question/{qid}?db=...`
- `/qbank/exhibit/{id}`
- `/qbank/media/...`
- `/cliniccons/algorithm/{doc_id}/html`
- `/cliniccons/disease/{doc_id}/html`
- image routes from AMBOSS, UTD, QBank, and Clinic Consult

UTD, AMBOSS, and Clinic Consult articles are fetched by the extension and rendered into an isolated responsive reader iframe using `srcdoc`. This is more stable than loading the raw source HTML directly into a narrow side-panel iframe because wide UTD tables and source layouts get side-panel CSS that forces sensible wrapping, image scaling, and table-level horizontal scrolling.

Side-panel UI rule after v1.3 and v1.4: the extension should not embed full MedOS app pages as the primary experience. Full app pages are too wide and duplicate app navigation. The extension panel has its own sidebar-native structure:

- One search box.
- Left vertical mode rail: `Ref`, `Q`, `Img`, `Calc`, `DB`.
- Compact cards for source, article, and calculator matches in a single reference results stream.
- Boxed `srcdoc` article/table previews.
- Inline image previews.
- In-panel QBank question solving.
- In-panel native calculators for common bedside tools, with app-native alias mapping from Lexi calculator titles. Examples include NIHSS, GCS, eGFR, Cockcroft-Gault, MELD, CURB-65, SOFA, APGAR, NEWS2, APACHE II, Wells PE/DVT, CHA2DS2-VASc, and 4T.
- Search suggestions from AMBOSS, UpToDate, central reference results, and calculator indexes.
- Full MedOS app modules open in a new tab only when the workflow is too large for the sidebar.

Browser-page behavior in v1.3:

- Hovering an underlined term opens a compact local reference card.
- Clicking the underline, the hover card body, or a source row in that card opens Chrome's side panel.
- Text selection is sent to the extension without opening the panel; if the panel is already open, the selected phrase fills the search box.
- The service worker opens the side panel before async storage writes so Chrome's user-gesture requirement is preserved.

The content script skips MedOS app pages on `127.0.0.1:3000` and `127.0.0.1:8002` so the extension does not double-wrap the app's own underlines. This keeps the app renderer and browser-wide renderer independent while still sharing the same central entity database.

Browser-page behavior after the Drug Reference update:

- Medication names and brand names from `drug_reference.sqlite` are underlined gray.
- Drug underlines outrank AMBOSS/UTD/QBank matches when a medication exists in the drug database.
- Clicking a drug underline opens a sidebar-native Drug Reference profile with generic/brand title, class, indications, dosing/frequency, black-box warning, and links to the full Drug Ref page and mapped UpToDate topic when available.

Future packaging should add a native-messaging host or small launcher so the Chrome package can start or attach to the local MedOS backend automatically. Until then, this v1 is the correct low-risk architecture: Chrome owns only scanning, underlines, side-panel UI, and routing; MedOS remains the source of truth for ranking, mappings, media, and articles.

## Hover Pipeline

The hover pipeline in `AmbossHtml.tsx` works like this:

1. Render incoming rich HTML into a controlled container.
2. Collect text nodes while skipping links, form controls, scripts, and existing hover spans. Insert a virtual separator between DOM text nodes so matches do not accidentally bridge unrelated table cells or inline elements.
3. Send the text to scan endpoints.
4. Prefer longer scan matches first, then source priority, and remove overlaps.
5. Wrap matched text nodes in spans:
   - `medos-hover-amboss`
   - `medos-hover-qbank`
   - `medos-hover-utd`
   - `medos-hover-cliniccons`
6. On pointer hover, fetch the central tooltip first so the card appears quickly.
7. Render the card quickly.
8. Fetch the source-specific tooltip in the background and merge rich media/table content.
9. Hide duplicate primary links from the suggestion area.

The primary source is the source that created the underline. This is important. If the underline is AMBOSS blue, clicking the card should open AMBOSS even if UTD also has a matching article.

Important stability rule learned from the AMBOSS Chrome extension: matching should be DOM-node safe. The extension computes matches against text-node content and wraps ranges inside those nodes. MedOS now follows the same principle: scan offsets are mapped back to one or more actual text nodes, so a term split by inline markup can still open one card, while unrelated adjacent nodes do not create phantom partial matches.

## Source Priority

Current scan priority:

1. Drug Reference generic/brand matches
2. UWorld/QBank exhibits
3. AMBOSS
4. UWorld/QBank images
5. Clinic Consult algorithms/images
6. UpToDate

Current tooltip suggestion behavior:

1. Prefer one high-confidence UWorld table/image when available.
2. Include one AMBOSS article when mapped.
3. Include one Clinic Consult disease/algorithm when mapped.
4. Include one UpToDate topic, ranked toward management/treatment/evaluation titles and away from calculators or unrelated acronym matches.
5. Add the UWorld source QID as an extra action when it belongs to the selected visual.

The suggestion area must not show a tile for the same item that is already represented by the card body. For example, an AMBOSS card for “Methemoglobinemia” should not also show `LINK Methemoglobinemia`.

Implementation detail: AMBOSS CRX destination matches originally returned `source: "extension"`. The frontend now normalizes AMBOSS-loaded matches to `source: "amboss"` so these are treated as AMBOSS primary links instead of generic duplicate links.

Implementation detail: ambiguous acronyms are resolved through the entity graph before related tiles are shown. For example, `GBS` in a neurology/UWorld context resolves to Guillain-Barré syndrome and filters the unrelated Group B streptococcal UTD topic out of the central card.

## UWorld / QBank Database

Backend file: `app/backend/qbank_reader.py`.

Supported banks:

| ID | Default database |
| --- | --- |
| `step1` | `D:\MedOS\data\uworld\STEP-1-2026-march\uworldSTEP1-2026-march.db` |
| `step2` | `D:\MedOS\data\uworld\STEP2-2026-march\uworldSTEP2-2026-march.db` |
| `step3` | `D:\MedOS\data\uworld\STEP2-2026-march\STEP3-2026-march\uworldSTEP3-2026-march.db` |

Runtime env overrides:

```env
STEP1_DB_PATH=...
STEP2_DB_PATH=...
STEP3_DB_PATH=...
STEP1_DIR=...
STEP2_DIR=...
STEP3_DIR=...
UWORLD_CONTENT_PW=...
IMD_CONTENT_PW=...
```

### UWorld SQL Schema Used

The reader uses the iMedicalDoctor/UWorld SQLite schema:

- `Questions`
- `Answers`
- `Subjects`
- `Systems`
- `Search_content`
- `Search`

Important encrypted columns:

| Table | Column | Decoded meaning |
| --- | --- | --- |
| `Questions` | `question` | rich question stem HTML |
| `Questions` | `explanation` | rich explanation HTML |
| `Answers` | `answerText` | rich answer choice HTML |

Important plain columns:

| Table | Columns |
| --- | --- |
| `Questions` | `id`, `title`, `corrAns`, `subId`, `sysId`, `mediaName`, `otherMedias`, `pplTaken`, `corrTaken` |
| `Subjects` | `id`, `name`, `count` |
| `Systems` | `id`, `name`, `count` |
| `Search_content` | `c1content`, `c2type`, `c4contentId` |

### UWorld HTML Decryption

Function: `_decrypt_qbank_html(qid, payload)`.

Payload format:

1. SQLite stores base64 text.
2. Base64 decodes to AES-CBC ciphertext.
3. AES key is PBKDF2-HMAC-SHA1.
4. Salt is `str(qid)` padded with spaces to at least 8 bytes.
5. Iterations: `19`.
6. Key length: `16` bytes.
7. IV: `1173696667686f6b6c7a787776626e6d`.
8. Plaintext is gzip-compressed HTML.
9. Gzip decompresses to UTF-8 HTML.

Password order:

```text
UWORLD_CONTENT_PW -> IMD_CONTENT_PW -> built-in fallback
```

The decrypted HTML is sanitized and media links are rewritten to local API routes.

### UWorld Media Decryption

Route: `/qbank/media/{qid}/{name}?db=<step1|step2|step3>`.

Media lives in each bank folder under `media-E\`.

Media payload behavior:

- If the file already starts like JPEG/PNG/GIF/MP4, it is served as-is.
- Otherwise it is AES-CBC decrypted.
- The key is derived from the media filename, not the QID.

Important fix: some visual-index rows can reference a valid media filename through a stale source QID. The media route now serves a safe existing filename from `media-E` even if the QID link validation is stale. This prevents intermittent UWorld image 404s such as Alzheimer/amyloid plaque images.

### UWorld Exhibit/Table Route

Route: `/qbank/exhibit/{exhibit_id}?db=<bank>`.

The reader extracts embedded UWorld table fragments from decrypted question/explanation HTML:

```html
<div id="div_T12345">...</div>
```

The route wraps the fragment in a clean standalone HTML page with table borders and sane default styling. The frontend shows this in a same-screen overlay when the user opens the exhibit.

### UWorld Visual Index SQL

Index files:

- `app/backend/qbank_visual_index_step1.sqlite3`
- `app/backend/qbank_visual_index_step2.sqlite3`
- `app/backend/qbank_visual_index_step3.sqlite3`

Table:

```sql
CREATE TABLE visual_terms (
  term TEXT NOT NULL,
  term_lc TEXT NOT NULL,
  kind TEXT NOT NULL,
  payload TEXT NOT NULL
);

CREATE INDEX idx_visual_terms_lc ON visual_terms(term_lc);
```

The `payload` JSON contains source metadata:

```json
{
  "term": "Sickle cell disease",
  "title": "Sickle cell disease",
  "kind": "exhibit",
  "qid": 1842,
  "exhibit_id": "12345",
  "url": "/qbank/exhibit/12345"
}
```

For images:

```json
{
  "term": "Alzheimer dementia",
  "title": "Alzheimer dementia",
  "kind": "image",
  "qid": 11568,
  "name": "L73054.png",
  "url": "/qbank/media/11568/L73054.png"
}
```

Index build flow:

1. Iterate all questions.
2. Decrypt `Questions.question` and `Questions.explanation`.
3. Find media links and exhibit divs.
4. Generate aliases from link labels/table titles.
5. Filter stop terms and unsafe short terms.
6. Save payload JSON rows into `visual_terms`.

The index is read first on startup. If it does not exist, the backend can rebuild from the source DB and then write the SQLite index.

## AMBOSS Database

Backend files:

- `app/backend/amboss_reader.py`
- `app/backend/amboss_crypto.py`

Runtime env:

```env
AMBOSS_DIR=...
AMBOSS_EXTENSION_CRX=D:/MedOS/archive/hnlpidgbnmikgkmccephgaljihheckii.crx
AMBOSS_CONTENT_PW=...
IMD_CONTENT_PW=...
```

### AMBOSS SQL Schema Used

The AMBOSS bundle has a `Docs` table:

- `Docs.id`
- `Docs.title`
- `Docs.path`
- `Docs.doc`

Other useful tables include:

- `TOC`
- `Search`

`Docs.doc` is encrypted HTML.

### AMBOSS Decryption

Function: `decrypt_doc(doc_id, payload_b64)` in `amboss_crypto.py`.

Payload format:

1. `Docs.doc` is base64 ciphertext.
2. AES-CBC decrypt.
3. Key is PBKDF2-HMAC-SHA1 from content password.
4. Salt is `str(doc_id).ljust(8)`.
5. Iterations: `19`.
6. Key length: `16`.
7. IV: `1173696667686f6b6c7a787776626e6d`.
8. Plaintext is gzip/zlib data.
9. Decompress to UTF-8 HTML.

### AMBOSS Extension CRX Mapping

The AMBOSS Chrome extension CRX is used as a high-quality phrase dictionary:

```text
D:\MedOS\archive\hnlpidgbnmikgkmccephgaljihheckii.crx
```

The reader extracts the ZIP payload inside the CRX and loads:

- `data/en/terms.json`
- `data/en/phrase-groups.json`

`terms.json` maps phrases to phrase-group IDs. `phrase-groups.json` provides:

- display title
- definition/description
- media references
- destination article slugs

Destination slugs are resolved against local AMBOSS `Docs.path`/`Docs.title` slugs. Media filenames are routed through `/amboss/image/{name}`.

This CRX dictionary is why AMBOSS can highlight many more phrases than a title-only index.

### AMBOSS Routes

Important routes:

- `POST /amboss/scan`
- `GET /amboss/tooltip?term=...`
- `GET /amboss/article/{doc_id}`
- `GET /amboss/image/{image_name}`
- `GET /amboss/resolve/{lcid}`

Article HTML is served iframe-ready and resource URLs are rewritten so images and internal article links stay inside MedOS.

## UpToDate Database

Backend files:

- `app/backend/utd_reader.py`
- `app/backend/utd_crypto.py`

Runtime env:

```env
UTD_DB_PATH=...
UTD_PASSWORD=...
```

The UpToDate bundle directory contains:

- `utdasset_decrypted.sqlite`: pre-decrypted topic JSON.
- `utdasset.sqlite`: encrypted graphics/assets.
- `utdtoc.db`: TOC hierarchy and `TOCMap`.
- `unidex.en.sqlite`: topic titles and topic IDs.
- `utdqf.sqlite`: quick-find/autocomplete.
- `thumbs.db`: unencrypted base64 thumbnails.

### UpToDate Topics

Topic HTML is served from `utdasset_decrypted.sqlite`, so normal article loading does not need crypto at request time.

Routes:

- `GET /utd/topic/{topic_id}`
- `GET /utd/topic/{topic_id}/html`
- `GET /uptodate?t={topic_id}` on the frontend side routes into the UpToDate article page/sidebar behavior.

### UpToDate Graphics

Full-resolution graphics still require `UTD_PASSWORD`.

Function: `_decode_graphic(graphic_id)` uses `UTDKey.decrypt_payload`.

Payload format:

1. `graphic_asset.payload` is base64 ciphertext.
2. AES-CBC decrypt.
3. Key is PBKDF2-HMAC-SHA1 from `UTD_PASSWORD`.
4. Salt is the row ID padded to at least 8 characters.
5. Iterations: `19`.
6. IV: `1173696667686f6b6c7a787776626e6d`.
7. Gzip decompress.
8. Decode JSON.
9. Extract base64 image bytes.

Routes:

- `GET /utd/graphic/{graphic_id}`: full image, requires password.
- `GET /utd/thumb/{graphic_id}`: thumbnail fallback from `thumbs.db`, no password.
- `GET /utd/graphic-tooltip?term=...`

## Clinic Consult Algorithm Database

Backend file: `app/backend/cliniccons_reader.py`.

Derived database:

```text
D:\MedOS\data\cliniccons_disease_reference.sqlite
```

Source image folder:

```text
D:\MedOS\data\Lexi\Cliniccons\img
```

Routes:

- `POST /cliniccons/scan`
- `GET /cliniccons/tooltip?term=...`
- `GET /cliniccons/image/{filename}`
- `GET /cliniccons/algorithm/{document_id}/html`
- `GET /cliniccons/disease/{document_id}/html`

The reader maps disease titles, aliases, algorithm titles, curated abbreviations such as `PE`/`DVT`/`VTE`, and close title synonyms such as `deep vein thrombosis` to the generated algorithm references. Tooltip payloads include algorithm images as `media` and same-screen openable action matches.

## Central Entity Graph

Starter database:

```text
D:\MedOS\data\reference_entities.sqlite
```

Build command:

```powershell
python app\scripts\build_reference_entities.py
```

Current build strategy:

1. AMBOSS CRX phrase groups are the primary entity spine.
2. CRX aliases and case-sensitive terms become entity aliases.
3. Derived aliases normalize accents and common eponyms, eg `Guillain-Barre`, `Alzheimer`, `TIA`, and `SIDS`.
4. AMBOSS destination slugs are resolved to local AMBOSS articles, with exact article-title fallback.
5. Clinic Consult diseases are matched by exact title/alias and contribute ICD-9/ICD-10 rows.
6. Clinic Consult disease-algorithm mappings add algorithm links and images.
7. UpToDate topic aliases add local UTD topic links after acronym/relevance filtering.
8. UWorld visual indexes add image/exhibit links and source QIDs across Step 1, Step 2, and Step 3 by default.

Tables:

- `entities`: canonical concept rows.
- `aliases`: all detected terms/abbreviations/phrases.
- `links`: article, topic, algorithm, question, image, and exhibit targets.
- `media`: preview images.
- `icd_codes`: ICD mappings from Clinic Consult.

This database is now the runtime source for `/reference/tooltip` and the starter package boundary for a future browser extension.

### Current Coverage Snapshot

Measured against `data/reference_entities.sqlite` on 2026-04-29:

| Area | Available locally | Linked in central graph | Coverage / note |
| --- | ---: | ---: | --- |
| Central entities | - | 19,322 | Concepts from AMBOSS CRX plus matched local sources |
| Aliases scanned | - | 77,967 | Main app-wide underline vocabulary |
| Total source links | - | 35,529 | AMBOSS, UWorld, UTD, Clinic Consult |
| Preview media | - | 11,198 | AMBOSS, UWorld, Clinic Consult |
| ICD rows | - | 5,071 | From Clinic Consult |
| AMBOSS CRX phrase groups | 19,119 | 19,117 entities | Nearly all phrase groups become entities |
| AMBOSS article links | 6,930 local article titles | 1,307 distinct linked articles | 18.9% of article files; 14,060 entities have an AMBOSS article/action |
| UpToDate topics | 21,549 unique indexed topics | 7,623 linked topics | 35.4%; enough for common concepts, not full UTD coverage |
| UpToDate graphics | 39,520 unique indexed graphics | 0 linked graphics | Major remaining gap for image-rich hover cards |
| UWorld Step 1 visuals | 4,873 unique visuals | 2,650 linked visuals | 54.4%; exhibits 42.6%, images 56.6% |
| UWorld Step 2 visuals | 4,781 unique visuals | 2,368 linked visuals | 49.5%; exhibits 45.7%, images 51.4% |
| UWorld Step 3 visuals | 1,949 unique visuals | 947 linked visuals | 48.6%; exhibits 41.0%, images 53.5% |
| Clinic Consult diseases | 591 diseases | 591 linked diseases | 100% |
| Clinic Consult algorithms | 223 algorithm docs | 236 linked algorithm targets | Some disease fallback links count as algorithm targets |

Source presence by entity:

| Linked sources per entity | Entity count |
| --- | ---: |
| At least AMBOSS | 14,060 |
| At least UWorld/QBank | 2,317 |
| At least UpToDate | 3,082 |
| At least Clinic Consult | 584 |
| Two or more sources | 4,097 |
| Three or more sources | 895 |
| All four sources | 163 |

Interpretation: AMBOSS term detection is the strongest spine, Clinic Consult disease coverage is complete, and UWorld/UTD are useful but still underlinked. The next database-wide improvement should add an entity matcher for UWorld visual titles and UTD graphic titles, then rebuild `reference_entities.sqlite`. That will improve all hover boxes and the future Chrome side panel at the same time.

### UpToDate Topic And Graphic Indexes

Topics are indexed in memory from `unidex.en.sqlite`:

```sql
SELECT topic_id, title FROM topic WHERE title IS NOT NULL ORDER BY topic_id
```

Aliases are generated from:

- full title
- title after colon
- acronym in parentheses
- all-caps tokens
- title with parenthetical text removed
- title with common prefixes removed, eg `Diagnosis of`, `Management of`
- title with suffixes removed, eg `in adults`, `in children`

Patient education and patient perspective topics are filtered out of hover cards.

Graphics use a materialized SQLite index:

```text
app/backend/utd_graphic_index.sqlite3
```

Table:

```sql
CREATE TABLE graphic_terms (
  term TEXT NOT NULL,
  term_lc TEXT NOT NULL,
  graphic_id INTEGER NOT NULL,
  payload TEXT NOT NULL
);

CREATE INDEX idx_graphic_terms_lc ON graphic_terms(term_lc);
```

Build flow:

1. Iterate decrypted topic JSON in `utdasset_decrypted.sqlite`.
2. Parse `relatedGraphics`.
3. Extract graphic ID/title/topic ID.
4. Generate aliases.
5. Filter unsafe terms such as `left`, `right`, overly short words.
6. Save payload JSON into `graphic_terms`.

## Frontend Opening Behavior

The frontend distinguishes between primary card actions and secondary actions.

Primary click:

- UWorld exhibit: opens table overlay.
- UWorld image: opens image overlay.
- AMBOSS: opens article in side panel.
- UpToDate: opens topic in side panel.

Secondary tiles:

- UTD tiles open UTD article/graphic.
- AMBOSS tiles open AMBOSS.
- UWorld image/exhibit tiles open overlays.
- Q tiles open source QID.

Source QID behavior:

- The Q control opens `/qbank?db=<bank>&qid=<id>` in a new tab.
- `QuizEngine` loads that one question as a transient session.
- Transient sessions are not saved to local storage and do not appear in `Continue Tests`.
- Old single-question `QID ...` sessions are cleaned out by `loadSessions()`.

## Sidebar Behavior

`QuizEngine.tsx` owns the right side panel.

Current routes:

- AMBOSS `href` like `/amboss?doc=2586` becomes backend iframe URL:

```text
{BACKEND}/amboss/article/2586
```

- UpToDate `href` like `/uptodate?t=7094` becomes backend iframe URL:

```text
{BACKEND}/utd/topic/7094/html
```

This prevents opening external tabs for primary article reading and keeps study flow inside the workstation.

## Styling And UX Principles

The card should optimize for quick lookup, not full reading.

Current design decisions:

- Use a light translucent card so it fits the MedOS UI and does not look like the original black AMBOSS popup.
- Keep title and definition visible.
- Cap secondary action tiles to avoid a tall stack.
- Keep suggestion tiles compact.
- Use a corner `Q` button for source question access.
- Do not show the primary link again in the tile area.
- Use one vertical scroll surface for the card body.
- Let table wrappers handle horizontal overflow only.

Avoid:

- Nested vertical scroll boxes.
- Showing patient education UTD articles in hover suggestions.
- Showing generic `LINK` tiles for the same article as the card.
- Scanning UTD directly for every rendered block unless needed; it can over-highlight short/common terms.

## Issues Encountered And Fixes

### Too Few Highlights

Cause: relying only on local article titles gives poor coverage.

Fix:

- AMBOSS uses the CRX phrase dictionary.
- UWorld uses a visual index built from decrypted table/image labels.
- UpToDate is used as related tooltip enrichment, not primary broad scan by default.

### Wrong Link Opens

Cause: merged tooltip matches could prioritize related UTD over the AMBOSS-origin card. AMBOSS CRX matches also used source label `extension`.

Fix:

- Keep the underline source as the primary source.
- Normalize AMBOSS-loaded matches to `source: "amboss"`.
- Hide primary duplicate links from secondary tiles.

### Patient Education UTD Noise

Cause: UTD patient education titles match common disease terms.

Fix:

- Filter patient education and patient perspective topics from hover topic matching.

### QID Reference Sessions Polluted Continue Tests

Cause: opening a source QID created a normal one-question session.

Fix:

- Mark QID reference sessions as `transient`.
- Do not persist transient sessions.
- Clean old one-question `QID ...` sessions from local storage.

### UWorld Image 404s

Cause: visual index rows can reference the right media filename through a stale or mismatched QID.

Fix:

- `/qbank/media/{qid}/{name}` validates safe filename and existing source file.
- Since media crypto is filename-based, a valid file can be served even if source QID metadata is stale.

### Tooltip Stayed Active Or Could Not Reopen

Cause: pointer timers and cache interactions left stale card state.

Fix:

- Close on scroll, resize, blur, and Escape.
- Reset active term when opening actions.
- Cache by source+term with explicit cache version.

### Tooltip Too Far From Link

Cause: above-placement math reserved max tooltip height instead of actual card position.

Fix:

- Anchor below with `top = rect.bottom + 8`.
- Anchor above with `top = rect.top - 8` and CSS `transform: translateY(-100%)`.

### UWorld Tables Stopped Scrolling

Cause: nested vertical scroll boxes competed with page and tooltip scrolling.

Fix:

- Use one vertical scroll body for the tooltip.
- Keep table wrapper horizontal-only.
- Route wheel events to the tooltip body so two-finger laptop scrolling works.

## Adding A New Source Database

To add another database, implement an adapter with these layers.

### 1. Decode Layer

Answer these questions first:

- Where is metadata stored?
- Which columns are encrypted?
- Is the encryption per-row, per-file, or global?
- Does media use the same key as HTML?
- Is there an existing plaintext title/index table?
- Are topics/articles addressable by stable IDs?

Expose a safe route for full article rendering:

```text
GET /newsource/article/{id}
```

Expose media routes if relevant:

```text
GET /newsource/image/{id}
GET /newsource/table/{id}
```

### 2. Index Layer

Build or read a term index.

Minimum payload:

```json
{
  "term": "display term",
  "title": "source title",
  "id": 123,
  "kind": "article",
  "url": "/newsource/article/123"
}
```

Use SQLite for large or expensive indexes:

```sql
CREATE TABLE source_terms (
  term TEXT NOT NULL,
  term_lc TEXT NOT NULL,
  kind TEXT NOT NULL,
  payload TEXT NOT NULL
);

CREATE INDEX idx_source_terms_lc ON source_terms(term_lc);
```

Use `payload` JSON so the schema can evolve without migrations.

### 3. Scan Layer

Implement:

```text
POST /newsource/scan
```

The request should accept:

```json
{"text": "...", "limit": 250}
```

The response should return:

```json
{
  "matches": [
    {"start": 10, "end": 26, "term": "sickle cell disease", "source": "newsource", "kind": "article"}
  ]
}
```

Scan rules:

- Longest terms first.
- Require word boundaries.
- Keep an occupied range list to avoid overlapping matches.
- Maintain source-specific stop terms.
- Avoid short ambiguous terms unless they are official acronyms.

### 4. Tooltip Layer

Implement:

```text
GET /newsource/tooltip?term=...
```

Return `TooltipData`.

If the source has media/table previews, include:

```json
"media": [{"title": "Image title", "url": "/newsource/image/123"}],
"html": "<table>...</table>"
```

### 5. Frontend Integration

In `AmbossHtml.tsx`:

- Add source to `HoverSource`.
- Add endpoint to `tooltipUrl`.
- Add source priority in `scanPriority`.
- Add match priority in `matchPriority`.
- Add badge in `actionBadge`.
- Add label logic in `actionLabel`.
- Add open behavior in `openMatch`.

In `QuizEngine.tsx`:

- Add side-panel route if it is article-like.
- Add overlay route if it is media/table-like.

In CSS:

- Add underline color.
- Add tile color.

## Testing Checklist

Backend:

```powershell
python -m py_compile app\backend\qbank_reader.py
python -m py_compile app\backend\amboss_reader.py
python -m py_compile app\backend\utd_reader.py
python -m py_compile app\backend\cliniccons_reader.py
```

Frontend:

```powershell
cd app
npx tsc --noEmit
npm run lint -- --quiet
```

Smoke tests:

```powershell
Invoke-RestMethod "http://127.0.0.1:8002/qbank/visual-tooltip?term=Sickle%20cell%20disease&db=step1"
Invoke-RestMethod "http://127.0.0.1:8002/amboss/tooltip?term=methemoglobinemia&limit=6"
Invoke-RestMethod "http://127.0.0.1:8002/utd/tooltip?term=methemoglobinemia"
Invoke-WebRequest "http://127.0.0.1:8002/qbank/media/11568/L73054.png?db=step1"
Invoke-WebRequest "http://127.0.0.1:3000/qbank"
```

Manual tests:

- Hover AMBOSS term; click card body; AMBOSS opens in side panel.
- Hover UWorld table; card body opens overlay.
- Hover UWorld image; image opens overlay.
- Hover UTD related tile; UTD opens in side panel.
- Click `Q`; source question opens in a new tab and does not appear in `Continue Tests`.
- Two-finger scroll over a long UWorld table card.
- Confirm patient education UTD links do not appear.
- Confirm duplicate primary links are hidden.

## Design Rule For Future Agents

Do not treat the hover card as a search-results panel. Treat it as a reference box:

- Primary content answers “what is this?”
- Primary click goes to the source that produced the underline.
- Secondary tiles provide alternate databases only when they add value.
- Media/table previews are quick-look surfaces, not full documents.
- Full reading belongs in the side panel or overlay.

This separation is what keeps the tool useful while studying instead of turning every hover into a cluttered search page.
