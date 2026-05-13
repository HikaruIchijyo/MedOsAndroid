"""
Library router — books, PDF streaming with HTTP Range support, thumbnails.

Key design decisions:
- /library/pdf returns 206 Partial Content with Accept-Ranges: bytes so that
  pdf.js never has to download the entire file before rendering page 1.
- Thumbnails are generated once as WebP (10× smaller than JPEG), stored in
  LIBRARY_PATH/_thumbs/, and served with a 1-year immutable cache header.
- ETag is sha1(path + mtime + size) so browsers get instant cache hits on
  repeat opens without a round-trip to disk.
- Book listing is paginated (default page_size=24) to keep the first paint
  under 200 ms even with 137+ books.
"""
from __future__ import annotations

import hashlib
import io
import json
import os
import shutil
import sqlite3
import threading
import time
import uuid
from pathlib import Path
from typing import Any, Literal, Optional
from urllib.parse import quote, unquote

import fitz  # PyMuPDF
from fastapi import APIRouter, File, Form, HTTPException, Query, Request, UploadFile
from fastapi.responses import Response, StreamingResponse
from pydantic import BaseModel, Field

from config import BOOK_CHAPTER_INDEX_DB, LIBRARY_INDEX_DB, LIBRARY_PATH, THUMB_DIR, THUMB_SIZE

router = APIRouter(prefix="/library", tags=["library"])

_reindex_lock = threading.Lock()
_import_lock = threading.Lock()
_import_job: dict = {"status": "idle"}

# In-memory book cache — loaded once at boot, O(1) reads on every request.
_books_cache: list[dict] = []

BOOK_SYSTEM_KEYWORDS: list[tuple[str, tuple[str, ...]]] = [
    ("Cardiology", ("cardio", "heart", "ecg", "ekg", "braunwald")),
    ("Pulmonology", ("pulmonary", "respiratory", "lung", "chest")),
    ("Gastroenterology", ("gastro", "hepat", "liver", "gi ", "sleisenger")),
    ("Nephrology", ("renal", "kidney", "nephro")),
    ("Endocrinology", ("endocr", "diabetes", "thyroid")),
    ("Hematology-Oncology", ("hemat", "haemat", "oncolog", "cancer")),
    ("Infectious Disease", ("infectious", "infection", "mandell")),
    ("Rheumatology", ("rheumat", "arthritis")),
    ("Dermatology", ("dermat", "skin")),
    ("Neurology", ("neuro", "brain", "adams", "victor", "eeg")),
    ("Psychiatry", ("psychiatr", "dsm", "kaplan")),
    ("Pediatrics", ("pediatric", "paediatric", "nelson")),
    ("Obstetrics & Gynecology", ("obgy", "ob gyn", "obstetric", "gynecology", "gynaecology", "williams", "dutta", "shaws")),
    ("Surgery", ("surgery", "surgical", "sabiston", "bailey", "zollinger", "operative")),
    ("Orthopedics", ("ortho", "fracture", "bone", "campbell")),
    ("Emergency Medicine", ("emergency", "tintinalli", "critical care", "icu", "disaster")),
    ("Radiology", ("radiology", "imaging", "ct ", "mri", "ultrasound")),
    ("Anesthesiology", ("anesthesia", "anaesthesia", "anesthesiology")),
    ("Anatomy", ("anatomy", "netter", "gray", "grays", "moore")),
    ("Physiology", ("physiology", "guyton", "ganong", "boron")),
    ("Biochemistry", ("biochem", "lehninger", "harper", "lippincott biochemistry")),
    ("Pathology", ("pathology", "robbins", "virchow", "pathoma")),
    ("Pharmacology", ("pharma", "pharmacology", "goodman", "gilman", "katzung")),
    ("Microbiology", ("micro", "microbiology", "immunology", "immune", "murray")),
    ("Internal Medicine", ("medicine", "internal", "harrison", "davidson", "bates", "washington", "current medical")),
    ("USMLE", ("usmle", "first aid", "boards", "step 1", "step1", "step 2", "step2", "step 3", "step3")),
]

