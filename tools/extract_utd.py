#!/usr/bin/env python3
"""Extract UpToDate payloads from utdasset.sqlite into a plain, searchable DB.

`utdasset.sqlite` stores every topic and graphic as an AES-encrypted, gzipped
JSON blob keyed by row id. Nothing in it is readable without the client's
content password, and no Android build can ship that decryption. This tool does
the decryption once, on the build machine, and writes the same content as plain
columns:

  topics      id, title, specialty_id, subtype, updated_ms, html, outline_html,
              text, related_json, contributors_json, disclosure_id, format_version
  disclosures id, sha256, html
  graphics    id, title, type, html, image_b64, image_mime
  pages       id, label, file, html
  meta        key, value

Every value is a verbatim field of the decrypted JSON payload; `text` is the
only derived column (tags stripped from `html`) and exists for search and
preview. Rows whose payload fails to decrypt are reported and skipped, never
guessed.

`drugDisclosureHtml` is byte-identical on every topic (a 144 KB editorial-panel
footer, 3.2 GB in total), so it is interned once in `disclosures` and referenced
by `topics.disclosure_id`. Nothing is dropped: every topic still resolves to its
exact disclosure through the join.

Usage:
  python3 tools/extract_utd.py --asset data/uptodate/utdasset.sqlite \
      --thumbs data/uptodate/thumbs.db --out data/uptodate/topics.sqlite \
      --password '...' [--limit 50] [--verbose]
"""
from __future__ import annotations

import argparse
import base64
import datetime
import hashlib
import html as html_mod
import json
import os
import re
import shutil
import sqlite3
import struct
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
AES_SRC = os.path.join(HERE, "aesdec", "AesDec.java")
BUILD = os.path.join(HERE, "build")

SCRIPT_RE = re.compile(r"<(script|style)\b[^>]*>.*?</\1>", re.IGNORECASE | re.DOTALL)
TAG_RE = re.compile(r"<[^>]+>")
BLOCK_RE = re.compile(r"</(p|div|li|tr|h[1-6]|section|table|ul|ol)>", re.IGNORECASE)
SPACE_RE = re.compile(r"[ \t\r\f\v]+")
BLANK_RE = re.compile(r"\n{3,}")


def html_to_text(markup: str) -> str:
    """Mechanical HTML -> text for search. The HTML column stays authoritative."""
    if not markup:
        return ""
    s = SCRIPT_RE.sub(" ", markup)
    s = BLOCK_RE.sub("\n", s)
    s = TAG_RE.sub(" ", s)
    s = html_mod.unescape(s)
    s = SPACE_RE.sub(" ", s)
    s = "\n".join(line.strip() for line in s.splitlines())
    s = BLANK_RE.sub("\n\n", s)
    return s.strip()


class AesDec:
    """One long-lived JVM that decrypts framed records from stdin."""

    def __init__(self, password: str, java_dir: str | None = None):
        self.java_dir = java_dir or self._build()
        self.proc = subprocess.Popen(
            ["java", "-cp", self.java_dir, "AesDec", password],
            stdin=subprocess.PIPE, stdout=subprocess.PIPE,
        )

    @staticmethod
    def _build() -> str:
        out = os.path.join(BUILD, "aesdec")
        os.makedirs(out, exist_ok=True)
        cls = os.path.join(out, "AesDec.class")
        if not os.path.exists(cls) or os.path.getmtime(cls) < os.path.getmtime(AES_SRC):
            subprocess.run(["javac", "-d", out, AES_SRC], check=True)
        return out

    def decrypt(self, row_id, data: bytes) -> bytes:
        rid = str(row_id).encode()
        self.proc.stdin.write(struct.pack(">i", len(rid)) + rid + struct.pack(">i", len(data)) + data)
        self.proc.stdin.flush()
        head = self.proc.stdout.read(8)
        if len(head) < 8:
            raise RuntimeError("AesDec stopped unexpectedly")
        status, length = struct.unpack(">ii", head)
        payload = self.proc.stdout.read(length)
        if status != 0:
            raise RuntimeError(payload.decode("utf-8", "replace"))
        return payload

    def close(self):
        try:
            self.proc.stdin.close()
            self.proc.wait(timeout=10)
        except Exception:
            self.proc.kill()


