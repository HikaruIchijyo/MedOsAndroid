# QBank Integration Workflow

This document explains how MedOS loads UWorld QBank databases, how the visual hover indexes work, and how to add another bank without rediscovering the system.

## Current Banks

MedOS currently treats these as first-class QBank IDs:

| ID | Label | Default path |
| --- | --- | --- |
| `step1` | UWorld STEP 1 | `D:\MedOS\data\uworld\STEP-1-2026-march\uworldSTEP1-2026-march.db` |
| `step2` | UWorld STEP 2 | `D:\MedOS\data\uworld\STEP2-2026-march\uworldSTEP2-2026-march.db` |
| `step3` | UWorld STEP 3 | `D:\MedOS\data\uworld\STEP2-2026-march\STEP3-2026-march\uworldSTEP3-2026-march.db` |

Each bank folder is expected to contain:

- the SQLite database file
- `media-E\` for encrypted/decrypted media assets served by `/qbank/media/...`
- optional source metadata files such as `title.txt`, `Divisions.txt`, `dashboard.txt`

Media is not copied into MedOS's own SQLite files. The visual index stores the source QID and filename, then `/qbank/media/{qid}/{name}?db=<bank>` reads from that bank's `media-E\` directory. For STEP 1, this means media remains under `D:\MedOS\data\uworld\STEP-1-2026-march\media-E`.

Runtime paths can be overridden in `app/backend/.env`:

```env
STEP1_DB_PATH=D:/MedOS/data/uworld/STEP-1-2026-march/uworldSTEP1-2026-march.db
STEP2_DB_PATH=D:/MedOS/data/uworld/STEP2-2026-march/uworldSTEP2-2026-march.db
STEP3_DB_PATH=D:/MedOS/data/uworld/STEP2-2026-march/STEP3-2026-march/uworldSTEP3-2026-march.db
```

If an env var is missing, `app/backend/qbank_reader.py` falls back to the default paths above.

## Backend Flow

Primary file: `app/backend/qbank_reader.py`.

Key pieces:

- `DB_KEY`: the allowed bank IDs.
- `_DB_CONFIG`: maps each bank ID to its env var, optional directory env var, and database filename.
- `_DEFAULT_DB_DIRS`: fallback folders for local development.
- `_db_path(db)`: resolves the final SQLite path.
- `_conn(db)`: opens the selected SQLite DB read-only.
- `_build_question(...)`: decrypts rich HTML, rewrites media links, builds the question payload.
- `_valid_ids(db)`: filters malformed questions so sessions only use questions with visible stems/answers.
- `/qbank/stats`: returns count and valid count for all configured banks.
- `/qbank/list`, `/qbank/random`, `/qbank/question/{qid}`: regular workstation question loading.
- `/qbank/media/{qid}/{name}`: serves QBank media. It only serves media linked from that question.
- `/qbank/exhibit/{exhibit_id}`: serves a clean standalone page for UWorld exhibit/table fragments.

The database schema used by this reader is the iMedicalDoctor/UWorld schema:

- `Questions`
- `Answers`
- `Subjects`
- `Systems`
- `Search_content`
- `Search`

The current decryptor uses `UWORLD_CONTENT_PW`, then `IMD_CONTENT_PW`, then the built-in fallback password.

## Decryption And Decoded Element Flow

Primary implementation: `app/backend/qbank_reader.py`.

The UWorld/iMedicalDoctor databases store important rich content encrypted in SQLite text/blob columns. MedOS does not pre-decrypt the whole database into a new database. Instead, it decrypts only the requested rows or index-building rows at runtime and builds cached derived indexes where useful.

### Encrypted Columns

The main encrypted HTML fields are:

| Table | Column | Meaning after decrypting |
| --- | --- | --- |
| `Questions` | `question` | rich question stem HTML |
| `Questions` | `explanation` | rich explanation HTML |
| `Answers` | `answerText` | rich answer choice HTML |

Plain/reference columns used around the encrypted payloads include:

| Table | Columns | Use |
| --- | --- | --- |
| `Questions` | `id`, `title`, `corrAns`, `subId`, `sysId`, `mediaName`, `otherMedias`, `pplTaken`, `corrTaken` | question identity, correct answer, media names, stats |
| `Subjects` | `id`, `name`, `count` | subject filters |
| `Systems` | `id`, `name`, `count` | system filters |
| `Search_content` | `c1content`, `c2type`, `c4contentId` | plaintext fallback/search text |
| `Search` | FTS index | full-text search |

The reader prefers decrypted rich HTML for display. `Search_content` is treated as fallback/search support, not the source of truth for rich rendering.

### HTML Payload Decryption

Function: `_decrypt_qbank_html(qid, payload)`.

The encrypted `Questions.question`, `Questions.explanation`, and `Answers.answerText` values are:

1. Base64 text in SQLite.
2. AES-CBC encrypted bytes.
3. PKCS#7 padded when padding is present.
4. Gzip-compressed HTML after AES decryption.
5. UTF-8 text after gzip decompression.

Current constants and password behavior:

```python
_PAYLOAD_IV = bytes.fromhex("1173696667686f6b6c7a787776626e6d")
_DEFAULT_CONTENT_PW = "hs;d,hghdk[;ak"
```

Password resolution:

```python
UWORLD_CONTENT_PW -> IMD_CONTENT_PW -> _DEFAULT_CONTENT_PW
```

Key derivation for encrypted HTML:

```python
salt = str(qid)
while len(salt) < 8:
    salt += " "

