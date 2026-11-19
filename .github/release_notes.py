#!/usr/bin/env python3
"""Render the pre-release notes for one build from CHANGELOG.md and the commit log."""

import pathlib
import subprocess
import sys

tag, build, sha = sys.argv[1], sys.argv[2], sys.argv[3]


def section(text: str, heading: str) -> str:
    """Return the markdown under a `## heading` block, up to the next `## `."""
    lines = text.splitlines()
    out, active = [], False
    for line in lines:
        if line.startswith("## "):
            if active:
                break
            active = line.strip().lstrip("#").strip().lower() == heading.lower()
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

print(f"""MedOS 0.1, build {build} (`{sha[:7]}`) — pre-release.

This build is checked by CI first, then published automatically as the single current pre-release.
Older pre-releases and their tags are removed when a new build lands.

## Download
- **Android:** `MedOS-0.1.{build}-android.apk` — debug-signed, installable on Android 8.0+ (API 26+).
- `SHA256SUMS.txt` contains the checksum for the APK above.

## What is in this build
{highlights}

## Focus for testing
1. Install the APK and open the app — it must launch without crashing. The app ships no medical data.
2. In **Settings → Data → Modules**, grant file access if prompted and import a pack (`.zip` or a readable `.db`). Packs are never bundled; you supply them.
3. Open the **Glossary** from More or Clinical from the tabs; content appears only once a pack providing it is installed.
4. Search (FTS5, with a LIKE fallback) and open a result; then try the **Reader** and a Q-bank block if those packs are installed.
5. Verify the back arrow, Android back gesture, and swipe-from-left-edge all return to the list.
6. Check the pinned bottom-bar tabs, the theme cycle in light/dark/AMOLED, and **Convert to pack** in Settings → Data.

## Changelog (newest commit first)
{commits}
""")
