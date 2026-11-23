# External Pack Import / Compat Adapter (MedOS v3)

MedOS v3 is the canonical format. External/third-party pack formats are supported through a **compat import adapter** that detects, validates, and normalizes them into a MedOS v3 installed resource.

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
