#!/usr/bin/env python3
"""Decrypt AMBOSS `Docs.doc` payloads in place.

Each `Docs.doc` value is a base64 AES blob (same layer as UpToDate assets). The
Android client decrypts it at runtime with a key it does not ship in readable
form. This build-time tool replaces every blob with its verbatim HTML, so the
pack contains normal text that any reader can index.

Every other table (TOC, Search, images) is left untouched; `convert_fts.py`
handles the FTS4 -> FTS5 rewrite afterwards.

Usage:
  python3 tools/extract_amboss.py --db amboss-2025.db --password '...' [--limit 20]
"""
from __future__ import annotations

import argparse
import base64
import os
import sqlite3
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from extract_utd import AesDec  # noqa: E402


def find_password():
    pw = os.environ.get("MEDOS_UTD_PASSWORD", "").strip()
    if pw: return pw
    here = os.path.dirname(os.path.abspath(__file__))
    for c in [os.path.join(os.path.dirname(here),"docs","DECRYPTION-REFERENCE.txt"),
              os.path.join(here,"DECRYPTION-REFERENCE.txt"),
              "/root/.buddy/work/MedOS-qbank-decryption-reference.txt",
              "/sdcard/MedOs/MedOS-qbank-decryption-reference.txt"]:
        if os.path.isfile(c):
            import re
            m=re.search(r"Content pwd\s*:\s*(.+)", open(c,encoding='utf-8',errors='ignore').read())
            if m: return m.group(1).strip()
    return ""


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--db", required=True)
    ap.add_argument("--password", default=os.environ.get("MEDOS_UTD_PASSWORD"))
    ap.add_argument("--limit", type=int)
    a = ap.parse_args()
    if not a.password:
        a.password = find_password()
    if not a.password:
        ap.error("--password or MEDOS_UTD_PASSWORD is required (or place DECRYPTION-REFERENCE.txt in docs/)")

    con = sqlite3.connect(a.db)
    rows = con.execute("SELECT id, doc FROM Docs ORDER BY id").fetchall()
    print(f"docs: {len(rows)}")
    aes = AesDec(a.password)
    done = failed = 0
    try:
        for rid, doc in rows:
            raw = doc.encode() if isinstance(doc, str) else doc
            try:
                html = aes.decrypt(rid, base64.b64decode(raw))
                text = html.decode("utf-8")
            except Exception as e:
                failed += 1
                print(f"  ! doc {rid}: {e}", file=sys.stderr)
                continue
            con.execute("UPDATE Docs SET doc=? WHERE id=?", (text, rid))
            done += 1
            if done % 200 == 0:
                con.commit()
                print(f"  {done}/{len(rows)}")
            if a.limit and done >= a.limit:
                break
    finally:
        aes.close()
    con.commit()
    con.close()
    print(f"decrypted {done}, failed {failed}")

    if not a.limit:
        # Reclaim the pages the encrypted blobs used.
        con = sqlite3.connect(a.db)
        con.execute("VACUUM")
        con.close()
        print(f"vacuumed, {os.path.getsize(a.db)/1e6:.0f} MB")


if __name__ == "__main__":
    main()
