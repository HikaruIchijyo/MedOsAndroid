# Content packs

The app ships **no medical data**. Everything it shows is read from a pack the user
imported: a `.zip` on the phone's shared storage, built once from the source databases
by `tools/prepare_packs.py` on a computer.

This document is the contract between the builder, the installer and the readers.

---

## 1. What a pack is

A pack is an ordinary zip file:

```
drug-core.zip
├── data/drug_reference.sqlite        # verbatim source database, FTS5
├── data/...                          # any number of files
└── manifest.json                     # last entry: hashes, sizes, row counts
```

Rules the builder follows, and the installer enforces:

- **Verbatim.** Rows are copied row-for-row from the decrypted source. The only
  transforms are lossless ones the readers can reverse or ignore: HTML → text for
  display (`HtmlText.kt`), and WAL/SHM sidecars merged into the main file.
- **Nothing invented.** No summary, no rephrasing, no "representative sample". A pack
  contains either the whole selected table or nothing.
- **FTS5 in authored packs.** Every full-text table the desktop CLI builds is FTS5. The one
  cross-source index, `entries_fts`, lives only in `global_search.sqlite`; a pack's own index
  uses its own name (`topics_fts`, `glossary_fts`, `drug_fts`, …). Packs converted from an old
  PC-data zip keep their original FTS3/FTS4 index — the bundled SQLite reads those directly.
- **Self-describing.** `manifest.json` lists every file with its SHA-256 and byte size,
  the row count of every table, and where the content came from.

### manifest.json

```json
{
  "schema_version": 2,
  "id": "drug-core",
  "title": "Drug reference",
  "summary": "…",
  "source": "…",
  "licence": "personal use",
  "version": "2026.11",
  "generated": "2026-11-18",
  "install_bytes": 210000000,
  "entries": [
    {"path": "data/drug_reference.sqlite", "bytes": 209000000,
     "sha256": "…", "method": "deflate"}
  ],
  "tables": {
    "data/drug_reference.sqlite": [
      {"name": "drugs", "rows": 2663},
      {"name": "drug_dosing_rules", "rows": 35773}
    ]
  },
  "provenance": {"…": "where each file came from"}
}
```

`schema_version` must equal `PackJson.SCHEMA_VERSION` in the app; anything else is
refused with a clear message instead of being half-read.

---

## 2. Where packs live

| | Path |
|---|---|
| phone, zip inbox | `/sdcard/MedOs/*.zip` |
| phone, installed | `/sdcard/MedOs/packs/<id>/manifest.json` + `data/…` |
| phone, import log | `/sdcard/MedOs/import.log` |
| desktop | `~/MedOs/` with the same layout |

Packs are ordinary files on shared storage: they can be copied over USB, inspected
with any SQLite tool, backed up, and deleted. Nothing is copied into the app's private
storage, so uninstalling the app does not throw away a 5 GB download.

The app reads them in place with the bundled SQLite driver
(`androidx.sqlite:sqlite-bundled`), the same FTS5 build on the phone and on the
desktop, whatever the system SQLite happens to support.

---

## 3. Import

`JvmPackInstaller.importFile()` (shared by Android and desktop):

1. Read `manifest.json` from the zip. No manifest → "not a MedOS pack".
2. Check `schema_version` and that `id` is a safe folder name.
3. Check free space against `install_bytes` (plus 10 % headroom).
4. Unpack into a sibling temp folder `.import-<id>-<nanoTime>`, hashing every file as
   it is written and comparing size and SHA-256 with the manifest. A file the manifest
   does not list, a missing file, a size or hash mismatch → the import stops, the temp
   folder is deleted, and the pack already installed stays exactly as it was.
5. Only when everything verifies: the old `<id>/` is renamed aside, the temp folder is
   renamed into place, and the old one is deleted.

So an interrupted import — killed process, full disk, unplugged cable — never leaves a
half-installed pack behind. Every step is appended to `/sdcard/MedOs/import.log`.

### A single SQLite file

A pack is not required: a `.db`, `.sqlite` or `.sqlite3` file dropped in the import folder is
wrapped in a pack on the spot.

- The file is copied **verbatim**, with its `-wal` and `-shm` sidecars, so nothing uncommitted is
  lost. It is hashed while copying and listed in a generated `manifest.json` under `data/`.
