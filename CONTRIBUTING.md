# Contributing to MedOS

Living-Book is the shared repository for MedOS source, issues, and review. Every contributor, including anyone using an AI coding tool, follows this guide. Sanjay ([@sarangdoctor](https://github.com/sarangdoctor)) maintains the repository and merges into `main`.

## 1. Get access and read the instructions

1. Sign in with your own GitHub account and [accept the repository invitation](https://github.com/sarangdoctor/Living-Book/invitations). Use your own AI account if you use one. Keep logins, tokens, API keys, and Android pairing codes private.
2. Read [AGENTS.md](AGENTS.md), the [project map](docs/PROJECT-MAP.md), and any `AGENTS.md` closer to your files. The Android baseline also has `phone/docs/testing.md`. Follow the setup instructions from the revision you are actually using.
3. Clone into a new source directory. These PowerShell commands assume you are in the parent directory you chose. On Sanjay’s workstation, use the SSD for new source checkouts or worktrees.

   ```powershell
   git clone https://github.com/sarangdoctor/Living-Book.git
   Set-Location Living-Book
   git status --short --branch
   ```

Git saves commits on your computer. A push copies your branch to GitHub. A pull request (PR) shows the changes you want the team to review and add to its base branch.

## 2. Claim one issue and agree on its scope

Search [Issues](https://github.com/sarangdoctor/Living-Book/issues) and [Pull requests](https://github.com/sarangdoctor/Living-Book/pulls) before starting. Each change has one issue, one named human owner, and one task branch. Create or claim the issue and record the branch, area, problem, expected behavior, verification steps, and any release target or dependencies. For a bug, include the version, steps to reproduce, and expected and observed results using shareable evidence. If you are doing a read-only investigation or review, record your findings in the issue or PR. Create a branch when you have a change to contribute.

Check which files, screens, database schemas, install paths, or sync contracts other tasks touch. If work overlaps, agree on a split or merge order with the other owner and record the decision in both issues before editing. A cross-platform task can have one owner and reviewers from both areas. Keep small documentation changes small. A single issue can describe its scope and the read-through that will verify it.

## 3. Pick a base and create the task branch

Fetch first, then check which baseline PRs have merged. The [project map](docs/PROJECT-MAP.md) tracks available source and releases.

| Work | Base to use |
| --- | --- |
| Governance, or a change entirely within the `main` tree | `origin/main` |
| Android work that needs the pending `phone/` source | Wait for [Android #2](https://github.com/sarangdoctor/Living-Book/pull/2), or coordinate with Sanjay to start from `origin/codex/android-collaboration`. |
| Windows work that needs the newer desktop or Setup Center source | Wait for [Windows #3](https://github.com/sarangdoctor/Living-Book/pull/3), or coordinate with Sanjay to start from `origin/codex/windows-collaboration`. Windows #3 includes the Android #2 commits in its history. |

Once the needed baseline has merged, start new tasks from a fresh `origin/main`. During the transition, a task based on a pending branch gets a draft PR targeting that branch. Link the baseline PR and record the dependency in the issue. After the baseline merges, coordinate the switch to `main` and confirm **Files changed** contains just the task before requesting review. If it brings in baseline changes because the history differs, work with Sanjay to carry the task commits onto a fresh branch from `origin/main`.

From a clean source checkout, replace the sample branch with the issue number and a short description. The branch name starts with the area, such as `android/`, `desktop/`, `setup/`, or `docs/`.

```powershell
git fetch origin
git status --short --branch
git switch -c desktop/123-library-search origin/main
```

If a pending baseline is your agreed base, substitute its `origin/` ref for `origin/main`. If your checkout has unrelated edits, keep that checkout intact and use a clean worktree or clone. On Sanjay’s workstation, this is an example using a new directory on the SSD. Use this in place of the `git switch -c` example.

```powershell
git -C D:\MedOS fetch origin
git -C D:\MedOS worktree add -b desktop/123-library-search F:\MedOS-ReleaseWork\desktop-123-library-search origin/main
Set-Location F:\MedOS-ReleaseWork\desktop-123-library-search
git status --short --branch
```

## 4. Use the lab environment

Use empty data or fabricated fixtures, a clean profile, and test accounts you can discard. Keep tokens, passwords, patient information, licensed medical content, database exports, screenshots with private material, and raw logs out of GitHub, AI prompts, and review attachments. Commit only small synthetic fixtures needed to verify behavior. Keep `.env` files, `data/`, `models/`, dependency directories, build outputs, packages, and signing files outside your change.

| Area | Lab and installed data |
| --- | --- |
| Desktop UI and FastAPI | Run smoke tests with an isolated source/data root, local test configuration, and a fresh browser profile. Use a disposable VM or a separate test host when exercising full launch or stop scripts on their normal ports. A second Windows profile on the same host shares the working app’s TCP ports. Check the effective `MEDOS_ROOT`, all backend path overrides, and Anki paths because the backend can discover the OS user’s real Anki profile. Keep the installed `D:\MedOS`, its local library, account state, study progress, and `.env` out of the lab. On a shared host, start test processes individually with independently verified unused ports. Some older launchers stop listeners on MedOS ports. |
| Android | Use a dedicated emulator with synthetic content and separate test accounts. The installed content root is `/sdcard/Android/data/com.example.myapplication/files/data/` with an internal fallback. Import, install, and upgrade tests belong on a disposable emulator or authorized test device with a backup. Keep signing files outside the checkout and preserve the application ID and production signing identity. |
| Setup, updater, and release | Install, repair, update, and roll back in a disposable VM or a separate test host with fake user data and verified test inputs. Use a fresh test folder on a shared host only for file-level tests that leave process state and system registration untouched. Keep real registry entries, shortcuts, release credentials, signing keys, and the working installation outside those runs. |
| Browser extension and device pairing | Load the unpacked extension in a separate browser profile and connect it to a lab desktop. Use synthetic pages and test accounts. For the Android companion flow, pair a lab emulator or test device with the lab desktop using separate pairing credentials. |
| macOS launch and packaging | Use a throwaway installation and isolated profile with synthetic data. Record the actual processor architecture and macOS version when claiming native results. |

## 5. Give AI a bounded task

The human owner is responsible for the diff and evidence. Give the AI the issue number, checkout path, task branch, base, scoped files or area, acceptance criteria, lab data boundary, and commands to verify the change. Start one editing session on the branch. Parallel editing requires separate checkouts and agreed nonoverlapping files. Ask a second AI for read-only review when you want independent feedback on the same files.

> Work on issue #123 in `desktop/123-library-search` from `origin/main`. Make the change in the library UI and its tests. Use synthetic fixtures. Run the relevant checks and report the exact commands, results, and remaining checks. Leave committing, pushing, and merging to me.

Read the AI’s changes, including any new files. In the pull request, note where AI contributed and which parts you verified. Use the issue for ownership, decisions, and blockers so a new collaborator can resume without the chat history.

## 6. Verify, commit, and open the pull request

Run the checks in the [maintainer guide](docs/MAINTAINER.md) that match your change. A documentation-only PR can record the instructions and links you checked and mark product tests as inapplicable. If an applicable check cannot run, record the reason and what remains to verify. Keep the work in draft if there is an unresolved acceptance check.

From the task checkout, review the diff, stage specific intended paths, then push your task branch when ready. The paths and commit message below are examples.

```powershell
git status --short --branch
git diff
git add -- app/components/library/PdfViewer.tsx
git diff --cached --check
git diff --cached
git commit -m "Fix library PDF navigation"
git push -u origin desktop/123-library-search
```

Open the PR using the [pull request template](.github/pull_request_template.md). In **Issue**, use `Closes #123` for a PR targeting `main` that completes the issue. Use `Refs #123` for partial work or a draft stacked on a pending baseline and describe the dependency. Include the base and tested commit, exact commands and observed results, UI evidence when relevant, data or compatibility impact, known limitations, and follow-up work. Check the acknowledgment after reviewing the guide. Use **Files changed**, **Commits**, and **Checks** to review the latest revision before requesting Sanjay’s review. Look for **Contribution checks** with **PR summary** and **Changed-file checks**.

If a task ends without a PR, leave its handoff on the issue. Record what you completed, the files or revisions you checked, exact checks and outcomes, remaining risks, and who owns any follow-up. Update the issue before handing the task to another person or AI session.

Sanjay reviews and merges into `main`. On merge, update the issue with the outcome and any follow-up. Start the next task from a fresh `git fetch origin`. Use a reviewed `git revert` pull request to undo a shared commit, with a separate recovery step for any data already migrated.