# ── SQLite helpers ─────────────────────────────────────────────────────────

def _library_index_conn() -> sqlite3.Connection:
    c = sqlite3.connect(str(LIBRARY_INDEX_DB), timeout=5, check_same_thread=False)
    c.row_factory = sqlite3.Row
    return c


def _library_index_init() -> None:
    """Create tables if they don't exist. Called once at boot."""
    c = _library_index_conn()
    try:
        # Use individual statements (not executescript) to avoid grabbing a
        # transaction-level write lock when tables already exist.
        c.execute("CREATE TABLE IF NOT EXISTS meta (key TEXT PRIMARY KEY, value TEXT)")
        c.execute("""CREATE TABLE IF NOT EXISTS books (
            id TEXT PRIMARY KEY, title TEXT, subtitle TEXT, href TEXT,
            scope TEXT, kind TEXT, search_text TEXT)""")
        c.execute("""CREATE TABLE IF NOT EXISTS chapters (
            id TEXT PRIMARY KEY, title TEXT, subtitle TEXT, href TEXT,
            scope TEXT, kind TEXT, search_text TEXT)""")
        c.commit()
    finally:
        c.close()


def _ensure_library_index(force: bool = False) -> None:
    if not LIBRARY_PATH.exists():
        return
    _library_index_init()
    c = _library_index_conn()
    try:
        # Compute a rough signature: sorted list of (relpath, mtime) for all PDFs
        sig_parts: list[str] = []
        for p in sorted(LIBRARY_PATH.rglob("*.pdf")):
            if p.name.startswith("."):
                continue
            try:
                rel = p.relative_to(LIBRARY_PATH).as_posix()
                sig_parts.append(f"{rel}:{int(p.stat().st_mtime)}")
            except Exception:
                continue
        sig = hashlib.sha1(";".join(sig_parts).encode()).hexdigest()

        stored_sig = c.execute(
            "SELECT value FROM meta WHERE key='library_signature'"
        ).fetchone()
        if not force and stored_sig and stored_sig["value"] == sig:
            return

        # Rebuild books table
        c.execute("BEGIN")
        c.execute("DELETE FROM books")
        for p in sorted(LIBRARY_PATH.rglob("*.pdf")):
            if p.name.startswith(".") or "_thumbs" in p.parts:
                continue
            rel = p.relative_to(LIBRARY_PATH).as_posix()
            stem = p.stem
            folder = p.parent.relative_to(LIBRARY_PATH).as_posix()
            if folder == ".":
                folder = "General"
            c.execute(
                "INSERT OR REPLACE INTO books (id, title, subtitle, href) VALUES (?, ?, ?, ?)",
                (rel, stem, folder, f"/library?path={rel}"),
            )
        c.execute(
            "INSERT OR REPLACE INTO meta (key, value) VALUES ('library_signature', ?)", (sig,)
        )
        c.execute(
            "INSERT OR REPLACE INTO meta (key, value) VALUES ('library_index_updated_at', ?)",
            (str(int(__import__("time").time())),),
        )
        c.commit()
    finally:
        c.close()


def _reindex_bg(force: bool = False) -> None:
    if _reindex_lock.locked():
        return
    def _work():
        global _books_cache
        with _reindex_lock:
            try:
                _ensure_library_index(force=force)
                # Refresh in-memory cache after rebuild
                books = _load_books_from_db()
                if books:
                    _books_cache = books
                    _clear_search_caches()
                    print(f"[library] Cache refreshed: {len(books)} books.")
            except Exception as e:
                print(f"[library] background reindex error: {e}")
    threading.Thread(target=_work, daemon=True).start()


def _load_books_from_db() -> list[dict]:
    """Read all books from SQLite into memory. Called once at boot."""
    c = _library_index_conn()
    try:
        rows = c.execute(
            "SELECT id, title, subtitle FROM books ORDER BY lower(title)"
        ).fetchall()
    except Exception as e:
        print(f"[library] SQLite read error: {e}")
        return []
    finally:
        c.close()

    out: list[dict] = []
    for r in rows:
        rel = r["id"] or ""
        subtitle = r["subtitle"] or ""
        # subtitle stored as "FolderName book" by rebuild_index.py, or raw folder by router
        folder = subtitle.removesuffix(" book").strip() if subtitle.endswith(" book") else subtitle
        folder = folder or Path(rel).parent.name or "General"
        out.append({
            "id": rel,
            "title": r["title"] or Path(rel).stem,
            "filename": Path(rel).name,
            "folder": folder,
        })
    return out


