# MedOS

> A fast, offline-first medical reference app — one shared UI, many platforms.

MedOS is being rebuilt from scratch as a **Kotlin Multiplatform** app. Every screen, theme and
sheet lives in `shared/`; each platform is a thin shell. Mobile is built and verified first, and
the same code is designed to boot on desktop and other platforms with minimal extra work.

---

## Current state — Phase 2 (mobile pilot)

The app launches on Android and ships a small, real SQLite pilot database:

- **Glossary** (from **More**) reads its terms from the bundled database. Search uses **FTS5**
  with a single `LIKE` fallback — no FTS4 anywhere.
- **Reader** (from **Clinical**) loads its article body from that same database, so we can verify
  content rendering against real rows before the full data layer arrives.
- Navigation uses the shared `Router`, Android system back and **swipe-from-left-edge** back, so
  every screen has a way out.
- One screen is wired at a time. Everything else still uses sample content until Phase 5.

> The database schema is intentionally tiny for the pilot and will be replaced in Phase 3 once
> the production schema is agreed. UI code only depends on the `PilotRepository` interface, so
> that swap does not touch any screen.

---

## Repository layout

```
shared/
  commonMain/      every screen, theme, sheet, model and repository contract
  androidMain/     Android back handler, system bars, share, SQLite pilot repository
  desktopMain/     desktop host hooks and a temporary in-memory pilot stand-in
androidApp/        MainActivity — nothing but wiring
desktopApp/        Main.kt — nothing but wiring
design/            desktop shell specification and preview
docs/              DATABASES.md (all 21 DBs) and DRUG_DATA.md (drug schema + dose contract)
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
| 2 | Mobile pilot: one DB-backed screen + reader, back/swipe-back, CI | **in progress** |
| 3 | Data layer: module registry, one small FTS5 global index, drug dosing improvements | planned |
| 4 | Data prep: extract packs, convert every FTS4 table to FTS5, SHA256 manifest | planned |
| 5 | Wire remaining screens one by one | planned |
| 6 | Mobile build and device verification | planned |
| 7 | Desktop and other platforms from the same shared code | planned |

Toolchain: Kotlin 2.1.0, Compose Multiplatform 1.7.3, AGP 8.7.3, Gradle 8.11.1, JDK 17.
