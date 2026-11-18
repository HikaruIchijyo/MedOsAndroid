#!/usr/bin/env python3
"""Build MedOS content packs from the encrypted desktop archive.

The shipped app carries no medical data. Each pack is a plain `.zip` that the
app can import, verify and delete independently:

    <pack>.zip
      manifest.json          schema v2: per-entry SHA256, size, source, tables
      data/...               verbatim files, archive-relative paths

This tool never invents content. It

  1. decrypts the selected archive entries with the recovered archive-wide
     ZipCrypto keys (build machine only; no key or password ships),
  2. rewrites FTS4 tables to FTS5 and drops spellfix1 (`convert_fts.py`),
  3. extracts the AES payload tables into plain columns where a pack needs it
     (`extract_utd.py`, `amboss_docs`),
  4. writes the pack zip with a manifest that hashes every entry.

Usage:
  python3 tools/prepare_packs.py --list
  python3 tools/prepare_packs.py --archive ARCHIVE.zip --out DIR --pack sanford
  python3 tools/prepare_packs.py --archive ARCHIVE.zip --out DIR --pack all --password '...'
  python3 tools/prepare_packs.py --verify DIR/sanford.zip
"""
from __future__ import annotations

import argparse
import datetime
import hashlib
import json
import os
import re
import shutil
import sqlite3
import subprocess
import sys
import tempfile
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import convert_fts as cvt  # noqa: E402

BUILD = os.path.join(HERE, "build")
ZIPDEC_SRC = os.path.join(HERE, "zipdec", "ZipDec.java")
# The three ZipCrypto passwords of the source archive are NOT in this file: it is a public
# repository. They come from the environment (MEDOS_ARCHIVE_KEYS="k1 k2 k3") or from
# tools/.archive_keys, which is gitignored. Only the decrypt step needs them, so --list and
# --verify keep working without them.
ARCHIVE_KEYS_FILE = os.path.join(HERE, ".archive_keys")
ARCHIVE_ROOT = "MedOS/"
MANIFEST = "manifest.json"
SCHEMA_VERSION = 2
VERSION = datetime.date.today().strftime("%Y.%m.%d")

# Media that is already compressed: storing it keeps the pack build fast and the
# size identical. Everything else is deflated.
STORE_EXT = {
    ".pdf", ".epub", ".jpg", ".jpeg", ".png", ".webp", ".gif", ".bmp", ".ico",
    ".mp3", ".m4a", ".ogg", ".wav", ".mp4", ".webm", ".glb", ".gltf", ".zip",
    ".7z", ".gz", ".woff", ".woff2", ".ttf", ".otf", ".eot",
}


class Pack:
    def __init__(self, id, title, summary, source, licence, includes,
                 excludes=(), payload=None, core=False):
        self.id = id
        self.title = title
        self.summary = summary
        self.source = source
        self.licence = licence
        self.includes = includes
        self.excludes = excludes
        # payload: "utd" | "amboss" | None — extra extraction step before FTS.
        self.payload = payload
        self.core = core