def _resolve_user_dir(raw_path: str) -> Path:
    cleaned = (raw_path or "").strip().strip('"').strip("'")
    if not cleaned:
        raise HTTPException(status_code=422, detail="Source folder is required")
    return Path(os.path.expandvars(cleaned)).expanduser().resolve()


def _is_relative_to(path: Path, parent: Path) -> bool:
    try:
        path.resolve().relative_to(parent.resolve())
        return True
    except ValueError:
        return False


def _safe_pdf_filename(name: str) -> str:
    safe = Path(name or "book.pdf").name
    safe = "".join(ch for ch in safe if ch not in '<>:"/\\|?*').strip()
    if not safe:
        safe = "book.pdf"
    if not safe.lower().endswith(".pdf"):
        safe += ".pdf"
    return safe


def _book_system_for(pdf_path: Path) -> str:
    parent_text = " ".join(part for part in pdf_path.parts[-4:-1] if part)
    text = f" {parent_text} {pdf_path.stem} ".lower().replace("_", " ").replace("-", " ")
    text = " ".join(text.split())
    padded = f" {text} "
    for system, keywords in BOOK_SYSTEM_KEYWORDS:
        if any(keyword in padded for keyword in keywords):
            return system
    return "Miscellaneous"


def _iter_source_pdfs(source: Path, recursive: bool) -> list[Path]:
    iterator = source.rglob("*.pdf") if recursive else source.glob("*.pdf")
    pdfs: list[Path] = []
    for pdf in iterator:
        if not pdf.is_file() or pdf.name.startswith("."):
            continue
        parts = {p.lower() for p in pdf.parts}
        if "_thumbs" in parts or ".thumbnails" in parts:
            continue
        pdfs.append(pdf)
    return sorted(pdfs, key=lambda p: str(p).lower())


def _destination_for(source_pdf: Path, system: str, overwrite: bool) -> Path:
    dest_dir = LIBRARY_PATH / system
    dest_dir.mkdir(parents=True, exist_ok=True)
    dest = dest_dir / _safe_pdf_filename(source_pdf.name)
    if overwrite or not dest.exists():
        return dest
    if _same_file(source_pdf, dest) or source_pdf.stat().st_size == dest.stat().st_size:
        return dest

    stem = dest.stem
    suffix = dest.suffix
    for i in range(2, 1000):
        candidate = dest_dir / f"{stem} ({i}){suffix}"
        if not candidate.exists():
            return candidate
    raise RuntimeError(f"Too many duplicate filenames for {dest.name}")


def _same_file(a: Path, b: Path) -> bool:
    try:
        return a.resolve() == b.resolve() or os.path.samefile(a, b)
    except OSError:
        return False


def _copy_or_move_book(source_pdf: Path, dest: Path, mode: str, overwrite: bool) -> str:
    if _same_file(source_pdf, dest):
        return "skipped"

    if dest.exists():
        if overwrite:
            dest.unlink()
        elif source_pdf.stat().st_size == dest.stat().st_size:
            return "skipped"

    source_in_library = _is_relative_to(source_pdf, LIBRARY_PATH)
    if mode == "move" or source_in_library:
        shutil.move(str(source_pdf), str(dest))
        return "moved"

    shutil.copy2(source_pdf, dest)
    return "copied"


class FolderImportRequest(BaseModel):
    source_path: str = Field(..., min_length=1, max_length=1000)
    mode: Literal["copy", "move"] = "copy"
    recursive: bool = True
    overwrite: bool = False


def _import_job_snapshot() -> dict:
    with _import_lock:
        return dict(_import_job)


def _set_import_job(values: dict) -> None:
    with _import_lock:
        _import_job.update(values)


