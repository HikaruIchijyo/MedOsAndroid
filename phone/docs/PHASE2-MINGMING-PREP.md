# Phase 2 — MingMing pack support (discovery + user-supplied ZIP import landed; bundling still GATED)

Status: **read-only pack discovery and user-initiated ZIP import are implemented**
with synthetic fixtures. **Copying, committing, or shipping content is still
blocked** until the maintainer records the Phase 2 issue **and** an explicit
data-policy approval (`phone/docs/PHASED-PLAN.md`). Importing a zip the user
already has on the phone writes only inside that user's own app data; it adds no
data to Git and performs no network transfer.

This document describes the landed slices, what remains deferred or gated, and
the policy checklist the gate needs. Everything in the repository is code plus
synthetic fixtures: no MingMing database, no licensed text, no imported content,
and no schema change.

Implementation on this branch (`medos-phase1-calculator-readability`):

- `data/MingMingPack.kt` — manifest model, pack scanner, safety rules.
- `data/SimpleJson.kt` — shared dependency-free JSON reader (also used by
  `MdCalcDefinitionParser`).
- `data/DatabaseManager.kt` — pack-aware `getQbankFile`, `discoverQbankPacks`,
  `discoverQbankKeys`, `orderedQbankKeys`.
- `data/QbankRepository.kt` — bank list uses manifest display names.
- `data/InstalledContentDiscovery.kt` — setup presence gate recognises packs.
- `data/ZipImportLayout.kt` — pure classifier for MedOS and MingMing zip layouts.
- `data/DataImporter.kt` — two-pass, staged, layout-aware extraction with scoped
  replacement and rollback.
- `MainActivity.kt` — in-app picker, setup import, external zip intent intake,
  and one-shot consumed-URI handling.
- `AndroidManifest.xml` — non-BROWSABLE VIEW and single-file SEND zip filters,
  plus octet-stream fallbacks gated by a `.zip` filename/path.
- `app/src/test/…/MingMingPackTest.kt` — synthetic-fixture tests (no real pack).
- `app/src/test/…/ZipImportLayoutTest.kt` and `IncomingImportRequestTest.kt` —
  JVM tests for layout classification and zip-intent parsing.
- `app/src/androidTest/…/DataImporterRefreshTest.kt` — synthetic pack import,
  unrelated-folder survival, and cancellation/rollback cases.

## 1. What MingMing ships

MingMing is a study app; it ships **no content**. Users supply unencrypted SQLite
databases as *resource packs*, one folder per resource:

```
local-databases/
  my-qbank/                 # folder name = resourceId
    manifest.json           # optional but recommended (display name, routing)
    icon.png                # optional publisher logo
    my-qbank.db             # primary database: .db .sqlite .sqlite3 .bin
    media/                  # optional images referenced by content
    my-qbank.db-wal         # optional SQLite journal files
    my-qbank.db-shm
```

Manifest rules (from the published MingMing README):

| Field | Rule |
| --- | --- |
| `manifestVersion` | must be `1` |
| `resourceId` | must equal the folder name; compared case-insensitively with letters and digits only |
| `type` | `qbank`, `library`, or `flashcard` |
| `adapter` | `qbank` for qbank; `article`, `uptodate`, `lexi-drugs`, `visualdx`, `access-medicine` for library; `flashcard` for flashcard |
| `primaryDb` | must name a file inside the folder with a `.db`/`.sqlite`/`.sqlite3`/`.bin` extension |
| `publisher` | the single attribution field (shown on the resource card) |
| `files` | every file/folder in the package |
| `searchDb` | optional separate search database |
| `displayName`, `description`, `version`, `tags`, `icon` | display metadata |

Files matching `search`, `fts`, or `index` are excluded from primary-file
selection; `-wal`/`-shm` are journal files, not databases. Unknown keys
(`packagedAt`, `sizeBytes`, `metaScheme`, …) are ignored.

Because MingMing distributes no content, **the importer carries the licensing
responsibility** for anything it reads. That is the reason for the gate below.

## 2. What the landed slice does

The discovery slice answers one question without changing content: *which
SQLite file in which folder is this bank?* It is Android-free so it is
unit-tested on the JVM. The separate import slice in §2.1 writes only a zip the
user chose into their own app data root.

