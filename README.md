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

## ✨ Highlights

| | Feature | What it does |
|:--:|---|---|
| 🧾 | **Bring your own data** | A viewer for packs you supply — this repo and the APK store no medical data. [📐 Data schemas](docs/SCHEMAS.md) show how to write Q-Bank, drug, glossary and other packs. |
| 🔎 | **Global search** | FTS5 across every installed pack, with a `LIKE` fallback — only results the app can actually open. |
| 📖 | **Reader & library** | Full UpToDate topics and real book files from `/sdcard/MedOs/books` or an installed pack. |
| 💊 | **Drugs & doses** | Verbatim monographs, dosing rules, renal adjustments and interactions; unreviewed doses stay `UNCONFIRMED`. |
| 🧮 | **191 calculators** | The full PC/Lexi catalog: BMI → eGFR → Framingham → MELD-Na → NEWS2 → APACHE II → Fomepizole dosing → Lung blast injury and more. |
| 📝 | **Q-Bank** | UWorld / AMBOSS / NBME questions decrypted **on device** with source answers, explanations and real hints; data-first families with subject counts. |
| 📚 | **Glossary** | 33k real terms with FTS5 search. |
| 🗂 | **Browser-style tabs** | Focus an open tab to reset it, close others, resume where you left off. |
| 📄 | **PDF reader** | Read PDFs in-app with page navigation, pinch zoom, drag-to-highlight and notes saved on the device. |
| ✍️ | **Long-press any text** | Copy, search (only the selected text), highlight the exact selection or note it, right where you're reading. |
| 🧬 | **3D anatomy** | Searchable anatomy atlas and GLB models in a dependency-free in-app viewer. |
| 🩺 | **ACLS & BLS** | The Emergency entry opens the ACLS/BLS provider manuals from the device in the in-app reader. |
| 🔐 | **Profile & app lock** | First-run name setup and Android native biometric/device-credential lock. |
| 💾 | **Backup & restore** | One readable JSON file in `/sdcard/MedOs` — restore by tapping it in the app. |
| 🎨 | **Material You** | 8 accents in Light, Dark and AMOLED; system back and swipe-from-edge back. |
| 🧩 | **On-device converter** | Turn source databases into verified packs without a computer — **raw PC-data zips import directly**, installing every readable database inside. Old FTS3/FTS4/FTS5 files work as-is; no re-download or desktop step. |
| 🗃 | **Every database discoverable** | Installed SQLite files — including nested vendor databases such as Micromedex — appear in Modules with file, size, tables and row counts. A real family/subcategory name is derived from the source path, never invented. No generic row browser (Phase 9 invariant). |
| 📥 | **Open-with / Share-to import** | Share a pack from Files or Telegram: the Import sheet opens with progress and a visible result; nothing fails silently. Q-Bank recents survive a re-import that renumbers banks. Newly imported packs are recognised in the same session — no restart or manual rescan. |
| 🗃 | **Category-container import** | Structural detection of flat member-zip containers — no marker, no archive rebuild. Each refs/library part imports individually, in either order; one bad member never aborts the rest. The published set is exactly **25 files**: 18 original Q-bank zips + 7 containers. |
| 🧰 | **Metadata-only Tools screen** | Lists installed TOOLS assets and generic TOOLS DBs by name / type / size / pack. Only real `.glb` rows open the existing viewer; every other row is informational — no `data:` / `file:` / `table:` browser. |
| 🧭 | **Data integrity** | One ordered `SchemaRegistry` covers all **122 databases** across every installed structure: import-time role detection, reader recognition and module routing read the same table. A `ScreenCoverage` destination→module contract and self-tests (schema-registry, import-rewire, qbank-family, screen-coverage) keep screens honest. |

<details>
<summary><b>📲 What works on the phone today</b></summary>

