#!/usr/bin/env python3
"""Batch-prepare the bundled SQLite files for MedOS.

For every source DB:
  * FTS4/spellfix1 files are rewritten with `convert_fts.py` (lossless, FTS5-only),
  * already-FTS5/plain files are copied verbatim,
  * a SHA256 + size is recorded for the result,
  * the "one global index" rule is enforced: only global_search.sqlite may own a
    cross-source `entries_fts` index.

Writes `manifest.json` describing the prepared set. The app can use the hashes to
verify bundled/downloaded files; the inventory makes each prepared file auditable.

Usage:
  python3 tools/prepare_data.py --source DIR --out DIR [--manifest manifest.json]
  python3 tools/prepare_data.py --source DIR --check-global   # audit only
"""
import argparse
import datetime
import hashlib
import json
import os
import shutil
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import convert_fts as cvt  # noqa: E402

import sqlite3  # noqa: E402

GLOBAL_DB = "global_search.sqlite"
GLOBAL_INDEX = "entries_fts"
SKIP_SUFFIXES = ("-shm", "-wal", "-journal")


def sha256(path: str) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def source_files(src_dir: str):
    return sorted(
        f for f in os.listdir(src_dir)
        if f.lower().endswith((".db", ".sqlite"))
        and not f.endswith(SKIP_SUFFIXES)
        and os.path.isfile(os.path.join(src_dir, f))
    )


def inspect(path: str) -> dict:
    """Lightweight, auditable inventory of a prepared DB."""
    con = sqlite3.connect(f"file:{path}?mode=ro", uri=True)
    tables, fts = [], []
    for name, typ, sql in con.execute(
        "SELECT name, type, sql FROM sqlite_master "
        "WHERE type='table' AND name NOT LIKE 'sqlite_%' ORDER BY name"
    ):
        low = (sql or "").lower()
        if "create virtual table" in low and "fts" in low:
            kind = "fts5" if "using fts5" in low else ("fts4" if "using fts4" in low else "other-fts")
            fts.append({"name": name, "type": kind})
        elif not any(x in low for x in ("_content", "_docsize", "_segdir", "_segments", "_data", "_idx", "_config")):
            try:
                n = con.execute(f'SELECT count(*) FROM "{name}"').fetchone()[0]
            except sqlite3.Error:
                n = None
            tables.append({"name": name, "rows": n})
    con.close()
    return {"tables": tables, "fts": fts}


def global_index_owners(src_dir: str) -> list:
    """Files that define a cross-source global index (entries_fts)."""
    owners = []
    for f in source_files(src_dir):
        path = os.path.join(src_dir, f)
        try:
            con = sqlite3.connect(f"file:{path}?mode=ro", uri=True)
            has = con.execute(
                "SELECT count(*) FROM sqlite_master WHERE lower(name)=?", (GLOBAL_INDEX,)
            ).fetchone()[0]
            con.close()
            if has:
                owners.append(f)
        except sqlite3.Error:
            pass
    return owners


def enforce_single_global_index(src_dir: str):
    owners = global_index_owners(src_dir)
    print(f"Global-index check: {owners or 'none'}")
    if owners != [GLOBAL_DB]:
        raise SystemExit(
            f"ERROR: expected the only {GLOBAL_INDEX} to live in {GLOBAL_DB!r}, "
            f"found owners {owners}. Refusing to prepare a duplicate global index."
        )


def prepare(src_dir: str, out_dir: str, manifest_path: str):
    enforce_single_global_index(src_dir)
    os.makedirs(out_dir, exist_ok=True)
    files = source_files(src_dir)
    print(f"Preparing {len(files)} DB(s): {src_dir} -> {out_dir}\n")

    manifest = {
        "schema_version": 1,
        "generated": datetime.date.today().isoformat(),
        "fts_backend": "fts5",
        "global_index": f"{GLOBAL_DB}::{GLOBAL_INDEX}",
        "files": [],
    }

    for name in files:
        inp = os.path.join(src_dir, name)
        out = os.path.join(out_dir, name)
        con = sqlite3.connect(f"file:{inp}?mode=ro", uri=True)
        needs = cvt.find_virtual(con)
        con.close()
        needs_conversion = bool(needs[0] or needs[1])

        if needs_conversion:
            cvt.convert(inp, out)
        else:
            shutil.copyfile(inp, out)

        inv = inspect(out)
        leftover = [t for t in inv["fts"] if t["type"] != "fts5"]
        if leftover:
            raise SystemExit(f"ERROR: {name} still has non-FTS5 tables: {leftover}")

        entry = {
            "name": name,
            "sha256": sha256(out),
            "bytes": os.path.getsize(out),
            "converted_fts": needs_conversion,
            "fts": inv["fts"],
            "tables": inv["tables"],
        }
        manifest["files"].append(entry)
        print(f"  {name:42} {entry['bytes']/1e6:7.1f} MB  "
              f"{'converted' if needs_conversion else 'copied   '}  "
              f"fts5={len(inv['fts'])}")

    with open(manifest_path, "w") as f:
        json.dump(manifest, f, indent=2)
    total = sum(e["bytes"] for e in manifest["files"])
    print(f"\nManifest: {manifest_path}")
    print(f"Prepared {len(manifest['files'])} DB(s), {total/1e6:.1f} MB total, "
          f"{sum(1 for e in manifest['files'] if e['converted_fts'])} converted, "
          f"all FTS5.")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--source", required=True, help="directory of source SQLite DBs")
    ap.add_argument("--out", help="output directory for prepared DBs")
    ap.add_argument("--manifest", default="manifest.json", help="manifest path")
    ap.add_argument("--check-global", action="store_true", help="only audit the global-index rule")
    a = ap.parse_args()
    if a.check_global:
        enforce_single_global_index(a.source)
        return
    if not a.out:
        ap.error("--out is required unless --check-global is used")
    prepare(a.source, a.out, a.manifest)


if __name__ == "__main__":
    main()
