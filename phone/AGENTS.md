# MedOS Android agent instructions

Before changing code, data contracts, tests, or release artifacts under `phone/`, read [`docs/testing.md`](docs/testing.md). Follow its source-set rules, fixture isolation requirements, fakes/interfaces, adaptive configuration guidance, navigation/state coverage, and verification commands.

- Work test-first for behavior changes and bug fixes.
- Keep pure logic in `app/src/test/`; use `app/src/androidTest/` only for Android/Compose/SQLite/platform behavior.
- Never let automated tests mutate the developer's installed MedOS data pack.
- Do not add DI, mocking, Robolectric, screenshot, coverage, or end-to-end frameworks implicitly. Treat framework changes as separately reviewed scope.
- Do not claim connected, emulator, release, signature, APK hash, or installation success without fresh observed command output.
- Preserve the application ID, signing identity, and on-device data-path contracts documented in `README.md`.
