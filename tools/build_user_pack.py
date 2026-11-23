#!/usr/bin/env python3
"""Build and verify user-made MedOS v3 .zip modules.

A user pack is any folder of files: this tool puts them under `files/` with their original
relative paths, hashes every file, records the SQLite tables it finds, and writes a MedOS v3
manifest. The same tool verifies a finished pack (`--verify`) with the checks the importer uses.

Usage:
  python3 tools/build_user_pack.py --folder ./my-bank --id my-bank --type qbank \
      --title "My Bank" --out ./out
  python3 tools/build_user_pack.py --verify ./out/my-bank.zip

The builder never modifies the source folder. It writes to `<out>/<id>.zip.part` first and renames
only after the whole archive and manifest are complete.
"""
from __future__ import annotations

import argparse
import datetime
import hashlib
import json
import os
import re
import sys
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from build_v3_packs import (  # noqa: E402 - shared smart-compression helpers
    SCHEMA, SCHEMA_VERSION, pick_method, method_name,
    is_junk, table_counts, detect_db_role, find_icon,
)

ID_RE = re.compile(r"^[a-z0-9][a-z0-9._-]*$")
CAPABILITIES = {
    "qbank": ["qbank"], "article": ["article"], "uptodate": ["uptodate"],
    "flashcard": ["flashcard"], "drugs": ["drugs"], "lexi-drugs": ["lexi-drugs"],
    "visualdx": ["visualdx"], "disease": ["disease"], "glossary": ["glossary"],
    "library": ["library"], "search-index": ["search-index"],
    "anatomy": ["anatomy"], "acls": ["acls"], "unsupported": ["unsupported"],
}
WINDOWS_TRICKS = ("\\", ":")


def fail(message: str) -> None:
    print(f"ERROR {message}", file=sys.stderr)
    raise SystemExit(2)


def safe_rel(rel: str) -> bool:
    """Reject traversal and absolute paths, including Windows-style tricks."""
    if not rel or rel.startswith("/") or any(t in rel for t in WINDOWS_TRICKS):
        return False
    parts = rel.split("/")
    return all(p not in ("", ".", "..") for p in parts)


def hash_stream(handle) -> tuple[int, str]:
    h = hashlib.sha256()
    size = 0
    while True:
        chunk = handle.read(1024 * 1024)
        if not chunk:
            break
        h.update(chunk)
        size += len(chunk)
    return size, h.hexdigest()


def collect_files(folder: str) -> list[tuple[str, str]]:
    out = []
    for base, dirs, names in os.walk(folder):
        dirs[:] = sorted(d for d in dirs if not d.startswith("."))
        for name in sorted(names):
            if name == "manifest.json" or is_junk(name):
                continue
            full = os.path.join(base, name)
            rel = os.path.relpath(full, folder).replace(os.sep, "/")
            if not safe_rel(rel):
                fail(f"unsafe file name in source folder: {rel}")
            out.append((rel, full))
    if not out:
        fail(f"no files found in {folder}")
    return sorted(out)


def build(args: argparse.Namespace) -> None:
    if not os.path.isdir(args.folder):
        fail(f"--folder is not a directory: {args.folder}")
    if not ID_RE.match(args.id):
        fail(f"--id must match {ID_RE.pattern}: {args.id}")
    capabilities = [c.strip() for c in args.capabilities.split(",") if c.strip()] or CAPABILITIES.get(args.type, [args.type])
    today = datetime.date.today().isoformat()
    version = args.version or today.replace("-", ".")

    manifest_files = []
    db_roles = []
    install_bytes = 0
    os.makedirs(args.out, exist_ok=True)
    final = os.path.join(args.out, f"{args.id}.zip")
    tmp = final + ".part"
    with zipfile.ZipFile(tmp, "w", allowZip64=True) as zf:
        for rel, full in collect_files(args.folder):
            arc = "files/" + rel
            method = pick_method(rel)
            zi = zipfile.ZipInfo(arc, date_time=(2026, 1, 1, 0, 0, 0))
            zi.compress_type = method
            zi.external_attr = 0o644 << 16
            h = hashlib.sha256()
            size = 0
            with open(full, "rb") as src, zf.open(zi, "w", force_zip64=True) as dst:
                while True:
                    chunk = src.read(1024 * 1024)
                    if not chunk:
                        break
                    h.update(chunk)
                    size += len(chunk)
                    dst.write(chunk)
            lower = rel.lower()
            if lower.endswith((".db", ".sqlite", ".sqlite3")):
                role = "db"
            elif lower.endswith((".jpg", ".jpeg", ".png", ".webp", ".gif", ".avif", ".bmp")):
                role = "media"
            elif lower.endswith((".html", ".htm", ".pdf", ".epub")):
                role = "document"
            else:
                role = "file"
            manifest_files.append({
                "path": arc, "bytes": size, "sha256": h.hexdigest(),
                "method": method_name(method), "role": role,
            })
            install_bytes += size
            if role == "db":
                tables = table_counts(full)
                db_role, schema_kind = detect_db_role(full, tables)
                db_roles.append({
                    "path": arc, "role": db_role, "schemaKind": schema_kind, "tables": tables,
                })

        manifest = {
            "schema": SCHEMA, "schemaVersion": SCHEMA_VERSION,
            "id": args.id, "type": args.type, "title": args.title,
            "vendor": args.vendor, "version": version,
            "description": args.description, "publisher": "",
            "license": args.license, "icon": find_icon(manifest_files, ""),
            "capabilities": capabilities, "files": manifest_files, "dbs": db_roles,
            "source": {
                "archive": "", "sourcePaths": [],
                "builtAt": today, "builder": "medos-build-user-pack",
            },
            "installBytes": install_bytes, "health": {"warnings": []},
        }
        zf.writestr("manifest.json", json.dumps(manifest, indent=2, ensure_ascii=False))
    os.replace(tmp, final)
    print(f"BUILT {final} · {len(manifest_files)} files · {install_bytes} bytes · id={args.id}")


