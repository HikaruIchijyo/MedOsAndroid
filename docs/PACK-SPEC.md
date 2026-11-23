# MedOS Pack Spec (v3, `.zip`)

## Container

Every distributable module is a **`.zip`** file. No `.pack`.

```text
<id>.zip
  manifest.json              # required, MedOS v3
  files/                     # required, whole content
    ...original relative paths preserved...
```

- `manifest.json` is the authoritative metadata and integrity record.
- `files/` contains the real content. Readers open files by path inside the installed resource.
- Original relative paths are preserved under `files/` (e.g. `files/data/installed-qbank/STEP-1-2026-march/media/L123.jpg`).

## Compression (smart, high)

| File type | ZIP method | Reason |
|---|---|---|
| `.db .sqlite .sqlite3 .json .xml .html .htm .css .js .txt .md .csv .svg .tsv .yaml .yml` | Deflate level 9 | Text/DB compresses well |
| `.jpg .jpeg .png .webp .gif .avif .mp4 .m4a .mp3 .ogg .wav .pdf .epub .glb .gltf .zip .7z .gz .woff .woff2 .ttf .otf` | Stored | Already compressed; deflate wastes CPU |
| Other/unknown | Deflate level 9 | Safe default |

## manifest.json (v3)

```json
{
  "schema": "medos.resource.v3",
  "schemaVersion": 3,
  "id": "qbank-example-step1",
  "type": "qbank",
  "title": "Example Bank Step 1",
  "vendor": "Example Bank",
  "version": "2026.03",
  "description": "Example Bank Step 1 questions",
  "publisher": "",
  "license": "proprietary-subscription",
  "icon": "files/data/qbank/example/step1.png",
  "capabilities": ["qbank"],
  "files": [
    {"path":"files/data/.../installed-qbankSTEP1-2026-march.db","bytes":123,"sha256":"...","method":"deflate","role":"qbank-db"},
    {"path":"files/data/.../media/L123.jpg","bytes":456,"sha256":"...","method":"store","role":"media"}
  ],
  "dbs": [
    {"path":"files/data/.../installed-qbankSTEP1-2026-march.db","role":"qbank","schemaKind":"qbank.v1","tables":{"Questions":3800,"Answers":19000}}
  ],
  "source": {"archive":"<your-source-archive>.zip","sourcePaths":["MedOS/data/qbank/example/"],"builtAt":"2026-11-22","builder":"medos-build-v3"},
  "installBytes": 123456789,
  "health": {"warnings":[]}
}
```

### Required fields
- `schema`, `schemaVersion`, `id`, `type`, `title`, `version`, `files`, `capabilities`.
- Every file entry: `path`, `bytes` (uncompressed), `sha256` (uncompressed content), `method`.

### ID rules
- Lowercase, `[a-z0-9][a-z0-9._-]*`, stable across updates.
- One resource = one installable module.

## Capability types

| type/capability | Expected schema/content |
|---|---|
| `qbank` | SQLite with `Questions, Answers, Subjects, Systems`; optional `Refs, Search`, `parentQId/questionType`, media |
| `article` | SQLite with `Docs, TOC`; optional `Search, images` |
| `clinical` | `Docs, TOC, Search`; optional `Graphics, audience` |
| `flashcard` | QBank-shaped deck: `Subjects, Questions(question,explanation)` |
| `drugs` | Drug reference DB schema |
| `drug-drugs` | drug reference schema (`document/chapter/field/view/viewfield`) |
| `disease` | Disease reference DB |
| `glossary` | Glossary DB |
| `library` | PDFs/files + optional chapter index |
| `acls` / `anatomy` / `search-index` | Capability-specific files/DBs |
| `unsupported` | Stored/verified, no reader yet |

## Import compatibility

MedOS importer accepts:
1. **MedOS v3 `.zip`** (this spec) — main path.
2. **MedOS v2 `.zip`** (`manifest.json` with `schema_version:2`, entries) — compat.
3. **external `.zip`/folder** (`manifest.json` with `type/adapter`, or known schema) — adapter.
4. **Individual folder/DB** — advanced; schema-detected, normalized.

## Verification

- Installer verifies every `files[].sha256` and `bytes` after extraction.
- Bad required DB/manifest = install fails, old resource untouched.
- Bad optional media = warning, file skipped/quarantined, install continues.
- `medos-pack verify <file.zip>` performs the same check.

## User-made packs

Minimum to be installable:
1. `.zip` containing `manifest.json` and `files/...`
2. Valid `schema/schemaVersion/id/type/title/version/files`
3. SHA-256 for every file
4. No path traversal (`..`, absolute paths, backslash tricks normalized)

Builders should include whole folder, preserve relative paths, and emit coverage/warnings.