- **Search** queries the `indexes` pack's `entries_fts` and the glossary's own index.
- **Reader** loads a topic's title, outline, disclosure and full body on demand from the pack's SQLite file. Library books open from real files; the selected book is remembered.
- **Drugs** lists every drug of `drug-core` with its verbatim dosing rules; unreviewed source doses are marked `UNCONFIRMED`.
- **Q-Bank** discovers every installed pack with `Questions`/`Answers` and decrypts UWorld (legacy PBKDF2 + AES-CBC), AMBOSS and NBME (AES-GCM) cells in the app. Questions with a real hint show a "Show hint" button; none is invented. The family → bank → subject picker derives titles from installed metadata/path (legacy aliases only for shipped vendors) and shows a total subject count per family.
- **PDF books** open in the in-app reader: navigate pages, pinch or use the toolbar to zoom, drag to highlight in four colours, and tap a highlight to add a note or remove it. Notes are kept in `/sdcard/MedOs/pdf-notes`; the PDF file is never modified.
- **Long-press text** in a topic, question or glossary entry to copy it, search globally with **only the selected text**, highlight the exact selection or add a note. Saved highlights keep their source location and show in accent colour; in landscape the menu sits above the text.
- **Anatomy** opens the installed GLB models in a dependency-free in-app viewer and shows the searchable `anatomy_defs.json` atlas in-app.
- **Emergency / ACLS** opens the ACLS and BLS provider manuals from `/sdcard/MedOs/books` and the ACLS pack in the in-app reader; the live arrest-clock mode is a separate toggle.
- **Profile & lock**: the first launch asks for an optional local name; App lock uses the phone's own fingerprint, face or screen lock and re-locks when you return from the background.
- **Settings** are grouped into Profile, Personalise, Navigation, Your data and About, with a dedicated Reader toolkit page.
- **Tools** is a metadata-only screen: installed TOOLS assets and generic TOOLS DBs show name / type / size / pack; only real `.glb` models open the in-app viewer. It is gated on installed content and reuses the same module classification as the rest of the app.
- **Backup** writes `MedOS-backup-YYYYMMDD-HHMM.json` to `/sdcard/MedOs`; restore lists those files and replaces user state after confirmation.
- Navigation uses the shared `Router`, Android system back and swipe-from-left-edge back, so every screen has a way out.

</details>

<details>
<summary><b>🖥 Same screens on desktop</b></summary>

The desktop shell (`desktopApp/`) boots the same `shared/` UI with the same pack layout — `~/MedOs/<pack>.zip` imported, `~/MedOs/packs/<id>/` installed. Source packs use the MedOS v3 manifest (`schema: medos.resource.v3`), normalised on import into the installed v2-shape manifest; legacy v2 packs still import. What works on the phone is compiled and checked on the desktop target in CI. The offline `./gradlew :desktopApp:run --args='--ci-selftests'` runs 22 self-tests covering the converter, PC-data and category-container import, FTS modules, GLB parsing, calculators, backup, highlights, search UI, app-data restore, Q-Bank progress, module grouping, the schema registry, import rewiring, Q-Bank families and screen coverage.

</details>

<details>
<summary><b>🧪 Self-tests</b></summary>

```sh
./gradlew :desktopApp:run --args='--ci-selftests'           # all 22 offline self-tests (CI gate)
./gradlew :desktopApp:run --args='--calc-selftest'          # every formula runs
./gradlew :desktopApp:run --args='--backup-selftest'        # save → list → read → decode → restore
./gradlew :desktopApp:run --args='--converter-selftest'     # build a real pack and verify it
./gradlew :desktopApp:run --args='--rawzip-selftest'        # import a raw PC-data zip directly
./gradlew :desktopApp:run --args='--container-import-selftest'  # structural category-container import
./gradlew :desktopApp:run --args='--rawzip-fts-selftest'    # old FTS4 zip keeps its search index
./gradlew :desktopApp:run --args='--fts-selftest'           # probe bundled FTS3/FTS4/spellfix1
./gradlew :desktopApp:run --args='--glb-selftest'           # parse a synthetic GLB
./gradlew :desktopApp:run --args='--qbank-selftest=/path/to/qbank.db'
```