def create_schema(con: sqlite3.Connection):
    con.executescript(
        """
        PRAGMA journal_mode=OFF;
        PRAGMA synchronous=OFF;
        CREATE TABLE topics (
            id INTEGER PRIMARY KEY,
            title TEXT NOT NULL,
            specialty_id TEXT,
            subtype TEXT,
            updated_ms INTEGER,
            html TEXT NOT NULL,
            outline_html TEXT,
            text TEXT NOT NULL,
            related_json TEXT,
            contributors_json TEXT,
            disclosure_id INTEGER REFERENCES disclosures(id),
            format_version INTEGER
        );
        CREATE TABLE disclosures (
            id INTEGER PRIMARY KEY,
            sha256 TEXT NOT NULL UNIQUE,
            html TEXT NOT NULL
        );
        CREATE TABLE graphics (
            id INTEGER PRIMARY KEY,
            title TEXT NOT NULL,
            type TEXT,
            html TEXT NOT NULL,
            image_b64 TEXT,
            image_mime TEXT
        );
        CREATE TABLE pages (
            id TEXT PRIMARY KEY,
            label TEXT,
            file TEXT,
            html TEXT NOT NULL
        );
        CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT);
        """
    )


def add_fts(con: sqlite3.Connection):
    """FTS5 over the extracted text. Named topics_fts/graphics_fts, never entries_fts:
    the single cross-source global index lives only in global_search.sqlite."""
    con.executescript(
        """
        CREATE VIRTUAL TABLE topics_fts USING fts5(
            title, text, content='topics', content_rowid='id',
            tokenize='unicode61 remove_diacritics 2', prefix='2 3 4'
        );
        CREATE VIRTUAL TABLE graphics_fts USING fts5(
            title, html, content='graphics', content_rowid='id',
            tokenize='unicode61 remove_diacritics 2', prefix='2 3 4'
        );
        INSERT INTO topics_fts(topics_fts) VALUES('rebuild');
        INSERT INTO graphics_fts(graphics_fts) VALUES('rebuild');
        """
    )


def extract_topics(con, asset_db, aes, verbose=False, limit=None) -> tuple[int, int]:
    src = sqlite3.connect(f"file:{asset_db}?mode=ro", uri=True)
    cur = src.execute("SELECT id, payload_format, payload FROM topic_asset ORDER BY id")
    ok = failed = 0
    batch = []
    disclosures: dict[str, int] = {}

    def disclosure_id(markup):
        """Intern the editorial-panel footer; identical bytes are stored once."""
        if not markup:
            return None
        digest = hashlib.sha256(markup.encode()).hexdigest()
        known = disclosures.get(digest)
        if known is not None:
            return known
        row = con.execute("SELECT id FROM disclosures WHERE sha256=?", (digest,)).fetchone()
        if row:
            disclosures[digest] = row[0]
            return row[0]
        cur2 = con.execute("INSERT INTO disclosures(sha256, html) VALUES (?,?)", (digest, markup))
        disclosures[digest] = cur2.lastrowid
        return cur2.lastrowid

    for rid, fmt, payload in cur:
        try:
            raw = aes.decrypt(rid, base64.b64decode(payload))
            doc = json.loads(raw)
        except Exception as e:
            failed += 1
            print(f"  ! topic {rid}: {e}", file=sys.stderr)
            continue
        info = doc.get("topicInfo") or {}
        body = doc.get("bodyHtml") or ""
        batch.append((
            int(rid), info.get("title") or "", str(info.get("specialtyId") or ""),
            info.get("subtype"), int(info.get("lastMajorUpdateMs") or 0),
            body, doc.get("outlineHtml") or "", html_to_text(body),
            json.dumps(doc.get("relatedTopics"), ensure_ascii=False) if doc.get("relatedTopics") else None,
            json.dumps(doc.get("contributors"), ensure_ascii=False) if doc.get("contributors") else None,
            disclosure_id(doc.get("drugDisclosureHtml")), doc.get("formatVersion"),
        ))
        ok += 1
        if len(batch) >= 200:
            con.executemany("INSERT INTO topics VALUES (?,?,?,?,?,?,?,?,?,?,?,?)", batch)
            con.commit()
            batch.clear()
        if limit and ok >= limit:
            break
    if batch:
        con.executemany("INSERT INTO topics VALUES (?,?,?,?,?,?,?,?,?,?,?,?)", batch)
        con.commit()
    src.close()
    return ok, failed


