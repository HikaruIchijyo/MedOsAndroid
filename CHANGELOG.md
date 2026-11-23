# Changelog

All notable changes to MedOS. Versions are `0.1.<build>` — the CI run number.

---

## Unreleased

### Next run · in progress

- **Q-Bank UI refresh** — clearer family, bank and subject screens with progress, breadcrumbs and honest install states.
- **Question-count stepper** — a real `− / number / +` selector with presets and a hard ceiling at the questions actually available.
- **Mixed-subject blocks** — pick several subjects and build one block from their combined pool.
- **Player navigator** — jump between questions by state, with clearer flags, explanations and review filters.
- **Flashcards due now** — wrong answers appear for review immediately after a block.
- **Cleaner back navigation** — no "leave block?" prompt once a block is complete.
- **Import persistence** — packs shared from other apps survive restart, and a new import never removes earlier ones.
- **Manual CI for the rewrite branch** — `rewrite/data-core` builds only when triggered from the Actions tab.
- **Docs trimmed** — reference docs only; source names removed.

### Recent

- **Universal schema support** — one registry recognises every installed structure, routes each to its section, and gives any unknown-but-valid database an honest metadata sheet. New packs wire in without a restart.
- **Category containers** — one archive can carry many packs; each installs on its own with isolated failures.
- **Naming, discovery and recents** — titles come from installed metadata, deep discovery finds nested databases, and recents survive a re-import.
- **Open-with / Share-to** — sharing a pack opens the Import sheet with progress and a result.
- **Metadata-only tools, aligned search** — installed assets are listed honestly; hidden search feeds stay hidden.
- **All built-in calculators** — every built-in formula and score opens working inputs and computes from your own values.
- **Readers, highlights, backups, tabs, lock** — offline PDF/EPUB reading, long-press tools, file backups, browser tabs and native device lock.

---

## Earlier

<details>
<summary><b>Phase history</b></summary>

| Phase | Goal | Status |
|:--:|---|:--:|
| 1 | Clean restart | ✅ |
| 2 | Mobile pilot: data-backed screen, reader, CI | ✅ |
| 3 | Data layer: modules, one search index | ✅ |
| 4 | Data prep and manifests | ✅ |
| 5 | Remaining screens wired to real data | ✅ |
| 6 | Content packs and readers | ✅ |
| 7 | Decryption, library, calculators, backup, tabs | ✅ |
| 8 | Direct source ZIP import and polish | ✅ |
| 9 | Metadata-only modules, desktop shell | ✅ |
| 10 | Next platform | ⏳ |

</details>

---

See the [README](README.md) for features and [data schemas](docs/SCHEMAS.md) to author your own packs.