Accepted locations under every existing MedOS data root:

```
<root>/qbank/<key>/<file>            # MedOS's own layout (wins)
<root>/local-databases/<key>/<file>  # MingMing pack layout
```

- **Precedence:** `qbank/` is scanned before `local-databases/`, across roots, so
  a same-key pack never shadows MedOS's own folder. `qbank` still wins.
- **Key:** the folder name, lower-cased — exactly what `qbank/<key>` already
  means. No manifest, no id remapping, no rename on disk.
- **Manifest validation:** `manifestVersion == 1`, `resourceId` matches the
  folder (canonical compare), known `type` with a valid paired `adapter`, and a
  safe relative `primaryDb` that exists and is non-empty. Only then are
  `displayName`, `publisher`, `tags`, `icon`, `files`, and `searchDb` kept.
- **Degrade, never fail:** a missing, oversized, malformed, or mismatched
  manifest logs a warning and falls back to name sniffing — the largest usable
  database in the folder, excluding `search`/`fts`/`index` names, `-wal`/`-shm`,
  and empty files. A folder with no usable database returns `null`, so a bare
  folder is never mistaken for content.
- **Path safety:** `primaryDb`, `icon`, `files`, and `searchDb` must be relative,
  must not contain `..`, a drive letter, a backslash, or NUL, and must resolve
  inside the pack folder. A pack cannot point at data outside itself.
- **Display name:** `QbankRepository.availableBanks` shows the manifest
  `displayName` when validated, else the existing friendly label.
- **Content gate:** `InstalledContentDiscovery` treats a pack as content when it
  holds a usable database, including `.sqlite`/`.sqlite3`/`.bin` and
  `local-databases/`.
- **Read-only discovery:** the database is opened through the existing
  `openReadOnly` path. Discovery itself copies, renames, decompresses, and writes
  nothing; the separate §2.1 import writes a user-chosen zip into app data.

Not in this slice (deliberately):

- No library/flashcard readers. Only `type: "qbank"` packs appear as qbanks; a
  library or flashcard pack is validated and then ignored by discovery.
- No media/icon use. `mediaDirectory` and `icon` are exposed by the model but no
  screen renders them yet.
- No `searchDb` use. It is parsed and validated, not opened.
- No schema validation. `QbankRepository` still validates `Questions`/`Answers`
  when it opens a bank; a pack with the wrong tables degrades like any bad DB.

### 2.1 User-supplied ZIP import

`DataImporter.importZip` makes two streaming passes and writes nothing until the
plan is known. The first pass collects file names and every small
`manifest.json` at its real zip path, including one wrapping folder, with
per-file, per-manifest-count, and total-size caps. The pure classifier in
`ZipImportLayout.kt` rejects unsafe or unsupported shapes; the second pass
extracts only mapped entries into a staging folder under the app data root and
commits whole target folders after cancellation and zip-slip checks.

| Zip shape | Installed under | Replaced on import |
| --- | --- | --- |
| A: `data/<group>/…`, including `data/local-databases/<id>/…` inside the same bundle | unchanged `data/<group>/…` and `data/local-databases/<id>/…` | only carried data groups and carried pack folders |
| B: `local-databases/<id>/…` at the zip root (or inside one wrapping folder) | `data/local-databases/<id>/…` | only carried pack folders |
| C: one pack at the zip root (or inside one wrapping folder) | `data/local-databases/<id>/…` | only that pack folder |

Rules:

- Exactly one top-level wrapping folder is unwrapped when the whole zip sits
  under it. Raw entry names are remapped to installed paths, and a valid
  unwrapped manifest `resourceId` (`manifestVersion == "1"`) wins over the
  database filename stem. A root database beside a wrapper is genuine ambiguity
  and stops the unwrap.
- A `data/…` bundle may also carry `data/local-databases/<id>/…` packs. Those
  pack ids join the plan, and both the carried data-group folders and the
  carried pack folders are replacement targets. A bare root `local-databases/`
  beside a `data/` tree remains ambiguous and is rejected before writing.
- Other unsupported combinations of layouts in one zip are rejected before any
  file is touched.