PACKS = [
    Pack("uptodate", "UpToDate", "22,406 topics, outlines, graphics, TOC, quick-find, pathways and differentials",
         "UpToDate (Wolters Kluwer)", "proprietary-subscription",
         ["data/uptodate/", "data/utdpathways/", "data/uptodate ddx/"], payload="utd", core=True),
    Pack("amboss", "AMBOSS reference", "6,930 documents, images, TOC and search index",
         "AMBOSS", "proprietary-subscription", ["data/amboss/"], payload="amboss", core=True),
    Pack("amboss-qbank", "AMBOSS Q-Bank", "Step 1, Step 2 CK, Step 3 and ABIM banks with explanations",
         "AMBOSS", "proprietary-subscription",
         ["data/Amboss - USMLE Step 12025/", "data/Amboss - USMLE Step 2 CK2025/",
          "data/Amboss - USMLE Step 32025/", "data/Amboss - Internal Medicine (ABIM)2025/"], core=True),
    Pack("uworld-step1", "UWorld Step 1", "Step 1 bank, explanations and the Step 1 library with images",
         "UWorld", "proprietary-subscription",
         ["data/uworld/STEP-1-2026-march/", "data/uworldstep1library-March-2026/"], core=True),
    Pack("uworld-step2", "UWorld Step 2 CK", "Step 2 CK bank, explanations and images",
         "UWorld", "proprietary-subscription", ["data/uworld/STEP2-2026-march/"], core=True),
    Pack("uworld-step3", "UWorld Step 3", "Step 3 bank, explanations and images",
         "UWorld", "proprietary-subscription", ["data/uworld/STEP3-2026-march/"], core=True),
    Pack("uworld-internal", "UWorld Internal Medicine", "Internal medicine bank with explanations",
         "UWorld", "proprietary-subscription", ["data/INTERNAL-2026-march/"], core=True),
    Pack("nbme", "NBME self-assessments", "33 NBME exams: Step 1, Step 2, Step 3 and subject shelves",
         "NBME", "proprietary-subscription", ["data/Assesment/"], core=True),
    Pack("mehlman", "Mehlman Medical", "Seven books with questions, explanations and media",
         "Mehlman Medical", "proprietary-subscription", ["data/mehlman-"], core=True),
    Pack("boardvitals", "BoardVitals", "1,890 questions with explanations",
         "BoardVitals", "proprietary-subscription", ["data/boardvitals-15-2025/"], core=True),
    Pack("mksap19", "MKSAP 19", "MKSAP 19 text and 1,870 questions",
         "ACP MKSAP 19", "proprietary-subscription", ["data/mksap19part2db/"], core=True),
    Pack("lexi", "Lexicomp", "Trissels, Clincons, Martindale, DrugRef, interactions, e-TG, patch notes and calculators",
         "Lexicomp (Wolters Kluwer)", "proprietary-subscription",
         ["data/Lexi/", "app/public/cliniccons/", "app/public/cliniccons_disease_database.json"], core=True),
    Pack("sanford", "Sanford Guide", "Antimicrobial therapy topics, search and disease reference",
         "Sanford Guide", "proprietary-subscription", ["data/sanfordguide/"], core=True),
    Pack("drug-core", "Drug reference", "Structured drug monographs, interactions and openFDA labels",
         "MedOS drug reference + openFDA", "mixed",
         ["data/drug_reference.sqlite", "data/openfda_labels.sqlite"], core=True),
    Pack("rxnorm", "RxNorm", "Full RxNorm concepts, relations, attributes and brand maps",
         "NLM RxNorm", "public-domain", ["data/rxnorm.sqlite"], core=True),
    Pack("umls", "UMLS", "Full UMLS metathesaurus: concepts, terms, relations, codes and definitions",
         "NLM UMLS", "umls-licence", ["data/umls.sqlite"]),
    Pack("umls-lite", "UMLS lite", "Smaller UMLS subset for devices that cannot take the full 4.5 GB",
         "NLM UMLS", "umls-licence", ["data/umls_lite.sqlite"], core=True),
    Pack("indexes", "Indexes and lookup", "Global search, book chapters, entities, First Aid, glossary and concept graph",
         "MedOS indexes", "mixed",
         ["data/global_search.sqlite", "data/book_chapter_index.sqlite", "data/reference_lookup.sqlite",
          "data/reference_entities.sqlite", "data/firstaid_index.sqlite", "data/glossary.db",
          "data/concept_links.sqlite", "data/content_concepts.sqlite", "data/paragraph_concepts.sqlite",
          "data/cliniccons_disease_reference.sqlite",
          "app/backend/utd_graphic_index.sqlite3", "app/backend/qbank_visual_index_",
          "app/backend/library_index.sqlite3"], core=True),
    Pack("acls", "ACLS and BLS", "AHA 2025 provider manuals and the resuscitation image set",
         "American Heart Association", "proprietary-subscription", ["data/acls/"], core=True),
    Pack("ao", "AO fracture classification", "AO/OTA fracture classification data and images",
         "AO Foundation", "proprietary", ["data/ao/"], core=True),
    Pack("books", "Books", "163 textbooks (PDF) with covers and thumbnails",
         "Various publishers", "proprietary-subscription", ["data/books/"]),
    Pack("anki", "Anki deck", "The bundled Anki collection and its 73k media files",
         "Bundled Anki collection", "mixed", ["data/anki/"]),
    Pack("anatomy", "3D anatomy models", "Interactive GLB models and anatomy definitions",
         "MedOS anatomy", "mixed", ["app/public/models/", "app/public/anatomy_defs.json"], core=True),
]