def _run_folder_import(job_id: str, req: FolderImportRequest) -> None:
    global _books_cache
    try:
        source = _resolve_user_dir(req.source_path)
        LIBRARY_PATH.mkdir(parents=True, exist_ok=True)
        pdfs = _iter_source_pdfs(source, req.recursive)
        _set_import_job({
            "status": "running",
            "job_id": job_id,
            "source_path": str(source),
            "library_path": str(LIBRARY_PATH),
            "scanned": len(pdfs),
            "processed": 0,
        })

        copied = moved = skipped = failed = 0
        categories: dict[str, int] = {}
        failures: list[dict] = []

        for index, pdf in enumerate(pdfs, start=1):
            system = _book_system_for(pdf)
            categories[system] = categories.get(system, 0) + 1
            _set_import_job({
                "processed": index - 1,
                "current": str(pdf),
                "current_system": system,
                "copied": copied,
                "moved": moved,
                "skipped": skipped,
                "failed": failed,
                "categories": categories,
            })
            try:
                dest = _destination_for(pdf, system, req.overwrite)
                result = _copy_or_move_book(pdf, dest, req.mode, req.overwrite)
                if result == "copied":
                    copied += 1
                elif result == "moved":
                    moved += 1
                else:
                    skipped += 1
            except Exception as exc:
                failed += 1
                if len(failures) < 30:
                    failures.append({"path": str(pdf), "error": str(exc)})

        _set_import_job({
            "status": "indexing",
            "processed": len(pdfs),
            "copied": copied,
            "moved": moved,
            "skipped": skipped,
            "failed": failed,
            "categories": categories,
            "failures": failures,
            "current": "",
        })

        _ensure_library_index(force=True)
        books = _load_books_from_db()
        _books_cache = books
        _set_import_job({
            "status": "completed",
            "completed_at": int(time.time()),
            "books": len(books),
        })
    except Exception as exc:
        _set_import_job({
            "status": "failed",
            "error": str(exc),
            "completed_at": int(time.time()),
        })


# ── ETag helper ────────────────────────────────────────────────────────────

def _etag(path: Path) -> str:
    st = path.stat()
    raw = f"{path}:{st.st_mtime}:{st.st_size}"
    return '"' + hashlib.sha1(raw.encode()).hexdigest()[:20] + '"'


# ── Thumbnail helper ───────────────────────────────────────────────────────

def _thumb_path(rel: str) -> Path:
    safe = rel.replace("/", "_").replace("\\", "_")
    return THUMB_DIR / (safe + ".webp")


def _library_book_path(raw_path: str, action: str = "accessed") -> tuple[str, Path]:
    rel = unquote(raw_path or "").replace("\\", "/").lstrip("/")
    if not rel:
        raise HTTPException(status_code=422, detail="Book path is required")
    if Path(rel).suffix.lower() != ".pdf":
        raise HTTPException(status_code=422, detail=f"Only PDF books can be {action}")
    full_path = (LIBRARY_PATH / rel).resolve()
    if not _is_relative_to(full_path, LIBRARY_PATH):
        raise HTTPException(status_code=403, detail="Access denied")
    return rel, full_path


def _content_disposition(filename: str) -> str:
    """
    Starlette encodes headers as latin-1. Keep the legacy filename parameter
    ASCII-only and put the real Unicode filename in RFC 5987 filename*.
    """
    fallback = filename.encode("ascii", "ignore").decode("ascii")
    fallback = fallback.replace("\\", "_").replace("/", "_").replace('"', "'")
    fallback = "".join(ch if 32 <= ord(ch) < 127 else "_" for ch in fallback).strip(" .")
    if not fallback:
        fallback = "book.pdf"
    elif filename.lower().endswith(".pdf") and not fallback.lower().endswith(".pdf"):
        fallback += ".pdf"
    return f"inline; filename=\"{fallback}\"; filename*=UTF-8''{quote(filename, safe='')}"


