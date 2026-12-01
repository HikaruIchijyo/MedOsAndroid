# Phase 2 — MingMing pack support (discovery slice landed, content import still GATED)

Status: **read-only pack discovery is implemented and unit-tested. Content import,
copying, or bundling is still blocked** until the maintainer records the Phase 2
issue **and** an explicit data-policy approval (`phone/docs/PHASED-PLAN.md`).

This document now describes what the landed slice does, what remains gated, and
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
- `app/src/test/…/MingMingPackTest.kt` — synthetic-fixture tests (no real pack).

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

The slice answers one question without touching content: *which SQLite file in
which folder is this bank?* It is Android-free so it is unit-tested on the JVM.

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
- **Read-only:** the database is opened through the existing `openReadOnly` path.
  Nothing is copied, renamed, decompressed, or written into the pack.

Not in this slice (deliberately):

- No library/flashcard readers. Only `type: "qbank"` packs appear as qbanks; a
  library or flashcard pack is validated and then ignored by discovery.
- No ZIP import. `DataImporter` still expects a zip rooted at `data/`; a MingMing
  zip (a `local-databases/<id>/` tree) needs its own mapping slice.
- No media/icon use. `mediaDirectory` and `icon` are exposed by the model but no
  screen renders them yet.
- No `searchDb` use. It is parsed and validated, not opened.
- No schema validation. `QbankRepository` still validates `Questions`/`Answers`
  when it opens a bank; a pack with the wrong tables degrades like any bad DB.

## 3. Known limitation: shipped `-wal` files

Packs may include `<db>-wal`/`<db>-shm`. MedOS opens every database read-only and
never checkpoints, so uncommitted pages in a shipped `-wal` are not guaranteed to
be applied. A pack should be checkpointed before distribution; if a real pack
turns out to depend on its `-wal`, that becomes a new slice with an explicit
write-or-copy decision (and therefore a data-policy question).

## 4. Data-policy checklist (still required before content import)

Discovery reads no content, but anything beyond it does. The gate needs written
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
> display names, and the setup content gate. Synthetic-fixture JVM tests only.
>
> Still blocked: any content import, copying, media serving, library/flashcard
> readers, ZIP mapping, or bundled data, pending the data-policy approval above.
>
> Verification: `MingMingPackTest` and the full JVM suite; CI is the build proof.
> No device, release, or install claim.

## 6. Deferred slices (each needs its own review)

1. **Library and flashcard adapters.** `library` → `article`/`uptodate`/
   `lexi-drugs`/`visualdx`/`access-medicine`, `flashcard` → `flashcard`. Each
   needs a reader that speaks that schema; none exists yet.
2. **ZIP import.** Map a MingMing zip (`local-databases/<id>/…`) into the app's
   data root, reusing `DataImporter`'s progress/space checks but not its `data/`
   assumption.
3. **Media and icon surfacing.** Serve `media/` through the existing qbank media
   resolver and show `icon.png` on the resource card.
4. **`searchDb` and FTS.** Open a pack's search database only if the base reader
   proves it is faster and safe; otherwise the existing index stays authoritative.
5. **WAL handling** if section 3 turns out to matter in practice.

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
- Full JVM suite and Android-test compilation run in CI. There is no local
  Gradle/SDK on this machine, so **CI is the only compile proof**; no device,
  release, signature, hash, or install claim is made here.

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
3. Should a MingMing zip import land next, or is manual folder placement enough?
4. Where should `publisher` attribution appear in the UI?
