"""Check files from a PR's merge preview against its first parent."""

import json
import os
from pathlib import Path, PurePosixPath
import re
import subprocess
import sys


ROOT_STORAGE = {"archive", "data", "models", "phone-data", "runtime", "runtimes", "tools"}
GENERATED_DIRS = {
    ".gradle", ".medos-setup", ".next", ".tmp", ".venv", "__pycache__", "node_modules", "venv",
}
GENERATED_PATHS = (
    "app/backend/data/",
    "app/backend/vectorstore/",
    "app/public/models/",
    "app/test-results/",
    "dist/",
    "installer/build/",
    "phone/app/build/",
    "phone/app/src/main/assets/data/",
    "phone/build/",
)
PRIVATE_FILENAMES = {
    ".env", "google-services.json", "keystore.properties", "local.properties",
    "setup-drive.json", "uworld-progress-import.json",
}
BUILD_SUFFIXES = {".7z", ".aab", ".apk", ".dmg", ".exe", ".iso", ".msi", ".tgz", ".zip"}
KEY_SUFFIXES = {".jks", ".keystore", ".p12", ".pfx"}
POWERSHELL_SUFFIXES = {".ps1", ".psm1", ".psd1"}


def git(*args, check=True):
    return subprocess.run(["git", *args], check=check, capture_output=True)


def blocked_path(path):
    lower_path = path.lower()
    parts = lower_path.split("/")
    filename = parts[-1]
    suffix = PurePosixPath(filename).suffix
    return (
        (len(parts) > 1 and parts[0] in ROOT_STORAGE and not lower_path.startswith("tools/release/"))
        or bool(GENERATED_DIRS.intersection(parts[:-1]))
        or lower_path.startswith(GENERATED_PATHS)
        or (filename.startswith((".env.", ".env-")) and not filename.endswith(".example"))
        or filename in PRIVATE_FILENAMES
        or suffix in BUILD_SUFFIXES | KEY_SUFFIXES
        or re.search(r"\.sqlite3?(?:-(?:shm|wal))?$", filename) is not None
    )


def check_diff(base, head):
    errors = 0
    python_paths = 0
    powershell_paths = []
    entries = git("diff", "--raw", "-z", "--no-renames", "--diff-filter=AMT", base, head, "--")
    records = entries.stdout.rstrip(b"\0").split(b"\0") if entries.stdout else []
    for metadata, raw_path in zip(records[::2], records[1::2]):
        path = raw_path.decode("utf-8", errors="surrogateescape")
        _, mode, _, _, status = metadata.split()
        if status == b"A" and blocked_path(path):
            print(f"  Private or generated path added: {ascii(path)}")
            errors += 1
            continue
        if mode not in {b"100644", b"100755"}:
            continue
        suffix = PurePosixPath(path).suffix.lower()
        if suffix == ".py":
            python_paths += 1
            try:
                source = git("show", "--no-textconv", f"{head}:{path}").stdout
                compile(source, path, "exec", dont_inherit=True)
            except SyntaxError as error:
                print(f"  Python syntax error in {ascii(path)} at line {error.lineno}: {ascii(error.msg)}")
                errors += 1
        elif suffix in POWERSHELL_SUFFIXES:
            powershell_paths.append(path)

    print(f"Checked Python syntax in {python_paths} changed file(s).")
    manifest = Path(os.environ["RUNNER_TEMP"]) / "medos-powershell-paths.json"
    manifest.write_text(json.dumps({"paths": powershell_paths}), encoding="utf-8")

    whitespace = git("diff", "--check", "--no-ext-diff", base, head, "--", check=False)
    if whitespace.returncode == 2:
        print("::warning::Git found whitespace or conflict marker issues in added lines. "
              "Run git diff --check locally to inspect them.")
    else:
        whitespace.check_returncode()
        print("Git found no added whitespace or conflict marker issues.")

    if errors:
        print(f"::error::{errors} blocked path or Python syntax issue(s). See this step's log for locations.")
    return bool(errors)


if __name__ == "__main__":
    sys.exit(check_diff(*sys.argv[1:]))