def _heading_fts_has_content_mismatch(c: sqlite3.Connection) -> bool:
    row = c.execute(
        "SELECT sql FROM sqlite_master WHERE type='table' AND name='heading_fts'"
    ).fetchone()
    sql = str(row[0] if row else "").lower()
    if "content='headings'" not in sql and 'content="headings"' not in sql:
        return False

    heading_cols = {str(r[1]) for r in c.execute("PRAGMA table_info(headings)").fetchall()}
    fts_cols = {str(r[1]) for r in c.execute("PRAGMA table_info(heading_fts)").fetchall()}
    return any(col not in heading_cols for col in fts_cols)


def _delete_thumb_files(rel: str) -> list[str]:
    candidates = {
        _thumb_path(rel),
        _thumb_path(rel).with_suffix(".jpg"),
        _thumb_path(rel).with_suffix(".jpeg"),
    }
    legacy_safe = rel.replace("/", "_").replace("\\", "_")
    candidates.add(LIBRARY_PATH / ".thumbnails" / f"{legacy_safe}.jpg")

    deleted: list[str] = []
    for thumb in candidates:
        try:
            if thumb.exists() and thumb.is_file():
                thumb.unlink()
                deleted.append(str(thumb))
        except Exception as exc:
            print(f"[library] thumbnail delete failed for {thumb}: {exc}")
    return deleted


def _delete_from_library_index(rel: str) -> dict[str, int]:
    _library_index_init()
    c = _library_index_conn()
    try:
        c.execute("BEGIN")
        books_deleted = c.execute("DELETE FROM books WHERE id=?", (rel,)).rowcount
        chapters_deleted = c.execute(
            "DELETE FROM chapters WHERE id=? OR id LIKE ?",
            (rel, f"{rel}:%"),
        ).rowcount
        c.commit()
        return {"books": max(books_deleted, 0), "chapters": max(chapters_deleted, 0)}
    except Exception:
        c.rollback()
        raise
    finally:
        c.close()


def _delete_from_chapter_index(rel: str) -> dict[str, int]:
    if not BOOK_CHAPTER_INDEX_DB.exists():
        return {"books": 0, "headings": 0}

    c = sqlite3.connect(str(BOOK_CHAPTER_INDEX_DB), timeout=10)
    c.row_factory = sqlite3.Row
    try:
        book = c.execute("SELECT id FROM books WHERE id=?", (rel,)).fetchone()
        if not book:
            return {"books": 0, "headings": 0}

        heading_ids = [
            int(r["id"])
            for r in c.execute("SELECT id FROM headings WHERE book_id=?", (rel,)).fetchall()
        ]
        skip_fts_delete = _heading_fts_has_content_mismatch(c)
        c.execute("BEGIN")
        if heading_ids and not skip_fts_delete:
            c.executemany("DELETE FROM heading_fts WHERE rowid=?", [(hid,) for hid in heading_ids])
        headings_deleted = c.execute("DELETE FROM headings WHERE book_id=?", (rel,)).rowcount
        books_deleted = c.execute("DELETE FROM books WHERE id=?", (rel,)).rowcount
        c.commit()
        return {"books": max(books_deleted, 0), "headings": max(headings_deleted, 0)}
    except Exception:
        c.rollback()
        raise
    finally:
        c.close()


def _chapter_index_counts() -> dict[str, int | str]:
    if not BOOK_CHAPTER_INDEX_DB.exists():
        return {"books": 0, "headings": 0, "path": str(BOOK_CHAPTER_INDEX_DB)}

    c = sqlite3.connect(f"file:{BOOK_CHAPTER_INDEX_DB}?mode=ro", uri=True, timeout=5)
    try:
        books = c.execute("SELECT count(*) FROM books").fetchone()[0]
        headings = c.execute("SELECT count(*) FROM headings").fetchone()[0]
        return {
            "books": int(books or 0),
            "headings": int(headings or 0),
            "path": str(BOOK_CHAPTER_INDEX_DB),
        }
    except Exception:
        return {"books": 0, "headings": 0, "path": str(BOOK_CHAPTER_INDEX_DB)}
    finally:
        c.close()


