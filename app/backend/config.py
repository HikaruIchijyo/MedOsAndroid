"""
MedOS backend configuration — single source of truth.

All path resolution starts from ROOT, which is computed relative to this file
so the project is fully portable (no machine-specific absolute paths at import time).
Absolute overrides are still accepted via environment variables / .env.
"""
from __future__ import annotations

import os
from functools import lru_cache
from pathlib import Path
from typing import List

from dotenv import load_dotenv

# ── Locate .env relative to this file ─────────────────────────────────────
_HERE = Path(__file__).parent          # backend/
_ENV  = _HERE / ".env"
if _ENV.exists():
    load_dotenv(_ENV)


def _env(key: str, default: str = "") -> str:
    return (os.getenv(key) or default).strip()


# ── Root resolution ────────────────────────────────────────────────────────
# When the project is at  D:\MedOS\app\  the layout is:
#   app/backend/config.py  →  parents[1] = app/  →  parents[2] = MedOS/
# We expose ROOT = the MedOS/ parent so all data paths resolve naturally.
ROOT: Path = Path(_env("MEDOS_ROOT", str(_HERE.parent.parent)))


def _first_existing_path(candidates: list[Path]) -> Path:
    for candidate in candidates:
        try:
            if candidate.exists():
                return candidate
        except OSError:
            continue
    return candidates[0]


def _default_anki_collection() -> Path:
    appdata = os.getenv("APPDATA")
    candidates = [
        ROOT / "data" / "anki" / "collection.anki2",
        ROOT / "data" / "anki" / "User 1" / "collection.anki2",
        ROOT / "Anki2" / "User 1" / "collection.anki2",
        ROOT / "anki" / "collection.anki2",
        ROOT / "anki" / "User 1" / "collection.anki2",
    ]
    if appdata:
        candidates.append(Path(appdata) / "Anki2" / "User 1" / "collection.anki2")
    candidates.append(Path.home() / "AppData" / "Roaming" / "Anki2" / "User 1" / "collection.anki2")
    return _first_existing_path(candidates)

# ── Per-service paths ──────────────────────────────────────────────────────
# Prefer .env overrides; fall back to ROOT-relative defaults.
VECTORSTORE_PATH = Path(_env(
    "VECTORSTORE_PATH",
    str(ROOT / "data" / "faiss" / "books_v1"),
))

ANATOMY_DEFS_PATH = Path(_env(
    "ANATOMY_DEFS_PATH",
    str(ROOT / "data" / "anatomy"),
))

HARRISONS_PATH = Path(_env(
    "HARRISONS_PATH",
    str(_HERE.parent / "public" / "cliniccons_disease_database.json"),
))

LIBRARY_PATH = Path(_env(
    "LIBRARY_PATH",
    str(ROOT / "data" / "books"),
))

LIBRARY_INDEX_DB: Path = _HERE / "library_index.sqlite3"
BOOK_CHAPTER_INDEX_DB: Path = Path(_env(
    "BOOK_CHAPTER_INDEX_DB",
    str(ROOT / "data" / "book_chapter_index.sqlite"),
))

LEXI_DB_PATH_RAW = _env("LEXI_DB_PATH", "")
LEXI_DB_PATH = Path(LEXI_DB_PATH_RAW) if LEXI_DB_PATH_RAW else None

LEXI_CALC_DIR = Path(_env(
    "LEXI_CALC_DIR",
    str(ROOT / "data" / "Lexi" / "calc"),
))
LEXI_CALC_DB = Path(_env(
    "LEXI_CALC_DB",
    str(LEXI_CALC_DIR / "calc.sqlite"),
))

UTD_DB_PATH_RAW = _env("UTD_DB_PATH", "")
UTD_DB_PATH = Path(UTD_DB_PATH_RAW) if UTD_DB_PATH_RAW else None

AMBOSS_DIR_RAW = _env("AMBOSS_DIR", "")
AMBOSS_DIR = Path(AMBOSS_DIR_RAW) if AMBOSS_DIR_RAW else None

STEP1_DB_PATH_RAW = _env("STEP1_DB_PATH", "")
STEP1_DB_PATH = Path(STEP1_DB_PATH_RAW) if STEP1_DB_PATH_RAW else None

STEP2_DB_PATH_RAW = _env("STEP2_DB_PATH", "")
STEP2_DB_PATH = Path(STEP2_DB_PATH_RAW) if STEP2_DB_PATH_RAW else None

STEP3_DB_PATH_RAW = _env("STEP3_DB_PATH", "")
STEP3_DB_PATH = Path(STEP3_DB_PATH_RAW) if STEP3_DB_PATH_RAW else None

# Consolidated data dirs
FAISS_DIR  = Path(_env("FAISS_DIR",  str(ROOT / "data" / "faiss")))
BM25_DIR   = Path(_env("BM25_DIR",   str(ROOT / "data" / "bm25")))
MODELS_DIR = Path(_env("MODELS_DIR", str(ROOT / "models")))

