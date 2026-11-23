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
   compat adapter. Subject-named archives such as `amboss step 1 physiology.zip` are handled
   specially: when the manifest's id or title is generic (`qbank`, `Generic Bank`, …), the vendor,
   exam and subject are inferred from the filename to give a stable, distinct id
   (`amboss-step1-physiology`) and a readable title. Every database in the archive is classified on
   its own tables, so a subject zip holding questions *and* flashcards *and* drug data advertises
   all of those capabilities — not just the one declared type.

## Detection

1. **Manifest first:** `manifest.json` contains `type`/`adapter` (`qbank`, `article`, `uptodate`, `flashcard`, `lexi-drugs`, `visualdx`).
2. **Schema second:** SQLite table shapes (`Questions+Answers+Subjects+Systems`, `Docs+TOC`, etc.).
3. **Filename last:** only as hint, never as truth.

## Mapping

| External type | Detect | MedOS capability | Reader status |
|---|---|---|---|
| `qbank` | `Questions, Answers, Subjects, Systems` | `qbank` | Phase 1 |
| `article` | `Docs, TOC` | `article` | Phase 2 |
| `uptodate` | `Docs, TOC, Search, Graphics/audience` | `uptodate` | Phase 2 |
| `flashcard` | type=flashcard, qbank-shaped deck | `flashcard` | Phase 5 (store/verify in Phase 1) |
| `lexi-drugs` | Lexicomp schema | `lexi-drugs` | Phase 5 (store/verify in Phase 3) |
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
