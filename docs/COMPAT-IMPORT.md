# External Pack Import / Compat Adapter (MedOS v3)

MedOS v3 is the canonical format. External/third-party pack formats are supported through a **compat import adapter** that detects, validates, and normalizes them into a MedOS v3 installed resource.

## Three arrival pathways

A module can reach the installed store in three ways. All three converge on the same verified,
atomic install — the difference is only where the content comes from.

1. **ZIP scan → Import all.** Startup and the Rescan button walk `/sdcard/MedOs` (recursing into
   group folders such as `qbanks/`) and list every new or changed `.zip`. Identical zips are not
   listed. The Modules sheet shows an **Import all N waiting** button plus a per-file Import action;
   nothing is unpacked until the user taps one.
2. **Already-uncompressed folders → automatic.** If the user unzipped a module by hand, its folder
   still has a `manifest.json`. Every scan adopts such folders automatically: the importer verifies
   each file against the manifest (flattening the archive's top-level `files/`) and copies it into
   the store. A second scan skips the same folder by fingerprint, so the periodic rescan is
   silent and copies nothing. Folders inside the installed store, user data or inbox are never read.
3. **External/subject ZIPs → normalized.** A third-party zip without a v3 manifest goes through the
   compat adapter. Subject-named archives are handled specially: when the manifest id or title is generic, the
   exam and subject tokens actually present in the filename are used to derive a stable, distinct
   id and a readable title. Nothing is invented beyond those real filename tokens. Every database in the archive is classified on
   its own tables, so a subject zip holding questions *and* flashcards *and* drug data advertises
   all of those capabilities — not just the one declared type.

## Category containers (flat member zips)

Some published archives are **containers** rather than packs: they have **no root `manifest.json`**
and hold whole original `.zip` packs as flat top-level entries. Detection is **structural, not a
marker file** — rebuilding the archives to add a marker is expensive and would churn hashes:

1. A root `manifest.json` always wins — a normal pack is never mistaken for a container.
2. With no root manifest, a zip is a container when it has at least one flat, safe top-level `.zip`
   member (no `/`, `..`, `\\`, leading `.` or absolute path). The central directory alone is read; no
   payload is decompressed during detection.
3. Unsafe or non-zip top-level entries are rejected per member and counted in the summary; a valid
   sibling still imports (per-member isolation). Every member is extracted to a scratch dir and fed
   through the **same** single-pack import path, so v3 and compat members both install and appear in
   the catalog with no restart.
4. Each installed member records the outer container SHA, so a successfully imported container
   leaves the "waiting" list. Re-import is idempotent (`skipIfSame` by member SHA): already-installed
   members are skipped and only new/changed ones install. One failing member never aborts the rest.

### The fixed 25-file upload set

Publish **exactly** these 25 archives — 18 original Q-bank zips (importable verbatim) plus 7 category
containers: `indexes.zip`, `tools.zip`, `large-index.zip`, `library-part1.zip`, `library-part2.zip`,
`refs-part1.zip`, `refs-part2.zip`. `refs-part1.zip` installs `ref-clinical`; `refs-part2.zip` installs
its 9 refs; every part imports individually, in either order. The superseded oversize `library.zip`
and `refs.zip` are **not** in the set — on a device they are stale copies, not import targets.
`lib-books.zip` stays excluded; stale `modules/packs.json` / `SHA256SUMS.txt` entries for excluded
zips are device hygiene only.

## Detection

1. **Manifest first:** `manifest.json` declares a `type`/`adapter`; the importer resolves the exact
   accepted values.
2. **Schema second:** SQLite table shapes (`Questions+Answers+Subjects+Systems`, `Docs+TOC`, etc.).
3. **Filename last:** only as hint, never as truth.

## Mapping

| External type | Detect | MedOS capability | Reader status |
|---|---|---|---|
| `qbank` | `Questions, Answers, Subjects, Systems` | `qbank` | Phase 1 |
| `article` | `Docs, TOC` | `article` | Phase 2 |
| Clinical document | `Docs, TOC, Search, Graphics/audience` | clinical reader | Phase 2 |
| Flashcard deck | flashcard type, question-shaped deck | flashcards | Phase 5 (store/verify in Phase 1) |
| Drug reference | drug reference schema | drugs | Phase 5 (store/verify in Phase 3) |
| `visualdx` | VisualDX folder/DB layout | `visualdx` | Phase 5 (store/verify) |
| `search-index` | `idx-global` path, search/full-text schema | `search-index` | Phase 5 (store/verify) |

## QBank field mapping

| External/MedOS field | Handling |
|---|---|
| `Questions.id, question, explanation, corrAns, subId, sysId, title` | required/core |
| `mediaName, otherMedias` | optional; resolve relative to resource files |
| `pplTaken, corrTaken` | optional stats |
| `parentQId, questionType, questionFormatType` | optional linked-set support |
| `Answers.id,qId,answerId,answerText,correctPercentage` | core |
| `Subjects.id,name,count`, `Systems.id,name,count` | core |
| `Refs.qId,refTitle,refLink,refType` | optional |
| `Search` | optional; use if present, else derived index |

## Plain-text question cells (sample third-party banks)

Vendor banks from the original app encrypt their HTML cells (`medos-plain:` / `v2:` / legacy AES).
Some third-party qbanks — for example a sample ethics-pack zip — ship the **same schema** with
readable question/answer/explanation text and **no marker**. `QBankCrypto.decrypt()` now tries legacy
AES first and, only when that fails and the cell actually looks like readable text (word spaces,
HTML, punctuation), returns the literal cell. Genuinely corrupt encrypted cells still show the
friendly "could not be decrypted" message. The bank's family and source title come from the
database's own manifest/metadata (its path-derived family token and `sourceTitle`), falling back to
the pack's vendor/title and then the database file name — never from the ZIP or install-folder name.

Check any external qbank end-to-end (import → reader → real question text) with:

```
./gradlew :desktopApp:run --args="--external-qbank-check /path/to/bank.zip"
```

A sample third-party zip uses Windows `\` path separators and has no root `manifest.json`; it is
installed by the raw-data converter. A normalized copy with forward slashes and a root manifest
takes the compat-adapter path. **Both** import, and both now read 27 questions with real text.
Caveat: that sample DB's `mediaName` values point to question images that are not in the zip, so those
images render blank — a limitation of the source pack, not the importer.

## Import behavior

- Accept external ZIP/folder as-is.
- Preserve attribution: display name, description, publisher, version, tags, icon.
- Copy whole folder into installed resource `files/`.
- Generate a canonical MedOS v3 `manifest.json` with a SHA-256 and byte size for every file.
- Missing hashes in source are fine; installed resource becomes verified.
- Unsupported capability: import/store/verify, mark `unsupported-reader`, do not fake.

## Improvements over basic external import

- SHA-256 verification and atomic install.
- Per-entry warning/error report, no silent drops.
- Background/foreground-safe import, live log.
- Versioned updates by id+version+hash.
- Coverage report for builder-generated packs.
- Unified capability catalog for QBank/Library/Drugs/Disease/Search.
