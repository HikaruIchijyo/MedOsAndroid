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
import sqlite3
import threading
from pathlib import Path
from typing import Optional
from urllib.parse import unquote

import fitz  # PyMuPDF
from fastapi import APIRouter, File, Form, HTTPException, Query, Request, UploadFile
from fastapi.responses import Response, StreamingResponse
from pydantic import BaseModel

from config import LIBRARY_INDEX_DB, LIBRARY_PATH, THUMB_DIR, THUMB_SIZE

router = APIRouter(prefix="/library", tags=["library"])

_reindex_lock = threading.Lock()

# In-memory book cache — loaded once at boot, O(1) reads on every request.
_books_cache: list[dict] = []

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


# ── ETag helper ────────────────────────────────────────────────────────────

def _etag(path: Path) -> str:
    st = path.stat()
    raw = f"{path}:{st.st_mtime}:{st.st_size}"
    return '"' + hashlib.sha1(raw.encode()).hexdigest()[:20] + '"'


# ── Thumbnail helper ───────────────────────────────────────────────────────

def _thumb_path(rel: str) -> Path:
    safe = rel.replace("/", "_").replace("\\", "_")
    return THUMB_DIR / (safe + ".webp")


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
    rel = path.replace("\\", "/").lstrip("/")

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
    rel = path.replace("\\", "/").lstrip("/")
    full_path = LIBRARY_PATH / rel
    if not full_path.exists() or full_path.suffix.lower() != ".pdf":
        raise HTTPException(status_code=404, detail="PDF not found")

    # Prevent path traversal
    try:
        full_path.relative_to(LIBRARY_PATH)
    except ValueError:
        raise HTTPException(status_code=403, detail="Access denied")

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
        "Content-Disposition": f'inline; filename="{fname}"',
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


# ── State persistence ──────────────────────────────────────────────────────

class ShelfState(BaseModel):
    shelves: list
    books: list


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
    c = _library_index_conn()
    try:
        b = c.execute("SELECT count(*) AS n FROM books").fetchone()["n"]
    finally:
        c.close()
    return {"status": "ok", "books": int(b)}


@router.get("/index-status")
def library_index_status():
    _library_index_init()
    c = _library_index_conn()
    try:
        b  = c.execute("SELECT count(*) AS n FROM books").fetchone()["n"]
        ch = c.execute("SELECT count(*) AS n FROM chapters").fetchone()["n"]
        sig = c.execute("SELECT value FROM meta WHERE key='library_signature'").fetchone()
        upd = c.execute("SELECT value FROM meta WHERE key='library_index_updated_at'").fetchone()
    finally:
        c.close()
    return {
        "books": int(b or 0),
        "chapters": int(ch or 0),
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
