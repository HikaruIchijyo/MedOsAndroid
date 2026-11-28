<div align="center">

# 🩺 MedOS

### Your medical library, question banks and calculators — offline, in one app.

[![Build](https://github.com/HikaruIchijyo/MedOsApp/actions/workflows/build.yml/badge.svg?branch=rewrite/data-core)](https://github.com/HikaruIchijyo/MedOsApp/actions/workflows/build.yml)
[![Pre-release](https://img.shields.io/github/v/release/HikaruIchijyo/MedOsApp?include_prereleases&label=build)](https://github.com/HikaruIchijyo/MedOsApp/releases)
[![Kotlin](https://img.shields.io/badge/Kotlin-Multiplatform-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org/docs/multiplatform.html)
[![License: MIT](https://img.shields.io/badge/License-MIT-green.svg)](LICENSE)

**One shared UI. Android first. Desktop from the same code. Bring your own data — zero bundled
medical data.**

</div>

---

> ## 🔒 Nothing is invented — bring your own data
> MedOS is a **viewer**: this repository and the app contain **no medical data**, and none is stored
> here. Every row you see comes from a content pack **you** import, verified file-by-file against its
> manifest before use. Packs are verbatim, traceable copies of the source databases — never
> summaries or samples written by hand.
> See [📐 Data schemas](docs/SCHEMAS.md) to write your own packs, and [📦 Packs](docs/PACKS.md) to
> install them.

---

## 🚀 Quickstart

1. **Install the current APK** from [Releases](https://github.com/HikaruIchijyo/MedOsApp/releases).
2. **Bring your data:** copy your `.zip` packs anywhere under **`/sdcard/MedOs/modules/`** — the scan
   recurses, so group folders such as `qbanks/` are fine. On desktop use **`~/MedOs/`**. Raw source
   zips, category containers, single `.db` files and folders you unzipped by hand all import. To
   author packs yourself, start with [📐 Data schemas](docs/SCHEMAS.md).
3. Open **Settings → Modules** (or let the launch import find them) and grant file access if asked.
   A pack shared or opened from Files or Telegram raises the Import sheet by itself.
4. **Verification comes first:** every file is checked against the manifest, then the pack is swapped
   in atomically. Nothing appears until it passes; a failure is reported, never half-installed.
5. **Settings → Backup & restore** saves your progress to one readable JSON file and restores from
   any saved file.

> The standalone dose calculator is hidden for now; the drug list, monographs and dosing rules remain available.

---

## ✨ Highlights

| | Feature | What it does |
|:--:|---|---|
| 🧾 | **Bring your own data** | A viewer for packs you supply — this repo and the APK store no medical data. [📐 Data schemas](docs/SCHEMAS.md) show how to write Q-Bank, drug, glossary and other packs. |
| 🔎 | **Global search** | FTS5 across every installed pack, with a `LIKE` fallback — only results the app can actually open. |
| 📖 | **Reader & library** | Full clinical reference topics and real book files from `/sdcard/MedOs/books` or an installed pack. |
| 💊 | **Drugs & doses** | Verbatim monographs, dosing rules, renal adjustments and interactions; unreviewed doses stay `UNCONFIRMED`. |
| 🧮 | **193 calculators** | 193 runnable specs / 193 catalog entries across 20 categories: BMI → eGFR → Framingham → MELD-Na → NEWS2 → APACHE II → Fomepizole dosing → Lung blast injury and more. |
| 📝 | **Q-Bank** | Question banks decrypted **on device** with source answers, explanations and real hints. The picker shows one card per family across all installed sources; family titles stay verbatim except six shipped canonical labels, and bank titles gain a source qualifier only when the same bank name appears in more than one source. Tap a family to open its banks, then a bank to open its subjects. |
| 📚 | **Glossary** | Real glossary terms with FTS5 search. |
| 🗂 | **Browser-style tabs** | Focus an open tab to reset it, close others, resume where you left off. |
| 📄 | **PDF reader** | Read PDFs in-app with page navigation, pinch zoom, drag-to-highlight and notes saved on the device. |
| ✍️ | **Long-press any text** | Copy, search (only the selected text), highlight the exact selection or note it, right where you're reading. |
| 🧬 | **3D anatomy** | Searchable anatomy atlas and GLB models in a dependency-free in-app viewer. |
| 🩺 | **ACLS & BLS** | The Emergency entry opens the ACLS/BLS provider manuals from the device in the in-app reader. |
| 🔐 | **Profile & app lock** | First-run name setup and Android native biometric/device-credential lock. |
| 💾 | **Backup & restore** | One readable JSON file in `/sdcard/MedOs` — restore by tapping it in the app. |
| 🎨 | **Material You** | 8 accents in Light, Dark and AMOLED; system back and swipe-from-edge back. |
| 🧩 | **On-device converter** | Turn source databases into verified packs without a computer — **raw source zips import directly**, installing every readable database inside. Old FTS3/FTS4/FTS5 files work as-is; no re-download or desktop step. |
| 🗃 | **Every database discoverable** | Installed SQLite files — including databases nested deep inside a pack — appear in Modules with file, size, tables and row counts. A real family/subcategory name is derived from the source path, never invented. No generic row browser (Phase 9 invariant). |
| 📥 | **Open-with / Share-to import** | Share a pack from Files or Telegram: the Import sheet opens with progress and a visible result; nothing fails silently. Q-Bank recents survive a re-import that renumbers banks. Newly imported packs are recognised in the same session — no restart or manual rescan. |
| 🗃 | **Category-container import** | Structural detection of flat member-zip containers — no marker, no archive rebuild. Each refs/library part imports individually, in either order; one bad member never aborts the rest. The published set is exactly **25 files**: 18 original Q-bank zips + 7 containers. |
| 🧰 | **Metadata-only Tools screen** | Lists installed TOOLS assets and generic TOOLS DBs by name / type / size / pack. Only real `.glb` rows open the existing viewer; every other row is informational — no `data:` / `file:` / `table:` browser. |
| 🧭 | **Data integrity** | One ordered `SchemaRegistry` covers every installed structure, checked by 120 self-test assertions: import-time role detection, reader recognition and module routing read the same table. A `ScreenCoverage` destination→module contract and self-tests (schema-registry, import-rewire, qbank-family, screen-coverage) keep screens honest. |
| 🧪 | **25 offline self-tests** | One `--ci-selftests` gate runs converter, import, Q-Bank, schema and screen-coverage checks on the JVM — no device, network or medical data. |

<details>
<summary><b>📲 What works on the phone today</b></summary>

- **Search** queries the `indexes` pack's `entries_fts` and the glossary's own index.
- **Reader** loads a topic's title, outline, disclosure and full body on demand from the pack's SQLite file. Library books open from real files; the selected book is remembered.
- **Drugs** lists every drug of `drug-core` with its verbatim dosing rules; unreviewed source doses are marked `UNCONFIRMED`.
- **Q-Bank** discovers every installed pack with `Questions`/`Answers` and decrypts installed question-bank cells (legacy PBKDF2 + AES-CBC and AES-GCM) in the app. Questions with a real hint show a "Show hint" button; none is invented. The picker shows one card per family, grouping every installed bank that names it regardless of source; family titles come verbatim from installed metadata/path except six shipped canonical labels, and a bank title gains a source qualifier only when the same bank name appears in more than one source. Each card shows its bank, subject and question counts; tapping a family opens all of its banks, then a bank opens its subjects. Pack images decode off the UI thread at the size they are drawn.
- **PDF books** open in the in-app reader: navigate pages, pinch or use the toolbar to zoom, drag to highlight in four colours, and tap a highlight to add a note or remove it. Notes are kept in `/sdcard/MedOs/pdf-notes`; the PDF file is never modified.
- **Long-press text** in a topic, question or glossary entry to copy it, search globally with **only the selected text**, highlight the exact selection or add a note. Saved highlights keep their source location and show in accent colour; in landscape the menu sits above the text.
- **Anatomy** opens the installed GLB models in a dependency-free in-app viewer and shows the searchable `anatomy_defs.json` atlas in-app.
- **Emergency / ACLS** opens the ACLS and BLS provider manuals from `/sdcard/MedOs/books` and the ACLS pack in the in-app reader; the live arrest-clock mode is a separate toggle.
- **Profile & lock**: the first launch asks for an optional local name; App lock uses the phone's own fingerprint, face or screen lock and re-locks when you return from the background.
- **Settings** are grouped into Profile, Personalise, Navigation, Your data and About, with a dedicated Reader toolkit page.
- **Tools** is a metadata-only screen: installed TOOLS assets and generic TOOLS DBs show name / type / size / pack; only real `.glb` models open the in-app viewer. It is gated on installed content and reuses the same module classification as the rest of the app.
- **Backup** writes `MedOS-backup-YYYYMMDD-HHMM.json` to `/sdcard/MedOs`; restore lists those files and replaces user state after confirmation.
- **Logs** read oldest-first, newest at the bottom, in the sheet, the full Logs screen and exports.
- Navigation uses the shared `Router`, Android system back and swipe-from-left-edge back, so every screen has a way out.

</details>

<details>
<summary><b>🖥 Same screens on desktop</b></summary>

The desktop shell (`desktopApp/`) boots the same `shared/` UI with the same pack layout — `~/MedOs/<pack>.zip` imported, `~/MedOs/packs/<readable-title>/` installed. Source packs use the MedOS v3 manifest (`schema: medos.resource.v3`), normalised on import into the installed v2-shape manifest; legacy v2 packs still import. What works on the phone is compiled and checked on the desktop target in CI. The offline `./gradlew :desktopApp:run --args='--ci-selftests'` runs **25 self-tests** (25/25) covering the converter, folder migration, v3-migration preservation, origin backfill, repository naming, diseases, search source health, user packs, v3 packs, import pathways, category containers, encrypted ZIPs, calculators, backup, Anki/PDF export, highlights, search UI, app-data restore, Q-Bank progress and families, module grouping, the schema registry, import rewiring and screen coverage. FTS probing and GLB parsing are **not** part of that gate — run `--fts-selftest`, `--rawzip-fts-selftest` and `--glb-selftest` separately.

</details>

<details>
<summary><b>🧪 Self-tests</b></summary>

```sh
./gradlew :desktopApp:run --args='--ci-selftests'              # all 25 offline self-tests (CI gate, 25/25)
./gradlew :desktopApp:run --args='--calc-selftest'             # every formula runs
./gradlew :desktopApp:run --args='--bugfix-selftest'           # cache, logs and review-flow regressions
./gradlew :desktopApp:run --args='--converter-selftest'        # build a real pack and verify it
./gradlew :desktopApp:run --args='--rawzip-selftest'           # import a raw source zip directly
./gradlew :desktopApp:run --args='--import-pathways-selftest'  # zip, unzipped folder and subject zip
./gradlew :desktopApp:run --args='--container-import-selftest' # structural category-container import
./gradlew :desktopApp:run --args='--qbank-selftest=/path/to/<your-question-bank>.db'
```

`--ci-selftests` includes the **origin-backfill** repair check (published family ids mis-stamped as
`imported` by an early migration are restored to `first_party` once); it has no standalone flag.

<details>
<summary>Other flags</summary>

```sh
--rawzip-fts-selftest      # old FTS4 zip keeps its search index
--rawzip-grouping-selftest # family grouping inside one raw zip
--rawzip-folder-selftest   # folder-grouped raw zip
--fts-selftest             # probe bundled FTS3/FTS4/spellfix1
--spellfix-selftest        # spellfix index is stripped on Android
--glb-selftest             # parse a synthetic GLB
--lazy-media-selftest      # lazy media decode
--backup-selftest          # save → list → read → decode → restore
--encrypted-zip-selftest   # password and three-key forms
--v3-pack-selftest         # v3 manifest install
--repo-selftest            # repository naming
--disease-selftest         # disease reference
--search-health-selftest   # ghost-hit check
--search-ui-selftest       # search UI filters
--user-pack-selftest       # third-party pack fixture
--anki-export-selftest     # Anki note export
--pdf-export-selftest      # PDF export
--highlight-selftest       # exact-range highlighting
--appdata-selftest         # app-data restore
--utd-selftest             # UpToDate screen
--external-qbank-check <zip> # end-to-end third-party bank
```

</details>

Android builds need the local AAPT2 override:
`./gradlew :androidApp:assembleDebug --offline -Pandroid.aapt2FromMavenOverride=/usr/bin/aapt2`.

</details>

---

## 📥 Install & verify data

Packs arrive as MedOS **v3** (`schema: medos.resource.v3`) or as legacy v2 zips. On install a v3
manifest is normalised **once** into the installed v2-shape `manifest.json` the readers use, with its
v3 metadata preserved. Every file is re-read for its SHA-256 and byte size; only when all of them
pass is the old install renamed aside, the verified temp folder moved into place and the old copy
deleted. A rejected or interrupted import leaves the previous version exactly as it was.

| Arrival | What happens |
|---|---|
| Published v3 `.zip` | verified file-by-file, normalised, installed |
| Legacy v2 `.zip` | imported directly into the same installed shape |
| Raw source zip / category container | every readable database installed individually; flat member zips detected by structure, no marker or archive rebuild |
| Single `.db` / `.sqlite` / `.sqlite3` | wrapped in a generated pack, copied verbatim with `-wal`/`-shm`, id and version derived from the file |
| Unzipped folder with `manifest.json` | adopted automatically, verified, then skipped by fingerprint on later scans |

The published set is exactly **25 files** — 18 original Q-bank zips plus 7 containers (`indexes`,
`tools`, `large-index`, `library-part1`, `library-part2`, `refs-part1`, `refs-part2`). Every part
imports on its own, in either order; one bad member never blocks the rest. Installed folders get
**readable titles** (`Question Banks`, `AMBOSS`, …) while the pack **id stays stable**, so bank ids,
recents and deep links survive a folder migration. See [📦 Publishing](docs/PUBLISHING.md) and the
[import contract](docs/COMPAT-IMPORT.md) for the exact file list.

---

## 🗂 Where the data lives

Nothing medical is bundled in the APK — everything below is content you placed there.

| Kind | Path |
|---|---|
| Zip inbox (phone) | `/sdcard/MedOs/` and `/sdcard/MedOs/modules/` (the scan recurses) |
| Installed pack (phone) | `/sdcard/MedOs/packs/<readable-title>/manifest.json` + `data/…` |
| Installed pack (desktop) | `~/MedOs/packs/<readable-title>/` |
| Import log | `/sdcard/MedOs/import.log` (oldest first, newest at the bottom) |
| Backup | `MedOS-backup-YYYYMMDD-HHMM.json` in `/sdcard/MedOs` |

The folder title is **cosmetic** and was migrated once from the old `<id>` folder form; the pack id,
bank ids, recents and deep links do not change. Anything the migration could not rename is recorded
in `.folder-migration-warnings.log` in the packs root.

---

## 🛠 Troubleshooting

**An import was rejected — why?** Open the Import sheet or read `/sdcard/MedOs/import.log`. Lines are
oldest-first with the newest at the bottom, so the last lines explain the failure. A size/hash
mismatch or an unexpected file aborts that pack only; the already-installed version stays exactly as
it was.

**My encrypted archive asks for a password.** Enter the archive password, or its three recovered
hex keys. The secret stays in memory for that import only — never in a log, a pack or settings. A
wrong password is reported with a retry; **Skip** leaves that file pending and carries on with the
rest.

**Why does one family card hold banks from several sources?** Family cards group every installed
bank that names the same family, so one card covers all of its sources. Family titles come verbatim
from the pack's metadata/path, except six shipped canonical labels; a bank title gains a source
qualifier only when the same bank name appears in more than one source. Tapping the card opens its
banks, then a bank's subjects.

**A pack's folder was renamed.** Only the folder name changed — ids, recents and deep links stay
stable. A folder the migration could not rename keeps its old name and is listed in
`.folder-migration-warnings.log`.

**Where did a nested database go?** It appears in **Settings → Modules → Databases · N** with file,
size, tables and row counts, derived from the source path. A module tap never opens a generic row
browser (Phase 9 invariant).

---

## 🧭 Repository map

```
shared/
  commonMain/      every screen, theme, sheet, model and repository contract
  jvmCommonMain/   pack store/installer, SQLite repository, qbank crypto, formatters
  androidMain/     Android back handler, system bars, share, storage, settings
  desktopMain/     desktop settings and file storage
androidApp/        MainActivity — permission, bootstrap import, wiring
desktopApp/        Main.kt — wiring and self-test entry points
tools/             pack preparation and source extraction
docs/              PACKS · PACK-SPEC · PUBLISHING · COMPAT-IMPORT · ARCHITECTURE · SCHEMAS · DATABASES · DRUG_DATA · EXPORT · CROSS_PLATFORM
.github/workflows  build.yml — checks, APK, pre-release
```

Everything user-facing is written once in `commonMain`. A new platform is a thin shell, not a port.

---

## 📦 Builds & versions

Builds of `rewrite/data-core` are **manual**: run [`.github/workflows/build.yml`](.github/workflows/build.yml) from the Actions tab. Checks compile the shared code and desktop host with JDK 17, then the Android APK is built and published as the single current pre-release. The installed app reports `0.2.0`, and CI tags and APK names use the same `0.2.0.<run>` scheme.

| | Value |
|---|---|
| App version | `0.2.0` |
| CI tag | `v0.2.0.<GitHub run number>` |
| APK | `MedOS-0.2.0.<GitHub run number>-android.apk` |
| Checksums | `SHA256SUMS.txt` |

Older pre-releases and tags are retired automatically. Release notes show the major features from
[CHANGELOG.md](CHANGELOG.md) — not individual commits. Licensed under [MIT](LICENSE).

```sh
./gradlew :shared:compileKotlinDesktop   # shared code check
./gradlew :desktopApp:run                # desktop app
```

Toolchain: Kotlin 2.1.0 · Compose Multiplatform 1.7.3 · AGP 8.7.3 · Gradle 8.11.1 · JDK 17.

---

## 🗺 Roadmap

<details>
<summary><b>Status at a glance</b></summary>

| Phase | Goal | Status |
|:--:|---|:--:|
| 1 | Clean GitHub restart | ✅ |
| 2 | Mobile pilot: DB-backed screen + reader, CI | ✅ |
| 3 | Data layer: modules, one FTS5 global index | ✅ |
| 4 | Data prep: FTS5, SHA256 manifests | ✅ |
| 5 | Wire remaining screens to real data | ✅ |
| 6 | Content packs: import and readers | ✅ |
| 7 | Decryption, library, calculators, backup, tabs polish | ✅ |
| 8 | Direct source ZIP import & full polish | ✅ |
| 9 | Metadata-only modules (no DB browser) + desktop shell | ✅ |
| 10 | Next platform (iOS, then web) | ⏳ |

</details>

<details>
<summary><b>Design documents</b></summary>

- [📦 Pack format & import contract](docs/PACKS.md)
- [🚀 Publishing & the 25-file set](docs/PUBLISHING.md)
- [🔌 Compat import & category containers](docs/COMPAT-IMPORT.md)
- [🧱 Architecture map](docs/ARCHITECTURE.md)
- [🗄 Database catalog](docs/DATABASES.md)
- [💊 Drug dosing contract](docs/DRUG_DATA.md)
- [📐 Data schemas](docs/SCHEMAS.md)
- [🧱 Cross-platform plan](docs/CROSS_PLATFORM.md)
- [📤 Anki / PDF export](docs/EXPORT.md)
- [🖥 Desktop shell spec](design/DESKTOP.md)

</details>

---

<div align="center">

**Offline. Verifiable. Yours.**

</div>
