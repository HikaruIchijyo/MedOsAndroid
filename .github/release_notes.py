#!/usr/bin/env python3
"""Render feature-focused pre-release notes for one build from CHANGELOG.md."""

import pathlib
import re
import sys

tag, build, sha = sys.argv[1], sys.argv[2], sys.argv[3]


def normalise(text: str) -> str:
    """Drop leading markdown marks and emoji so `## ✨ 0.2.0` matches `0.2.0`."""
    return re.sub(r"^[^A-Za-z0-9]+", "", text.strip()).lower()


def section(text: str, heading: str) -> str:
    """Return the markdown under a `## heading` block, up to the next `## `. A trailing ` - date` is ignored."""
    lines = text.splitlines()
    out, active = [], False
    for line in lines:
        if line.startswith("## "):
            if active:
                break
            active = normalise(line).split(" - ", 1)[0] == heading.lower()
            continue
        if active:
            out.append(line)
    return "\n".join(out).strip() or "- (nothing recorded yet)"


changelog = pathlib.Path("CHANGELOG.md").read_text(encoding="utf-8") if pathlib.Path("CHANGELOG.md").exists() else ""
highlights = section(changelog, "0.2.0")

print(f"""# 🩺 MedOS 0.2.0 · build {build}

`{sha[:7]}` · checked by CI, then published as the single current pre-release. Older builds and
their tags are retired automatically.

## 📲 Download
- **Android (arm64-v8a):** `MedOS-0.2.0.{build}-android-arm64-v8a.apk` — installable on Android 8.0+ (API 26+).
- **Android (armeabi-v7a):** `MedOS-0.2.0.{build}-android-armeabi-v7a.apk` — installable on Android 8.0+ (API 26+).
- **Windows:** `MedOS-0.2.0.{build}-windows-x64.exe` — installer with Start Menu and Desktop shortcuts.
- **macOS:** compressed `.dmg` desktop package.
- **Linux:** compressed `.deb` desktop package.
- **Checksums:** `SHA256SUMS.txt`

## ✨ What is new
{highlights}

<details>
<summary><b>🧪 Focus for testing</b></summary>

1. Install the package for your platform — the app ships **no medical data**; content appears only from packs you import. On Windows, launch from the **MedOS** Start Menu group or Desktop shortcut.
2. Copy a `.zip` pack to `/sdcard/MedOs` (Android) or `~/MedOs` (desktop), then **Settings → Modules** and grant file access if asked.
3. Search, open a result, try the **Reader**, a **Library** book and a **Q-Bank** block.
4. Check a few **calculators**, then **Settings → Backup & restore**: save and restore a file.
5. Verify back arrow, system back and swipe-from-edge/navigation; try the tabs and light/dark/AMOLED themes.

</details>
""")