def extract_graphics(con, asset_db, thumbs_db, aes, limit=None) -> tuple[int, int]:
    thumbs = {}
    if thumbs_db and os.path.exists(thumbs_db):
        t = sqlite3.connect(f"file:{thumbs_db}?mode=ro", uri=True)
        thumbs = dict(t.execute("SELECT id, image FROM thumbs"))
        t.close()

    src = sqlite3.connect(f"file:{asset_db}?mode=ro", uri=True)
    cur = src.execute("SELECT id, payload FROM graphic_asset ORDER BY id")
    ok = failed = 0
    batch = []
    for rid, payload in cur:
        try:
            doc = json.loads(aes.decrypt(rid, base64.b64decode(payload)))
        except Exception as e:
            failed += 1
            print(f"  ! graphic {rid}: {e}", file=sys.stderr)
            continue
        info = doc.get("graphicInfo") or {}
        image = thumbs.get(rid)
        mime = None
        if image:
            # thumbs stores bare base64; sniff the JPEG/PNG magic after decoding the head.
            head = base64.b64decode(image[:16] + "=" * (-len(image[:16]) % 4))
            mime = "image/png" if head.startswith(b"\x89PNG") else "image/jpeg"
        batch.append((int(rid), info.get("title") or info.get("displayName") or "",
                      info.get("subtype"), doc.get("imageHtml") or "", image, mime))
        ok += 1
        if len(batch) >= 200:
            con.executemany("INSERT INTO graphics VALUES (?,?,?,?,?,?)", batch)
            con.commit()
            batch.clear()
        if limit and ok >= limit:
            break
    if batch:
        con.executemany("INSERT INTO graphics VALUES (?,?,?,?,?,?)", batch)
        con.commit()
    src.close()
    return ok, failed


def extract_pages(con, asset_db, aes) -> int:
    src = sqlite3.connect(f"file:{asset_db}?mode=ro", uri=True)
    cur = src.execute("SELECT id, payload FROM other_asset ORDER BY id")
    n = 0
    for rid, payload in cur:
        try:
            doc = json.loads(aes.decrypt(rid, base64.b64decode(payload)))
        except Exception as e:
            print(f"  ! page {rid}: {e}", file=sys.stderr)
            continue
        # other_asset rows are the static site index; keep the JSON verbatim.
        con.execute("INSERT INTO pages VALUES (?,?,?,?)", (str(rid), "Static pages", None, json.dumps(doc, ensure_ascii=False)))
        n += 1
    con.commit()
    src.close()
    return n


def dedupe_disclosures(db: str) -> None:
    """Split the repeated disclosure footer out of a topics.sqlite built before
    the split existed (crash recovery). Produces exactly the layout the normal
    build writes, so a resumed pack is identical to a fresh one."""
    con = sqlite3.connect(db)
    con.execute("PRAGMA journal_mode=OFF")
    con.execute("PRAGMA synchronous=OFF")
    cols = [r[1] for r in con.execute("PRAGMA table_info(topics)")]
    if "disclosure_html" not in cols:
        print("topics.sqlite already has disclosures split out")
        con.close()
        return
    con.execute(
        "CREATE TABLE IF NOT EXISTS disclosures ("
        " id INTEGER PRIMARY KEY, sha256 TEXT NOT NULL UNIQUE, html TEXT NOT NULL)"
    )
    if "disclosure_id" not in cols:
        con.execute("ALTER TABLE topics ADD COLUMN disclosure_id INTEGER REFERENCES disclosures(id)")
    seen: dict[str, int] = {}
    plan: dict[str, str] = {}
    n = 0
    for markup in con.execute("SELECT disclosure_html FROM topics"):
        n += 1
        value = markup[0]
        if not value:
            continue
        digest = hashlib.sha256(value.encode()).hexdigest()
        if digest not in seen:
            row = con.execute("SELECT id FROM disclosures WHERE sha256=?", (digest,)).fetchone()
            seen[digest] = row[0] if row else con.execute(
                "INSERT INTO disclosures(sha256, html) VALUES (?,?)", (digest, value)
            ).lastrowid
            plan[digest] = value
        if n % 5000 == 0:
            print(f"  scanned {n} topics")
    for digest, value in plan.items():
        cur = con.execute("UPDATE topics SET disclosure_id=? WHERE disclosure_html=?", (seen[digest], value))
        print(f"  linked {cur.rowcount} topics to disclosure {seen[digest]}")
    con.commit()
    con.execute("ALTER TABLE topics DROP COLUMN disclosure_html")
    con.commit()
    con.execute("VACUUM")
    con.close()
    print(f"{db}: {len(plan)} distinct disclosures, {n} topics")


