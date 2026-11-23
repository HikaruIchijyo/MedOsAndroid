# Publishing MedOS v3 modules

This is the contract for shipping data to a phone. It is intentionally boring: ordinary
`.zip` files, one module each, plus two small text files that let a user verify what they
downloaded before importing it.

## One module = one `.zip`

Every module is published as its **own** `.zip` file. There is no combined "all data" archive —
a user installs only the modules they need, and a single corrupt or missing module never blocks
the rest. Modules are grouped by folder for browsing; the folders are cosmetic, the importer
recurses into them.

```
medos-packs-v2/
├── packs.json                 # catalog of every module
├── SHA256SUMS.txt             # sha256 of every zip, for offline verification
├── qbanks/  qbank-example-step1.zip  qbank-example-step2.zip  …
├── refs/    ref-drugs.zip  ref-disease.zip  ref-glossary.zip  …
├── indexes/ idx-global-search.zip  idx-book-chapters.zip  …
├── library/ …
└── tools/   tool-acls.zip  tool-anatomy.zip …
```

Each zip follows [PACK-SPEC.md](PACK-SPEC.md): `manifest.json` at the root, the whole content
folder under `files/` with original relative paths, and a SHA-256 + byte size for every file.
Build them with `tools/build_v3_packs.py`, or a user-made folder with `tools/build_user_pack.py`:

```sh
python3 tools/build_v3_packs.py --archive <your-source-archive>.zip --out medos-packs-v2
python3 tools/build_user_pack.py --folder ./my-bank --id my-bank --type qbank \
        --title "My Bank" --out medos-packs-v2/qbanks
python3 tools/build_user_pack.py --verify medos-packs-v2/qbanks/my-bank.zip
```

The builder writes to `<zip>.part` and renames only when complete, so an interrupted build never
leaves a half-written module in the catalog.

## `packs.json`

The catalog is what a picker or update checker reads without opening every zip. It lists each
module's stable `id`, capability `type`, `title`/`vendor`, `version`, the `zip` path relative to
the catalog, its byte size and its SHA-256 (the same value as in `SHA256SUMS.txt`):

```json
{
  "schema": "medos.packs.v1",
  "generated": "2026-11-22",
  "packs": [
    {
      "id": "qbank-example-step1", "type": "qbank",
      "title": "Example Bank Step 1", "vendor": "Example Bank", "version": "2026.11.22",
      "capabilities": ["qbank"],
      "zip": "qbanks/qbank-example-step1.zip",
      "zipBytes": 41773888, "installBytes": 56311336, "files": 534,
      "sha256": "4e0c6b…f7094052f"
    }
  ]
}
```

`id` is the install identity: the same id with a new version/hash updates in place; an identical
zip SHA-256 is skipped instantly; a different id is a separate module. Nothing is keyed by folder.

## `SHA256SUMS.txt`

One `sha256  relative/path.zip` line per module, in standard `sha256sum` format. It exists so a
download can be checked offline, before the app ever opens it:

```sh
cd medos-packs-v2
sha256sum -c SHA256SUMS.txt            # "qbanks/qbank-installed-qbank-step1.zip: OK" for each
```

The app does the same check internally as it extracts: a size or hash mismatch fails that module's
import and leaves any previously installed copy untouched.

## Installing on the phone

1. Copy the whole `medos-packs-v2/` tree to the phone's shared storage as
   `/sdcard/MedOs/modules/` (keep the group folders — discovery recurses into them). A zip may
   also be dropped anywhere under `/sdcard/MedOs/`.
2. Open MedOS → **Settings › Modules**. Startup scan (and **Rescan**) lists new and changed zips;
   already installed identical zips are not. Tap **Import all N waiting** or Import on a single row.
   Unpacking, hashing and verification run off the main thread with a live log; progress is in real
   files and bytes. Closing the log does not cancel the import.
3. If a module is already unzipped into a folder (with its `manifest.json`), there is nothing to
   import: the same scan adopts it automatically, verifies its files and installs it. No button.
4. Third-party and subject-named zips (e.g. `installed-qbank step 1 physiology.zip`) are normalized on
   import. A generic manifest id/title is replaced with one inferred from the filename, and every
   database shape in the archive is detected, so mixed-content subject packs get a distinct id and
   all of their capabilities. See [COMPAT-IMPORT.md](COMPAT-IMPORT.md).
5. Installed modules appear in **Settings › Modules**. Tap one for its manifest metadata. Search
   only shows hits whose source module is actually installed, so a missing module never leaves a
   "ghost" result that opens an empty reader.

The same zips work on desktop (`~/MedOs/`) with the same layout. Nothing is copied into app-private
storage, so uninstalling the app does not throw away a multi-gigabyte download, and re-importing an
unchanged module is a no-op.

## The published upload set is exactly 25 files

Ship **18 original Q-bank zips** plus these **7 category containers**, and nothing else:

```
indexes.zip   tools.zip   large-index.zip
library-part1.zip   library-part2.zip
refs-part1.zip   refs-part2.zip
```

Each container is a STORE-mode zip with **no root `manifest.json`** holding whole original `.zip`
packs as flat members (see [COMPAT-IMPORT.md](COMPAT-IMPORT.md)). The importer detects them by that
structure — no marker file. Every part imports individually and in either order:
`refs-part1.zip` installs `ref-clinical`; `refs-part2.zip` installs its 9 refs. A successfully
imported container leaves the waiting list, and re-importing it skips already-installed members.

The supersized `library.zip` and `refs.zip` are **superseded and are not published**. If they exist
on a device they are stale copies, not import targets; likewise `lib-books.zip` stays excluded.
`packs.json` / `SHA256SUMS.txt` must not list excluded zips — remove any stale entries before upload.

## What is not published

PDF/book modules are intentionally out of this release. They are excluded from the phone set and
from the catalog; a missing module simply has no shelf in the app, which states that instead of
showing invented content.
