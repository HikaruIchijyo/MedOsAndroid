# 📝 Changelog

All notable changes to MedOS. Versions are `0.1.<build>`, where `<build>` is the GitHub Actions run
number of the pre-release. Format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

---

## Unreleased

### 🗃 Naming, discovery & recents (rewrite/data-core)

- **Real bank/subject names** — Q-Bank packs and databases now surface their vendor family and
  subject/subcategory (e.g. `samplevendor / ethics`) from path-derived metadata stored at import time,
  instead of a generic "Medical Databases" label. Legacy packs without the metadata fall back to
  the path tokens already on disk; nothing is invented.
- **Every installed database is discoverable** — SQLite files below a pack root, including nested
  vendor databases with their own manifest (e.g. Micromedex), are registered in place with stable
  path-derived ids and listed under **Modules › Databases**. Unknown-schema files show first. Each
  opens a **metadata-only** sheet (file, size, tables, row counts); there is still no `data:` /
  `table:` / `file:` row browser (Phase 9 invariant).
- **Q-Bank recents survive re-imports** — recents carry a stable path-derived key and resolve to
  the *current* numeric bank/subject at tap time. A stale entry prunes itself and lands on the
  Q-Bank picker with its family preselected instead of showing "No question is available".
- **Open-with / Share-to is visible** — sharing a pack from Files or a chat opens the Import sheet
  at once with progress and a final result; a file that cannot be staged or imported is reported
  in a dialog instead of failing silently.
- **More can pin** — each unpinned feature tile has a pin action backed by the same navigation
  settings state, plus an "Edit navigation" row; pinning updates the bottom bar immediately and
  survives restart.
- **Installed content first** — the Modules sheet lists installed modules above a separate
  *Pending import · N* section.

### ⚡ Fixed

- **Onboarding import opens the picker directly** — "Import full app data (.zip)" now launches the
  system file picker immediately and imports exactly that one file, instead of dropping on a scan
  screen that could bulk-import every ZIP in the MedOs folder.
- **Raw-ZIP import speed** — removed `count(*)` over every table of every database (multi-billion-row
  FTS tables were scanned at import time; readers count on open instead) and reuse one file handle
  for all 20,000+ archive entries instead of reopening the 10 GB ZIP for each one. Byte-for-byte copy,
  per-entry CRC and SHA-256 in a single pass, and per-entry error-and-continue are unchanged.

### ✨ Added

- ❌ **Incorrect answers review**: the Q-Bank home collects every question you got wrong into one
  screen. Each entry shows the option you picked, the correct option and the source explanation;
  a bank filter narrows large collections. "Redo only these" runs a temporary block over just the
  misses, and clearing removes wrong records without touching correct progress.
- 📥 **Full app-data ZIP import entry points**: onboarding offers "Import full app data (.zip)" so a
  fresh install can load content immediately, and the same action sits at the top of Modules.
- 🔓 **Encrypted PC-data ZIP import**: the universal archive's traditional PKZIP/ZipCrypto encryption
  is now supported. Both import paths ask for its password (or the three recovered internal keys as
  `k0 k1 k2` hex) and decrypt each database as a stream while converting — the ~40 GB archive is never
  unpacked to a plain copy. The secret is held in memory for the run only: never logged, saved, or put
  in an Intent extra. A wrong password is reported with a retry, and Skip keeps the file pending.
- 🔢 **Tap-to-type Q-Bank block size**: tap the count instead of only stepping in tens to enter an
  exact number (or leave it blank for every question).
- 🛡️ **Crash-free large database import**: converting a raw PC-data ZIP no longer aborts the process
  on a multi-GB SQLite file. Databases already installed from the same file are skipped by name and
  byte size (a re-import does no redundant work), and a database over 1 GB is copied verbatim and
  listed without row counts instead of `VACUUM INTO`/`count(*)`, with SQLite's cache and temp storage
  bounded on every connection. All rows are preserved; the archive itself is never extracted whole.

- 📄 **In-app PDF reader** with page navigation, pinch/toolbar zoom, drag-to-highlight in four colours
  and per-highlight notes. Highlights are stored as normalised coordinates in `/sdcard/MedOs/pdf-notes`;
  the PDF file itself is never modified. The Library's PDF books offer "Open in MedOS reader".
- 🔐 **Native app lock** using Android's BiometricPrompt with a device-credential (PIN/pattern) fallback,
  re-locking when the app returns from the background. No password is stored in the app.
- 👤 **First-run onboarding** asks for an optional local name, with a Profile & security settings page.
- ✍️ **Long-press any text** in the reader, Q-Bank and glossary to copy it, search globally using
  **only the selected text**, highlight the exact selection, or note it. Highlights are saved with
  their exact source location and shown in accent colour. In landscape the selection menu sits above
  the text.
- 🧬 **3D anatomy** screen showing the installed atlas definitions and GLB models from the Anatomy pack,
  with a dependency-free in-app GLB viewer (no WebView or internet needed).