BY_ID = {p.id: p for p in PACKS}


# ───────────────────────── helpers ─────────────────────────

def sha256_file(path: str) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def zipdec_dir() -> str:
    out = os.path.join(BUILD, "zipdec")
    os.makedirs(out, exist_ok=True)
    cls = os.path.join(out, "ZipDec.class")
    if not os.path.exists(cls) or os.path.getmtime(cls) < os.path.getmtime(ZIPDEC_SRC):
        subprocess.run(["javac", "-d", out, ZIPDEC_SRC], check=True)
    return out


def select_entries(zf: zipfile.ZipFile, pack: Pack):
    out = []
    for info in zf.infolist():
        if info.is_dir() or not info.filename.startswith(ARCHIVE_ROOT):
            continue
        rel = info.filename[len(ARCHIVE_ROOT):]
        if not any(rel == inc or rel.startswith(inc) for inc in pack.includes):
            continue
        if any(ex in rel for ex in pack.excludes):
            continue
        out.append((info, rel))
    out.sort(key=lambda t: t[1])
    return out


def archive_keys() -> tuple:
    raw = os.environ.get("MEDOS_ARCHIVE_KEYS", "").strip()
    if not raw and os.path.exists(ARCHIVE_KEYS_FILE):
        with open(ARCHIVE_KEYS_FILE, encoding="utf-8") as f:
            raw = f.read().strip()
    keys = tuple(raw.split())
    if not keys:
        raise SystemExit(
            "No archive keys. Set MEDOS_ARCHIVE_KEYS=\"k1 k2 k3\" or write them to "
            "tools/.archive_keys (gitignored). The source archive is ZipCrypto encrypted with "
            "three passwords; without them nothing can be extracted."
        )
    return keys


def extract_entries(archive: str, entries, work: str) -> int:
    list_path = os.path.join(work, "_entries.tsv")
    with open(list_path, "w", encoding="utf-8") as f:
        for info, rel in entries:
            f.write(f"{info.header_offset}\t{info.compress_type}\t{info.compress_size}\t"
                    f"{info.file_size}\t{info.CRC:08x}\t{ARCHIVE_ROOT}{rel}\n")
    cp = zipdec_dir()
    res = subprocess.run(
        ["java", "-cp", cp, "ZipDec", archive, *archive_keys(), work, list_path],
        capture_output=True, text=True,
    )
    if res.returncode != 0:
        raise SystemExit(f"ZipDec failed: {res.stderr.strip()[:800]}")
    failures = [line for line in res.stdout.splitlines() if line.startswith("FAIL")]
    if failures:
        raise SystemExit("decryption failed for:\n  " + "\n  ".join(failures[:20]))
    return sum(1 for line in res.stdout.splitlines() if line.startswith("OK"))


def flatten_root(work: str):
    """ZipDec preserves the archive path (MedOS/data/...). Packs are rooted at the
    archive's own root, so move MedOS/* up one level."""
    root = os.path.join(work, ARCHIVE_ROOT.rstrip("/"))
    if not os.path.isdir(root):
        return
    for name in os.listdir(root):
        shutil.move(os.path.join(root, name), os.path.join(work, name))
    os.rmdir(root)


