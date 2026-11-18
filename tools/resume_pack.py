#!/usr/bin/env python3
"""Finish a pack whose build was interrupted after extraction.

`prepare_packs.py` keeps its work tree only when `--keep` is passed, and deletes
it in `finally` otherwise, so a killed multi-hour build leaves a complete but
unfinished tree behind. This tool runs the remaining steps on that tree:
WAL merge, FTS4 -> FTS5, sidecar strip, the single-`entries_fts` rule, then
`write_pack` + `verify` -- exactly what `build()` would have done, with the same
manifest and provenance.

Usage:
  python3 tools/resume_pack.py --pack uptodate --work tools/build/work/medos-uptodate-xxxx \
      --archive /path/medos-universal-desktop.zip --out /tmp/packs
"""
from __future__ import annotations

import argparse
import os
import sys
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import prepare_packs as pp  # noqa: E402


def provenance(archive: str, pack: pp.Pack) -> list[dict]:
    with zipfile.ZipFile(archive) as zf:
        entries = pp.select_entries(zf, pack)
    if not entries:
        raise SystemExit(f"pack {pack.id}: no matching entries in the archive")
    out = []
    for inc in pack.includes:
        matched = [(i, rel) for i, rel in entries if rel == inc or rel.startswith(inc)]
        out.append({
            "source": pp.ARCHIVE_ROOT + inc,
            "files": len(matched),
            "bytes": sum(i.file_size for i, _rel in matched),
        })
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--pack", required=True, help="pack id, see prepare_packs.py --list")
    ap.add_argument("--work", required=True, help="interrupted work tree (contains data/)")
    ap.add_argument("--archive", required=True, help="source archive, for provenance only")
    ap.add_argument("--out", required=True, help="output directory for the pack zip")
    ap.add_argument("--keep", action="store_true", help="keep the work tree after writing")
    a = ap.parse_args()

    pack = next((p for p in pp.PACKS if p.id == a.pack), None)
    if pack is None:
        raise SystemExit(f"unknown pack {a.pack!r}")
    work = os.path.abspath(a.work)
    if not os.path.isdir(os.path.join(work, "data")):
        raise SystemExit(f"{work} has no data/ directory -- wrong work tree?")

    prov = provenance(a.archive, pack)
    print(f"[{a.pack}] provenance from archive: {sum(p['files'] for p in prov)} files")

    pp.merge_wal(work)
    print(f"[{a.pack}] converting FTS4 -> FTS5")
    pp.convert_databases(work)
    pp.strip_sidecars(work)
    pp.enforce_single_global_index(work)

    os.makedirs(a.out, exist_ok=True)
    out_path = os.path.join(a.out, f"{pack.id}.zip")
    print(f"[{a.pack}] writing {out_path}")
    manifest = pp.write_pack(pack, work, out_path, prov)
    print(f"[{a.pack}] done: {manifest['install_bytes']/1e9:.2f} GB install, "
          f"{os.path.getsize(out_path)/1e9:.2f} GB download, {len(manifest['entries'])} files")
    pp.verify(out_path)
    if not a.keep:
        print(f"[{a.pack}] work tree kept at {work} (remove it yourself once the pack is verified)")


if __name__ == "__main__":
    main()
