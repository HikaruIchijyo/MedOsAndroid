# MedOS → Standalone Android App (Personal Sideload)

## Context

You want MedOS as a fully offline Android phone app, sideloaded via ADB (no Play Store). Size doesn't matter; **speed, touch responsiveness, and a phone-native feel matter more.** UpToDate must ship offline along with quick reference (Calculators, Drugs, Glossary, Search), reading surfaces (AMBOSS, UpToDate, Disease reference), Q-Bank questions, and all images. Skip only videos. Cross-page navigation must be phone-native (bottom sheets, swipe peeks) — not the desktop hover box pattern.

The current app at `D:\MedOS\app` is Next.js + Python FastAPI. Wrapping it in WebView (Capacitor) is the fast path but produces a sluggish, web-feeling app. Given your priorities, the right path is a **native Kotlin/Compose shell with WebView only for HTML reader content** — and ship raw data via ADB to external app storage rather than fighting Android's 4 GB APK limit.

## Recommended Approach

**Native Android (Kotlin + Jetpack Compose) shell + on-device SQLite + targeted WebView for HTML readers.** Data lives in `/sdcard/Android/data/com.sanjay.medos/files/` populated once via `adb push`, then read directly. APK itself stays <50 MB; data sits at ~16-18 GB on the phone.

Why not Capacitor/WebView wrapper:
- WebView scrolling, gestures, list virtualization feel webby on phone — fails the "phone-native, touch-first" goal.
- Compose's LazyColumn + nested scrolling + Material 3 motion is what makes an app feel native.
- We keep WebView **only** for AMBOSS/UpToDate article HTML, where content is already HTML and re-rendering would be wasteful.

Why not Chaquopy (Python embed): `torch`, `transformers`, `sentence-transformers`, `FAISS` have no working Android arm64 wheels. Pure-Python decryption logic (AMBOSS, UpToDate) gets ported to Kotlin instead.

## Phased Plan

**Phase 0 — Data prep on PC (1 day)**
- Verify which databases at `D:\MedOS\data\` are already decrypted (`utdasset.sqlite`, `amboss-2025.db`, `drug_reference.sqlite`, `glossary.db`, `concept_links.sqlite`, Lexi files, qbank). If a reader still does runtime Python decrypt, re-export to plain SQLite once on the PC so the phone never needs Python.
- `VACUUM` + `PRAGMA page_size=8192` + add FTS5 indexes where missing.
- Strip UWorld videos from `D:\MedOS\data\uworld\` — keep only stems, explanations, images.
- Extract images out of any monolithic blobs into `media/` flat tree for fast `File()` reads.
- Result: a `medos-data/` folder ~16-18 GB ready to push to phone.

**Phase 1 — Native Android shell (3-5 days)**
- New Android Studio project: Kotlin, Compose, `minSdk=28`, `targetSdk=34`, `compileSdk=34`, ABI filter `arm64-v8a` only.
- Bottom-tab nav (Home, Search, Read, Tools, Q-Bank, Library) using `androidx.navigation.compose`.
- Theme matches the desktop palette (the `SOURCE_COLORS` map from `chrome-extension/medos-reference-sidebar/content_styles.css` — `#4da3ff` AMBOSS, `#48a868` UTD, etc.).
- Splash, app icon from `D:\MedOS\medos.ico` (re-export to adaptive icon set).

**Phase 2 — Offline data layer (2-3 days)**
- Room or `androidx.sqlite` direct, opening DBs from external files dir (`context.getExternalFilesDir(null)`). No Room migrations — DBs are read-only.
- `DataRepository` per source: `DrugRepo`, `GlossaryRepo`, `UtdRepo`, `AmbossRepo`, `LexiRepo`, `QBankRepo`, `DiseaseRepo`.
- FTS5 queries in coroutines on `Dispatchers.IO`.
- Asset bootstrap screen: first run checks `medos-data/` exists; if not, shows "ADB push not detected — connect to PC and run `adb push medos-data/ /sdcard/Android/data/com.sanjay.medos/files/`."