def db_files(root: str):
    for base, _dirs, files in os.walk(root):
        for f in sorted(files):
            if f.lower().endswith((".db", ".sqlite", ".sqlite3")):
                yield os.path.join(base, f)


def merge_wal(root: str):
    """Fold any -wal sidecar into its database, then drop the transient files.

    The archive was captured while the desktop app was running, so a few DBs ship
    a -wal/-shm pair. Dropping them would lose the last transactions; shipping
    them would make the import look corrupt. Checkpointing keeps the data and
    leaves one clean file.
    """
    for base, _dirs, files in os.walk(root):
        for name in list(files):
            if not name.endswith("-wal"):
                continue
            db = os.path.join(base, name[:-4])
            if not os.path.exists(db):
                continue
            try:
                con = sqlite3.connect(db)
                con.execute("PRAGMA wal_checkpoint(TRUNCATE)")
                con.close()
            except sqlite3.Error as e:
                raise SystemExit(f"cannot checkpoint {db}: {e}")
    # Leave every DB in rollback-journal mode: a WAL-mode file makes any later
    # read-only open recreate -shm/-wal, which must never end up in a pack.
    for path in db_files(root):
        try:
            con = sqlite3.connect(path)
            con.execute("PRAGMA journal_mode=DELETE")
            con.close()
        except sqlite3.Error:
            pass
    strip_sidecars(root)


def strip_sidecars(root: str):
    """Delete transient SQLite files. Opening a WAL-mode DB read-only recreates an
    empty -shm/-wal pair, so this also runs after the FTS conversion."""
    for base, _dirs, files in os.walk(root):
        for name in files:
            if name.endswith(("-wal", "-shm", "-journal")):
                os.remove(os.path.join(base, name))


def convert_databases(root: str):
    """FTS4 -> FTS5, spellfix1 dropped, in place. Never touches global_search's rule."""
    for path in db_files(root):
        con = sqlite3.connect(f"file:{path}?mode=ro", uri=True)
        fts4, spell = cvt.find_virtual(con)
        con.close()
        if not fts4 and not spell:
            continue
        tmp = path + ".fts5"
        cvt.convert(path, tmp)
        os.replace(tmp, path)


def enforce_single_global_index(root: str):
    owners = []
    for path in db_files(root):
        try:
            con = sqlite3.connect(f"file:{path}?mode=ro", uri=True)
            n = con.execute("SELECT count(*) FROM sqlite_master WHERE lower(name)='entries_fts'").fetchone()[0]
            con.close()
        except sqlite3.Error:
            continue
        if n:
            owners.append(os.path.relpath(path, root))
    if owners and owners != ["data/global_search.sqlite"]:
        raise SystemExit(f"ERROR: entries_fts must only live in data/global_search.sqlite, found {owners}")


def table_counts(root: str) -> dict:
    counts = {}
    for path in db_files(root):
        rel = os.path.relpath(path, root)
        try:
            con = sqlite3.connect(f"file:{path}?mode=ro", uri=True)
            rows = []
            for (name,) in con.execute(
                "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' ORDER BY name"
            ):
                try:
                    n = con.execute(f'SELECT count(*) FROM "{name}"').fetchone()[0]
                except sqlite3.Error:
                    n = None
                rows.append({"name": name, "rows": n})
            con.close()
            counts[rel] = rows
        except sqlite3.Error:
            counts[rel] = []
    return counts


# ───────────────────────── payload transforms ─────────────────────────

def payload_utd(work: str, password: str):
    asset = os.path.join(work, "data/uptodate/utdasset.sqlite")
    if not os.path.exists(asset):
        raise SystemExit("uptodate pack is missing data/uptodate/utdasset.sqlite")
    thumbs = os.path.join(work, "data/uptodate/thumbs.db")
    out = os.path.join(work, "data/uptodate/topics.sqlite")
    subprocess.run(
        [sys.executable, os.path.join(HERE, "extract_utd.py"),
         "--asset", asset, "--thumbs", thumbs, "--out", out, "--password", password],
        check=True,
    )
    # The encrypted payload table is fully represented by topics.sqlite.
    os.remove(asset)
    for side in (asset + "-wal", asset + "-shm"):
        if os.path.exists(side):
            os.remove(side)