key = hashlib.pbkdf2_hmac(
    "sha1",
    password.encode("utf-8"),
    salt.encode("utf-8"),
    19,
    16,
)
```

AES/decode flow:

```python
raw = base64.b64decode(payload)
raw = AES.new(key, AES.MODE_CBC, _PAYLOAD_IV).decrypt(raw)
raw = unpad(raw, 16)  # ignored if no valid padding
html = gzip.decompress(raw).decode("utf-8", "replace")
```

If any part fails, `_decrypt_qbank_html` returns an empty string. This is intentional because some rows/banks can have incomplete content; downstream fallback text from `Search_content` may still make the question usable.

### Media Decryption

Function: `_decrypt_media(name, data)`.

Media lives on disk in the bank's `media-E\` folder, not in MedOS-owned SQL. The media endpoint receives:

```text
/qbank/media/{qid}/{name}?db=<bank>
```

Before serving media, `/qbank/media` verifies the requested filename is actually linked to that question. It checks:

- `Questions.mediaName`
- `Questions.otherMedias`
- decrypted `Questions.question` HTML media references
- decrypted `Questions.explanation` HTML media references

This prevents a random QID from serving unrelated media.

Media may already be plain image/video bytes. `_decrypt_media` returns the original bytes when the file starts with a recognizable plain header:

```python
b"\xff\xd8\xff"  # JPEG
b"\x89PNG"       # PNG
b"GIF"           # GIF
b"\x00\x00\x00"  # common MP4/box-style media prefix
```

If the file is not plain and its length is a multiple of 16, MedOS treats it as AES-CBC encrypted media.

Media key derivation differs from HTML only in the salt:

```python
salt = filename
while len(salt) < 8:
    salt += " "