- `__MACOSX/`, `.DS_Store`, `Thumbs.db`, directory-only entries, and root junk
  beside a real layout are skipped. Directory markers are rejected before path
  trimming. Root files count as a pack only when at least one database-looking
  file is present.
- A pack id comes from `canonicalId`. Layout C prefers a valid manifest
  `resourceId` and otherwise uses the primary database filename stem; layout B
  uses the folder name. Casing variants of the same raw name merge; two
  different raw names that canonicalise to one id are rejected as ambiguous.
- A database-looking file has `.db`, `.sqlite`, `.sqlite3`, or `.bin` (from
  `MingMingPacks.DATABASE_EXTENSIONS`), excluding `search`/`fts`/`index` names
  and `-wal`/`-shm` journals. A MingMing tree with no database is rejected.
- `MingMingPacks.isSafeRelativePath` filters hostile manifest/pack paths, and
  `DataImporter` keeps a canonical zip-slip guard on both the staged and final
  destination paths.
- Staging lives under the app data root. Each entry and the commit are
  cancellation checked; existing target folders are moved into the staging
  backup before staged folders are renamed into place. Any failure or
  cancellation removes committed folders, restores backups, and cleans staging
  in `finally`.
- Database handles and artifact/search caches are invalidated before and after
  the mutation, including on a partial failure, so the next read sees disk state.
- The picker accepts zip MIME types. A zip shared or opened from another app is
  parsed only for `content`/`file` URIs, opens an explicit confirmation dialog,
  and never navigates away from the current screen. The manifest declares
  non-BROWSABLE VIEW and single-stream SEND filters for zip MIME types, plus an
  `application/octet-stream` VIEW fallback restricted to a `.zip` path and a
  matching SEND fallback without scheme data (ACTION_SEND carries the stream in
  `EXTRA_STREAM`). The resolver accepts the zip MIME types regardless of
  filename, requires a `.zip` filename for octet-stream, and for any other or
  missing MIME accepts only a `.zip` filename. Consumed URIs are saved across
  recreation so the same import is not offered twice, while a genuine new share
  of that URI is accepted.

## 3. Known limitation: shipped `-wal` files

Packs may include `<db>-wal`/`<db>-shm`. MedOS opens every database read-only and
never checkpoints, so uncommitted pages in a shipped `-wal` are not guaranteed to
be applied. A pack should be checkpointed before distribution; if a real pack
turns out to depend on its `-wal`, that becomes a new slice with an explicit
write-or-copy decision (and therefore a data-policy question).

## 4. Data-policy checklist (still required before bundling or shipping content)

Discovery reads no content, and ZIP import only unwraps a file the user chose,
but copying that content into the repository or shipping it needs written
answers to:

- [ ] The licence/terms for the user's source data allow offline use inside the
      app and storing it on the user's own device.
- [ ] Whether redistribution is allowed, and therefore whether any content may be
      committed as a fixture (default: **no**; tests stay synthetic).
- [ ] Required attribution wording (`publisher`), and where it appears.
- [ ] Whether executable content is in scope at all (MingMing qbanks are data, not
      formulas; the pending MdCalc formula fix is unrelated and stays parked in
      `PENDING-CALCULATOR-FORMULA-FIX.md`).
- [ ] Whether content may be shipped in the APK or must stay a user-supplied pack.
- [ ] No patient data, credentials, or third-party tables beyond the pack.
- [ ] Rollback: deleting the pack folder returns the app to its current state,
      with no data loss or orphaned index.
- [ ] Confirmation that the support adds no schema change and no `versionCode`
      bump beyond the normal release flow.

Unanswered rows are open risks, not implicit approvals.

## 5. Issue text draft (for the maintainer to record)

> **Phase 2: MingMing resource-pack support**
>
> Goal: let MedOS read MingMing-format resource packs (`local-databases/<id>/`
> with `manifest.json` and a SQLite primary database) as qbanks, alongside the
> existing `qbank/<key>/` layout.
>
> Landed: read-only pack discovery, manifest validation, name-sniffing fallback,
> display names, the setup content gate, and user-supplied ZIP import for MedOS
> and MingMing layouts. Synthetic fixtures only.
>
> Still blocked: copying/committed data, bundled content, media serving,
> library/flashcard readers, direct `.db`/non-zip sharing, and password-protected
> zips, pending the data-policy approval above or their own slices.
>
> Verification: `MingMingPackTest`, `ZipImportLayoutTest`,
> `IncomingImportRequestTest`, and `DataImporterRefreshTest` contain the cases
> for this slice. CI is the compile/test proof. No device, release, or install
> claim is made here.