- 💡 **Q-Bank hints**: questions that carry a real hint get a "Show hint" button at the end of the
  question; questions with no hint data show nothing. Hints are never invented.
- 🩺 **ACLS & BLS manuals**: the Emergency entry opens the ACLS/BLS provider PDFs/EPUBs already on
  the device and in the ACLS pack, in the in-app reader. The live arrest-clock mode is now a toggle.
- ⚙️ **Reader toolkit settings** and a categorised Settings hub; browser tabs and per-screen resume are
  independent toggles.
- 📚 **Library source files**: loose databases/archives are listed on demand instead of being
  silently skipped. Old FTS3/FTS4 PC-data files import directly; only spellfix1 needs a desktop step.
- 🧮 **191 calculators** — every entry of the PC/Lexi audit plus Lung blast injury, each opening to
  a working input form and result. Formula-native implementations cover BMI, IBW/BSA, eGFR/CrCl,
  anion gap and delta-delta, A-a gradient, QTc, Framingham, MELD/MELD-Na, FIB-4, acetaminophen,
  opioid MME, Calvert, 4-2-1 fluids, corrected calcium/sodium, osmolality, FENa, MDRD, Schwartz,
  MAP, shock index, Parkland, bicarbonate deficit, PERC, Friedewald LDL, free-water/sodium deficit,
  steroid conversion, **Fomepizole dosing**, **Lung blast injury severity** and ~25 point-based
  scores (CHA₂DS₂-VASc, HAS-BLED, HEART, GCS, NIHSS, NEWS2, SOFA, APACHE II, Child-Pugh, Wells,
  CURB-65, 4T and more). Remaining audit entries use category-aware worksheet/template engines so
  they still open and compute; those templates are clinical-review candidates, not validated source
  equations. Select-style inputs and reference constants are supported; patient measurements are
  never prefilled. Select any calculator from the searchable, category-chipped list.
- 💾 **Restore from a backup file**: saved `MedOS-backup-*.json` documents in `/sdcard/MedOs` are
  listed in the app and restored after confirmation. Clipboard copying was removed.
- 📚 **Library books** from `/sdcard/MedOs/books` and installed packs, with persistent selection
  and a real `book` route.
- 🔐 **On-device Q-Bank decryption** for UWorld (legacy PBKDF2 + AES-CBC + gzip), AMBOSS and NBME
  (AES-GCM) question cells. Keys are public vendor content constants; archive/download passwords
  are not stored anywhere in the app.
- 🗂 **Browser-style tabs**: focusing an open tab resets its stack, "Close other tabs" was added,
  and `continueOnLaunch` controls whether the app resumes the last screen or opens Home.
- 🧩 **Direct PC-data ZIP import**: a raw zip with no MedOS manifest installs each readable SQLite
  database inside as its own verified pack, one at a time, so a 40 GB archive is never extracted all
  at once. Old FTS3/FTS4/FTS5 databases import as-is with their search index intact — no re-download
  and no desktop conversion. Only the rare spellfix1 file and non-database files are skipped.
- 🧪 **Self-tests**: `--calc-selftest`, `--backup-selftest`, `--converter-selftest`,
  `--rawzip-selftest`, `--rawzip-fts-selftest`, `--fts-selftest`, `--glb-selftest` and
  `--qbank-selftest=<db>` verify the real code paths on the desktop target.

### 🐛 Fixed

- Q-Bank's block setup is a floating dock again, with direct 10 / 20 / 40 / All presets, the ±10
  stepper and tap-to-type for an exact count; the list reserves space so the dock never covers the
  last subject. A saved session's Resume card always appears, with a labelled fallback when its pack
  has been removed.
- Incorrect-answers counts and the review list now read the same live progress map, so a newly
  marked answer appears immediately and the Q-Bank card's number never disagrees with the list.
  Answers are no longer filed under a placeholder bank id, and saved answers whose pack was removed
  are explained instead of looking like "nothing saved".
- Encoded HTML tags and CSS (e.g. `&lt;i&gt;` or a `<style>` block) are decoded before tags are
  stripped, so literal `<i>` and `.nowrap { … }` rules no longer appear in UpToDate or Q-Bank text.
- Selected pills/filters (search source, calculator category) and each tab's screen history survive
  navigating into a detail screen and back; switching tabs no longer throws away where you were.
- Calculator dropdowns now show their question as a floating label, so a score's "No / Yes (+2)"
  choices say what criterion they answer instead of appearing as bare options. Selection is also
  tracked by option identity rather than its point value, so multi-point "Yes" answers actually add
  their points instead of reading back as "No" (CHA₂DS₂-VASc and other weighted scores).
- No calculator field is prefilled any more — examples are placeholder hints only, never invented
  patient values — and the review screen's text is long-press selectable like the readers.
- Highlight/note text is long-press selectable too: the saved-passage and note text on the Highlights
  screen, the note shown in the PDF reader's Highlights & notes dialog, and book highlight notes in
  the Library now open the same Copy / Search / Highlight / Add-note menu. Card previews still
  truncate; selectable text now honours the same line limit. (The PDF page itself is a rendered
  bitmap, so long-pressing it remains the drag-to-highlight tool rather than a text-selection menu.)