def payload_amboss(work: str, password: str):
    db = os.path.join(work, "data/amboss/amboss-2025.db")
    if not os.path.exists(db):
        raise SystemExit("amboss pack is missing data/amboss/amboss-2025.db")
    subprocess.run(
        [sys.executable, os.path.join(HERE, "extract_amboss.py"), "--db", db, "--password", password],
        check=True,
    )


# ───────────────────────── zip writing ─────────────────────────

def write_pack(pack: Pack, work: str, out_path: str, provenance) -> dict:
    strip_sidecars(work)
    entries = []
    total = 0
    files = []
    for base, _dirs, names in os.walk(work):
        for name in names:
            full = os.path.join(base, name)
            rel = os.path.relpath(full, work).replace(os.sep, "/")
            if rel == "_entries.tsv" or rel == MANIFEST:
                continue
            files.append((rel, full))
    files.sort()

    tmp = out_path + ".part"
    with zipfile.ZipFile(tmp, "w", allowZip64=True) as zf:
        for rel, full in files:
            ext = os.path.splitext(rel)[1].lower()
            method = zipfile.ZIP_STORED if ext in STORE_EXT else zipfile.ZIP_DEFLATED
            info = zipfile.ZipInfo(rel, date_time=(2026, 1, 1, 0, 0, 0))
            info.compress_type = method
            info.external_attr = 0o644 << 16
            digest = hashlib.sha256()
            size = 0
            with open(full, "rb") as src, zf.open(info, "w", force_zip64=True) as dst:
                while True:
                    chunk = src.read(1 << 20)
                    if not chunk:
                        break
                    digest.update(chunk)
                    size += len(chunk)
                    dst.write(chunk)
            entries.append({
                "path": rel, "bytes": size, "sha256": digest.hexdigest(),
                "method": "store" if method == zipfile.ZIP_STORED else "deflate",
            })
            total += size

        manifest = {
            "schema_version": SCHEMA_VERSION,
            "id": pack.id,
            "title": pack.title,
            "summary": pack.summary,
            "source": pack.source,
            "licence": pack.licence,
            "version": VERSION,
            "generated": datetime.date.today().isoformat(),
            "install_bytes": total,
            "entries": entries,
            "tables": table_counts(work),
            "provenance": provenance,
        }
        zf.writestr(MANIFEST, json.dumps(manifest, indent=1, ensure_ascii=False))

    os.replace(tmp, out_path)
    with open(os.path.splitext(out_path)[0] + ".manifest.json", "w") as f:
        json.dump(manifest, f, indent=1, ensure_ascii=False)
    return manifest


