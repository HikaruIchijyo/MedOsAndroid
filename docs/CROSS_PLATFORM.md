# Cross-platform client: plan and current state

MedOS is a Kotlin Multiplatform app: **one shared UI, many thin shells**. Android and the
desktop JVM app already boot the exact same `commonMain` code. This document is the starting
point for adding the next platform client. It records what is genuinely reusable, the exact
surface a new platform must implement, and the staged work — so the next session can pick a
target and execute without re-deriving the architecture.

Status: **planning / scaffolding**. No new platform binary ships yet. The Android and desktop
clients are the two working targets today.

---

## 1. Why this is a small port, not a rewrite

`shared/src/commonMain` contains every screen, theme, sheet, view model and data *interface*.
It has **no** dependency on JVM APIs: a scan for `java.io.File`, `BundledSQLiteDriver`, the
concrete `Sqlite*` stores or `JvmPack*` finds nothing in `commonMain`. The shell constructs the
concrete stores and passes them in, so `MedApp(storage, repo, packs)` only ever sees interfaces.

That means a new platform pays for:

1. A thin shell that builds the data implementations and calls `MedApp(...)`.
2. `actual` implementations of a small, explicit set of `expect` hooks.
3. Implementations of six data interfaces (the hard part — SQLite + files).

Nothing in the UI needs to change to target iOS or the web.

---

## 2. The exact surface a new platform must provide

### 2.1 Platform hooks (`expect`/`actual`)

All in `shared/src/commonMain/.../Platform.kt` plus one in `RepoSnapshot.kt`. Each needs an
`actual` in the new platform's source set:

| Hook | What it does | Effort on a new platform |
|---|---|---|
| `PlatformBackHandler` | Intercept the system back gesture | wire platform back / browser history |
| `SystemBarsEffect` | Status/nav bar theming | no-op on desktop/web |
| `rememberShareAction` | Share plain text | platform share sheet or clipboard |
| `rememberAppIconSetter` | Change launcher/taskbar icon | usually a no-op |
| `rememberFileOpener` | Open a pack file in another app | platform intent / no-op |
| `dynamicColorSupported` | Material You available? | `false` |
| `rememberAppVersion` | Version string | from the shell build config |
| `rememberSystemColorScheme` | Wallpaper palette | `null` |
| `loadPackImage` | Decode an icon from a file path | platform image decoder |
| `discoverConvertSources` | List readable `.db`/`.zip` sources | needs file access |
| `startConverterWork` / `cancelConverterWork` | Run the on-device converter | needs SQLite + files |
| `rememberFolderPicker` | Pick a source folder | platform folder picker / `null` |
| `rememberNotificationPermissionRequest` | Ask to post notifications | no-op where irrelevant |
| `rememberStorageAccess` | Plain-path storage access state + opt-in request | `granted = true` where there is no restriction |
| `repoSnapshotCache` | Cache of loaded content for fast startup | needs the platform KV/file store |

Most are one-liners; the converter trio and `repoSnapshotCache` touch the data layer.

### 2.2 Data interfaces to implement

All defined in `commonMain` (`com.medos.mobile.data` and `.packs`):

| Interface | Job | JVM implementation (reference) |
|---|---|---|
| `SettingsStorage` | key/value settings | `AndroidSettingsStorage` / `DesktopSettingsStorage` |
| `UserDataStore` | bookmarks, notes, quiz progress | `SqliteUserDataStore` |
| `PackStore` | locate installed pack files | `JvmPackStore` |
| `PackInstaller` | verify + atomically install `.zip`/`.db` | `JvmPackInstaller` |
| `MedRepository` | all content queries over installed packs | `SqliteMedRepository` |
| `RepoSnapshotCache` | cached content snapshot for startup | `RepoSnapshot.jvm.kt` |

The JVM implementations live in `jvmCommonMain` and use `java.io.File` plus
`androidx.sqlite:sqlite-bundled`. Those APIs do not exist on Kotlin/Native (iOS) or Kotlin/Wasm
(web), so the new platform needs equivalent implementations backed by its own SQLite and file
APIs. This is the real work; the UI is free.

---

## 3. Recommended targets and technology

### iOS (primary next target)
- Kotlin/Native targets `iosX64`, `iosArm64`, `iosSimulatorArm64`; a SwiftUI/UIKit shell with a
  Compose Multiplatform `UIViewController` from Compose UI.