GLOSSARY_DB = Path(_env("GLOSSARY_DB", str(ROOT / "data" / "glossary.db")))
REFERENCE_ENTITIES_DB = Path(_env(
    "REFERENCE_ENTITIES_DB",
    str(ROOT / "data" / "reference_entities.sqlite"),
))
REFERENCE_LOOKUP_DB = Path(_env(
    "REFERENCE_LOOKUP_DB",
    str(ROOT / "data" / "reference_lookup.sqlite"),
))

FIRSTAID_PDF = Path(_env(
    "FIRSTAID_PDF",
    str(LIBRARY_PATH / "USMLE" / "First Aid for the USMLE Step 1 2026.pdf"),
))
FIRSTAID_INDEX_DB = Path(_env(
    "FIRSTAID_INDEX_DB",
    str(ROOT / "data" / "firstaid_index.sqlite"),
))
FIRSTAID_EDITION = _env("FIRSTAID_EDITION", "2026")
FA_SNIPPET_CACHE_DIR = Path(_env(
    "FA_SNIPPET_CACHE_DIR",
    str(ROOT / "data" / "_fa_snippet_cache"),
))

DRUG_REF_DB = Path(_env("DRUG_REF_DB", str(ROOT / "data" / "drug_reference.sqlite")))
MICROMEDEX_DB = Path(_env("MICROMEDEX_DB", str(ROOT / "data" / "Lexi" / "mm" / "imdiMDX_DrugRef.sqlite")))

AO_DATA_PATH = Path(_env("AO_DATA_PATH", str(ROOT / "data" / "ao")))
CONCEPT_LINKS_DB = Path(_env("CONCEPT_LINKS_DB", str(ROOT / "data" / "concept_links.sqlite")))

ANKI_COLLECTION = Path(_env("ANKI_COLLECTION", str(_default_anki_collection())))
ANKI_MEDIA_DIR   = Path(_env("ANKI_MEDIA_DIR", str(ANKI_COLLECTION.parent / "collection.media")))
ANKI_PROGRESS_DB  = ROOT / "data" / "anki_progress.sqlite"
ANKI_USERDECKS_DB = ROOT / "data" / "anki_userdecks.sqlite"

# ── API credentials ────────────────────────────────────────────────────────
NVIDIA_API_KEY  = _env("NVIDIA_API_KEY")
NVIDIA_BASE_URL = _env("NVIDIA_BASE_URL", "https://integrate.api.nvidia.com/v1")
NVIDIA_MODEL    = _env("NVIDIA_MODEL", "meta/llama-3.3-70b-instruct")
GEMINI_API_KEY  = _env("GEMINI_API_KEY")

# ── Server ─────────────────────────────────────────────────────────────────
BACKEND_PORT = int(_env("BACKEND_PORT", "8002"))
_raw_origins = _env("ALLOWED_ORIGINS", "http://localhost:3000")
ALLOWED_ORIGINS: List[str] = [o.strip() for o in _raw_origins.split(",") if o.strip()]

# Auto-add 127.0.0.1:3000 (status server redirects here) and the current LAN IP
# (START.ps1 exports MEDOS_LAN_IP before spawning backend).
_auto_origins = ["http://127.0.0.1:3000"]
_lan_ip = _env("MEDOS_LAN_IP", "")
if _lan_ip:
    _auto_origins.append(f"http://{_lan_ip}:3000")
for _o in _auto_origins:
    if _o not in ALLOWED_ORIGINS:
        ALLOWED_ORIGINS.append(_o)

# ── Embedding / reranker model names ──────────────────────────────────────
EMBED_MODEL    = _env("EMBED_MODEL",    "BAAI/bge-large-en-v1.5")
RERANKER_MODEL = _env("RERANKER_MODEL", "BAAI/bge-reranker-v2-m3")

# ── Thumbnail settings ─────────────────────────────────────────────────────
THUMB_DIR  = LIBRARY_PATH / "_thumbs"
THUMB_SIZE = (240, 320)   # (width, height) in px for WebP cover thumbnails


@lru_cache(maxsize=1)
def describe() -> dict:
    """Return a diagnostic dict of resolved paths (useful for /health)."""
    return {
        "root":           str(ROOT),
        "library":        str(LIBRARY_PATH),
        "vectorstore":    str(VECTORSTORE_PATH),
        "glossary_db":    str(GLOSSARY_DB),
        "reference_entities": str(REFERENCE_ENTITIES_DB),
        "reference_lookup": str(REFERENCE_LOOKUP_DB),
        "firstaid_pdf":   str(FIRSTAID_PDF),
        "firstaid_index": str(FIRSTAID_INDEX_DB),
        "concept_links":  str(CONCEPT_LINKS_DB),
        "faiss_dir":      str(FAISS_DIR),
    }