def build(archive: str, out_dir: str, pack: Pack, password: str | None, keep: bool) -> dict:
    os.makedirs(out_dir, exist_ok=True)
    work = tempfile.mkdtemp(prefix=f"medos-{pack.id}-", dir=os.path.join(BUILD, "work"))
    try:
        with zipfile.ZipFile(archive) as zf:
            entries = select_entries(zf, pack)
        if not entries:
            raise SystemExit(f"pack {pack.id}: no matching entries in the archive")
        print(f"[{pack.id}] extracting {len(entries)} entries ({sum(i.file_size for i, _ in entries)/1e6:.0f} MB)")
        n = extract_entries(archive, entries, work)
        print(f"[{pack.id}] decrypted {n} entries")
        flatten_root(work)

        if pack.payload == "utd":
            if not password:
                raise SystemExit("uptodate needs --password or MEDOS_UTD_PASSWORD")
            print(f"[{pack.id}] extracting UpToDate payloads")
            payload_utd(work, password)
        elif pack.payload == "amboss":
            if not password:
                raise SystemExit("amboss needs --password or MEDOS_UTD_PASSWORD")
            print(f"[{pack.id}] decrypting AMBOSS documents")
            payload_amboss(work, password)

        merge_wal(work)
        print(f"[{pack.id}] converting FTS4 -> FTS5")
        convert_databases(work)
        strip_sidecars(work)
        enforce_single_global_index(work)

        provenance = []
        for inc in pack.includes:
            matched = [(i, rel) for i, rel in entries if rel == inc or rel.startswith(inc)]
            provenance.append({
                "source": ARCHIVE_ROOT + inc,
                "files": len(matched),
                "bytes": sum(i.file_size for i, _rel in matched),
            })

        out_path = os.path.join(out_dir, f"{pack.id}.zip")
        print(f"[{pack.id}] writing {out_path}")
        manifest = write_pack(pack, work, out_path, provenance)
        print(f"[{pack.id}] done: {manifest['install_bytes']/1e9:.2f} GB install, "
              f"{os.path.getsize(out_path)/1e9:.2f} GB download, {len(manifest['entries'])} files")
        return manifest
    finally:
        if keep:
            print(f"[{pack.id}] work kept at {work}")
        else:
            shutil.rmtree(work, ignore_errors=True)


def verify(path: str):
    with zipfile.ZipFile(path) as zf:
        manifest = json.loads(zf.read(MANIFEST))
        if manifest.get("schema_version") != SCHEMA_VERSION:
            raise SystemExit(f"{path}: schema {manifest.get('schema_version')} != {SCHEMA_VERSION}")
        listed = {e["path"] for e in manifest["entries"]}
        actual = {i.filename for i in zf.infolist() if i.filename != MANIFEST}
        if listed != actual:
            raise SystemExit(f"{path}: manifest/file mismatch (+{sorted(actual-listed)[:3]}, -{sorted(listed-actual)[:3]})")
        for e in manifest["entries"]:
            h = hashlib.sha256()
            with zf.open(e["path"]) as f:
                for chunk in iter(lambda: f.read(1 << 20), b""):
                    h.update(chunk)
            if h.hexdigest() != e["sha256"]:
                raise SystemExit(f"{path}: sha256 mismatch for {e['path']}")
    print(f"OK {path}: {len(manifest['entries'])} files, {manifest['install_bytes']/1e9:.2f} GB, all hashes match")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--archive", help="path to medos-universal-desktop.zip")
    ap.add_argument("--out", help="output directory for pack zips")
    ap.add_argument("--pack", action="append", help="pack id (repeatable) or 'all' / 'core'")
    ap.add_argument("--password", default=os.environ.get("MEDOS_UTD_PASSWORD"),
                    help="UpToDate/AMBOSS content password (or MEDOS_UTD_PASSWORD)")
    ap.add_argument("--list", action="store_true", help="print the pack catalogue")
    ap.add_argument("--verify", metavar="ZIP", help="verify an existing pack zip")
    ap.add_argument("--keep-work", action="store_true", help="keep the decrypted work tree")
    a = ap.parse_args()

    if a.list:
        for p in PACKS:
            print(f"{p.id:18} {'core ' if p.core else '     '} {p.title}")
            print(f"{'':24}{p.summary}")
        return
    if a.verify:
        verify(a.verify)
        return
    if not a.archive or not a.out or not a.pack:
        ap.error("--archive, --out and --pack are required (or use --list / --verify)")

    os.makedirs(os.path.join(BUILD, "work"), exist_ok=True)
    if "all" in a.pack:
        selected = PACKS
    elif "core" in a.pack:
        selected = [p for p in PACKS if p.core]
    else:
        selected = [BY_ID[i] for i in a.pack]

    for p in selected:
        build(a.archive, a.out, p, a.password, a.keep_work)


if __name__ == "__main__":
    main()