def _remove_book_from_state(rel: str) -> bool:
    state_file = LIBRARY_PATH / "library_state.json"
    if not state_file.exists():
        return False
    try:
        state: Any = json.loads(state_file.read_text(encoding="utf-8"))
    except Exception:
        return False
    if not isinstance(state, dict):
        return False

    changed = False
    books = state.get("books")
    if isinstance(books, dict) and rel in books:
        books.pop(rel, None)
        changed = True
    elif isinstance(books, list):
        next_books = [
            item for item in books
            if not (
                item == rel
                or (isinstance(item, dict) and item.get("id") == rel)
            )
        ]
        if len(next_books) != len(books):
            state["books"] = next_books
            changed = True

    if changed:
        state_file.write_text(json.dumps(state, indent=2), encoding="utf-8")
    return changed


def _clear_search_caches() -> None:
    try:
        import importlib

        search_router = importlib.import_module("routers.search")
        for name in ("_query_books", "_query_book_chapters", "_ensure_book_chapter_search_indexes"):
            fn = getattr(search_router, name, None)
            if hasattr(fn, "cache_clear"):
                fn.cache_clear()
    except Exception as exc:
        print(f"[library] search cache clear skipped: {exc}")


def _generate_thumb(full_path: Path, thumb: Path) -> None:
    THUMB_DIR.mkdir(parents=True, exist_ok=True)
    doc = fitz.open(full_path)
    try:
        page = doc.load_page(0)
        # Scale to fit THUMB_SIZE maintaining aspect ratio
        vp = page.rect
        scale = min(THUMB_SIZE[0] / max(vp.width, 1), THUMB_SIZE[1] / max(vp.height, 1))
        pix = page.get_pixmap(matrix=fitz.Matrix(scale, scale))
        # Save as WebP via PIL if available, else JPEG fallback
        try:
            from PIL import Image
            img = Image.frombytes("RGB", [pix.width, pix.height], pix.samples)
            img.save(str(thumb), "WEBP", quality=75, method=4)
        except ImportError:
            # Pillow not installed — use JPEG
            jpeg_thumb = thumb.with_suffix(".jpg")
            jpeg_thumb.write_bytes(pix.tobytes("jpeg", jpg_quality=75))
    finally:
        doc.close()


# ── Routes ─────────────────────────────────────────────────────────────────

@router.get("/books")
def list_library_books():
    # Serve from the in-memory cache — zero SQLite I/O per request.
    books = _books_cache
    if not books:
        _reindex_bg()
    return {"books": books, "total": len(books)}


@router.get("/thumb")
def get_library_thumb(path: str, request: Request):
    rel, _ = _library_book_path(path, action="previewed")

    # Check cheap local thumbnail paths ONLY — never hit E: drive here.
    # Thumbnails are pre-generated at boot by _pregen_thumbs_bg().
    # If not ready yet, return 404; the frontend retries with backoff.
    thumb = _thumb_path(rel)
    thumb_jpeg = thumb.with_suffix(".jpg")

    if thumb.exists():
        chosen = thumb
    elif thumb_jpeg.exists():
        chosen = thumb_jpeg
    else:
        raise HTTPException(status_code=404, detail="Thumbnail not ready yet")

    media = "image/webp" if chosen.suffix == ".webp" else "image/jpeg"
    etag = _etag(chosen)
    if request.headers.get("if-none-match") == etag:
        return Response(status_code=304)
    return Response(
        content=chosen.read_bytes(),
        media_type=media,
        headers={
            "ETag": etag,
            "Cache-Control": "public, max-age=31536000, immutable",
        },
    )


