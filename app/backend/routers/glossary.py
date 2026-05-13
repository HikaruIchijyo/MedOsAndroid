"""
Glossary router — hover-to-define tooltip endpoint.

Data source: glossary.db (built by scripts/glossary/build_glossary.py).
Lookup is case-insensitive and exact-match on `term`.
SESLHDPR rows take precedence in tie-breaks (source_rank = 0).
"""
from __future__ import annotations

import sqlite3
from functools import lru_cache
from pathlib import Path

from fastapi import APIRouter, HTTPException, Query

from config import GLOSSARY_DB

router = APIRouter(prefix="/glossary", tags=["glossary"])


def _conn() -> sqlite3.Connection:
    if not GLOSSARY_DB.exists():
        raise HTTPException(status_code=503, detail="Glossary DB not built yet. Run scripts/glossary/build_glossary.py")
    c = sqlite3.connect(f"file:{GLOSSARY_DB}?mode=ro", uri=True)
    c.row_factory = sqlite3.Row
    return c


@router.get("/lookup")
def glossary_lookup(term: str = Query(..., min_length=1, max_length=120)):
    """
    Look up a medical term / abbreviation.

    Returns the top match with:
      - term (normalized)
      - expansion (full form for abbreviations)
      - definition (1–2 sentence explanation)
      - source ('SESLHDPR' | 'amboss' | 'utd')
      - source_id (article ID in the originating database, if any)
    """
    try:
        c = _conn()
    except HTTPException:
        raise
    try:
        row = c.execute(
            """
            SELECT term, expansion, definition, source, source_id
            FROM glossary
            WHERE lower(term) = lower(?)
            ORDER BY source_rank ASC, CASE lower(source) WHEN 'seslhdpr' THEN 0 ELSE 1 END
            LIMIT 1
            """,
            (term.strip(),),
        ).fetchone()
    finally:
        c.close()

    if not row:
        raise HTTPException(status_code=404, detail=f"Term '{term}' not found in glossary")

    return dict(row)


@router.get("/search")
def glossary_search(q: str = Query(..., min_length=1, max_length=120), limit: int = Query(10, ge=1, le=50)):
    """Prefix search across all glossary terms (for auto-complete)."""
    try:
        c = _conn()
    except HTTPException:
        raise
    try:
        rows = c.execute(
            """
            SELECT term, expansion, definition, source, source_id
            FROM glossary
            WHERE lower(term) LIKE lower(?)
            ORDER BY source_rank ASC, CASE lower(source) WHEN 'seslhdpr' THEN 0 ELSE 1 END, length(term) ASC
            LIMIT ?
            """,
            (f"{q.strip()}%", limit),
        ).fetchall()
    finally:
        c.close()

    return {"results": [dict(r) for r in rows]}


@router.get("/stats")
def glossary_stats():
    """Return row count and source breakdown."""
    if not GLOSSARY_DB.exists():
        return {"total": 0, "sources": {}, "built": False}
    c = sqlite3.connect(f"file:{GLOSSARY_DB}?mode=ro", uri=True)
    c.row_factory = sqlite3.Row
    try:
        total = c.execute("SELECT count(*) AS n FROM glossary").fetchone()["n"]
        by_source = c.execute(
            "SELECT source, count(*) AS n FROM glossary GROUP BY source ORDER BY n DESC"
        ).fetchall()
    finally:
        c.close()
    return {
        "total": total,
        "sources": {r["source"]: r["n"] for r in by_source},
        "built": True,
    }