## 6. Deferred slices (each needs its own review)

Unchanged by the ZIP-import rework:

1. **Library and flashcard readers.** `library` → `article`/`uptodate`/
   `lexi-drugs`/`visualdx`/`access-medicine`, `flashcard` → `flashcard`. Each
   needs a reader that speaks that schema; none exists yet.
2. **Direct `.db` and non-zip shares.** Import only accepts `.zip` files. A bare
   `.db`/`.sqlite` file or another archive format needs its own intake and safety
   rules.
3. **Password-protected zips.** Not supported; the importer reports a failure
   without changing files. Adding a decryption dependency needs separate review.
4. **Media and icon rendering.** Serve `media/` through the existing qbank media
   resolver and show `icon.png` on the resource card; neither is rendered yet.
5. **`searchDb` and FTS.** Open a pack's search database only if the base reader
   proves it is faster and safe; otherwise the existing index stays authoritative.
6. **WAL handling** if section 3 turns out to matter in practice.
7. **Bundling or committing content.** Still requires the data-policy approval;
   this slice only imports user-supplied zips.

## 7. Verification

- `MingMingPackTest` — 19 synthetic cases: manifest mapping, `.sqlite`/`.sqlite3`/
  `.bin` acceptance, `search`/`fts`/`index` exclusion, search-only folder
  rejection, missing `primaryDb` fallback, path-escape rejection, version and
  `resourceId` rules, type/adapter pairing, invalid JSON, empty/zero-byte
  rejection, largest-database choice, `qbank` vs `local-databases` precedence
  (same root and across roots), library-pack exclusion, nested `primaryDb`, and
  relative-path safety.
- `InstalledContentDiscoveryTest` — existing gate cases still pass; sub-folder
  packs are now found by the scanner.
- `ZipImportLayoutTest` — synthetic A/B/C layouts, one wrapping folder with a
  wrapped manifest, data-bundle packs folded into the plan, bare-root mixed
  ambiguity, nested data/local-databases and multiple-wrapper rejection,
  hostile paths, junk/directory entries, casing merge, ambiguous duplicate ids,
  no-database rejection, and invalid-manifest fallback.
- `IncomingImportRequestTest` — VIEW/SEND parsing, octet-stream and other/unknown
  MIME `.zip` filename handling, consumed-URI suppression, a genuine new share
  of the same URI, non-local scheme rejection, deep-link rejection, and blank
  data.
- `DataImporterRefreshTest` — synthetic MingMing pack replacement, an unrelated
  pack folder surviving the import, and cancellation before commit restoring the
  old database with no staged files left behind.
- Full JVM suite and Android-test compilation are expected to run in CI. There is
  no local Gradle/SDK on this machine, so **CI is the only compile proof**; no
  `:app:testDebugUnitTest`, `:app:compileDebugAndroidTestKotlin`, device, emulator,
  release, signature, hash, or install result is claimed here.

## 8. Stop conditions

Stop and ask the maintainer if:

- a pack needs content copied, converted, or committed to work;
- a pack needs a schema change, a new table/column, or a `versionCode` bump;
- a pack's tables do not match the MedOS qbank reader and supporting it would
  mean a new adapter without its own review;
- two packs claim the same key and precedence would change which bank a user
  reaches;
- the data policy is ambiguous about redistribution or offline storage.

## 9. Open questions

1. Which packs are approved for testing, and may a checkpointed synthetic pack be
   committed as a fixture? (Default: no real content in Git or tests.)
2. Is library/flashcard support in scope, or qbank packs only for now?
3. Is user-supplied ZIP import sufficient, or is manual folder placement also
   needed for support/debugging? (ZIP import has landed.)
4. Where should `publisher` attribution appear in the UI?