def find_password():
    pw = os.environ.get("MEDOS_UTD_PASSWORD", "").strip()
    if pw: return pw
    here = os.path.dirname(os.path.abspath(__file__))
    for c in [os.path.join(os.path.dirname(here), "docs", "DECRYPTION-REFERENCE.txt"),
              os.path.join(here, "DECRYPTION-REFERENCE.txt"),
              "/root/.buddy/work/MedOS-qbank-decryption-reference.txt",
              "/sdcard/MedOs/MedOS-qbank-decryption-reference.txt"]:
        if os.path.isfile(c):
            m = re.search(r"Content pwd\s*:\s*(.+)", open(c, encoding="utf-8", errors="ignore").read())
            if m: return m.group(1).strip()
    return ""


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--asset", help="path to utdasset.sqlite")
    ap.add_argument("--thumbs", help="path to thumbs.db (graphic images)")
    ap.add_argument("--out", help="output topics.sqlite")
    ap.add_argument("--password", default=os.environ.get("MEDOS_UTD_PASSWORD"),
                    help="UpToDate content password (or MEDOS_UTD_PASSWORD)")
    ap.add_argument("--limit", type=int, help="stop after N topics (smoke test)")
    ap.add_argument("--dedupe-existing", metavar="TOPICS_SQLITE",
                    help="split the disclosure footer out of an existing DB, then exit")
    ap.add_argument("--verbose", action="store_true")
    a = ap.parse_args()
    if a.dedupe_existing:
        dedupe_disclosures(a.dedupe_existing)
        return
    if not a.asset or not a.out:
        ap.error("--asset and --out are required")
    if not a.password:
        a.password = find_password()
    if not a.password:
        ap.error("--password or MEDOS_UTD_PASSWORD is required (or place DECRYPTION-REFERENCE.txt in docs/)")

    if os.path.exists(a.out):
        os.remove(a.out)
    con = sqlite3.connect(a.out)
    create_schema(con)
    con.execute("INSERT INTO meta VALUES (?,?)", ("source", os.path.basename(a.asset)))
    con.execute("INSERT INTO meta VALUES (?,?)", ("extracted", datetime.date.today().isoformat()))
    con.execute("INSERT INTO meta VALUES (?,?)", ("format", "utd-json-v1"))
    con.commit()

    aes = AesDec(a.password)
    try:
        ok, failed = extract_topics(con, a.asset, aes, a.verbose, a.limit)
        print(f"topics: {ok} ok, {failed} failed")
        gok, gfailed = extract_graphics(con, a.asset, a.thumbs, aes, a.limit)
        print(f"graphics: {gok} ok, {gfailed} failed")
        pages = extract_pages(con, a.asset, aes)
        print(f"pages: {pages}")
    finally:
        aes.close()

    add_fts(con)
    con.execute("INSERT INTO meta VALUES (?,?)", ("topics", str(con.execute('SELECT count(*) FROM topics').fetchone()[0])))
    con.execute("INSERT INTO meta VALUES (?,?)", ("graphics", str(con.execute('SELECT count(*) FROM graphics').fetchone()[0])))
    con.execute("INSERT INTO meta VALUES (?,?)", ("disclosures", str(con.execute('SELECT count(*) FROM disclosures').fetchone()[0])))
    con.commit()
    con.execute("PRAGMA optimize")
    con.close()
    print(f"wrote {a.out} ({os.path.getsize(a.out)/1e6:.1f} MB)")


if __name__ == "__main__":
    main()