@router.get("/pdf")
def get_library_pdf(path: str, request: Request):
    """
    Streams PDF with proper HTTP Range support so pdf.js loads the first page
    immediately without downloading the whole file.

    Returns 206 Partial Content for Range requests, 200 for full downloads.
    """
    _rel, full_path = _library_book_path(path, action="opened")
    if not full_path.exists() or full_path.suffix.lower() != ".pdf":
        raise HTTPException(status_code=404, detail="PDF not found")

    file_size = full_path.stat().st_size
    etag = _etag(full_path)
    fname = full_path.name

    # ETag cache check
    if request.headers.get("if-none-match") == etag:
        return Response(status_code=304)

    range_header = request.headers.get("range")

    base_headers = {
        "Accept-Ranges": "bytes",
        "ETag": etag,
        "Cache-Control": "public, max-age=86400, immutable",
        "Content-Disposition": _content_disposition(fname),
    }

    CHUNK = 1 << 20  # 1 MB streaming chunks

    if range_header:
        # Parse "bytes=start-end"
        try:
            unit, _, rng = range_header.partition("=")
            if unit.strip().lower() != "bytes" or not rng:
                raise ValueError
            start_s, _, end_s = rng.strip().partition("-")
            start = int(start_s) if start_s else 0
            end   = int(end_s)   if end_s   else file_size - 1
        except (ValueError, IndexError):
            return Response(status_code=416, headers={"Content-Range": f"bytes */{file_size}"})

        if start > end or end >= file_size:
            return Response(status_code=416, headers={"Content-Range": f"bytes */{file_size}"})

        length = end - start + 1

        def _stream_range():
            with open(full_path, "rb") as fh:
                fh.seek(start)
                remaining = length
                while remaining > 0:
                    data = fh.read(min(CHUNK, remaining))
                    if not data:
                        break
                    remaining -= len(data)
                    yield data

        return StreamingResponse(
            _stream_range(),
            status_code=206,
            media_type="application/pdf",
            headers={
                **base_headers,
                "Content-Length": str(length),
                "Content-Range": f"bytes {start}-{end}/{file_size}",
            },
        )

    # Full download (no Range header)
    def _stream_full():
        with open(full_path, "rb") as fh:
            while True:
                data = fh.read(CHUNK)
                if not data:
                    break
                yield data

    return StreamingResponse(
        _stream_full(),
        status_code=200,
        media_type="application/pdf",
        headers={**base_headers, "Content-Length": str(file_size)},
    )


@router.delete("/book")
def delete_library_book(path: str = Query(..., min_length=1)):
    """
    Delete a PDF from the local bookshelf and remove its searchable rows.

    This intentionally accepts a query parameter rather than a path segment so
    nested relative paths such as "Cardiology/foo.pdf" do not fight routing.
    """
    global _books_cache

    rel, full_path = _library_book_path(path, action="deleted")
    file_deleted = False

    if full_path.exists():
        if not full_path.is_file():
            raise HTTPException(status_code=422, detail="Book path is not a file")
        full_path.unlink()
        file_deleted = True

    thumbs_deleted = _delete_thumb_files(rel)
    library_rows = _delete_from_library_index(rel)
    chapter_rows = _delete_from_chapter_index(rel)
    state_changed = _remove_book_from_state(rel)

    if not file_deleted and not any(library_rows.values()) and not any(chapter_rows.values()):
        raise HTTPException(status_code=404, detail="Book not found")

    _ensure_library_index(force=True)
    _books_cache = _load_books_from_db()
    _clear_search_caches()

    return {
        "status": "ok",
        "deleted": rel,
        "file_deleted": file_deleted,
        "thumbnails_deleted": len(thumbs_deleted),
        "library_index": library_rows,
        "chapter_index": chapter_rows,
        "state_changed": state_changed,
        "books": len(_books_cache),
    }


# ── State persistence ──────────────────────────────────────────────────────

class ShelfState(BaseModel):
    shelves: list = Field(default_factory=list)
    books: dict | list = Field(default_factory=dict)


@router.get("/state")
def get_library_state():
    state_file = LIBRARY_PATH / "library_state.json"
    if state_file.exists():
        try:
            return json.loads(state_file.read_text(encoding="utf-8"))
        except Exception:
            pass
    return {"shelves": [], "books": []}


@router.post("/state")
def save_library_state(state: ShelfState):
    state_file = LIBRARY_PATH / "library_state.json"
    state_file.write_text(json.dumps(state.model_dump(), indent=2), encoding="utf-8")
    return {"status": "ok"}