- The pack id comes from the file name (`Drug Reference (2026).db` → `drug-reference-2026`), the
  version from the file's size and modification time, so a newer copy of the same database is
  imported again while an unchanged one is skipped.
- Table names and row counts are read from the file itself; if it has no tables the import is
  refused as "not a SQLite database".
- A raw database keeps whatever full-text tables it has — only packs we build convert FTS4 to
  FTS5. Its rows are always readable through the pack browser, and its tables are searchable by
  the app only where a screen knows the schema.

The same rules apply: temp folder, then a rename; a failed import leaves the installed pack alone.

### On the phone

`MainActivity` only moves files: once storage access is granted, any pack file (`.zip`,
`.db`, `.sqlite`, `.sqlite3`) in `Download/Buddy` is moved to `/sdcard/MedOs` (Buddy copies
downloads there, and the app is not allowed to write into `Download` itself), and then it
hands over to the UI. The import itself runs in the app's own import controller on the IO
dispatcher, never on the main thread:

1. the import folder is scanned, and the **import log sheet opens by itself** the moment
   something is imported, so a multi-GB pack is never unpacking behind a still screen;
2. `pending()` compares each file with the installed pack (manifest version for a zip, size
   and mtime for a bare database) and imports only new or different versions — re-running it
   is cheap and never reinstalls the same version;
3. progress is reported in real files and bytes, every line is also appended to
   `/sdcard/MedOs/import.log`, and the repository is invalidated once per batch, so Home,
   Search, Library, Drugs and Q-Bank show the new content without a restart.

The same flow is available by hand in **Settings › Modules**: *Scan folder* lists
what is waiting, *Import* installs it with a progress line, and each installed pack can
be removed again to free the space. Tapping an installed pack opens its **table browser**:
every table the pack declares, read row by row, so content without a dedicated screen is
still reachable.

### Permissions

- Android 11+ (API 30): `MANAGE_EXTERNAL_STORAGE`, requested once with a jump to the
  system screen. Packs are gigabytes, so they stay where the user put them instead of
  being copied into app storage.
- Android 10 and below: legacy `READ/WRITE_EXTERNAL_STORAGE`.

---

## 4. Building a pack

```sh
# one pack
python3 tools/prepare_packs.py --archive medos-universal-desktop.zip \
        --out ~/packs --pack drug-core

# every pack that does not need the content password
python3 tools/prepare_packs.py --archive medos-universal-desktop.zip \
        --out ~/packs --all

# check a zip before shipping it
python3 tools/prepare_packs.py --verify ~/packs/drug-core.zip
```

`--verify` re-reads the manifest and re-hashes every entry, and fails on a missing or
extra file. Run it on every pack after a build; it is the same check the phone does.

The source archive is ZipCrypto-encrypted with three passwords. They are **not** in the
repository; the decrypt step reads them from the environment or from a gitignored file:

```sh
export MEDOS_ARCHIVE_KEYS='k1 k2 k3'        # or: printf '%s %s %s\n' k1 k2 k3 > tools/.archive_keys
```

`--list` and `--verify` do not need them. Two packs (`uptodate` payload, `amboss`)
additionally need the content password, which is also never stored:

```sh
MEDOS_UTD_PASSWORD='…' python3 tools/prepare_packs.py … --pack uptodate
```

---

## 5. What each pack feeds

| Pack | Read by |
|---|---|
| `uptodate` | Reader (topics, outline, disclosure), Search, UpToDate source |
| `indexes` | Search (cross-source `entries_fts`), Glossary |
| `drug-core` | Drugs list, monograph, dosing rules, interactions, renal adjustments |
| `mksap19`, `nbme`, `uworld-*`, `mehlman`, `boardvitals`, `amboss-qbank` | Q-Bank: subjects, questions, answers, explanations, references |
| `sanford`, `lexi`, `rxnorm`, `umls`, `umls-lite` | tables in the pack browser (their own screens land as they are wired) |
| `acls`, `ao`, `anatomy` | files in the pack browser: text previews in the app, PDF/EPUB/image/model opened with the app the user has |

Every installed pack is also reachable as a whole: **Settings › Modules** → tap the pack →
its tables (read row by row) and its files (text previewed, anything else handed to another app).
A pack is never a black box, even before its dedicated screen exists.

A screen whose pack is missing shows an empty state that says so and points at
**Settings › Modules** — it never falls back to bundled or invented content.