- Files: `platform.Foundation` (`NSFileManager`, `NSURL`) for the packs root and imports.
- SQLite: either `androidx.sqlite` with a Native driver if available at a compatible version, or
  SQLDelight's Native driver / direct `sqlite3` cinterop. Verify FTS5 is compiled in — the same
  FTS5-only constraint as Android applies.
- Converter: port `DeviceConverter` to the Native SQLite API (`VACUUM INTO`, SHA-256 via
  `platform.Security`/CryptoKit, manifest via `kotlinx.serialization`, already in `commonMain`).
- Build needs **macOS + Xcode**; CI's `ubuntu-latest` cannot produce or sign an iOS app. Plan a
  macOS runner (or local Mac) for the iOS job.

### Web / Wasm (secondary)
- Kotlin/Wasm target + Compose Web; a browser shell.
- Files: packs cannot live on a filesystem; use IndexedDB (or OPFS) for installed packs and
  user data, and a `<input type="file">` for imports.
- SQLite: a Wasm build such as wa-sqlite / SQLite WASM with FTS5, bridged to the repository.
- Converter: largely unnecessary on web — the desktop CLI produces the packs; the web app only
  imports them. Keep `discoverConvertSources`/`startConverterWork` as no-ops with an honest
  message pointing at the desktop CLI.
- FTS5 availability and large-pack memory use are the main risks; validate with the `indexes`
  pack before committing to this target.

---

## 4. Staged milestones (each independently verifiable)

1. **Target compiles the shared UI.** Add the Gradle target and a shell that renders a single
   `commonMain` screen with in-memory/stub data implementations. Acceptance: the shared UI draws
   on the new platform; no medical content is faked (empty states say "import a pack").
2. **Settings + user data persist.** Implement `SettingsStorage` and `UserDataStore`. Acceptance:
   theme, pinned tabs, bookmarks and quiz progress survive a restart.
3. **Packs install and verify.** Implement `PackStore` + `PackInstaller`. Acceptance: a real
   `.zip` pack verifies per-file (SHA-256 + row counts + schema) and installs atomically; a bad
   pack leaves nothing behind.
4. **Content reads.** Implement `MedRepository` + `repoSnapshotCache`. Acceptance: Reader, Search,
   Drugs, Q-Bank and Glossary show rows from an installed `indexes`/content pack, with the same
   integrity self-test as Android/desktop.
5. **Platform hooks complete.** Wire the `actual`s in §2.1; converter hooks only where SQLite and
   files exist. Acceptance: back gesture, share, file open, version and icons behave natively.
6. **Release plumbing.** Package, sign and distribute per platform; add CI where the runner OS
   permits. Acceptance: one pre-release per build, as on Android.

---

## 5. Decisions needed before writing platform code

- **Which target first?** iOS is the natural second client (phone form factor, same pack flow);
  web reaches more users but needs the most new infrastructure.
- **Native SQLite strategy:** cinterop `sqlite3` vs SQLDelight vs a multiplatform `androidx.sqlite`
  driver, chosen per target after a compatibility spike (FTS5 is mandatory).
- **iOS build host:** a macOS runner or a local Mac must be available; without one, iOS code cannot
  be built or verified here.
- **Pack distribution on web:** whether packs are user-supplied files only (offline-first, as today)
  or also fetched from a host — the latter is a separate design and is out of scope for a client port.

Until those are settled, the safe, honest work is this plan plus any platform-agnostic cleanup in
`commonMain`; no untested native target is added to the build.

---

## 6. Invariants to carry over (from the app's shipped conventions)

- The app ships **no medical data, keys or placeholder content**; every row is traceable to a
  verified pack. Empty states say so rather than inventing content.
- The same pack format and SHA-256 verification contract on every platform (`docs/PACKS.md`):
  canonical **MedOS v3** source manifests (`schema: medos.resource.v3`) normalised on import to
  the installed v2-shape `PackManifest`, with legacy v2 packs still accepted. Naming metadata
  (family/subject) is path-derived, never invented.
- **Phase 9 invariant:** a module tap opens a metadata-only sheet; there is no generic
  `data:`/`table:`/`file:` database row browser. Unknown/nested SQLite files are discoverable as
  metadata only. A new platform must not reintroduce a DB-opening route.
- `commonMain` stays free of JVM-only APIs, so adding a target never forces UI rewrites.
- CI green before every push (16 offline self-tests via `:desktopApp:run --args=--ci-selftests`);
  one focused commit per slice.