Android builds need the local AAPT2 override:
`./gradlew :androidApp:assembleDebug --offline -Pandroid.aapt2FromMavenOverride=/usr/bin/aapt2`.

</details>

---

## 🚀 Get started

1. Install the current APK from [Releases](https://github.com/HikaruIchijyo/MedOsApp/releases).
2. **Bring your own data:** copy your `.zip` packs to **`/sdcard/MedOs/upload/`** (anywhere under `/sdcard/MedOs` works — the scan recurses; `~/MedOs` on desktop). To author packs yourself, start with [📐 Data schemas](docs/SCHEMAS.md).
3. Open **Settings → Modules** (or let the launch import find them) and grant file access if asked.
4. Pick a pack — content appears as soon as verification finishes. Import logs go to `/sdcard/MedOs/import.log`.
5. **Settings → Backup & restore** saves your progress to a real file, and restores from any saved file.

> The standalone dose calculator is hidden for now; the drug list, monographs and dosing rules remain available.

### 🗂 Where the data lives

Nothing medical is bundled in the APK. The content you install comes from the **fixed 25-file
upload set** — 18 original Q-bank zips (imported verbatim) plus 7 category containers — placed in
`/sdcard/MedOs/upload/`. A container is a plain STORE-mode zip with no root manifest; the importer
detects it by structure and installs each member individually, in either order. The libraries you
are likely to look for are **not** Q-banks:

| You want | Installed pack | Arrives in |
|---|---|---|
| Drugs | `ref-drugs.zip` | a `refs-part*.zip` container |
| UpToDate | `ref-uptodate.zip` | `refs-part1.zip` |
| Diseases | `ref-disease.zip` | a `refs-part*.zip` container |
| AMBOSS **Library** (not the Q-Bank) | `lib-amboss.zip` | a `library-part*.zip` container |
| UWorld Step 1 **Library** (not the Q-Bank) | `lib-uworld-step1.zip` | a `library-part*.zip` container |

The 7 containers are `indexes.zip`, `tools.zip`, `large-index.zip`, `library-part1.zip`,
`library-part2.zip`, `refs-part1.zip` and `refs-part2.zip`. `refs-part1.zip` installs
`ref-uptodate`; `refs-part2.zip` installs its 9 refs. The oversize `library.zip` and `refs.zip`
are superseded — on a device they are stale copies, not import targets. See
[📦 Publishing](docs/PUBLISHING.md) and the [import contract](docs/COMPAT-IMPORT.md).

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
docs/              PACKS · PACK-SPEC · PUBLISHING · COMPAT-IMPORT · ARCHITECTURE · SCHEMAS · DATABASES · DRUG_DATA · EXPORT · PC-1.1.5-PARITY-AUDIT · CROSS_PLATFORM
.github/workflows  build.yml — checks, APK, pre-release
```

Everything user-facing is written once in `commonMain`. A new platform is a thin shell, not a port.

---

## 📦 Builds & versions

Every push to `rewrite/data-core` runs [`.github/workflows/build.yml`](.github/workflows/build.yml): checks compile the shared code and desktop host with JDK 17, then the Android APK is built and published as the single current pre-release.

| | Value |
|---|---|
| Version | `0.1.<GitHub run number>` |
| Tag | `v0.1.<run>` |
| APK | `MedOS-0.1.<run>-android.apk` |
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
| 8 | Direct PC-data ZIP import & full polish | ✅ |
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
- [🔍 PC 1.1.5 parity audit](docs/PC-1.1.5-PARITY-AUDIT.md)
- [🖥 Desktop shell spec](design/DESKTOP.md)

</details>

---

<div align="center">

**Offline. Verifiable. Yours.**

</div>