def verify(path: str) -> None:
    if not os.path.isfile(path):
        fail(f"not a file: {path}")
    problems = []
    try:
        zf = zipfile.ZipFile(path)
    except (OSError, zipfile.BadZipFile) as e:
        fail(f"cannot open zip: {e}")
    with zf:
        names = zf.namelist()
        if "manifest.json" not in names:
            fail("missing manifest.json")
        try:
            m = json.loads(zf.read("manifest.json"))
        except (ValueError, UnicodeDecodeError) as e:
            fail(f"manifest.json is not valid JSON: {e}")
        if m.get("schema") != SCHEMA or m.get("schemaVersion") != SCHEMA_VERSION:
            fail(f"not a MedOS v3 manifest: {m.get('schema')} {m.get('schemaVersion')}")
        for field in ("id", "type", "title", "version", "files", "capabilities"):
            if field not in m:
                problems.append(f"missing required field: {field}")
        if isinstance(m.get("id"), str) and not ID_RE.match(m["id"]):
            problems.append(f"invalid id: {m['id']}")
        declared = {}
        for entry in m.get("files", []):
            rel = entry.get("path", "")
            if not isinstance(rel, str) or not rel.startswith("files/") or not safe_rel(rel):
                problems.append(f"unsafe file path in manifest: {rel!r}")
                continue
            if rel in declared:
                problems.append(f"duplicate file entry: {rel}")
            declared[rel] = entry
            if "sha256" not in entry or "bytes" not in entry or "method" not in entry:
                problems.append(f"incomplete entry: {rel}")
        for rel in names:
            if rel == "manifest.json" or rel.endswith("/"):
                continue
            if not rel.startswith("files/"):
                problems.append(f"file outside files/: {rel}")
            elif rel not in declared:
                problems.append(f"file in zip but not in manifest: {rel}")
        for rel, entry in declared.items():
            if rel not in names:
                problems.append(f"file in manifest but missing from zip: {rel}")
                continue
            size, digest = hash_stream(zf.open(rel))
            if size != entry.get("bytes"):
                problems.append(f"size mismatch: {rel} ({size} != {entry.get('bytes')})")
            if digest != str(entry.get("sha256", "")).lower():
                problems.append(f"sha256 mismatch: {rel}")
            expect = zipfile.ZIP_STORED if entry.get("method") == "store" else zipfile.ZIP_DEFLATED
            actual = zf.getinfo(rel).compress_type
            if actual != expect:
                problems.append(f"compression method mismatch: {rel}")
        for db in m.get("dbs", []):
            if db.get("path") not in declared:
                problems.append(f"db path not listed in files: {db.get('path')}")

    if problems:
        for p in problems[:40]:
            print(f"FAIL {p}")
        if len(problems) > 40:
            print(f"FAIL … and {len(problems) - 40} more")
        raise SystemExit(1)
    print(f"VERIFIED {path} · {len(declared)} files · id={m.get('id')} · {m.get('title')}")


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--folder", help="source folder with the pack's files")
    ap.add_argument("--id", help="stable lowercase pack id")
    ap.add_argument("--type", default="qbank", help="capability type (default: qbank)")
    ap.add_argument("--title", help="display title")
    ap.add_argument("--vendor", default="")
    ap.add_argument("--version", default="")
    ap.add_argument("--description", default="")
    ap.add_argument("--license", default="personal")
    ap.add_argument("--capabilities", default="", help="comma-separated, defaults to the type")
    ap.add_argument("--out", default=".", help="output folder for the .zip")
    ap.add_argument("--verify", metavar="ZIP", help="verify a finished pack instead of building")
    args = ap.parse_args()
    if args.verify:
        verify(args.verify)
        return
    for flag, value in (("--folder", args.folder), ("--id", args.id), ("--title", args.title)):
        if not value:
            fail(f"{flag} is required (or use --verify)")
    build(args)


if __name__ == "__main__":
    main()
