#!/usr/bin/env python3
"""Build one distributable whole-data ZIP from the per-module v3 pack folder.

Every module stays an independent .zip inside the bundle (no merge, no recompression):
the phone installs one module .zip at a time, from the bundle or on its own. Metadata
(packs.json, checksums, coverage) is deflated; module archives are stored byte-for-byte
so their SHA-256 stays valid.

PDF/books packs are excluded by default (--skip lib-books) because they are large and
the reader for them is not part of the current phase.

Usage:
  python3 tools/build_all_bundle.py --packs-dir /root/.buddy/work/medos-packs-v2 \
      --out /root/.buddy/work/medos/MedOS-all-modules.zip
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import sys
import zipfile
from pathlib import Path

DEFAULT_SKIP = ("lib-books",)
STORED_SUFFIXES = (".zip",)


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as fh:
        for chunk in iter(lambda: fh.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def collect(packs_dir: Path, skip: set[str]) -> list[tuple[Path, str]]:
    index = json.loads((packs_dir / "packs.json").read_text(encoding="utf-8"))
    entries: list[tuple[Path, str]] = []
    for pack in index.get("packs", []):
        pid = pack.get("id", "")
        if pid in skip:
            continue
        rel = pack.get("zip", "")
        src = packs_dir / rel
        if not src.is_file():
            raise FileNotFoundError(f"pack {pid}: missing {src}")
        entries.append((src, rel))
    # Metadata last so readers can stream the bundle linearly.
    for name in ("packs.json", "SHA256SUMS.txt"):
        p = packs_dir / name
        if p.is_file():
            entries.append((p, name))
    cov = packs_dir / "coverage"
    if cov.is_dir():
        for p in sorted(cov.glob("*.json")):
            entries.append((p, f"coverage/{p.name}"))
    return entries


def build(packs_dir: Path, out: Path, skip: set[str]) -> None:
    entries = collect(packs_dir, skip)
    out.parent.mkdir(parents=True, exist_ok=True)
    part = out.with_suffix(out.suffix + ".part")
    if part.exists():
        part.unlink()
    total = sum(p.stat().st_size for p, _ in entries)
    done = 0
    stored = 0
    deflated = 0
    with zipfile.ZipFile(part, "w", allowZip64=True) as zf:
        for src, rel in entries:
            method = zipfile.ZIP_STORED if rel.lower().endswith(STORED_SUFFIXES) else zipfile.ZIP_DEFLATED
            zi = zipfile.ZipInfo(rel, date_time=(2026, 11, 22, 0, 0, 0))
            zi.compress_type = method
            zi.external_attr = 0o600 << 16
            with src.open("rb") as fh, zf.open(zi, "w", force_zip64=True) as dst:
                while True:
                    chunk = fh.read(4 * 1024 * 1024)
                    if not chunk:
                        break
                    dst.write(chunk)
            done += src.stat().st_size
            if method == zipfile.ZIP_STORED:
                stored += 1
            else:
                deflated += 1
            pct = (done * 100 / total) if total else 100
            print(f"[{pct:5.1f}%] {rel}", flush=True)
    os.replace(part, out)
    print(
        json.dumps(
            {
                "bundle": str(out),
                "bytes": out.stat().st_size,
                "source_bytes": total,
                "modules_stored": stored,
                "metadata_deflated": deflated,
                "skipped": sorted(skip),
                "sha256": sha256_file(out),
            },
            indent=2,
        ),
        flush=True,
    )


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--packs-dir", type=Path, default=Path("/root/.buddy/work/medos-packs-v2"))
    ap.add_argument("--out", type=Path, default=Path("/root/.buddy/work/medos/MedOS-all-modules.zip"))
    ap.add_argument("--skip", default=",".join(DEFAULT_SKIP), help="comma-separated pack ids")
    args = ap.parse_args()
    skip = {s.strip() for s in args.skip.split(",") if s.strip()}
    build(args.packs_dir, args.out, skip)
    return 0


if __name__ == "__main__":
    sys.exit(main())
