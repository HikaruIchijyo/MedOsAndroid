"""
AO Surgery Reference router — serves scraped offline corpus.

Endpoints:
  GET /ao/tree              → tree.json (full nav hierarchy)
  GET /ao/page?slug=...     → per-page JSON (title, sections, figures)
  GET /ao/figure?slug=...&fig=...  → stream webp figure
  GET /ao/mesh?name=...     → {slugs: [...]} from mesh_map.json
"""
import json
import re
from pathlib import Path
from functools import lru_cache

from fastapi import APIRouter, HTTPException, Query
from fastapi.responses import FileResponse

from config import AO_DATA_PATH

router = APIRouter(prefix="/ao", tags=["ao"])

_SLUG_RE = re.compile(r"^[a-z0-9][a-z0-9\-/]*$")


def _safe_slug(slug: str) -> Path:
    """Validate slug against path traversal and return absolute path under AO_DATA_PATH."""
    slug = slug.strip("/")
    if not slug or not _SLUG_RE.match(slug) or ".." in slug:
        raise HTTPException(status_code=400, detail="Invalid slug")
    return AO_DATA_PATH / "pages" / slug


@lru_cache(maxsize=1)
def _tree() -> dict:
    p = AO_DATA_PATH / "tree.json"
    if not p.exists():
        return {}
    return json.loads(p.read_text(encoding="utf-8"))


@lru_cache(maxsize=1)
def _mesh_map() -> dict:
    p = AO_DATA_PATH / "mesh_map.json"
    if not p.exists():
        return {}
    return json.loads(p.read_text(encoding="utf-8"))


@router.get("/tree")
def get_tree():
    data = _tree()
    if not data:
        raise HTTPException(status_code=503, detail="AO data not yet scraped — run ao_scrape.py first")
    return data


@router.get("/page")
def get_page(slug: str = Query(..., min_length=1, max_length=300)):
    page_dir = _safe_slug(slug)
    index = page_dir / "index.json"
    if not index.exists():
        raise HTTPException(status_code=404, detail=f"Page not found: {slug}")
    return json.loads(index.read_text(encoding="utf-8"))


@router.get("/children")
def get_children(slug: str = Query(..., min_length=1, max_length=300)):
    """Return list of child pages (sub-directories with index.json) for a given slug."""
    page_dir = _safe_slug(slug)
    if not page_dir.is_dir():
        raise HTTPException(status_code=404, detail=f"Page not found: {slug}")
    children = []
    for child in sorted(page_dir.iterdir()):
        if child.is_dir() and (child / "index.json").exists():
            idx = json.loads((child / "index.json").read_text(encoding="utf-8"))
            children.append({
                "slug": f"{slug}/{child.name}",
                "title": idx.get("title", child.name.replace("-", " ").title()),
            })
    return {"children": children}


@router.get("/figure")
def get_figure(
    slug: str = Query(..., min_length=1, max_length=300),
    fig: str = Query(..., min_length=1, max_length=80),
):
    fig = fig.strip()
    if not re.match(r"^fig-\d+\.webp$", fig):
        raise HTTPException(status_code=400, detail="Invalid figure name")
    page_dir = _safe_slug(slug)
    path = page_dir / fig
    if not path.exists():
        raise HTTPException(status_code=404, detail="Figure not found")
    return FileResponse(str(path), media_type="image/webp")


@router.get("/mesh")
def get_mesh(name: str = Query(..., min_length=1, max_length=200)):
    mm = _mesh_map()
    name_lower = name.lower()
    slugs = mm.get(name_lower, mm.get(name, []))
    return {"slugs": slugs if isinstance(slugs, list) else [slugs]}


@router.get("/bone/{bone_name}")
def get_bone_classification(bone_name: str):
    """Returns static AO/OTA classification data for a named bone."""
    safe = re.sub(r"[^a-z0-9_-]", "", bone_name.lower().replace(" ", "_"))
    if not safe:
        raise HTTPException(status_code=400, detail="Invalid bone name")
    p = AO_DATA_PATH / f"{safe}_classification.json"
    if not p.exists():
        raise HTTPException(status_code=404, detail=f"No classification data for '{bone_name}'")
    data = json.loads(p.read_text(encoding="utf-8"))
    return data.get(safe, data)