@router.post("/import-folder")
def import_library_folder(req: FolderImportRequest):
    source = _resolve_user_dir(req.source_path)
    if not source.exists() or not source.is_dir():
        raise HTTPException(status_code=404, detail=f"Source folder not found: {source}")

    current = _import_job_snapshot()
    if current.get("status") in {"running", "indexing"}:
        raise HTTPException(status_code=409, detail="A library folder import is already running")

    job_id = uuid.uuid4().hex[:12]
    now = int(time.time())
    with _import_lock:
        _import_job.clear()
        _import_job.update({
            "status": "queued",
            "job_id": job_id,
            "source_path": str(source),
            "library_path": str(LIBRARY_PATH),
            "mode": req.mode,
            "recursive": req.recursive,
            "overwrite": req.overwrite,
            "started_at": now,
            "scanned": 0,
            "processed": 0,
            "copied": 0,
            "moved": 0,
            "skipped": 0,
            "failed": 0,
            "categories": {},
            "failures": [],
            "current": "",
            "books": len(_books_cache),
        })

    threading.Thread(target=_run_folder_import, args=(job_id, req), daemon=True).start()
    return _import_job_snapshot()


@router.get("/import-folder/status")
def import_library_folder_status():
    return _import_job_snapshot()


@router.post("/upload")
async def upload_library_pdf(file: UploadFile = File(...), folder: str = Form("General")):
    if not LIBRARY_PATH.exists():
        LIBRARY_PATH.mkdir(parents=True, exist_ok=True)

    target_dir = LIBRARY_PATH / folder
    target_dir.mkdir(exist_ok=True)

    safe_name = Path(file.filename or "unknown.pdf").name
    if not safe_name.lower().endswith(".pdf"):
        safe_name += ".pdf"

    target_path = target_dir / safe_name
    content = await file.read()
    target_path.write_bytes(content)

    rel = target_path.relative_to(LIBRARY_PATH).as_posix()
    _reindex_bg(force=True)

    return {"status": "ok", "id": rel, "filename": safe_name, "folder": folder, "title": Path(safe_name).stem}


@router.post("/reindex")
def reindex_library(force: bool = Query(default=True)):
    _ensure_library_index(force=force)
    _clear_search_caches()
    c = _library_index_conn()
    try:
        b = c.execute("SELECT count(*) AS n FROM books").fetchone()["n"]
    finally:
        c.close()
    return {"status": "ok", "books": int(b)}


@router.get("/index-status")
def library_index_status():
    _library_index_init()
    chapter_index = _chapter_index_counts()
    c = _library_index_conn()
    try:
        b  = c.execute("SELECT count(*) AS n FROM books").fetchone()["n"]
        legacy_ch = c.execute("SELECT count(*) AS n FROM chapters").fetchone()["n"]
        sig = c.execute("SELECT value FROM meta WHERE key='library_signature'").fetchone()
        upd = c.execute("SELECT value FROM meta WHERE key='library_index_updated_at'").fetchone()
    finally:
        c.close()
    return {
        "books": int(b or 0),
        "chapters": int(chapter_index.get("headings") or legacy_ch or 0),
        "book_chapter_index": chapter_index,
        "signature": sig["value"] if sig else "",
        "updated_at": int(upd["value"]) if upd and str(upd["value"]).isdigit() else None,
        "library_path": str(LIBRARY_PATH),
        "library_exists": LIBRARY_PATH.exists(),
    }


# ── Boot helper (called from main lifespan) ────────────────────────────────

def boot_library_index() -> None:
    """Called at startup in a background thread.
    Loads the in-memory book cache from SQLite — fast (<100 ms), no I/O beyond SQLite.
    Thumbnails are NOT pre-generated here; fitz.open() in background threads holds
    the GIL and freezes the uvicorn event loop.  The frontend renders colored
    placeholder covers when /library/thumb returns 404."""
    global _books_cache
    _library_index_init()
    books = _load_books_from_db()
    if books:
        _books_cache = books
        print(f"[library] Loaded {len(books)} books into memory cache.")
    else:
        print("[library] Index empty — scheduling background rebuild.")
        _reindex_bg()
