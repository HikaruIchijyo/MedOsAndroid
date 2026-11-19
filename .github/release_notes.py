#!/usr/bin/env python3
"""Render the pre-release notes for one build from CHANGELOG.md and the commit log."""

import pathlib
import re
import subprocess
import sys

tag, build, sha = sys.argv[1], sys.argv[2], sys.argv[3]


def normalise(text: str) -> str:
    """Drop leading markdown marks and emoji so `## 🧪 Unreleased` matches `unreleased`."""
    return re.sub(r"^[^A-Za-z0-9]+", "", text.strip()).lower()


def section(text: str, heading: str) -> str:
    """Return the markdown under a `## heading` block, up to the next `## `."""
    lines = text.splitlines()
    out, active = [], False
    for line in lines:
        if line.startswith("## "):
            if active:
                break
            active = normalise(line) == heading.lower()
            continue
        if active:
            out.append(line)
    return "\n".join(out).strip() or "- (nothing recorded yet)"


changelog = pathlib.Path("CHANGELOG.md").read_text(encoding="utf-8") if pathlib.Path("CHANGELOG.md").exists() else ""
highlights = section(changelog, "Unreleased")

try:
    commits = subprocess.check_output(
        ["git", "log", "--pretty=format:- %s (`%h`)"], text=True
    ).strip() or "- (no commits)"
except Exception:
    commits = "- (changelog unavailable)"

print(f"""# 🩺 MedOS 0.1 · build {build}

`{sha[:7]}` · checked by CI, then published as the single current pre-release. Older builds and
their tags are retired automatically.

## 📲 Download
- **Android:** `MedOS-0.1.{build}-android.apk` — installable on Android 8.0+ (API 26+).
- **Checksum:** `SHA256SUMS.txt`

## ✨ What is new
{highlights}

<details>
<summary><b>🧪 Focus for testing</b></summary>

1. Install the APK — the app ships **no medical data**; content appears only from packs you import.
2. Copy a `.zip` pack to `/sdcard/MedOs`, then **Settings → Modules** and grant file access if asked.
3. Search, open a result, try the **Reader**, a **Library** book and a **Q-Bank** block.
4. Check a few **calculators**, then **Settings → Backup & restore**: save and restore a file.
5. Verify back arrow, system back and swipe-from-edge; try the tabs and light/dark/AMOLED themes.

</details>

## 📝 Commits (newest first)
{commits}
""")