key = hashlib.pbkdf2_hmac("sha1", password.encode("utf-8"), salt.encode("utf-8"), 19, 16)
plain = AES.new(key, AES.MODE_CBC, _PAYLOAD_IV).decrypt(data)
plain = unpad(plain, 16)  # ignored if no valid padding
```

The media response content type comes from file extension:

- `.jpg`, `.jpeg` -> `image/jpeg`
- `.png` -> `image/png`
- `.gif` -> `image/gif`
- `.webp` -> `image/webp`
- `.mp4` -> `video/mp4`
- otherwise `application/octet-stream`

### Decoded HTML Cleanup

After `_decrypt_qbank_html`, MedOS transforms decrypted HTML before returning it to the frontend.

Cleanup function:

```text
_clean_html(...)
```

It removes:

- `<script>...</script>`
- `<iframe>...</iframe>`
- inline event handlers such as `onclick=...`
- `javascript:` hrefs

Media/exhibit rewrite function:

```text
_rewrite_media_links(qid, html)
```

It rewrites media URLs from forms like:

```html
src="../media/L52716.jpg"
href="media/L52716.jpg"
```

to backend-served URLs:

```html
src="/qbank/media/{qid}/L52716.jpg"
href="/qbank/media/{qid}/L52716.jpg"
```

It also rewrites UWorld exhibit links:

```html
href="50882.html"
```

to:

```html
href="/qbank/exhibit/50882" target="_blank" rel="noopener noreferrer"
```

The frontend later appends the active `db` query parameter where needed.

### Building A Question Payload

Function: `_build_question(row, fts_rows, answer_rows)`.

For each question:

1. Decrypt stem:
   ```python
   _decrypt_qbank_html(row["id"], row["question"])
   ```
2. Rewrite media/exhibit links.
3. Sanitize HTML.
4. Decrypt explanation the same way.
5. Decrypt every `Answers.answerText` row the same way.
6. Generate plaintext from HTML with `_plain_from_html`.
7. Use `Search_content` fallback text if decrypted text is empty.
8. Mark image-only choices as `"Image answer"` when the choice HTML contains media but no readable text.
9. Derive subject/system/tags.
10. Return the JSON shape consumed by `QuizEngine`.

Returned question fields include:

```text
id
title
stem
stem_html
choices
choices_html
correct
explanation
explanation_html
subject_id
system_id
subject
system
system_group
system_detail
tags
media
answer_stats
quality
```

### Quality Filtering

Function: `_quality(choices, stem, correct)`.

A question is considered valid when:

- the stem is non-empty
- there are at least two answer choices
- all answer choices are visible/non-empty
- `corrAns` points to a visible answer choice

`_valid_ids(db)` decrypts question stems and answer choices to build the set of valid question IDs. The QBank workstation defaults to `valid_only=true` so broken/incomplete rows do not appear in tests.

### Decoded Elements Used By The Visual Index

The visual index is built from decrypted `Questions.question` and `Questions.explanation` HTML. It does not rely on plaintext FTS rows because FTS does not preserve media/exhibit anchors.

During `_visual_index(db)`, MedOS looks for:

1. Media anchors:
   ```html
   <a href="../media/L52716.jpg">micturition reflex</a>
   ```
   These become `kind="image"` entries with:
   ```text
   term = anchor label
   title = anchor label
   qid = source question ID
   name = media filename
   url = /qbank/media/{qid}/{name}
   ```

2. Exhibit anchors:
   ```html
   <a href="50882.html">acute kidney injury</a>
   ```

3. Embedded exhibit/table divs:
   ```html
   <div id="div_T50882">...</div>
   ```
   These become `kind="exhibit"` entries with:
   ```text
   term = table/exhibit title or link label
   qid = source question ID when known
   exhibit_id = 50882
   url = /qbank/exhibit/50882
   ```

The index is persisted as:

```text
app/backend/qbank_visual_index_<db>.sqlite3
```

It contains a `visual_terms` table:

```text
term TEXT
term_lc TEXT
kind TEXT
payload TEXT  # JSON payload for tooltip/media/exhibit lookup
```

### Exhibit Rendering

Function: `_exhibit_html(db, exhibit_id)`.

When `/qbank/exhibit/{exhibit_id}` or `/qbank/visual-tooltip` needs a table, MedOS:

1. Searches decrypted question/explanation HTML for:
   ```html
   <div id="div_T{exhibit_id}">
   ```
   or table IDs containing the exhibit ID.
2. Rewrites any media links inside the exhibit.
3. Sanitizes the fragment.
4. Returns the fragment with the source QID.

The standalone exhibit endpoint wraps the fragment in a clean HTML page with readable table borders.

### Debugging Decryption

Useful checks:

```powershell
$env:PYTHONPATH='D:\MedOS\app\backend'
@'
import qbank_reader as q
c = q._conn("step1")
row = c.execute("SELECT id, question, explanation FROM Questions WHERE id=1").fetchone()
print(row["id"])
print(q._decrypt_qbank_html(row["id"], row["question"])[:500])
print(q._decrypt_qbank_html(row["id"], row["explanation"])[:500])
c.close()
'@ | python -
```

Check media decryption:

```powershell
$env:PYTHONPATH='D:\MedOS\app\backend'
@'
from pathlib import Path
import qbank_reader as q
db = "step1"
name = "L9219.jpg"
path = q._bank_dir(db) / "media-E" / name
data = q._decrypt_media(name, path.read_bytes())
print(len(data), data[:8])
'@ | python -
```

Expected signatures:

- JPEG starts with `ff d8 ff`
- PNG starts with `89 50 4e 47`
- GIF starts with `47 49 46`

## Frontend Flow

Primary file: `app/components/qbank/QuizEngine.tsx`.

Key pieces:

- `type DB = "step1" | "step2" | "step3"`
- `DB_LABELS`
- `DB_OPTIONS`
- bank selector buttons on the QBank home screen
- all QBank API calls include `db=<active bank>`
- source-question deep links use `/qbank?db=<bank>&qid=<id>`

When a source-question URL is opened, `QuizEngine` loads the exact question via:

```text
GET /qbank/question/{qid}?db=<bank>
```

and starts a one-question tutor session.

## Visual Hover Index

The visual hover system is also in `qbank_reader.py`.

For each bank, the backend builds a persistent SQLite index:

```text
app/backend/qbank_visual_index_step1.sqlite3
app/backend/qbank_visual_index_step2.sqlite3
app/backend/qbank_visual_index_step3.sqlite3
```

The index is built by `_visual_index(db)` from decrypted question/explanation HTML:

- image anchors such as links to `media/*.jpg`
- valid UWorld exhibit/table anchors
- embedded exhibit divs such as `div_T50882`

Each visual term stores:

- `term`
- `title`
- `kind`: `image` or `exhibit`
- `qid` where available
- media URL or exhibit URL

The hover scan endpoint is:

```text
POST /qbank/visual-scan?db=<bank>
```

It returns text offsets plus `kind`, so the frontend can prioritize correctly.

The tooltip endpoint is:

```text
GET /qbank/visual-tooltip?term=<term>&db=<bank>
```

For exhibits, it returns the table HTML plus links to:

- open the clean exhibit page
- open the source question

For images, it returns:

- source question first
- image second
- media data for the hover thumbnail/overlay

## Multi-Source Hover Priority

Primary file: `app/components/amboss/AmbossHtml.tsx`.

Despite the name, this component now handles AMBOSS, UWorld, and UpToDate hover links.

Current overlap priority:

1. UWorld tables/exhibits
2. AMBOSS
3. UWorld images
4. UpToDate graphics

This is implemented with `scanPriority(match)`. UWorld needs `kind` from `/qbank/visual-scan`; without it, tables and images cannot be ranked differently.

Tooltip action priority:

- UWorld exhibit: open exhibit first, source question second
- UWorld image: open source question first, image second
- AMBOSS: open AMBOSS article in the right article panel
- UpToDate: open topic with graphic drawer when possible

UWorld images open as an in-page closeable overlay, not a new browser tab.

## Adding A New QBank

Use this checklist.

1. Place the new bank folder under `D:\MedOS\data\uworld\...`.
2. Confirm it has the expected `.db` file and `media-E\` folder.
3. Validate schema:

```powershell
@'
import sqlite3, pathlib
p = pathlib.Path(r"D:\MedOS\data\uworld\<BANK>\uworld<NAME>.db")
c = sqlite3.connect(p)
for t in ["Questions", "Answers", "Subjects", "Systems", "Search_content", "Search"]:
    print(t, c.execute(f"SELECT COUNT(*) FROM {t}").fetchone()[0])
c.close()
'@ | python -
```

4. Add the bank ID to `DB_KEY` in `app/backend/qbank_reader.py`.
5. Add it to `_DB_CONFIG` and `_DEFAULT_DB_DIRS`.
6. Add an env var in `app/backend/.env` and `app/backend/.env.example`.
7. Add it to `DB` / `DB_LABELS` / `DB_OPTIONS` in `app/components/qbank/QuizEngine.tsx`.
8. Add it to `QBankDb` in `app/components/amboss/AmbossHtml.tsx`.
9. If RAG should include it, update `app/backend/config.py` and `app/backend/scripts/rag/build_guidelines.py`.
10. Build the visual index:

```powershell
$env:PYTHONPATH='D:\MedOS\app\backend'
$env:PYTHONIOENCODING='utf-8'
@'
import qbank_reader as q
db = "step1"  # change for the new bank
path = q._visual_index_path(db)
if path.exists():
    path.unlink()
q._visual_index.cache_clear()
idx = q._visual_index(db)
print(db, len(idx), path)
'@ | python -
```

11. Restart backend/frontend.
12. Verify:

```powershell
Invoke-RestMethod http://127.0.0.1:8002/qbank/stats
Invoke-RestMethod "http://127.0.0.1:8002/qbank/subjects?db=step1"
Invoke-RestMethod "http://127.0.0.1:8002/qbank/question/1?db=step1"
```

13. Run:

```powershell
python -m py_compile app\backend\qbank_reader.py app\backend\config.py
cd app
npx tsc --noEmit
npm run lint -- --quiet
```

## Common Failure Modes

- Bank selector appears but no questions load: check `STEP*_DB_PATH` and `/qbank/stats`.
- Questions load but media is 404: confirm `media-E\` is beside the `.db` file and the HTML references the same filename.
- Hover terms are sparse: rebuild `qbank_visual_index_<db>.sqlite3`.
- Wrong UWorld visual link: inspect `/qbank/visual-tooltip?term=...&db=...` and confirm the stored `qid`, `kind`, and `exhibit_id`.
- Table hover loses borders/readability: styles live in `app/app/globals.css` under `.medos-hover-tooltip-html`.
- New source priority needed: edit `scanPriority()` and `matchPriority()` in `AmbossHtml.tsx`.
