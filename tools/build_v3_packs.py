#!/usr/bin/env python3
"""Build MedOS v3 .zip modules from the encrypted universal desktop archive.

Phase 0 focus: Q-bank packs. The builder is generic enough to extend for other
content types in later phases.

Usage:
  python3 tools/build_v3_packs.py --list
  python3 tools/build_v3_packs.py --archive /path/medos-universal-desktop.zip --out /path/medos-packs-v2 --only qbank-uworld-step1
  python3 tools/build_v3_packs.py --archive /path/medos-universal-desktop.zip --out /path/medos-packs-v2 --group qbanks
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
from dataclasses import dataclass, field

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
ZIPDEC_SRC = os.path.join(HERE, "zipdec", "ZipDec.java")
BUILD = os.path.join(HERE, "build")
ARCHIVE_KEYS_FILE = os.path.join(HERE, ".archive_keys")
SCHEMA = "medos.resource.v3"
SCHEMA_VERSION = 3
VERSION = datetime.date.today().strftime("%Y.%m.%d")
TODAY = datetime.date.today().isoformat()

# Smart compression: max deflate for text/db, stored for already-compressed media.
STORE_EXT = {
    ".jpg", ".jpeg", ".png", ".webp", ".gif", ".avif", ".bmp", ".ico",
    ".mp3", ".m4a", ".ogg", ".wav", ".mp4", ".webm", ".mkv",
    ".pdf", ".epub", ".glb", ".gltf",
    ".zip", ".7z", ".gz", ".bz2", ".xz", ".rar",
    ".woff", ".woff2", ".ttf", ".otf", ".eot",
}
DEFLATE_EXT = {
    ".db", ".sqlite", ".sqlite3", ".json", ".xml", ".html", ".htm", ".css", ".js",
    ".txt", ".md", ".csv", ".tsv", ".svg", ".yaml", ".yml", ".log", ".vtt", ".srt",
}

# Junk never included in packs.
JUNK_NAMES = {".ds_store", "thumbs.db", "desktop.ini"}
JUNK_SUFFIXES = (".tmp", ".temp", ".bak", ".swp")


@dataclass
class PackDef:
    id: str
    type: str
    title: str
    vendor: str
    description: str
    license: str
    capabilities: list[str]
    # source prefixes or exact files inside the archive (after stripping leading MedOS/)
    includes: list[str]
    excludes: list[str] = field(default_factory=list)
    group: str = "qbanks"
    icon_hint: str = ""  # relative path suffix to prefer as icon
    payload: str = ""    # optional: "utd" | "amboss"


PACKS: list[PackDef] = [
    # --- Q-Banks (independent ZIPs; UI groups them as one Q-Banks module) ---
    PackDef("qbank-amboss-step1", "qbank", "AMBOSS Step 1", "AMBOSS",
            "AMBOSS USMLE Step 1 Q-Bank with media.", "proprietary-subscription", ["qbank"],
            ["data/Amboss - USMLE Step 12025/"], icon_hint="amboss.png"),
    PackDef("qbank-amboss-step2ck", "qbank", "AMBOSS Step 2 CK", "AMBOSS",
            "AMBOSS USMLE Step 2 CK Q-Bank with media.", "proprietary-subscription", ["qbank"],
            ["data/Amboss - USMLE Step 2 CK2025/"], icon_hint="amboss.png"),
    PackDef("qbank-amboss-step3", "qbank", "AMBOSS Step 3", "AMBOSS",
            "AMBOSS USMLE Step 3 Q-Bank with media.", "proprietary-subscription", ["qbank"],
            ["data/Amboss - USMLE Step 32025/"], icon_hint="amboss.png"),
    PackDef("qbank-amboss-abim", "qbank", "AMBOSS ABIM", "AMBOSS",
            "AMBOSS Internal Medicine (ABIM) Q-Bank with media.", "proprietary-subscription", ["qbank"],
            ["data/Amboss - Internal Medicine (ABIM)2025/"], icon_hint="amboss.png"),
    PackDef("qbank-uworld-step1", "qbank", "UWorld Step 1", "UWorld",
            "UWorld Step 1 Q-Bank with media.", "proprietary-subscription", ["qbank"],
            ["data/uworld/STEP-1-2026-march/"], icon_hint="uworld.png"),
    PackDef("qbank-uworld-step2", "qbank", "UWorld Step 2 CK", "UWorld",
            "UWorld Step 2 CK Q-Bank with media.", "proprietary-subscription", ["qbank"],
            ["data/uworld/STEP2-2026-march/"], icon_hint="uworld.png"),
    PackDef("qbank-uworld-step3", "qbank", "UWorld Step 3", "UWorld",
            "UWorld Step 3 Q-Bank with media.", "proprietary-subscription", ["qbank"],
            ["data/uworld/STEP3-2026-march/"], icon_hint="uworld.png"),
    PackDef("qbank-uworld-internal", "qbank", "UWorld Internal Medicine", "UWorld",
            "UWorld Internal Medicine Q-Bank with media.", "proprietary-subscription", ["qbank"],
            ["data/INTERNAL-2026-march/"], icon_hint="uworld.png"),
    PackDef("qbank-nbme", "qbank", "NBME Assessments", "NBME",
            "NBME self-assessment exams with included assets.", "proprietary-subscription", ["qbank"],
            ["data/Assesment/"]),
    PackDef("qbank-mksap19", "qbank", "MKSAP 19", "ACP",
            "MKSAP 19 Q-Bank and included assets.", "proprietary-subscription", ["qbank"],
            ["data/mksap19part2db/"]),
    PackDef("qbank-mehlman-3", "qbank", "Mehlman 3", "Mehlman Medical",
            "Mehlman Medical resource 3 with media.", "proprietary-subscription", ["qbank"],
            ["data/mehlman-3-2025/"]),
    PackDef("qbank-mehlman-4", "qbank", "Mehlman 4", "Mehlman Medical",
            "Mehlman Medical resource 4 with media.", "proprietary-subscription", ["qbank"],
            ["data/mehlman-4-2025/"]),
    PackDef("qbank-mehlman-5", "qbank", "Mehlman 5", "Mehlman Medical",
            "Mehlman Medical resource 5 with media.", "proprietary-subscription", ["qbank"],
            ["data/mehlman-5-2025/"]),
    PackDef("qbank-mehlman-6", "qbank", "Mehlman 6", "Mehlman Medical",
            "Mehlman Medical resource 6 with media.", "proprietary-subscription", ["qbank"],
            ["data/mehlman-6-2025/"]),
    PackDef("qbank-mehlman-7", "qbank", "Mehlman 7", "Mehlman Medical",
            "Mehlman Medical resource 7 with media.", "proprietary-subscription", ["qbank"],
            ["data/mehlman-7-2025/"]),
    PackDef("qbank-mehlman-8", "qbank", "Mehlman 8", "Mehlman Medical",
            "Mehlman Medical resource 8 with media.", "proprietary-subscription", ["qbank"],
            ["data/mehlman-8-2025/"]),
    PackDef("qbank-mehlman-10", "qbank", "Mehlman 10", "Mehlman Medical",
            "Mehlman Medical resource 10 with media.", "proprietary-subscription", ["qbank"],
            ["data/mehlman-10-2025/"]),
    PackDef("qbank-boardvitals", "qbank", "BoardVitals", "BoardVitals",
            "BoardVitals Q-Bank with media.", "proprietary-subscription", ["qbank"],
            ["data/boardvitals-15-2025/"]),

    # --- Libraries / Articles ---
    PackDef("lib-amboss", "article", "AMBOSS Library", "AMBOSS",
            "AMBOSS medical knowledge library.", "proprietary-subscription", ["article"],
            ["data/amboss/"], group="library", payload="amboss"),
    PackDef("lib-uworld-step1", "article", "UWorld Step 1 Library", "UWorld",
            "UWorld Step 1 medical library.", "proprietary-subscription", ["article"],
            ["data/uworldstep1library-March-2026/"], group="library"),

    # --- UpToDate ---
    PackDef("ref-uptodate", "uptodate", "UpToDate", "UpToDate",
            "UpToDate clinical reference with topics, search, and graphics.", "proprietary-subscription", ["uptodate"],
            ["data/uptodate/"], group="refs", payload="utd"),
    PackDef("ref-uptodate-ddx", "uptodate-ddx", "UpToDate DDX", "UpToDate",
            "UpToDate differential diagnosis tables.", "proprietary-subscription", ["uptodate-ddx"],
            ["data/uptodate ddx/"], group="refs"),
    PackDef("ref-uptodate-pathways", "uptodate-pathways", "UpToDate Pathways", "UpToDate",
            "UpToDate interactive pathways content.", "proprietary-subscription", ["uptodate-pathways"],
            ["data/utdpathways/"], group="refs"),

    # --- Drugs / clinical refs ---
    PackDef("ref-drugs", "drugs", "Drug Reference", "MedOS",
            "Drug reference database.", "proprietary-subscription", ["drugs"],
            ["data/drug_reference.sqlite"], group="refs"),
    PackDef("ref-sanford", "drugs", "Sanford Guide", "Sanford Guide",
            "Sanford Guide antimicrobial reference.", "proprietary-subscription", ["drugs"],
            ["data/sanfordguide/"], group="refs"),
    PackDef("ref-lexi", "lexi-drugs", "Lexicomp / Lexi", "Lexicomp",
            "Lexicomp drug and clinical reference databases.", "proprietary-subscription", ["lexi-drugs"],
            ["data/Lexi/"], group="refs"),
    PackDef("ref-openfda", "drugs", "OpenFDA Labels", "OpenFDA",
            "OpenFDA drug label reference.", "open-data", ["drugs"],
            ["data/openfda_labels.sqlite"], group="refs"),

    # --- Disease / glossary / concepts ---
    PackDef("ref-disease", "disease", "Disease Reference", "MedOS",
            "Disease reference database.", "proprietary-subscription", ["disease"],
            ["data/cliniccons_disease_reference.sqlite"], group="refs"),
    PackDef("ref-glossary", "glossary", "Glossary", "MedOS",
            "Medical glossary.", "proprietary-subscription", ["glossary"],
            ["data/glossary.db"], group="refs"),
    PackDef("ref-concepts", "search-index", "Clinical Concepts", "MedOS",
            "Clinical concept and reference lookup indexes.", "proprietary-subscription", ["search-index"],
            ["data/concept_links.sqlite", "data/content_concepts.sqlite", "data/paragraph_concepts.sqlite",
             "data/reference_entities.sqlite", "data/reference_lookup.sqlite"], group="refs"),

    # --- Search / indexes ---
    PackDef("idx-global-search", "search-index", "Global Search Index", "MedOS",
            "Global search index.", "proprietary-subscription", ["search-index"],
            ["data/global_search.sqlite"], group="indexes"),
    PackDef("idx-firstaid", "search-index", "First Aid Index", "MedOS",
            "First Aid index.", "proprietary-subscription", ["search-index"],
            ["data/firstaid_index.sqlite"], group="indexes"),
    PackDef("idx-book-chapters", "search-index", "Book Chapter Index", "MedOS",
            "Book chapter index.", "proprietary-subscription", ["search-index"],
            ["data/book_chapter_index.sqlite"], group="indexes"),
    PackDef("idx-rxnorm", "search-index", "RxNorm", "NLM",
            "RxNorm drug terminology index.", "open-data", ["search-index"],
            ["data/rxnorm.sqlite"], group="indexes"),

    # --- Clinical tools / anatomy ---
    PackDef("tool-acls", "acls", "ACLS Tools", "MedOS",
            "ACLS reference content.", "proprietary-subscription", ["acls"],
            ["data/acls/"], group="tools"),
    PackDef("tool-ao", "ao", "AO Surgery Reference", "AO",
            "AO surgery reference content.", "proprietary-subscription", ["ao"],
            ["data/ao/"], group="tools"),
    PackDef("tool-anatomy", "anatomy", "3D Anatomy Models", "MedOS",
            "3D anatomy model assets.", "proprietary-subscription", ["anatomy"],
            ["app/public/models/"], group="tools"),

    # --- Large / optional (build explicitly) ---
    PackDef("idx-umls-lite", "search-index", "UMLS Lite", "NLM",
            "UMLS lite terminology index.", "open-data", ["search-index"],
            ["data/umls_lite.sqlite"], group="indexes"),
    PackDef("idx-umls", "search-index", "UMLS Full", "NLM",
            "Full UMLS terminology index (large).", "open-data", ["search-index"],
            ["data/umls.sqlite"], group="large"),
    PackDef("lib-books", "library", "Medical Books", "Various",
            "Medical book PDFs/EPUBs collection (large).", "proprietary-subscription", ["library"],
            ["data/books/"], group="large"),
]
BY_ID = {p.id: p for p in PACKS}


def load_keys() -> tuple[str, str, str]:
    raw = os.environ.get("MEDOS_ARCHIVE_KEYS", "").strip()
    if not raw and os.path.exists(ARCHIVE_KEYS_FILE):
        raw = open(ARCHIVE_KEYS_FILE, encoding="utf-8").read().strip()
    parts = raw.split()
    if len(parts) != 3:
        raise SystemExit("Missing archive keys. Set MEDOS_ARCHIVE_KEYS='k0 k1 k2' or create tools/.archive_keys")
    return parts[0], parts[1], parts[2]


def ensure_zipdec() -> str:
    os.makedirs(BUILD, exist_ok=True)
    out = os.path.join(BUILD, "zipdec")
    os.makedirs(out, exist_ok=True)
    cls = os.path.join(out, "ZipDec.class")
    if not os.path.exists(cls) or os.path.getmtime(cls) < os.path.getmtime(ZIPDEC_SRC):
        subprocess.run(["javac", "-d", out, ZIPDEC_SRC], check=True)
    return out


def is_junk(name: str) -> bool:
    base = os.path.basename(name).lower()
    if base in JUNK_NAMES:
        return True
    if any(base.endswith(s) for s in JUNK_SUFFIXES):
        return True
    # transient sqlite files
    if base.endswith("-wal") or base.endswith("-shm") or base.endswith("-journal"):
        return True
    return False


def pick_method(path: str) -> int:
    ext = os.path.splitext(path.lower())[1]
    if ext in STORE_EXT:
        return zipfile.ZIP_STORED
    return zipfile.ZIP_DEFLATED


def method_name(m: int) -> str:
    return "store" if m == zipfile.ZIP_STORED else "deflate"


def rel_after_medos(name: str) -> str:
    # archive entries are like MedOS/data/...
    if name.startswith("MedOS/"):
        return name[len("MedOS/"):]
    return name


def select_entries(zf: zipfile.ZipFile, pack: PackDef):
    selected = []
    excluded = []
    for info in zf.infolist():
        if info.is_dir():
            continue
        rel = rel_after_medos(info.filename)
        if not any(rel == inc.rstrip("/") or rel.startswith(inc) for inc in pack.includes):
            continue
        if any(rel.startswith(ex) for ex in pack.excludes):
            excluded.append((rel, "excluded-by-pack"))
            continue
        if is_junk(rel):
            excluded.append((rel, "junk"))
            continue
        selected.append(info)
    selected.sort(key=lambda i: i.filename)
    return selected, excluded


def extract_selected(archive: str, keys: tuple[str, str, str], entries, work: str) -> dict:
    list_path = os.path.join(work, "_entries.tsv")
    with open(list_path, "w", encoding="utf-8") as f:
        for info in entries:
            f.write(f"{info.header_offset}\t{info.compress_type}\t{info.compress_size}\t{info.file_size}\t{info.CRC:08x}\t{info.filename}\n")
    cp = ensure_zipdec()
    res = subprocess.run(
        ["java", "-cp", cp, "ZipDec", archive, keys[0], keys[1], keys[2], work, list_path],
        capture_output=True, text=True,
    )
    ok = {}
    failed = {}
    for line in res.stdout.splitlines():
        if line.startswith("OK\t"):
            parts = line.split("\t")
            ok[parts[1]] = int(parts[2]) if len(parts) > 2 else -1
        elif line.startswith("FAIL\t"):
            parts = line.split("\t", 2)
            failed[parts[1] if len(parts) > 1 else "?"] = parts[2] if len(parts) > 2 else "unknown"
    if res.returncode != 0:
        raise RuntimeError(f"ZipDec exited {res.returncode}: {res.stderr[:500]}")
    return {"ok": ok, "failed": failed, "stderr": res.stderr[-1000:] if res.stderr else ""}


def flatten_medos_root(work: str):
    root = os.path.join(work, "MedOS")
    if not os.path.isdir(root):
        return
    for name in os.listdir(root):
        src = os.path.join(root, name)
        dst = os.path.join(work, name)
        if os.path.exists(dst):
            if os.path.isdir(src) and os.path.isdir(dst):
                shutil.copytree(src, dst, dirs_exist_ok=True)
                shutil.rmtree(src)
            else:
                os.remove(src)
        else:
            shutil.move(src, dst)
    os.rmdir(root)


def strip_sqlite_sidecars(root: str):
    for base, _dirs, files in os.walk(root):
        for n in files:
            if n.endswith(("-wal", "-shm", "-journal")):
                os.remove(os.path.join(base, n))


def db_files(root: str):
    for base, _dirs, files in os.walk(root):
        for f in sorted(files):
            if f.lower().endswith((".db", ".sqlite", ".sqlite3")):
                yield os.path.join(base, f)


def table_counts(path: str) -> dict[str, int]:
    out = {}
    try:
        con = sqlite3.connect(f"file:{path}?mode=ro", uri=True)
        rows = con.execute("SELECT name, type FROM sqlite_master WHERE type IN ('table','view') AND name NOT LIKE 'sqlite_%' ORDER BY name").fetchall()
        for name, typ in rows:
            if typ == "view":
                out[name] = -1
                continue
            try:
                n = con.execute(f'SELECT count(*) FROM "{name}"').fetchone()[0]
                out[name] = int(n)
            except Exception:
                out[name] = -1
        con.close()
    except Exception:
        return out
    return out


def detect_db_role(path: str, tables: dict[str, int]) -> tuple[str, str]:
    names = set(tables.keys())
    lower = os.path.basename(path).lower()
    if {"Questions", "Answers"}.issubset(names):
        return "qbank", "qbank.v1"
    # A deck without the Q-Bank answer table is still real content: store and verify it as a
    # flashcard resource instead of labelling it a generic SQLite file.
    if "Questions" in names and "Subjects" in names:
        return "flashcard", "flashcard.v1"
    if {"images", "conditions"}.issubset(names) or "visualdx" in lower:
        return "visualdx", "visualdx.v1"
    if {"entries", "entries_fts"}.issubset(names):
        return "search-index", "search.v1"
    if {"Docs", "TOC"}.issubset(names):
        if "Graphics" in names or "utd" in lower or "uptodate" in lower:
            return "uptodate", "uptodate.v1"
        return "article", "article.v1"
    if "document" in names and "field" in names and "chapter" in names:
        return "lexi-drugs", "lexidocs.v1"
    if "drugs" in names or "drug_dosing_rules" in names:
        return "drugs", "drugs.v1"
    if "glossary" in names or "glossary_fts" in names:
        return "glossary", "glossary.v1"
    if "diseases" in names and "algorithms" in names:
        return "disease", "disease.v1"
    return "sqlite", "sqlite.generic"


def find_icon(files: list[dict], hint: str) -> str:
    if hint:
        for f in files:
            if f["path"].lower().endswith("/" + hint.lower()):
                return f["path"]
    # prefer small png/jpg near root of pack files
    candidates = [f for f in files if f["path"].lower().endswith((".png", ".jpg", ".jpeg", ".webp")) and f["bytes"] <= 512_000]
    if not candidates:
        return ""
    candidates.sort(key=lambda f: (0 if "icon" in f["path"].lower() or "logo" in f["path"].lower() else 1, f["bytes"]))
    return candidates[0]["path"]


def build_zip(pack: PackDef, work: str, out_zip: str, source_archive: str, selected, excluded, extract_failures: dict, extra_warnings: list[dict] | None = None):
    strip_sqlite_sidecars(work)
    # Gather all files present (whole-folder import of selected entries)
    files_on_disk = []
    for base, _dirs, names in os.walk(work):
        for n in sorted(names):
            full = os.path.join(base, n)
            rel = os.path.relpath(full, work).replace(os.sep, "/")
            if rel in ("_entries.tsv", "manifest.json") or rel.startswith("_"):
                continue
            files_on_disk.append((rel, full))
    files_on_disk.sort()

    manifest_files = []
    db_roles = []
    install_bytes = 0
    warnings = list(extra_warnings or [])
    for missing_name, reason in sorted(extract_failures.items()):
        warnings.append({"kind": "extract-failed", "path": missing_name, "reason": reason})

    os.makedirs(os.path.dirname(out_zip), exist_ok=True)
    tmp_zip = out_zip + ".part"
    with zipfile.ZipFile(tmp_zip, "w", allowZip64=True) as zf:
        for rel, full in files_on_disk:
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
            role = "file"
            lower = rel.lower()
            if lower.endswith((".db", ".sqlite", ".sqlite3")):
                role = "db"
            elif lower.endswith((".jpg", ".jpeg", ".png", ".webp", ".gif", ".avif", ".bmp")):
                role = "media"
            elif lower.endswith((".html", ".htm", ".pdf", ".epub")):
                role = "document"
            manifest_files.append({
                "path": arc, "bytes": size, "sha256": h.hexdigest(), "method": method_name(method), "role": role,
            })
            install_bytes += size

            if role == "db":
                tables = table_counts(full)
                db_role, schema_kind = detect_db_role(full, tables)
                db_roles.append({
                    "path": arc, "role": db_role, "schemaKind": schema_kind,
                    "tables": {k: v for k, v in tables.items() if v >= 0},
                })

        icon = find_icon(manifest_files, pack.icon_hint)
        manifest = {
            "schema": SCHEMA,
            "schemaVersion": SCHEMA_VERSION,
            "id": pack.id,
            "type": pack.type,
            "title": pack.title,
            "vendor": pack.vendor,
            "version": VERSION,
            "description": pack.description,
            "publisher": "",
            "license": pack.license,
            "icon": icon,
            "capabilities": pack.capabilities,
            "files": manifest_files,
            "dbs": db_roles,
            "source": {
                "archive": os.path.basename(source_archive),
                "sourcePaths": pack.includes,
                "builtAt": TODAY,
                "builder": "medos-build-v3",
            },
            "installBytes": install_bytes,
            "health": {"warnings": warnings},
        }
        zf.writestr("manifest.json", json.dumps(manifest, indent=2, ensure_ascii=False))

    os.replace(tmp_zip, out_zip)
    return manifest, warnings


def find_content_password() -> str:
    pw = os.environ.get("MEDOS_UTD_PASSWORD", "").strip()
    if pw:
        return pw
    candidates = [
        os.path.join(ROOT, "docs", "DECRYPTION-REFERENCE.txt"),
        os.path.join(HERE, "DECRYPTION-REFERENCE.txt"),
        "/root/.buddy/work/MedOS-qbank-decryption-reference.txt",
        "/storage/emulated/0/MedOs/MedOS-qbank-decryption-reference.txt",
        "/sdcard/MedOs/MedOS-qbank-decryption-reference.txt",
    ]
    for c in candidates:
        if not os.path.isfile(c):
            continue
        try:
            text = open(c, encoding="utf-8", errors="ignore").read()
        except Exception:
            continue
        m = re.search(r"Content pwd\s*:\s*(.+)", text)
        if m:
            return m.group(1).strip()
    return ""


def run_payload(pack: PackDef, work: str, warnings: list[dict]):
    if not pack.payload:
        return
    password = find_content_password()
    if not password:
        warnings.append({"kind": "payload-skipped", "payload": pack.payload,
                         "reason": "MEDOS_UTD_PASSWORD not set; packed raw files without payload transform"})
        print(f"[{pack.id}] WARNING: payload {pack.payload} skipped (no MEDOS_UTD_PASSWORD)", flush=True)
        return
    if pack.payload == "utd":
        from importlib.util import spec_from_file_location, module_from_spec
        # reuse prepare_packs logic via subprocess to existing extractor
        asset = os.path.join(work, "data/uptodate/utdasset.sqlite")
        thumbs = os.path.join(work, "data/uptodate/thumbs.db")
        out = os.path.join(work, "data/uptodate/topics.sqlite")
        if not os.path.exists(asset):
            warnings.append({"kind":"payload-missing","payload":"utd","reason":"utdasset.sqlite not found"})
            return
        subprocess.run([sys.executable, os.path.join(HERE, "extract_utd.py"),
                        "--asset", asset, "--thumbs", thumbs, "--out", out, "--password", password], check=True)
        os.remove(asset)
        for side in (asset+"-wal", asset+"-shm"):
            if os.path.exists(side): os.remove(side)
    elif pack.payload == "amboss":
        db = os.path.join(work, "data/amboss/amboss-2025.db")
        if not os.path.exists(db):
            warnings.append({"kind":"payload-missing","payload":"amboss","reason":"amboss-2025.db not found"})
            return
        subprocess.run([sys.executable, os.path.join(HERE, "extract_amboss.py"),
                        "--db", db, "--password", password], check=True)
    else:
        warnings.append({"kind":"payload-unknown","payload":pack.payload,"reason":"no handler"})


def build_one(archive: str, out_dir: str, pack: PackDef, keys) -> dict:
    work_parent = os.path.join(BUILD, "work")
    os.makedirs(work_parent, exist_ok=True)
    work = tempfile.mkdtemp(prefix=f"v3-{pack.id}-", dir=work_parent)
    try:
        with zipfile.ZipFile(archive) as zf:
            selected, excluded = select_entries(zf, pack)
        if not selected:
            raise RuntimeError(f"No entries selected for {pack.id}")
        print(f"[{pack.id}] selected {len(selected)} files, excluded {len(excluded)}", flush=True)
        extraction = extract_selected(archive, keys, selected, work)
        flatten_medos_root(work)
        tsv = os.path.join(work, "_entries.tsv")
        if os.path.exists(tsv):
            os.remove(tsv)
        payload_warnings = []
        run_payload(pack, work, payload_warnings)
        out_zip = os.path.join(out_dir, pack.group, f"{pack.id}.zip")
        manifest, _warnings = build_zip(pack, work, out_zip, archive, selected, excluded, extraction["failed"], extra_warnings=payload_warnings)
        report = {
            "id": pack.id,
            "ok": len(extraction["failed"]) == 0 and not any(w.get("kind") == "payload-missing" for w in manifest["health"]["warnings"]),
            "zip": out_zip,
            "selected": len(selected),
            "extracted": len(extraction["ok"]),
            "extractFailed": extraction["failed"],
            "excluded": len(excluded),
            "warnings": manifest["health"]["warnings"],
            "installBytes": manifest["installBytes"],
            "files": len(manifest["files"]),
            "dbs": [d["path"] for d in manifest["dbs"]],
        }
        cov_dir = os.path.join(out_dir, "coverage")
        os.makedirs(cov_dir, exist_ok=True)
        with open(os.path.join(cov_dir, f"{pack.id}.json"), "w", encoding="utf-8") as f:
            json.dump(report, f, indent=2, ensure_ascii=False)
        print(f"[{pack.id}] wrote {out_zip} ({manifest['installBytes']/1024/1024:.1f} MB uncompressed, {os.path.getsize(out_zip)/1024/1024:.1f} MB zip, {len(manifest['files'])} files)", flush=True)
        if extraction["failed"]:
            print(f"[{pack.id}] WARNING: {len(extraction['failed'])} extract failures", flush=True)
        return report
    finally:
        shutil.rmtree(work, ignore_errors=True)


def read_pack_index_entry(zp: str, out_dir: str) -> dict:
    with zipfile.ZipFile(zp) as zf:
        manifest = json.loads(zf.read("manifest.json"))
    return {
        "id": manifest["id"],
        "type": manifest["type"],
        "title": manifest["title"],
        "vendor": manifest.get("vendor", ""),
        "version": manifest["version"],
        "capabilities": manifest.get("capabilities", []),
        "group": os.path.basename(os.path.dirname(zp)),
        "zip": os.path.relpath(zp, out_dir).replace(os.sep, "/"),
        "zipBytes": os.path.getsize(zp),
        "installBytes": manifest.get("installBytes", 0),
        "files": len(manifest.get("files", [])),
        "sha256": sha256_file(zp),
    }


def write_index(out_dir: str, reports: list[dict]):
    # Merge with existing index entries for zips that still exist but weren't rebuilt now.
    by_id: dict[str, dict] = {}
    existing_path = os.path.join(out_dir, "packs.json")
    if os.path.exists(existing_path):
        try:
            old = json.loads(open(existing_path, encoding="utf-8").read())
            for p in old.get("packs", []):
                zp = os.path.join(out_dir, p["zip"])
                if os.path.exists(zp):
                    by_id[p["id"]] = p
        except Exception:
            pass
    for r in reports:
        zp = r.get("zip")
        if zp and os.path.exists(zp):
            by_id[r["id"]] = read_pack_index_entry(zp, out_dir)
    # Also discover any zip files in out_dir/*/*.zip not in index
    for base, _dirs, files in os.walk(out_dir):
        for f in files:
            if not f.endswith(".zip"):
                continue
            zp = os.path.join(base, f)
            rel = os.path.relpath(zp, out_dir).replace(os.sep, "/")
            if rel.startswith("coverage/"):
                continue
            try:
                with zipfile.ZipFile(zp) as zf:
                    manifest = json.loads(zf.read("manifest.json"))
                if manifest.get("id") not in by_id:
                    by_id[manifest["id"]] = read_pack_index_entry(zp, out_dir)
            except Exception:
                pass
    packs = sorted(by_id.values(), key=lambda p: (p.get("group",""), p.get("id","")))
    index = {"schema": "medos.packs.v1", "generated": TODAY, "packs": packs}
    with open(existing_path, "w", encoding="utf-8") as f:
        json.dump(index, f, indent=2, ensure_ascii=False)
    with open(os.path.join(out_dir, "SHA256SUMS.txt"), "w", encoding="utf-8") as f:
        for p in packs:
            f.write(f"{p['sha256']}  {p['zip']}\n")
    return index


def sha256_file(path: str) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--archive", default="/root/.buddy/work/medos-data-inbox/medos-universal-desktop.zip")
    ap.add_argument("--out", default="/root/.buddy/work/medos-packs-v2")
    ap.add_argument("--list", action="store_true")
    ap.add_argument("--only", help="comma-separated pack ids")
    ap.add_argument("--group", default="qbanks", help="group name, comma-separated groups, or 'all' (excludes 'large' unless named explicitly)")
    args = ap.parse_args()

    if args.list:
        for p in PACKS:
            print(f"{p.group:8s} {p.id:28s} {p.title}")
        return

    if not os.path.exists(args.archive):
        raise SystemExit(f"Archive not found: {args.archive}")
    keys = load_keys()
    os.makedirs(args.out, exist_ok=True)

    if args.only:
        want = {x.strip() for x in args.only.split(",") if x.strip()}
        selected = [p for p in PACKS if p.id in want]
        missing = want - {p.id for p in selected}
        if missing:
            raise SystemExit(f"Unknown pack ids: {sorted(missing)}")
    else:
        groups = {g.strip() for g in args.group.split(",") if g.strip()}
        if "all" in groups:
            groups = {p.group for p in PACKS if p.group != "large"} | (groups - {"all"})
        selected = [p for p in PACKS if p.group in groups]

    reports = []
    for p in selected:
        reports.append(build_one(args.archive, args.out, p, keys))
    index = write_index(args.out, reports)
    print(f"\nIndex now has {len(index['packs'])} packs in {args.out}", flush=True)


if __name__ == "__main__":
    main()