**Phase 3 — Quick-reference surfaces (4-5 days)**
- **Calculators** — port the 250+ from `D:\MedOS\app\app\calculators\` (TS) to Kotlin. They're pure functions; mechanical port. One Compose screen per calculator family, parametric forms.
- **Drug reference** — search bar + Lazy list + drug detail screen with dose calculator. Side-by-side compare uses a horizontal pager.
- **Glossary** — global tap-to-define: any selectable text in the app, on long-press, surfaces a `ModalBottomSheet` with the definition card. **This replaces the desktop hover box.**
- **Unified search** — single TextField, results grouped by source with colored chips. FTS5 query across all DBs in parallel (`async {}` per source, `awaitAll()`).

**Phase 4 — Reading surfaces (5-7 days)**
- **Disease reference** — pure native Compose (it's structured fields, not HTML).
- **AMBOSS reader / UpToDate reader** — use Compose `AndroidView { WebView }` to render the source HTML at full fidelity. Inject a JS bridge that intercepts `<a href="amboss://term/X">` and similar, surfaces a `ModalBottomSheet` with a peek card, plus an "Open" button to swap the WebView content. This is the **phone-native cross-page navigation** replacing the desktop reference box.
- Image gallery: any `<img>` tap opens a fullscreen pinch-zoom viewer (`coil` + `subsampling-scale-image-view` for med images).

**Phase 5 — Q-Bank (3-4 days)**
- Native Compose: question stem, options as large tap targets, swipe-up explanation panel.
- Inline images via Coil; no video player needed.
- Spaced review queue persisted in app's Room DB.

**Phase 6 — Sideload + polish (1-2 days)**
- Local keystore: `keytool -genkey -keystore medos.keystore -alias medos -validity 36500`. **Back this file up immediately** — losing it forces uninstall-before-update forever.
- `./gradlew assembleRelease` → sign with `apksigner` → `adb install -r app-release.apk`.
- `adb push medos-data/ /sdcard/Android/data/com.sanjay.medos/files/` — one-time, ~20 min over USB 3.

**Phase 7 — Optional later**
- 3D anatomy: Filament (Google's Android 3D engine) reading the GLBs. Defer until base app feels right; gate with `ActivityManager.memoryClass < 384` to skip on low-RAM devices.
- AI chat: thin Gemini API client; needs internet — clearly labeled as "online only".
- PDF book library: Pdfium-Android for native PDF rendering. Stream from PC over LAN if you don't want all 13.5 GB on the phone, or push selectively.

## Software to Install

| Tool | Version | Why |
|---|---|---|
| Android Studio | Koala 2024.1+ (have it) | IDE, emulator, gradle |
| JDK | Temurin 17 | Required by AGP 8 |
| Android SDK Platform | 34 | `compileSdk=34`, `targetSdk=34` |
| Android Build Tools | 34.0.0 | `aapt2`, `apksigner`, `zipalign` |
| Kotlin | 2.0.x (bundled) | Compose Compiler plugin |
| Jetpack Compose BOM | 2024.09+ | UI |
| Room | 2.6.x | SQLite ORM |
| Coil | 2.6.x | Image loading |
| subsampling-scale-image-view | 3.10 | Pinch-zoom medical images |
| Pdfium-Android (later) | 1.9+ | Native PDF, replaces pdfjs |
| Filament (later) | 1.55+ | Native 3D, replaces three.js |
| ADB platform-tools | latest | Sideload + data push |
| `sqlite3` CLI on PC | 3.45+ | VACUUM + FTS5 prep |

No Node, no Python, no Capacitor, no Tailscale required for the recommended path.

## Size Budget (with your "size doesn't matter, speed does" priority)

| Component | Phone storage |
|---|---|
| APK itself | ~30-50 MB (Compose + Coil + Room + arm64 only, R8 enabled) |
| UpToDate (decrypted SQLite, VACUUMed) | ~3 GB |
| AMBOSS (decrypted, VACUUMed) | ~1.4 GB |
| Lexicomp | ~1.6 GB |
| Drug DB + glossary + concept_links | ~300 MB |
| Q-Bank (no videos) + media images | ~1-1.5 GB (depends on actual video footprint, likely small) |
| Disease + calculators data | <50 MB |
| All images from all sources | varies — likely 5-8 GB if extracted |
| **Total on phone** | **~13-16 GB** |

The 4 GB APK limit doesn't apply because data lives outside the APK in `getExternalFilesDir()`. Make sure your phone has 32 GB+ free.

## Phone-Native Cross-Page Navigation (replacing the desktop reference box)

The desktop `DefinitionTooltip.tsx` hover pattern doesn't work on touch. Pattern map:

| Desktop interaction | Phone equivalent |
|---|---|
| Hover term → tooltip | **Tap term → ModalBottomSheet with definition card.** Swipe down to dismiss. |
| Click term → open in side panel | **Long-press term → peek card, then "Open in [Source]" button** swaps content in place with a back button. |
| Reference box at bottom of page | **Persistent FAB "↕" → expandable bottom sheet** showing the breadcrumb of recently peeked terms (back-stack). |
| Source badges | Same `SOURCE_COLORS` palette, but as filled chips (44dp tap target). |

Compose primitives: `ModalBottomSheet`, `BottomSheetScaffold`, `Pager`, `LookaheadScope` for shared-element transitions between peek-card and full reader.

## Critical Files to Reference (read-only — drives the port)

- `D:\MedOS\app\app\calculators\` — TS source for the 250+ calculators to port to Kotlin
- `D:\MedOS\app\components\amboss\AmbossReader.tsx` — HTML rendering rules for the WebView
- `D:\MedOS\app\components\uptodate\UpToDateReader.tsx` — TOC + graphics renderer reference
- `D:\MedOS\app\components\drugs\DrugReference.tsx` — UI reference for drug compare/dose
- `D:\MedOS\app\components\common\DefinitionTooltip.tsx` — `SOURCE_COLORS` palette + the desktop pattern being replaced
- `D:\MedOS\app\backend\amboss_reader.py` — ground truth for AMBOSS schema/decrypt (needed only if amboss-2025.db is still encrypted)
- `D:\MedOS\app\backend\main.py` — FastAPI routes that define what each surface needs to query
- `D:\MedOS\data\*.sqlite` and `D:\MedOS\data\uptodate\utdasset.sqlite` — the actual data being shipped
- `D:\MedOS\chrome-extension\medos-reference-sidebar\content_styles.css` — visual DNA for source colors

## Verification

1. **Phase 1 ship test:** install empty shell on phone via `adb install`, navigate the bottom tabs, confirm 60fps scrolling on `LazyColumn` of dummy items.
2. **Phase 2 data test:** `adb push` a single DB; open the app, tap a search box, run an FTS5 query, confirm <50 ms response.
3. **Phase 3 calculator test:** pick 5 calculators (eGFR, MELD, CHA2DS2-VASc, Wells, pediatric BSA), input known values, compare against the desktop app's output to bit-exact match.
4. **Phase 4 reader test:** open one AMBOSS article, tap an internal link, confirm the bottom sheet peek opens with the correct term, and "Open" swaps the article in place with working back navigation.
5. **End-to-end test:** with phone in airplane mode, search for "metformin," tap result, read the drug page, tap a glossary term to peek the definition, swipe to dismiss, navigate to a calculator, return — all under 1 second per transition.
6. **Sideload test:** `adb uninstall com.sanjay.medos && adb install app-release.apk` works without errors; data in `/sdcard/Android/data/.../files/` survives reinstall.

## Risks

- **Decryption assumption** — the plan assumes AMBOSS/UpToDate are decryptable on the PC ahead of time. If they're decrypted in-process by Python on the desktop, you must port that crypto to Kotlin (or re-export to a plain phone-side encrypted format with a key the phone holds). Verify in Phase 0.
- **Calculator port volume** — 250+ calculators is mechanical but real work. Auto-translate the obvious ones, hand-write the complex ones (toxicology infusions, pediatric growth percentiles).
- **Image extraction** — if images live inside SQLite blobs or the encrypted UTD container, extraction is its own mini-project. Budget extra time in Phase 0.
- **Keystore loss** — if you lose `medos.keystore` after first install, every future build must `adb uninstall` first.
- **Restricted settings on Android 14+** — first install via ADB is fine; if you ever switch to file-manager install, you'll need to toggle "Allow restricted setting" per-app in Settings.