- Long-press Peek now shows real text from the installed content (topic body, glossary definition,
  drug class/dose note, calculator formula or bank size) instead of "No preview available" for the
  many search hits that carry no summary.
- PDF highlighting now works by long-pressing anywhere on a page — including continuous scroll
  mode — with drag-to-extend and a default selection on a press with no drag. Ordinary scrolling and
  tap-a-highlight-to-remove still work, and the parent list keeps vertical drags until the long press fires.
- Settings and More no longer show two different "Backup & restore" entries; the Navigation screen
  puts the tab/pinning controls above the less-frequent startup toggles.
- Fixed a compile error that broke CI builds: the Carboplatin/Calvert calculator used a category
  (`Pharmacology`) that isn't in the shared category enum. It now uses `Dosing / Infusions`, the
  category the desktop/Lexi audit actually assigns to it.
- Inline HTML tags in data-driven names/titles (`<i>`, `<em>`, `<b>`, `<strong>`) now render as
  italics/bold spans instead of raw text, in both phone and desktop rows.
- Multi-line `<script>`/`<style>` blocks and HTML comments in imported content text are stripped
  before display, so raw JS/CSS no longer appear in reader/library content.
- App lock no longer crashes on phones that deny `USE_BIOMETRIC`; it falls back to the device
  credential screen, so the app still unlocks with a PIN/pattern.
- The Library no longer lists raw data files (e.g. `anatomy_defs.json`) as books, so the "500
  definitions" no longer appear as a phantom book on top of the atlas modules.
- Steroid Conversion now converts between any two corticosteroids (Convert from / Convert to), not
  just to prednisone-equivalent.
- The Library no longer opens a Modules sheet over itself on launch, and finds books dropped anywhere
  under `/sdcard/MedOs`, not only in `books/`.
- Reader tools open part-way up with drag-to-expand, so the page stays visible.
- Q-Bank text is decrypted outside the SQLite lock and decoded blocks are cached, so scrolling is
  smooth on large banks.
- Backups are real timestamped files in the MedOs folder rather than clipboard-only text.
- NEWS2 uses only the applicable SpO₂ scale, so a scale-2 patient is not double-counted.

### 🔧 Changed

- Calculator catalog, category colours and icons now come from one shared spec list on phone and
  desktop; the list and the working calculator are the same object.
- README and release notes simplified and given collapsible sections.

---

## 📦 Released

<details>
<summary><b>v0.1.1 — Phase 2 pilot</b></summary>

First published pre-release of the rebuilt app. Glossary and Reader were database-backed; other
screens still used sample content until Phase 5.

</details>

---

## 🗺 Phase history

<details>
<summary><b>Phases 1–9</b></summary>

| Phase | Goal | Status |
|:--:|---|:--:|
| 1 | Clean GitHub restart — no old history, releases or tags | ✅ |
| 2 | Mobile pilot: one DB-backed screen + reader, back/swipe-back, CI | ✅ |
| 3 | Data layer: module registry, one FTS5 global index, dose improvements | ✅ |
| 4 | Data prep: convert every FTS4 table to FTS5, SHA256 manifest | ✅ |
| 5 | Wire remaining screens to real repositories | ✅ |
| 6 | Content packs: build, import on device, readers over imported data | ✅ |
| 7 | Decryption, library, calculators, backup, tabs polish | ✅ |
| 8 | Direct PC-data ZIP import and full app polish | ✅ |
| 9 | Next thin platform shell (desktop first, then iOS/web) | ⏳ |

</details>

---

## 🗄 Data notes

<details>
<summary><b>Real source dataset</b></summary>

- The source is `medos-universal-desktop.zip`: ~37 GB compressed, 52.9 GB uncompressed, 211,256
  files. The earlier "974 MB / 19 DBs" was only the `samples/` subset used for the pilot.
- Shippable data ≈ 49.7 GB; ~3.2 GB is desktop runtime and is never shipped.
- 125 database files (13.5 GB), including UpToDate (~3.1 GB), AMBOSS (1.4 GB), UWorld Step 2/3,
  the Lexicomp/Martindale family, Sanford, Anki and per-qbank media.
- `data/books/` holds ~18.2 GB of PDFs; `data/anki/` ~10.6 GB. Text-heavy SQLite compresses well
  with zstd; PDFs and images do not, so modules stay optional.
- Every shipped row must be a verbatim, traceable subset of a real source with provenance columns —
  no hand-written medical content.

</details>

<details>
<summary><b>Pack distribution</b></summary>

Nothing large is bundled in the APK. Modules are verified against a per-module SHA256 manifest,
installed to private storage and work offline. GitHub Releases act as the CDN. The core pack keeps
the app usable immediately; drug, q-bank, book, UpToDate and Anki packs are separate optional
downloads. See [docs/PACKS.md](docs/PACKS.md).

</details>
