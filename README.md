# MedOS

> A fast, offline-first medical reference app — one shared UI, many platforms.

MedOS is being rebuilt from scratch as a **Kotlin Multiplatform** app. Every screen, theme and
sheet lives in `shared/`; each platform is a thin shell. Mobile is built and verified first, and
the same code is designed to boot on desktop and other platforms with minimal extra work.

---

## Current state — Phase 6 (content packs)

The app ships **no medical data at all**. Every row it shows is read from a *content pack* the
user imported: a `.zip` on shared storage (`/sdcard/MedOs` on the phone, `~/MedOs` on the
desktop), verified file by file against its own manifest before it is used. Packs are verbatim,
traceable copies of the source databases — nothing is written, summarised or sampled by hand.
See [`docs/PACKS.md`](docs/PACKS.md) for the format and the import contract.

- **Import** (Settings › Data & packs, or automatically on launch): `.zip` packs are verified
  (SHA-256 per file, row counts, schema version) and installed into `packs/<id>/`; a failed or
  interrupted import leaves the previous version untouched. Log: `/sdcard/MedOs/import.log`.
- **Reader** reads UpToDate topics from the `uptodate` pack: title, outline, disclosure and the
  full body, on demand, straight from the pack's SQLite file.
- **Search** queries the `indexes` pack's FTS5 `entries_fts` (the one cross-source index) and the
  glossary's own index, and only offers hits the app can open.
- **Drugs** lists every drug of the `drug-core` pack with its verbatim dosing rules, renal
  adjustments and interactions. Unreviewed source doses stay marked `UNCONFIRMED`.
- **Q-Bank** discovers every installed pack that carries `Questions`/`Answers` and plays the
  questions verbatim, with source answers, explanations and references.
- **Glossary** searches 33k real terms from `glossary.db`.
- Every full-text table is **FTS5**; only `global_search.sqlite` has `entries_fts`.
- Navigation uses the shared `Router`, Android system back and **swipe-from-left-edge** back, so
  every screen has a way out. Material You plus 8 accents, in Light, Dark and AMOLED.
- The desktop build uses the same screens (`shared/src/commonMain/.../ui/desktop`) with the same
  pack layout, so what works on the phone is checked on a big screen too.

The standalone dose calculator is currently hidden (`AppFlags.doseCalculatorVisible`); the drug
list, monographs and their dosing rules remain available.

---

## Repository layout

```
shared/
  commonMain/      every screen, theme, sheet, model and repository contract
  jvmCommonMain/   pack store/installer, SQLite repository, HTML→text (Android + desktop)
  androidMain/     Android back handler, system bars, share, settings storage
  desktopMain/     desktop settings storage
androidApp/        MainActivity — storage permission, bootstrap import, wiring
desktopApp/        Main.kt — nothing but wiring
tools/             prepare_packs.py (build + verify packs), extract_utd.py, extract_amboss.py
design/            desktop shell specification and preview
docs/              PACKS.md (format + import), PLAN.md, DATABASES.md, DRUG_DATA.md
.github/workflows  build.yml — checks, APK build, pre-release publishing
```

Everything user-facing is written once in `commonMain`. Adding a platform later means adding a
new thin target, not porting the UI.

---

## Builds, versions and changelog

Every push to `kate` runs `.github/workflows/build.yml`:

1. **Checks** compiles the shared code (including the desktop host) with Java 17.
2. **Android APK** is built only when checks pass, then published as the single current
   **pre-release**.

The version follows **`0.1.<build>`**, where `<build>` is the GitHub run number:

| Item | Value |
| --- | --- |
| Version name | `0.1.<build>` |
| Version code | `<build>` |
| Pre-release tag | `v0.1.<build>` |
| APK | `MedOS-0.1.<build>-android.apk` |
| Checksums | `SHA256SUMS.txt` |

Older pre-releases (and their tags) are removed automatically, so there is always exactly one
current build. Each pre-release notes carry the highlights from [`CHANGELOG.md`](CHANGELOG.md)
and the commit list — see [`.github/release_notes.py`](.github/release_notes.py).

Locally, with JDK 17 and the Android SDK installed:

```sh
./gradlew :shared:compileKotlinDesktop   # shared code check
./gradlew :androidApp:assembleRelease    # release APK (needs a signing keystore; CI generates one)
```

The full database map and the drug-dosing contract live in
[`docs/DATABASES.md`](docs/DATABASES.md) and [`docs/DRUG_DATA.md`](docs/DRUG_DATA.md).

---

## Roadmap

| Phase | Goal | Status |
| --- | --- | --- |
| 1 | Clean GitHub restart — no old history, releases or tags | done |
| 2 | Mobile pilot: one DB-backed screen + reader, back/swipe-back, CI | done |
| 3 | Data layer: module registry, one small FTS5 global index, drug dosing improvements | done |
| 4 | Data prep: extract packs, convert every FTS4 table to FTS5, SHA256 manifest | done |
| 5 | Wire remaining screens one by one | done |
| 6 | Content packs: build, import on device, readers over imported data | done (see `docs/PLAN.md`) |
| 7 | On-device converter, background import, optional direct-archive import | planned |
| 8 | Secrets cleanup before any public flip | before public |

Toolchain: Kotlin 2.1.0, Compose Multiplatform 1.7.3, AGP 8.7.3, Gradle 8.11.1, JDK 17.
