# MedOS contributor instructions

Humans and AI tools must read [CONTRIBUTING.md](CONTRIBUTING.md) and the [project map](docs/PROJECT-MAP.md) before editing. Read the nearest `AGENTS.md` for each area you touch. Desktop has [`app/AGENTS.md`](app/AGENTS.md). The Android baseline has `phone/AGENTS.md` and `phone/docs/testing.md`.

- Start with one assigned GitHub issue, one accountable human, and one task branch. Confirm the base, expected result, files or areas in scope, and verification before editing. Check open issues and pull requests for overlap. Agree on scope and order in the issues when work intersects.
- Check the current branch and working tree before editing. Preserve existing changes. Stage only the intended files and review the staged diff. Get explicit maintainer authorization for destructive Git operations on shared work, including hard resets, forced cleanup, and history rewrites.
- Give each AI session the issue and branch. Use one editing session per branch. Delegate concurrent edits only with distinct ownership, nonoverlapping files, and separate worktrees or clones. Read-only investigation and review can happen in parallel.
- Work with synthetic fixtures and disposable accounts, devices, or install directories. Keep licensed content, patient information, personal progress, credentials, signing files, installed runtimes, and build output out of Git and review materials. Avoid pointing a lab at a live installation or device.
- Report the tested commit, commands, observed results, and anything skipped or blocked in the pull request. Sanjay ([@sarangdoctor](https://github.com/sarangdoctor)) reviews and merges into `main`. Keep publishing, signing, and production changes under his control. See the [maintainer guide](docs/MAINTAINER.md).

## Sanjay’s Windows workstation

- Keep the working app, bundled Windows runtimes, live data, progress, and main Git history in `D:\MedOS`. Keep the library at `D:\MedOS\data\books`. Normal use works with the SSD disconnected. Keep `D:\books\MED` and `E:\books\MED` out of the runtime configuration.
- Use `F:\MedOS-ReleaseWork` for extra worktrees, temporary builds, audits, and large development output, and `F:\MedOS-Final-Releases` for release packages. If F: is offline, leave that work pending. Keep staging, release, and archive folders on F: and small per-user state and shared toolchains on C:.
- Preserve historical copies in `F:\MedOS-Archive` and the maps in `F:\MedOS-Archive\cleanup-2026-09-16`. Preserve the canonical files identified by the duplicate maps, or update the maps after a verified move. Preserve uncommitted work and Git locks for archived worktrees under `F:\MedOS-Archive\from-D\MedOS\.worktrees` and the adjacent `.worktrees.7z`, including while the SSD is offline. See the workstation’s local `D:\MedOS\CLEANUP-NOTES.md` for launch and archive details.
