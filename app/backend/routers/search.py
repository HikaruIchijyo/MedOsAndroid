"""
Unified search router — grouped, concept-aware results.

Endpoint: GET /search?q=CHF&scopes=all&grouped=true
Returns results grouped by source (UpToDate / AMBOSS / Books / Q-Bank),
with an optional definition chip from glossary.db at the top when the
query matches a known abbreviation or term.

Also exposes GET /search/related?source=amboss&id=<doc_id> which returns
parallel titles in other sources (used by RelatedRail).
"""
from __future__ import annotations

import difflib
import html
import json
import re
import sqlite3
import struct
from functools import lru_cache
from pathlib import Path
from typing import Optional
from urllib.parse import quote

from fastapi import APIRouter, HTTPException, Query

from config import (
    AMBOSS_DIR,
    ANATOMY_DEFS_PATH,
    CONCEPT_LINKS_DB,
    DRUG_REF_DB,
    GLOSSARY_DB,
    HARRISONS_PATH,
    LEXI_DB_PATH,
    LEXI_CALC_DB,
    BOOK_CHAPTER_INDEX_DB,
    LIBRARY_INDEX_DB,
    ROOT,
    STEP1_DB_PATH,
    STEP2_DB_PATH,
    STEP3_DB_PATH,
    UTD_DB_PATH,
)
import firstaid

router = APIRouter(prefix="/search", tags=["search"])

# Endpoint-level result cache. Keyed by (q_lower, scopes, grouped, limit, fast).
# Repeated identical queries return instantly (sub-millisecond) regardless of
# how heavy the underlying FTS5 work was on the first call.
import collections
_UNIFIED_CACHE_MAX = 512
_unified_search_cache: "collections.OrderedDict[tuple, dict]" = collections.OrderedDict()

def _cache_get(key):
    if key in _unified_search_cache:
        _unified_search_cache.move_to_end(key)
        return _unified_search_cache[key]
    return None

def _cache_put(key, value):
    if key in _unified_search_cache:
        _unified_search_cache.move_to_end(key)
        return
    _unified_search_cache[key] = value
    if len(_unified_search_cache) > _UNIFIED_CACHE_MAX:
        _unified_search_cache.popitem(last=False)

# ── Text helpers (shared across the module) ────────────────────────────────

_MEDICAL_NORMALIZATION = {
    "haem": "hem", "haemo": "hemo", "anaemia": "anemia",
    "paediatric": "pediatric", "oesophagus": "esophagus",
    "foetus": "fetus", "diarrhoea": "diarrhea",
    "tumour": "tumor", "oedema": "edema", "leukaemia": "leukemia",
    "glycaemia": "glycemia", "glycaemic": "glycemic",
}

_DASHBOARD_SCOPE_ALIASES = {
    "all": "all", "uptodate": "uptodate", "utd": "uptodate", "amboss": "amboss",
    "books": "books", "anatomy": "anatomy", "calc": "calc",
    "calculators": "calc", "meds": "drugs", "diseases": "diseases",
    "disease": "diseases", "dx": "diseases",
    "drugs": "drugs", "drug": "drugs", "medications": "drugs",
    "lexi": "lexi", "lexicomp": "lexi", "databases": "all",
    "qbank": "qbank", "q-bank": "qbank",
    "firstaid": "firstaid", "first-aid": "firstaid", "fa": "firstaid",
}

_CALCULATOR_INDEX = [
    {"id": "egfr",       "title": "eGFR (CKD-EPI)",      "subtitle": "Renal function · drug dosing",  "href": "/calculators?q=eGFR",        "search_text": "egfr ckd epi kidney renal creatinine"},
    {"id": "creatinine", "title": "Creatinine Clearance", "subtitle": "Cockcroft-Gault",               "href": "/calculators?q=Creatinine+Clearance", "search_text": "creatinine clearance cockcroft gault renal dosing"},
    {"id": "meld-na",    "title": "MELD-Na",              "subtitle": "Liver disease severity",         "href": "/calculators?q=MELD",         "search_text": "meld na cirrhosis liver transplant"},
    {"id": "curb-65",    "title": "CURB-65",              "subtitle": "Pneumonia severity",             "href": "/calculators?q=CURB",         "search_text": "curb 65 pneumonia cap severity"},
    {"id": "bmi",        "title": "BMI",                  "subtitle": "Body mass index",                "href": "/calculators?q=BMI",          "search_text": "bmi body mass index obesity"},
    {"id": "chads-vasc", "title": "CHA₂DS₂-VASc",        "subtitle": "AF stroke risk",                 "href": "/calculators?q=CHA2DS2",      "search_text": "cha2ds2 vasc af atrial fibrillation stroke anticoagulation"},
    {"id": "wells-dvt",  "title": "Wells DVT",            "subtitle": "Pre-test probability",           "href": "/calculators?q=Wells+DVT",    "search_text": "wells dvt deep vein thrombosis pre-test"},
    {"id": "sofa",       "title": "SOFA Score",           "subtitle": "Organ failure · sepsis",         "href": "/calculators?q=SOFA",         "search_text": "sofa sequential organ failure sepsis icu"},
]

_ACRONYM_STOPWORDS = {"and", "of", "in", "to", "for", "the", "a", "an", "with"}
_UTD_PREF_RANK = {"X": 0, "A": 1, "P": 2, "I": 3}

_GROUP_MAP = {
    "uptodate": "utd", "utd": "utd", "amboss": "amboss",
    "firstaid": "firstaid", "books": "books", "calc": "calc", "qbank": "qbank",
    "abbrev": "abbrev", "drugs": "drugs", "lexi": "lexi",
    "anatomy": "anatomy", "diseases": "diseases",
}

_SOURCE_DIVERSITY_ORDER = [
    "firstaid", "drugs", "utd", "amboss", "books", "calc", "lexi", "anatomy", "diseases", "qbank"
]

_BOOK_AUTHORITY = [
    ("harrison", 80.0), ("braunwald", 72.0), ("robbins", 64.0),
    ("kumar", 58.0), ("davidson", 56.0), ("goldman", 52.0),
    ("cecil", 50.0), ("nelson", 46.0), ("sabiston", 44.0),
    ("mandell", 42.0), ("washington manual", 34.0), ("macleod", 30.0),
]

_QBANK_DEFAULTS = {
    "step1": ROOT / "data" / "uworld" / "STEP-1-2026-march" / "uworldSTEP1-2026-march.db",
    "step2": ROOT / "data" / "uworld" / "STEP2-2026-march" / "uworldSTEP2-2026-march.db",
    "step3": ROOT / "data" / "uworld" / "STEP3-2026-march" / "uworldSTEP3-2026-march.db",
}
_CLINICCONS_REFERENCE_DB = ROOT / "data" / "cliniccons_disease_reference.sqlite"
_GLOBAL_SEARCH_DB = ROOT / "data" / "global_search.sqlite"


def _normalize(text: str) -> str:
    v = (text or "").lower()
    for src, dst in _MEDICAL_NORMALIZATION.items():
        v = v.replace(src, dst)
    v = re.sub(r"[^a-z0-9]+", " ", v)
    return re.sub(r"\s+", " ", v).strip()


def _like_escape(text: str) -> str:
    return (text or "").replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")


def _prefix_upper_bound(text: str) -> str | None:
    if not text:
        return None
    return text[:-1] + chr(ord(text[-1]) + 1)


def _source_group(item: dict) -> str:
    return _GROUP_MAP.get(str(item.get("scope") or ""), str(item.get("scope") or ""))


def _book_authority_bonus(*parts: str) -> float:
    text = _normalize(" ".join(p for p in parts if p))
    return max((bonus for term, bonus in _BOOK_AUTHORITY if term in text), default=0.0)


def _simple_fts_query(query_norm: str) -> str:
    tokens = re.findall(r"[a-z0-9]+", query_norm or "")
    tokens = [tok for tok in tokens if len(tok) >= 2][:8]
    return " ".join(f"{tok}*" for tok in tokens)


def _has_meaningful_token_coverage(query_norm: str, text_norm: str) -> bool:
    tokens = [tok for tok in query_norm.split() if len(tok) >= 3]
    if len(tokens) <= 1:
        return True
    text_tokens = set(text_norm.split())
    hits = sum(1 for tok in tokens if tok in text_tokens or tok in text_norm)
    return hits >= max(2, len(tokens) - 1)


def _load_json_list(value: str | None) -> list:
    if not value:
        return []
    try:
        data = json.loads(value)
    except Exception:
        return []
    return data if isinstance(data, list) else []


def _plain_preview_text(value: str | None) -> str:
    if not value:
        return ""
    text = re.sub(r"(?i)<br\s*/?>", " ", value)
    text = re.sub(r"<[^>]+>", " ", text)
    return re.sub(r"\s+", " ", html.unescape(text)).strip()


def _index_scope_allowed(scopes: set[str], source: str) -> bool:
    if "all" in scopes:
        return True
    alias = "uptodate" if source == "utd" else source
    return alias in scopes or source in scopes


def _preview_from_json(value: str | None) -> dict | None:
    if not value:
        return None
    try:
        data = json.loads(value)
    except Exception:
        return None
    return data if isinstance(data, dict) and data else None


def _display_suggestion(term: str | None) -> str | None:
    if not term:
        return None
    clean = term.strip()
    return clean[:1].upper() + clean[1:] if clean.islower() else clean


def _american_spelling_variant(value: str) -> str | None:
    """Return a common US-medical spelling variant for glossary expansions."""
    text = value or ""
    replacements = (
        ("Haem", "Hem"), ("haem", "hem"),
        ("Anaem", "Anem"), ("anaem", "anem"),
        ("Uraem", "Urem"), ("uraem", "urem"),
        ("Leukaem", "Leukem"), ("leukaem", "leukem"),
        ("Oesoph", "Esoph"), ("oesoph", "esoph"),
        ("Paed", "Ped"), ("paed", "ped"),
        ("Foet", "Fet"), ("foet", "fet"),
    )
    for old, new in replacements:
        text = text.replace(old, new)
    return text if text != value else None


def _medical_query_variants(value: str) -> tuple[str, ...]:
    key = _normalize(value)
    variants: list[str] = []
    if re.search(r"\bdiabetic mellitus\b", key):
        variants.append(re.sub(r"\bdiabetic mellitus\b", "diabetes mellitus", key))
    return tuple(variants)


def _abbr_suggestion(query: str) -> str | None:
    suggestions = _abbr_suggestions(query, 1)
    return suggestions[0] if suggestions else None


def _looks_like_abbreviation_token(query: str) -> bool:
    compact = re.sub(r"[^A-Za-z0-9]", "", query or "")
    return bool(compact and 2 <= len(compact) <= 8 and " " not in (query or "").strip())


def _could_be_abbrev_query(query: str) -> bool:
    compact = re.sub(r"[^A-Za-z0-9]", "", query or "")
    if not compact or len(compact) < 2 or len(compact) > 6:
        return False
    return " " not in (query or "").strip()


def _allow_glossary_abbrev_scan(query: str) -> bool:
    clean = (query or "").strip()
    compact = re.sub(r"[^A-Za-z0-9]", "", clean)
    if not compact or " " in clean:
        return False
    if any(ch.isdigit() for ch in compact):
        return True
    letters = re.sub(r"[^A-Za-z]", "", compact)
    return len(compact) <= 3 or bool(letters and letters.upper() == letters)


def _phrase_acronym(value: str) -> str:
    stop = {"a", "an", "and", "for", "in", "of", "or", "the", "to", "with"}
    clean = re.sub(r"\([^)]*\)", " ", value or "")
    words = [w for w in re.findall(r"[A-Za-z][A-Za-z-]*", clean) if w.lower() not in stop]
    return "".join(word[0].upper() for word in words[:8])


def _normal_abbr(value: str) -> str:
    return re.sub(r"[^a-z0-9]+", "", (value or "").lower())


def _abbr_suggestions_from_index(query: str, limit: int) -> list[str]:
    abbr = _normal_abbr(query)
    if not abbr or not _GLOBAL_SEARCH_DB.exists():
        return []
    try:
        c = sqlite3.connect(f"file:{_GLOBAL_SEARCH_DB}?mode=ro", uri=True)
        c.row_factory = sqlite3.Row
        try:
            rows = c.execute(
                """
                SELECT expansion, source
                FROM abbr_suggestions
                WHERE abbr_norm=?
                  AND source IN ('glossary','firstaid','amboss','utd','drugs','calc','qbank','lexi','diseases')
                ORDER BY weight DESC, length(expansion), expansion
                LIMIT ?
                """,
                (abbr, max(limit, 1)),
            ).fetchall()
        finally:
            c.close()
    except sqlite3.Error:
        return []
    out: list[str] = []
    seen: set[str] = set()
    for row in rows:
        suggestion = _display_suggestion(row["expansion"]) or row["expansion"]
        key = _normalize(suggestion)
        if key and key not in seen:
            seen.add(key)
            out.append(suggestion)
    return out


@lru_cache(maxsize=1)
def _abbr_suggestion_map() -> dict[str, tuple[str, ...]]:
    if not GLOSSARY_DB.exists():
        return {}
    scored: dict[str, dict[str, tuple[int, int, str]]] = {}

    def add(abbr: str, value: str, score: int) -> None:
        abbr_norm = _normal_abbr(abbr)
        if not abbr_norm or not _could_be_abbrev_query(abbr_norm):
            return
        candidate = (value or "").strip()
        if not candidate or len(candidate) > 90:
            return
        candidate = re.sub(r"^patient perspective:\s*", "", candidate, flags=re.I).strip()
        candidate = re.sub(r"\s*\([A-Z0-9-]{2,8}\)\s*$", "", candidate).strip()
        candidate = re.sub(r"^calculator:\s*", "", candidate, flags=re.I).strip()
        us = _american_spelling_variant(candidate)
        if us:
            candidate = us
        key = _normalize(candidate)
        if not key or key == _normalize(abbr_norm):
            return
        bucket = scored.setdefault(abbr_norm, {})
        prev = bucket.get(key)
        item = (score, len(key), candidate)
        if not prev or item[0] > prev[0] or (item[0] == prev[0] and item[1] < prev[1]):
            bucket[key] = item

    try:
        c = sqlite3.connect(f"file:{GLOSSARY_DB}?mode=ro", uri=True)
        c.row_factory = sqlite3.Row
        try:
            rows = c.execute(
                """
                SELECT term, expansion, source_rank
                FROM glossary
                WHERE expansion != ''
                """
            ).fetchall()
        finally:
            c.close()
    except Exception:
        return {}

    for row in rows:
        term = row["term"] or ""
        expansion = row["expansion"] or ""
        rank_penalty = int(row["source_rank"] or 0) * 8
        if _looks_like_abbreviation_token(term):
            add(term, expansion, 240 - rank_penalty)
        term_acr = _phrase_acronym(term)
        if term_acr:
            add(term_acr, term, 210 - rank_penalty)
        expansion_acr = _phrase_acronym(expansion)
        if expansion_acr:
            add(expansion_acr, expansion, 190 - rank_penalty)

    out: dict[str, tuple[str, ...]] = {}
    for abbr, candidates in scored.items():
        ranked = sorted(candidates.values(), key=lambda item: (-item[0], item[1], item[2].lower()))
        out[abbr] = tuple((_display_suggestion(item[2]) or item[2]) for item in ranked[:8])
    return out


@lru_cache(maxsize=512)
def _abbr_suggestions(query: str, limit: int = 5) -> list[str]:
    q = (query or "").strip()
    if not q or not _could_be_abbrev_query(q):
        return []
    indexed = _abbr_suggestions_from_index(q, limit)
    if indexed:
        return indexed[:limit]
    if not _allow_glossary_abbrev_scan(q):
        return []
    if not GLOSSARY_DB.exists():
        return []
    cached = list(_abbr_suggestion_map().get(_normal_abbr(q), ()))
    if cached:
        return cached[:limit]
    q_upper = q.upper()
    seen: set[str] = {_normalize(q)}
    scored: list[tuple[int, int, str]] = []

    def add(value: str, score: int) -> None:
        candidate = (value or "").strip()
        if not candidate:
            return
        if candidate.lower().startswith("patient perspective: "):
            candidate = re.sub(r"^patient perspective:\s*", "", candidate, flags=re.I).strip()
        candidate = re.sub(r"\s*\([A-Z0-9-]{2,8}\)\s*$", "", candidate).strip()
        candidate = re.sub(r"^calculator:\s*", "", candidate, flags=re.I).strip()
        if len(candidate) > 80:
            return
        us = _american_spelling_variant(candidate)
        if us:
            candidate = us
        key = _normalize(candidate)
        if not key or key in seen or key == _normalize(q):
            return
        seen.add(key)
        scored.append((-score, len(key), candidate))

    try:
        c = sqlite3.connect(f"file:{GLOSSARY_DB}?mode=ro", uri=True)
        c.row_factory = sqlite3.Row
        try:
            exact_rows = c.execute(
                """
                SELECT term, expansion, source_rank
                FROM glossary
                WHERE lower(term)=lower(?)
                   OR lower(term) LIKE lower(?)
                   OR lower(expansion) LIKE lower(?)
                ORDER BY source_rank ASC, length(expansion) ASC
                LIMIT 20
                """,
                (q, f"%({q})%", f"%({q})%"),
            ).fetchall()
            for row in exact_rows:
                add(row["expansion"] or row["term"], 240 - int(row["source_rank"] or 0) * 8)

            rows = c.execute(
                """
                SELECT term, expansion, source_rank
                FROM glossary
                WHERE expansion != ''
                  AND length(term) BETWEEN 4 AND 140
                ORDER BY source_rank ASC, length(term) ASC
                LIMIT 40000
                """
            ).fetchall()
        finally:
            c.close()
    except Exception:
        return []

    for row in rows:
        term = row["term"] or ""
        expansion = row["expansion"] or ""
        if _phrase_acronym(term) == q_upper:
            add(term, 210 - int(row["source_rank"] or 0) * 8)
        elif _phrase_acronym(expansion) == q_upper:
            add(expansion, 190 - int(row["source_rank"] or 0) * 8)
        if len(scored) >= limit * 8:
            break

    scored.sort()
    return [_display_suggestion(item[2]) or item[2] for item in scored[:limit]]


def _index_suggestion(qn: str, scopes: set[str]) -> str | None:
    if not qn or not _GLOBAL_SEARCH_DB.exists():
        return None
    try:
        c = sqlite3.connect(f"file:{_GLOBAL_SEARCH_DB}?mode=ro", uri=True)
        c.row_factory = sqlite3.Row
        try:
            if " " not in qn and len(qn) >= 2:
                exact_token = c.execute(
                    "SELECT 1 FROM suggestions WHERE term_norm=? LIMIT 1",
                    (qn,),
                ).fetchone()
                if exact_token:
                    return None
                token_rows = c.execute(
                    """
                    SELECT term
                    FROM suggestions
                    WHERE term_norm LIKE ?
                      AND term_norm != ?
                    ORDER BY length(term_norm), weight DESC, term
                    LIMIT 8
                    """,
                    (f"{_like_escape(qn)}%", qn),
                ).fetchall()
                if token_rows:
                    return _display_suggestion(token_rows[0]["term"])

            title_rows = c.execute(
                """
                SELECT title, source, weight
                FROM entries
                WHERE title_norm LIKE ?
                  AND title_norm != ?
                  AND title_norm NOT LIKE ?
                ORDER BY length(title_norm), weight DESC, title
                LIMIT 16
                """,
                (f"{_like_escape(qn)}%", qn, f"{_like_escape(qn)} %"),
            ).fetchall()
            for r in title_rows:
                if _index_scope_allowed(scopes, r["source"]):
                    return _display_suggestion(r["title"])
        finally:
            c.close()
    except Exception:
        return None
    return None


def _index_suggestions(qn: str, scopes: set[str], limit: int = 5) -> list[str]:
    if not qn or not _GLOBAL_SEARCH_DB.exists():
        return []
    upper = _prefix_upper_bound(qn)
    if not upper:
        return []
    out: list[str] = []
    seen: set[str] = {qn}

    def add(value: str | None) -> None:
        suggestion = _display_suggestion(value)
        key = _normalize(suggestion or "")
        if not suggestion or not key or key in seen:
            return
        seen.add(key)
        out.append(suggestion)

    try:
        c = sqlite3.connect(f"file:{_GLOBAL_SEARCH_DB}?mode=ro", uri=True)
        c.row_factory = sqlite3.Row
        try:
            for r in c.execute(
                """
                SELECT title, source, weight
                FROM entries
                WHERE title_norm >= ?
                  AND title_norm < ?
                  AND title_norm != ?
                ORDER BY
                  CASE source
                    WHEN 'firstaid' THEN 0
                    WHEN 'drugs' THEN 1
                    WHEN 'utd' THEN 2
                    WHEN 'amboss' THEN 3
                    ELSE 4
                  END,
                  length(title_norm),
                  weight DESC,
                  title
                LIMIT ?
                """,
                (qn, upper, qn, max(limit * 5, 25)),
            ).fetchall():
                if not _index_scope_allowed(scopes, r["source"]):
                    continue
                add(r["title"])
                if len(out) >= limit:
                    return out

            if len(qn) >= 2:
                for r in c.execute(
                    """
                    SELECT term, weight
                    FROM suggestions
                    WHERE term_norm >= ?
                      AND term_norm < ?
                      AND term_norm != ?
                    ORDER BY length(term_norm), weight DESC, term
                    LIMIT ?
                    """,
                    (qn, upper, qn, max(limit * 2, 10)),
                ).fetchall():
                    add(r["term"])
                    if len(out) >= limit:
                        return out
        finally:
            c.close()
    except Exception:
        return out
    return out


def _search_suggestions(query: str, qn: str, scopes: set[str], limit: int = 5) -> list[str]:
    out: list[str] = []
    seen: set[str] = {_normalize(query)}
    compact = re.sub(r"[^A-Za-z0-9]", "", query or "")
    abbr_first = _looks_like_abbreviation(query) or any(ch.isdigit() for ch in compact)
    abbr_values = _abbr_suggestions(query, limit)
    index_values = _index_suggestions(qn, scopes, limit)
    values = [*abbr_values, *index_values] if abbr_first else [*index_values, *abbr_values]
    for value in values:
        key = _normalize(value)
        if not key or key in seen:
            continue
        seen.add(key)
        out.append(value)
        if len(out) >= limit:
            break
    return out


def _query_global_index(query: str, qn: str, scopes: set[str], limit: int) -> list[dict] | None:
    if not qn or not _GLOBAL_SEARCH_DB.exists():
        return None
    variant_norms: list[str] = []
    for variant in _query_variants(query):
        vn = _normalize(variant)
        if vn and vn not in variant_norms:
            variant_norms.append(vn)
    if qn not in variant_norms:
        variant_norms.insert(0, qn)
    if len(variant_norms) > 1 and _looks_like_abbreviation(query):
        variant_norms = [vn for vn in variant_norms if vn != qn] + [qn]
    match_queries = [(vn, _simple_fts_query(vn)) for vn in variant_norms]
    match_queries = [(vn, mq) for vn, mq in match_queries if mq]
    if not match_queries:
        return []

    fetch_limit = max(limit * 8, 120)
    row_packets: list[tuple[sqlite3.Row, str, int]] = []
    try:
        c = sqlite3.connect(f"file:{_GLOBAL_SEARCH_DB}?mode=ro", uri=True)
        c.row_factory = sqlite3.Row
        try:
            for variant_index, (variant_norm, match_query) in enumerate(match_queries[:4]):
                rows = c.execute(
                    """
                    SELECT e.*, bm25(entries_fts, 8.0, 2.5, 1.0) AS fts_rank
                    FROM entries_fts
                    JOIN entries e ON e.id = entries_fts.rowid
                    WHERE entries_fts MATCH ?
                    ORDER BY fts_rank
                    LIMIT ?
                    """,
                    (match_query, fetch_limit),
                ).fetchall()
                row_packets.extend((row, variant_norm, variant_index) for row in rows)
        finally:
            c.close()
    except sqlite3.Error:
        return None

    ranked: list[dict] = []
    exact = qn
    q_tokens = [tok for tok in qn.split() if tok]
    seen_entry_keys: set[tuple[str, str, str]] = set()
    for r, matched_norm, variant_index in row_packets:
        source = r["source"]
        if not _index_scope_allowed(scopes, source):
            continue
        entry_key = (str(source), str(r["kind"] or ""), str(r["external_id"] or r["title"] or ""))
        if entry_key in seen_entry_keys:
            continue
        seen_entry_keys.add(entry_key)
        title_n = _normalize(r["title"] or "")
        text_n = _normalize(" ".join(str(r[k] or "") for k in ("title", "subtitle", "search_text")))
        effective_qn = matched_norm or qn
        effective_tokens = [tok for tok in effective_qn.split() if tok]
        token_prefix_hit = all(
            any(tt == qt or tt.startswith(qt) for tt in text_n.split())
            for qt in effective_tokens
        ) if effective_tokens else True
        if not token_prefix_hit and len(effective_tokens) > 1:
            continue

        sc = float(r["weight"] or 0.0)
        sc += max(_score(qn, title_n), _score(effective_qn, title_n) + (35.0 if variant_index else 0.0)) * 1.8
        sc += max(_score(qn, text_n), _score(effective_qn, text_n) + (25.0 if variant_index else 0.0)) * 0.45
        if title_n == exact or title_n == effective_qn:
            sc += 320.0
        elif title_n.startswith(exact) or title_n.startswith(effective_qn):
            sc += 180.0
            sc += max(0.0, 90.0 - (len(title_n) - len(effective_qn)) * 4.0)
        elif exact in title_n or effective_qn in title_n:
            sc += 80.0
        if len(q_tokens) == 1 and title_n.startswith(q_tokens[0]):
            sc += max(0.0, 70.0 - (len(title_n) - len(q_tokens[0])) * 3.0)
        sc -= min(abs(float(r["fts_rank"] or 0.0)) * 4.0, 80.0)
        if source == "firstaid":
            sc += 430.0
            if title_n == exact:
                sc += 220.0
            elif title_n.startswith(exact):
                sc += 150.0
        if r["kind"] == "question":
            sc -= 180.0
        elif r["kind"] == "uworld_table":
            sc += 40.0
        elif r["kind"] == "clinic_image":
            sc += 30.0

        item = {
            "id": r["external_id"],
            "title": r["title"],
            "subtitle": r["subtitle"],
            "href": r["href"],
            "scope": source,
            "kind": r["kind"],
            "search_text": r["search_text"],
            "score": round(sc, 2),
        }
        preview = _preview_from_json(r["preview_json"])
        if preview:
            item["preview"] = preview
        ranked.append(item)

    if _index_scope_allowed(scopes, "firstaid"):
        existing_firstaid_ids = {
            str(item.get("id"))
            for item in ranked
            if item.get("scope") == "firstaid"
        }
        for variant_norm in variant_norms[:4]:
            for region in firstaid.search_regions(variant_norm or query, min(max(limit, 8), 16)):
                heading_id = str(region["heading_id"])
                if heading_id in existing_firstaid_ids:
                    continue
                existing_firstaid_ids.add(heading_id)
                title_n = _normalize(region.get("title") or "")
                body_n = _normalize(region.get("body_text") or "")
                sc = 1500.0 + max(_score(qn, title_n), _score(variant_norm, title_n) + 20.0) * 2.2
                sc += max(_score(qn, body_n), _score(variant_norm, body_n)) * 0.35
                if title_n == exact or title_n == variant_norm:
                    sc += 420.0
                elif title_n.startswith(exact) or title_n.startswith(variant_norm):
                    sc += 260.0
                page = int(region.get("page") or 1)
                ranked.append({
                    "id": heading_id,
                    "title": region.get("title") or "",
                    "subtitle": f"FA {region.get('edition') or '2026'} · p. {page}",
                    "href": f"#firstaid-{heading_id}",
                    "scope": "firstaid",
                    "kind": "region",
                    "search_text": " ".join(str(v or "") for v in (
                        region.get("title"),
                        region.get("hierarchy"),
                        region.get("body_text"),
                    )),
                    "heading_id": int(region["heading_id"]),
                    "page": page,
                    "hierarchy": region.get("hierarchy") or "",
                    "score": round(sc, 2),
                })

    ranked.sort(key=lambda item: (-float(item.get("score") or 0), item["title"].lower()))
    deduped: list[dict] = []
    seen_qbank_titles: set[tuple[str, str]] = set()
    for item in ranked:
        if item.get("scope") == "qbank":
            key = (str(item.get("kind") or ""), _normalize(item.get("title", "")))
            if key in seen_qbank_titles:
                continue
            seen_qbank_titles.add(key)
        deduped.append(item)
    return _rank_flat_results(deduped, query, qn, limit)


def _scope_set(raw: str) -> set[str]:
    parts = {
        _DASHBOARD_SCOPE_ALIASES.get(s.strip().lower(), "")
        for s in (raw or "all").split(",")
    }
    parts.discard("")
    return parts or {"all"}


def _enabled(scopes: set[str], scope: str) -> bool:
    return "all" in scopes or scope in scopes


def _score(query_norm: str, text_norm: str) -> float:
    if not query_norm or not text_norm:
        return 0.0
    s = 0.0
    if query_norm == text_norm:          s += 140.0
    if text_norm.startswith(query_norm): s += 50.0
    if query_norm in text_norm:          s += 65.0
    q_toks = query_norm.split()
    t_toks = set(text_norm.split())
    hits = sum(1 for t in q_toks if t in t_toks)
    s += hits * 18.0
    if q_toks and hits == len(q_toks):
        s += 16.0
    s += difflib.SequenceMatcher(None, query_norm, text_norm).ratio() * 45.0
    return s


def _looks_like_abbreviation(term: str) -> bool:
    clean = (term or "").strip()
    compact = re.sub(r"[^A-Za-z0-9]", "", clean)
    if not compact or len(compact) > 12:
        return False
    letters = re.sub(r"[^A-Za-z]", "", compact)
    if not letters:
        return any(ch.isdigit() for ch in compact)
    return letters.upper() == letters and len(letters) <= 8


def _decode_utd_topic_hits(blob: bytes | None, max_topics: int = 80) -> list[int]:
    """Decode UpToDate's query_topic.topic_hits blob into topic IDs.

    The blob starts with a two-byte count, followed by four-byte big-endian
    topic IDs. Some bundles include extra trailing values; callers dedupe and
    verify against the topic table before returning rows.
    """
    if not blob or len(blob) < 6:
        return []
    count = int.from_bytes(blob[:2], "big", signed=False)
    ids: list[int] = []
    upper = min(len(blob), 2 + (min(count, max_topics) * 4))
    for i in range(2, upper, 4):
        if i + 4 > len(blob):
            break
        tid = struct.unpack(">I", blob[i:i + 4])[0]
        if tid > 0:
            ids.append(tid)
    return ids


@lru_cache(maxsize=512)
def _glossary_expansions(q: str, limit: int = 6) -> list[str]:
    """Return useful hidden query expansions from glossary.db.

    Exact abbreviation matches are preferred. Prefix matches are allowed only
    when they look like real searchable medical terms, so the glossary can
    complete "hypocal" to "Hypocalcemia" without exposing glossary-only rows.
    """
    query = q.strip()
    if not query or not GLOSSARY_DB.exists():
        return []
    query_is_abbrev = _looks_like_abbreviation(query)
    out: list[str] = []
    seen: set[str] = {_normalize(query)}
    try:
        c = sqlite3.connect(f"file:{GLOSSARY_DB}?mode=ro", uri=True)
        c.row_factory = sqlite3.Row
        try:
            rows = c.execute(
                """
                SELECT term, expansion, source_rank
                FROM glossary
                WHERE (
                    lower(term)=lower(?)
                    OR lower(term) LIKE lower(?)
                    OR lower(expansion) LIKE lower(?)
                )
                  AND expansion != ''
                ORDER BY
                  CASE WHEN lower(term)=lower(?) THEN 0 ELSE 1 END,
                  source_rank ASC,
                  length(expansion) ASC
                LIMIT ?
                """,
                (query, f"{query}%", f"{query}%", query, limit * 4),
            ).fetchall()
        finally:
            c.close()
    except Exception:
        return []

    for r in rows:
        term = (r["term"] or "").strip()
        expansion = (r["expansion"] or "").strip()
        if not expansion:
            continue
        exact_abbrev = term.lower() == query.lower() and _looks_like_abbreviation(term)
        query_norm = _normalize(query)
        prefix_term = len(query_norm) >= 6 and " " not in query_norm and _normalize(expansion).startswith(query_norm)
        if not exact_abbrev and not prefix_term:
            continue
        key = _normalize(expansion)
        if key and key not in seen:
            seen.add(key)
            out.append(expansion)
        if not query_is_abbrev and out:
            break
        if len(out) >= limit:
            break
    return out


def _query_variants(query: str) -> list[str]:
    variants = [query]
    seen = {_normalize(query)}
    for variant in _medical_query_variants(query):
        key = _normalize(variant)
        if key and key not in seen:
            seen.add(key)
            variants.append(variant)
    abbr_expansions = _abbr_suggestions(query)
    expansions = abbr_expansions if abbr_expansions else _glossary_expansions(query)
    for expansion in expansions:
        pieces = [expansion]
        if "/" in expansion:
            m = re.match(r"^([^/\s]+)/([^/\s]+)(\s+.+)$", expansion)
            if m:
                left, right, rest = m.groups()
                pieces.extend([f"{left}{rest}", f"{right}{rest}"])
        expanded_pieces = list(pieces)
        for piece in pieces:
            us_piece = _american_spelling_variant(piece)
            if us_piece:
                expanded_pieces.append(us_piece)
        for piece in expanded_pieces:
            key = _normalize(piece)
            if key and key not in seen:
                seen.add(key)
                variants.append(piece)
    return variants


# ── Source queries ─────────────────────────────────────────────────────────

@lru_cache(maxsize=512)
def _query_amboss(q: str, qn: str, limit: int) -> list[dict]:
    if not AMBOSS_DIR:
        return []
    db = AMBOSS_DIR / "amboss-2025.db"
    if not db.exists():
        return []
    c = sqlite3.connect(f"file:{db}?mode=ro", uri=True)
    c.row_factory = sqlite3.Row
    try:
        seen: set[int] = set()
        seen_titles: set[str] = set()
        out: list[dict] = []
        escaped = _like_escape(q.strip())
        for pat in (f"{escaped}%", f"%{escaped}%"):
            rows = c.execute(
                "SELECT id, title FROM Docs WHERE title LIKE ? ESCAPE '\\' ORDER BY title LIMIT ?",
                (pat, limit * 2),
            ).fetchall()
            for r in rows:
                rid = int(r["id"])
                title = (r["title"] or "").strip()
                title_key = _normalize(title)
                if rid in seen or not title or title_key in seen_titles:
                    continue
                seen.add(rid)
                seen_titles.add(title_key)
                out.append({"id": rid, "title": title, "subtitle": "AMBOSS article",
                             "href": f"/amboss?doc={rid}", "scope": "amboss", "kind": "article",
                             "search_text": title})
                if len(out) >= limit:
                    return out

        toc_rows = c.execute(
            """
            SELECT id, name, docId
            FROM TOC
            WHERE docId > 0 AND name LIKE ? ESCAPE '\\'
            ORDER BY name
            LIMIT ?
            """,
            (f"{escaped}%", max(4, limit // 2)),
        ).fetchall()
        for r in toc_rows:
            doc_id = int(r["docId"])
            title = (r["name"] or "").strip()
            title_key = _normalize(title)
            if doc_id in seen or not title or title_key in seen_titles:
                continue
            seen.add(doc_id)
            seen_titles.add(title_key)
            out.append({
                "id": f"toc:{int(r['id'])}",
                "title": title,
                "subtitle": "AMBOSS chapter",
                "href": f"/amboss?doc={doc_id}",
                "scope": "amboss",
                "kind": "chapter",
                "search_text": title,
            })
            if len(out) >= limit:
                return out
        return out
    finally:
        c.close()


@lru_cache(maxsize=512)
def _query_utd(q: str, qn: str, limit: int) -> list[dict]:
    if not UTD_DB_PATH:
        return []
    qf = UTD_DB_PATH / "utdqf.sqlite"
    idx = UTD_DB_PATH / "unidex.en.sqlite"
    out: list[dict] = []
    seen: set[int] = set()
    escaped_qn = _like_escape(qn)

    def append_topic(tid: int, title: str) -> None:
        if tid in seen or not title:
            return
        seen.add(tid)
        out.append({"id": tid, "title": title.strip(), "subtitle": "UpToDate topic",
                    "href": f"/uptodate?t={tid}", "scope": "utd", "kind": "topic",
                    "search_text": title.strip()})

    if idx.exists():
        c = sqlite3.connect(f"file:{idx}?mode=ro", uri=True)
        c.row_factory = sqlite3.Row
        try:
            rows = c.execute(
                """
                SELECT topic_id, title
                FROM topic
                WHERE lower(title) LIKE ?
                ORDER BY
                  CASE WHEN lower(title) LIKE ? THEN 0 ELSE 1 END,
                  lower(title)
                LIMIT ?
                """,
                (f"%{escaped_qn}%", f"{escaped_qn}%", limit),
            ).fetchall()
            for r in rows:
                append_topic(int(r["topic_id"]), r["title"] or "")
                if len(out) >= limit:
                    return out
        finally:
            c.close()

    if qf.exists() and len(out) == 0:
        c = sqlite3.connect(f"file:{qf}?mode=ro", uri=True)
        c.row_factory = sqlite3.Row
        try:
            rows = c.execute(
                "SELECT t, xp, f FROM qf WHERE lower(u) LIKE ? ORDER BY f DESC LIMIT ?",
                (f"{escaped_qn}%", limit),
            ).fetchall()
            for r in rows:
                xp = (r["xp"] or "").strip()
                if not xp.isdigit():
                    continue
                tid = int(xp)
                if tid in seen:
                    continue
                append_topic(tid, r["t"] or "")
        finally:
            c.close()

    if idx.exists() and len(out) == 0 and len(qn) >= 5:
        c = sqlite3.connect(f"file:{idx}?mode=ro", uri=True)
        c.row_factory = sqlite3.Row
        try:
            rows = c.execute(
                """
                SELECT qt.pref, qt.topic_hits, q.weight
                FROM query q
                JOIN query_topic qt ON qt.nqid = q.nqid
                WHERE lower(q.disp) LIKE ?
                   OR lower(coalesce(q.engl, '')) LIKE ?
                ORDER BY q.weight DESC,
                         CASE qt.pref
                           WHEN 'X' THEN 0 WHEN 'A' THEN 1
                           WHEN 'P' THEN 2 WHEN 'I' THEN 3 ELSE 4
                         END
                LIMIT 12
                """,
                (f"{escaped_qn}%", f"{escaped_qn}%"),
            ).fetchall()
            topic_order: list[int] = []
            for r in rows:
                for tid in _decode_utd_topic_hits(r["topic_hits"]):
                    if tid not in seen and tid not in topic_order:
                        topic_order.append(tid)
                    if len(topic_order) >= limit:
                        break
                if len(topic_order) >= limit:
                    break
            if topic_order:
                placeholders = ",".join("?" for _ in topic_order)
                topic_rows = c.execute(
                    f"SELECT topic_id, title FROM topic WHERE topic_id IN ({placeholders})",
                    topic_order,
                ).fetchall()
                titles = {int(r["topic_id"]): r["title"] or "" for r in topic_rows}
                for tid in topic_order:
                    append_topic(tid, titles.get(tid, ""))
                    if len(out) >= limit:
                        return out
        finally:
            c.close()
    return out


@lru_cache(maxsize=512)
def _query_books(qn: str, limit: int) -> list[dict]:
    if not LIBRARY_INDEX_DB.exists():
        return []
    c = sqlite3.connect(str(LIBRARY_INDEX_DB))
    c.row_factory = sqlite3.Row
    try:
        rows = c.execute(
            "SELECT id, title, subtitle FROM books WHERE lower(title) LIKE ? ORDER BY lower(title) LIMIT ?",
            (f"%{_like_escape(qn)}%", limit),
        ).fetchall()
    finally:
        c.close()
    return [
        {
            "id": r["id"], "title": r["title"] or Path(r["id"]).stem,
            "subtitle": r["subtitle"] or "Book", "href": f"/library?path={quote(r['id'])}",
            "scope": "books", "kind": "book", "search_text": r["title"] or "",
        }
        for r in rows
    ]


def _book_chapter_match_query(qn: str) -> str:
    tokens = re.findall(r"[a-z0-9]+", qn or "")
    tokens = [tok for tok in tokens if len(tok) >= 2][:8]
    return " ".join(f"{tok}*" for tok in tokens)


@lru_cache(maxsize=4)
def _ensure_book_chapter_search_indexes(db_path: str, mtime_ns: int) -> None:
    del mtime_ns
    c = sqlite3.connect(db_path, timeout=10)
    try:
        c.execute("CREATE INDEX IF NOT EXISTS idx_headings_parent ON headings(parent_id)")
        c.commit()
    finally:
        c.close()


def _chapter_subtitle(book_title: str, hierarchy: str, page: int | None) -> str:
    parts = [p.strip() for p in (hierarchy or "").split(" > ") if p.strip()]
    parent_path = " > ".join(parts[:-1][-2:])
    bits = [book_title or "Book"]
    if page:
        bits.append(f"p. {page}")
    if parent_path:
        bits.append(parent_path)
    return " · ".join(bits)


@lru_cache(maxsize=512)
def _query_book_chapters(qn: str, limit: int) -> list[dict]:
    if not BOOK_CHAPTER_INDEX_DB.exists():
        return []

    match_query = _book_chapter_match_query(qn)
    if not match_query:
        return []
    fetch_limit = max(limit * 4, 60)
    try:
        db_stat = BOOK_CHAPTER_INDEX_DB.stat()
        _ensure_book_chapter_search_indexes(str(BOOK_CHAPTER_INDEX_DB), db_stat.st_mtime_ns)
    except Exception:
        pass

    def to_result(r: sqlite3.Row) -> dict:
        page = int(r["page"] or 0) or None
        return {
            "id": f"chapter:{r['id']}",
            "title": r["title"] or "",
            "subtitle": _chapter_subtitle(r["book_title"] or "", r["hierarchy"] or "", page),
            "href": r["href"] or f"/library?path={quote(r['book_id'])}" + (f"&page={page}" if page else ""),
            "scope": "books",
            "kind": "chapter",
            "search_text": " ".join(
                str(v or "")
                for v in (r["title"], r["hierarchy"], r["book_title"], r["folder"])
            ),
            "book_id": r["book_id"],
            "page": page,
            "page_end": int(r["page_end"] or 0) or None,
            "depth": int(r["depth"] or 0),
            "hierarchy": r["hierarchy"] or "",
            "has_children": bool(r["has_children"]),
            "book_title": r["book_title"] or "",
            "fts_rank": float(r["rank"]) if "rank" in r.keys() and r["rank"] is not None else 0.0,
        }

    c = sqlite3.connect(f"file:{BOOK_CHAPTER_INDEX_DB}?mode=ro", uri=True)
    c.row_factory = sqlite3.Row
    try:
        exact = qn.strip().lower()
        prefix = f"{exact}%"
        rows = c.execute(
            """
            SELECT h.id, h.book_id, h.title, h.hierarchy, h.page, h.page_end,
                   h.href, h.depth, b.title AS book_title, b.folder,
                   EXISTS(SELECT 1 FROM headings child WHERE child.parent_id=h.id) AS has_children,
                   bm25(heading_fts) AS rank
            FROM heading_fts
            JOIN headings h ON h.id = heading_fts.rowid
            JOIN books b ON b.id = h.book_id
            WHERE heading_fts MATCH ?
            ORDER BY
              CASE
                WHEN lower(h.title)=? THEN 0
                WHEN lower(h.title) LIKE ? THEN 1
                ELSE 2
              END,
              CASE WHEN EXISTS(SELECT 1 FROM headings child WHERE child.parent_id=h.id) THEN 0 ELSE 1 END,
              h.depth ASC,
              rank ASC,
              h.page ASC
            LIMIT ?
            """,
            (match_query, exact, prefix, fetch_limit),
        ).fetchall()
    except sqlite3.Error:
        like = f"%{_like_escape(qn)}%"
        rows = c.execute(
            """
            SELECT h.id, h.book_id, h.title, h.hierarchy, h.page, h.page_end,
                   h.href, h.depth, b.title AS book_title, b.folder,
                   EXISTS(SELECT 1 FROM headings child WHERE child.parent_id=h.id) AS has_children
            FROM headings h
            JOIN books b ON b.id = h.book_id
            WHERE lower(h.search_text) LIKE ?
            ORDER BY h.depth ASC, h.page ASC
            LIMIT ?
            """,
            (like, fetch_limit),
        ).fetchall()
    finally:
        c.close()

    results = [to_result(r) for r in rows]
    if not results:
        return []

    exact = qn.strip().lower()

    def sort_key(item: dict) -> tuple:
        title_norm = _normalize(item.get("title", ""))
        starts = 0 if title_norm.startswith(exact) else 1
        exact_hit = 0 if title_norm == exact else 1
        authority = _book_authority_bonus(item.get("book_title", ""), item.get("subtitle", ""))
        return (
            exact_hit,
            starts,
            -authority,
            int(item.get("depth") or 0),
            item.get("fts_rank", 0.0),
            int(item.get("page") or 999999),
            item.get("title", "").lower(),
        )

    results.sort(key=sort_key)
    diversified: list[dict] = []
    per_book_count: dict[str, int] = {}
    seen_title_book: set[tuple[str, str]] = set()
    for pass_cap in (1, 2, 4):
        for item in results:
            key = (str(item.get("book_id") or ""), _normalize(item.get("title", "")))
            if key in seen_title_book:
                continue
            book_id = str(item.get("book_id") or "")
            if per_book_count.get(book_id, 0) >= pass_cap:
                continue
            seen_title_book.add(key)
            per_book_count[book_id] = per_book_count.get(book_id, 0) + 1
            diversified.append(item)
            if len(diversified) >= limit:
                return diversified
    return diversified[:limit]


@lru_cache(maxsize=512)
def _query_firstaid(qn: str, limit: int) -> list[dict]:
    regions = firstaid.search_regions(qn, limit)
    out: list[dict] = []
    for region in regions:
        page = int(region.get("page") or 1)
        heading_id = int(region["heading_id"])
        out.append({
            "id": heading_id,
            "title": region.get("title") or "",
            "subtitle": " · ".join(filter(None, [
                f"FA {region.get('edition') or '2026'}",
                f"p. {page}",
                str(region.get("hierarchy") or "").split(" > ")[-2] if " > " in str(region.get("hierarchy") or "") else "",
            ])),
            "href": f"#firstaid-{heading_id}",
            "scope": "firstaid",
            "kind": "region",
            "search_text": " ".join(str(v or "") for v in (
                region.get("title"),
                region.get("hierarchy"),
                region.get("body_text"),
                region.get("keywords"),
            )),
            "heading_id": heading_id,
            "page": page,
            "hierarchy": region.get("hierarchy") or "",
        })
    return out


@lru_cache(maxsize=512)
def _query_drugs(qn: str, limit: int) -> list[dict]:
    """Query drug_reference.sqlite FTS5 for drugs matching qn."""
    if not DRUG_REF_DB.exists():
        return []
    try:
        c = sqlite3.connect(f"file:{DRUG_REF_DB}?mode=ro", uri=True)
        c.row_factory = sqlite3.Row
        out: list[dict] = []
        seen: set[int] = set()
        try:
            fts_q = re.sub(r"[^\w\s]", "", qn).strip() + "*"
            if fts_q != "*":
                rows = c.execute(
                    """
                    SELECT qi.drug_id, qi.generic_name, qi.brand_names,
                           qi.drug_class, qi.dose_snippet, d.has_black_box
                    FROM drug_fts
                    JOIN drug_quick_info qi ON qi.drug_id = drug_fts.drug_id
                    JOIN drugs d ON d.drug_id = qi.drug_id
                    WHERE drug_fts MATCH ?
                    ORDER BY rank
                    LIMIT ?
                    """,
                    (fts_q, limit * 2),
                ).fetchall()
                for r in rows:
                    did = int(r["drug_id"])
                    if did in seen:
                        continue
                    seen.add(did)
                    brands   = r["brand_names"] or ""
                    dc       = r["drug_class"] or ""
                    dose     = r["dose_snippet"] or ""
                    subtitle = " · ".join(filter(None, [
                        brands.split(",")[0].strip() if brands else "",
                        dc.split("|")[0].strip()[:30] if dc else "",
                        dose[:60] if dose else "",
                    ])) or "Drug reference"
                    out.append({
                        "id": did, "title": r["generic_name"] or "",
                        "subtitle": subtitle,
                        "href": f"/drugs?id={did}",
                        "scope": "drugs", "kind": "drug",
                        "search_text": f"{r['generic_name']} {brands} {dc}",
                        "has_black_box": bool(r["has_black_box"]),
                        "dose_snippet": dose[:80],
                        "brand_names": brands,
                        "drug_class": dc,
                    })
                    if len(out) >= limit * 2:
                        break
            rows2 = c.execute(
                """
                SELECT qi.drug_id, qi.generic_name, qi.brand_names,
                       qi.drug_class, qi.dose_snippet, d.has_black_box
                FROM drug_quick_info qi
                JOIN drugs d ON d.drug_id = qi.drug_id
                WHERE lower(qi.generic_name) LIKE ?
                   OR lower(qi.brand_names)  LIKE ?
                ORDER BY
                  CASE WHEN lower(qi.generic_name) LIKE ? THEN 0 ELSE 1 END,
                  lower(qi.generic_name)
                LIMIT ?
                """,
                (f"{qn}%", f"%{qn}%", f"{qn}%", limit),
            ).fetchall()
            for r in rows2:
                did = int(r["drug_id"])
                if did in seen:
                    continue
                seen.add(did)
                brands   = r["brand_names"] or ""
                dc       = r["drug_class"] or ""
                dose     = r["dose_snippet"] or ""
                subtitle = " · ".join(filter(None, [
                    brands.split(",")[0].strip() if brands else "",
                    dc.split("|")[0].strip()[:30] if dc else "",
                ])) or "Drug reference"
                out.append({
                    "id": did, "title": r["generic_name"] or "",
                    "subtitle": subtitle,
                    "href": f"/drugs?id={did}",
                    "scope": "drugs", "kind": "drug",
                    "search_text": f"{r['generic_name']} {brands} {dc}",
                    "has_black_box": bool(r["has_black_box"]),
                    "dose_snippet": dose[:80],
                    "brand_names": brands,
                    "drug_class": dc,
                })
                if len(out) >= limit * 2:
                    break
        finally:
            c.close()
        return out
    except Exception:
        return []


def _quote_identifier(name: str) -> str:
    return '"' + str(name).replace('"', '""') + '"'


@lru_cache(maxsize=1)
def _lexi_search_tables() -> tuple[tuple[str, str], ...]:
    if not LEXI_DB_PATH or not LEXI_DB_PATH.exists():
        return tuple()
    c = sqlite3.connect(f"file:{LEXI_DB_PATH}?mode=ro", uri=True)
    try:
        tables = [r[0] for r in c.execute("SELECT name FROM sqlite_master WHERE type='table'").fetchall()]
        out: list[tuple[str, str]] = []
        candidates = ("title", "name", "term", "display_name", "generic_name", "brand_name")
        for table in tables:
            cols = [r[1] for r in c.execute(f"PRAGMA table_info({_quote_identifier(table)})").fetchall()]
            for col in candidates:
                if col in cols:
                    out.append((table, col))
                    break
        return tuple(out)
    finally:
        c.close()


@lru_cache(maxsize=256)
def _query_lexi(q: str, qn: str, limit: int) -> list[dict]:
    if not LEXI_DB_PATH or not LEXI_DB_PATH.exists():
        return []
    table_cols = _lexi_search_tables()
    if not table_cols:
        return []

    c = sqlite3.connect(f"file:{LEXI_DB_PATH}?mode=ro", uri=True)
    c.row_factory = sqlite3.Row
    out: list[dict] = []
    seen: set[str] = set()
    try:
        escaped = _like_escape(q.strip())
        patterns = (f"{escaped}%", f"%{escaped}%") if len(qn) >= 4 else (f"{escaped}%",)
        for pattern in patterns:
            for table, col in table_cols[:24]:
                rows = c.execute(
                    f"SELECT {_quote_identifier(col)} AS term FROM {_quote_identifier(table)} "
                    f"WHERE {_quote_identifier(col)} LIKE ? ESCAPE '\\' LIMIT ?",
                    (pattern, min(8, limit)),
                ).fetchall()
                for r in rows:
                    term = (r["term"] or "").strip()
                    key = _normalize(term)
                    if not key or key in seen:
                        continue
                    seen.add(key)
                    out.append({
                        "id": f"{table}:{term}",
                        "title": term,
                        "subtitle": f"Lexicomp · {table}",
                        "href": f"/lexi?q={quote(term)}",
                        "scope": "lexi",
                        "kind": "term",
                        "search_text": term,
                    })
                    if len(out) >= limit:
                        return out
    finally:
        c.close()
    return out


@lru_cache(maxsize=1)
def _lexi_calc_catalog() -> tuple[dict, ...]:
    out: list[dict] = []
    seen: set[str] = set()
    if not LEXI_CALC_DB.exists():
        lexi_rows: list[sqlite3.Row] = []
    else:
        c = sqlite3.connect(f"file:{LEXI_CALC_DB}?mode=ro", uri=True)
        c.row_factory = sqlite3.Row
        try:
            lexi_rows = c.execute(
                """
                SELECT d.id, d.title, group_concat(ii.name, ' ') AS categories
                FROM document d
                JOIN chapter c ON c.id = d.chapter_id
                LEFT JOIN indexitem_document iid ON iid.document_id = d.id
                LEFT JOIN indexitem ii ON ii.id = iid.indexitem_id
                WHERE c.title = 'Calculator'
                GROUP BY d.id, d.title
                ORDER BY lower(d.title)
                """
            ).fetchall()
        finally:
            c.close()
    for r in lexi_rows:
        title = (r["title"] or "").strip()
        if not title:
            continue
        key = _normalize(title)
        seen.add(key)
        out.append({
            "id": str(r["id"]),
            "title": title,
            "categories": r["categories"] or "",
            "description": "",
            "source": "lexi",
        })

    catalog_path = ROOT / "data" / "WSA" / "mdcalc-live" / "catalog" / "mdcalc-live-catalog.compact.json"
    try:
        raw = json.loads(catalog_path.read_text(encoding="utf-8"))
    except Exception:
        raw = {}
    for calc in raw.get("calculators") or []:
        if not isinstance(calc, dict):
            continue
        title = str(calc.get("title") or calc.get("shortTitle") or "").strip()
        if not title:
            continue
        key = _normalize(title)
        if key in seen:
            continue
        seen.add(key)
        systems = calc.get("systems") if isinstance(calc.get("systems"), list) else []
        diseases = calc.get("diseases") if isinstance(calc.get("diseases"), list) else []
        categories = " ".join(str(v) for v in [*systems, *diseases] if v)
        description = str(calc.get("description") or calc.get("mediumDescription") or calc.get("shortDescription") or "")
        abbrev = " ".join(str(v) for v in (calc.get("searchAbbreviations") or []) if v)
        out.append({
            "id": f"mdcalc_{calc.get('id')}",
            "title": title,
            "categories": categories,
            "description": description,
            "source": "mdcalc-live",
            "search_text": " ".join([title, str(calc.get("shortTitle") or ""), categories, description, abbrev]),
        })
    return tuple(out)


@lru_cache(maxsize=256)
def _query_lexi_calcs(qn: str, limit: int) -> list[dict]:
    out: list[dict] = []
    for calc in _lexi_calc_catalog():
        title = calc["title"]
        categories = calc.get("categories") or ""
        search_text = calc.get("search_text") or f"{title} {categories} {calc.get('description') or ''}"
        text = _normalize(search_text)
        if not qn or not _has_meaningful_token_coverage(qn, text) or _score(qn, text) < 35:
            continue
        is_mdcalc = calc.get("source") == "mdcalc-live"
        out.append({
            "id": f"lexi-calc:{calc['id']}",
            "title": title,
            "subtitle": ("MDCalc calculator" if is_mdcalc else "Lexi calculator") + (f" · {categories.split(' ')[0]}" if categories else ""),
            "href": f"/calculators?q={quote(title)}",
            "scope": "calc",
            "kind": "calculator",
            "search_text": search_text,
        })
    out.sort(key=lambda item: (-_score(qn, _normalize(item["search_text"])), item["title"].lower()))
    return out[:limit]


@lru_cache(maxsize=1)
def _anatomy_catalog() -> tuple[dict, ...]:
    candidates: list[dict] = []
    if ANATOMY_DEFS_PATH.exists() and ANATOMY_DEFS_PATH.is_dir():
        for f in ANATOMY_DEFS_PATH.glob("*.txt"):
            title = f.stem.replace("_", " ")
            candidates.append({
                "id": f.stem,
                "title": title,
                "subtitle": "Anatomy structure",
                "href": f"/anatomy?structure={quote(title)}",
                "scope": "anatomy",
                "kind": "structure",
                "search_text": title,
            })

    public_defs = Path(__file__).resolve().parents[2] / "public" / "anatomy_defs.json"
    if public_defs.exists():
        try:
            raw = json.loads(public_defs.read_text(encoding="utf-8"))
        except Exception:
            raw = {}
        if isinstance(raw, dict):
            seen = {_normalize(item["title"]) for item in candidates}
            for title, definition in raw.items():
                clean = str(title or "").strip()
                key = _normalize(clean)
                if not clean or key in seen:
                    continue
                seen.add(key)
                candidates.append({
                    "id": clean,
                    "title": clean,
                    "subtitle": "Anatomy structure",
                    "href": f"/anatomy?structure={quote(clean)}",
                    "scope": "anatomy",
                    "kind": "structure",
                    "search_text": f"{clean} {str(definition or '')[:240]}",
                })
    return tuple(candidates)


@lru_cache(maxsize=256)
def _query_anatomy(qn: str, limit: int) -> list[dict]:
    hits = [item for item in _anatomy_catalog() if _score(qn, _normalize(item["search_text"])) >= 45]
    hits.sort(key=lambda item: (-_score(qn, _normalize(item["search_text"])), item["title"].lower()))
    return hits[:limit]


@lru_cache(maxsize=1)
def _disease_catalog() -> tuple[dict, ...]:
    if not HARRISONS_PATH.exists():
        return tuple()
    try:
        raw = json.loads(HARRISONS_PATH.read_text(encoding="utf-8"))
    except Exception:
        return tuple()
    rows = raw if isinstance(raw, list) else raw.get("diseases", [])
    out: list[dict] = []
    iter_rows = rows if isinstance(rows, list) else []
    for d in iter_rows:
        if not isinstance(d, dict):
            continue
        name = (d.get("disease_name") or d.get("name") or "").strip()
        if not name:
            continue
        points = d.get("clinical_synthesis")
        if not isinstance(points, list):
            points = d.get("harrisons_synthesis")
        point_text = " ".join(str(p) for p in points[:3]) if isinstance(points, list) else ""
        organ = d.get("primary_organ") or ""
        system = d.get("primary_system") or ""
        subtitle = " · ".join(str(v) for v in (system, organ) if v) or "Disease reference"
        out.append({
            "id": name,
            "title": name,
            "subtitle": subtitle,
            "href": f"/diseases?disease={quote(name)}",
            "scope": "diseases",
            "kind": "disease",
            "search_text": f"{name} {system} {organ} {point_text}",
        })
    return tuple(out)


@lru_cache(maxsize=256)
def _query_diseases(qn: str, limit: int) -> list[dict]:
    hits = [item for item in _disease_catalog() if _score(qn, _normalize(item["search_text"])) >= 45]
    hits.sort(key=lambda item: (-_score(qn, _normalize(item["search_text"])), item["title"].lower()))
    return hits[:limit]


def _cliniccons_image_payloads(images_json: str | None) -> list[dict]:
    out: list[dict] = []
    for item in _load_json_list(images_json):
        if not isinstance(item, dict):
            continue
        filename = Path(str(item.get("filename") or "")).name
        if not filename:
            continue
        title = str(item.get("title") or Path(filename).stem.replace("_", " ")).strip()
        try:
            match_score = float(item.get("match_score")) if item.get("match_score") is not None else None
        except (TypeError, ValueError):
            match_score = None
        out.append({
            "title": title,
            "url": f"/cliniccons/image/{filename}",
            "filename": filename,
            "match_score": match_score,
        })
    return out


@lru_cache(maxsize=1)
def _cliniccons_image_catalog() -> tuple[dict, ...]:
    if not _CLINICCONS_REFERENCE_DB.exists():
        return tuple()

    c = sqlite3.connect(f"file:{_CLINICCONS_REFERENCE_DB}?mode=ro", uri=True)
    c.row_factory = sqlite3.Row
    try:
        rows = c.execute(
            """
            SELECT 'algorithm' AS row_kind, a.document_id AS doc_id, a.title,
                   '' AS disease_name, a.content_preview, '' AS primary_system,
                   '' AS primary_organ, a.images_json
            FROM algorithms a
            WHERE a.images_json IS NOT NULL AND a.images_json != ''
            UNION ALL
            SELECT 'disease_algorithm' AS row_kind,
                   COALESCE(da.algorithm_document_id, da.disease_document_id) AS doc_id,
                   da.title, d.disease_name, d.content_preview, d.primary_system,
                   d.primary_organ, da.images_json
            FROM disease_algorithms da
            LEFT JOIN diseases d ON d.document_id = da.disease_document_id
            WHERE da.images_json IS NOT NULL AND da.images_json != ''
            """
        ).fetchall()
    finally:
        c.close()

    out: list[dict] = []
    for r in rows:
        title = (r["title"] or "").strip()
        disease = (r["disease_name"] or "").strip()
        system = (r["primary_system"] or "").strip()
        organ = (r["primary_organ"] or "").strip()
        preview = (r["content_preview"] or "").strip()
        parent_text = " ".join([title, disease, system, organ, preview])

        for image in _cliniccons_image_payloads(r["images_json"]):
            image_title = str(image.get("title") or "").strip()
            filename = str(image.get("filename") or "")
            combined_text = " ".join([parent_text, image_title, Path(filename).stem])

            raw_match = image.get("match_score")
            display = image_title or title
            display = display or disease or Path(filename).stem.replace("_", " ")
            if "algorithm" not in display.lower() and "image" not in display.lower():
                display = f"{display} algorithm image"
            subtitle_bits = ["Clinic Consult image"]
            if disease and disease.lower() not in display.lower():
                subtitle_bits.append(disease)
            elif system:
                subtitle_bits.append(system)
            out.append({
                "id": f"clinic-image:{filename}",
                "title": display,
                "subtitle": " · ".join(subtitle_bits),
                "href": image["url"],
                "scope": "diseases",
                "kind": "clinic_image",
                "search_text": combined_text,
                "preview": {
                    "type": "image",
                    "title": display,
                    "url": image["url"],
                    "caption": " · ".join(filter(None, [disease, system or organ])),
                    "source": "Clinic Consult",
                },
                "image_title": image_title,
                "filename": filename,
                "raw_match": raw_match,
            })
    return tuple(out)


@lru_cache(maxsize=256)
def _query_cliniccons_images(qn: str, limit: int) -> list[dict]:
    if len(qn) < 2:
        return []

    scored: list[tuple[float, dict]] = []
    for item in _cliniccons_image_catalog():
        combined_text = item.get("search_text") or item.get("title") or ""
        combined_norm = _normalize(combined_text)
        image_norm = _normalize(f"{item.get('image_title') or ''} {Path(str(item.get('filename') or '')).stem}")
        combined_score = max(_score(qn, combined_norm), _score(qn, image_norm))
        if combined_score < 38 and qn not in combined_norm:
            continue
        if not _has_meaningful_token_coverage(qn, combined_norm) and combined_score < 95:
            continue

        raw_match = item.get("raw_match")
        if isinstance(raw_match, (int, float)) and raw_match < 0.7 and _score(qn, image_norm) < 90:
            continue
        scored.append((combined_score + (float(raw_match or 0) * 12.0), item))

    scored.sort(key=lambda pair: (-pair[0], pair[1]["title"].lower()))
    out: list[dict] = []
    seen_files: set[str] = set()
    for _score_value, item in scored:
        filename = str(item["id"]).split("clinic-image:", 1)[-1].lower()
        if filename in seen_files:
            continue
        seen_files.add(filename)
        out.append({k: v for k, v in item.items() if k not in {"image_title", "filename", "raw_match"}})
        if len(out) >= limit:
            break
    return out


def _qbank_paths() -> tuple[tuple[str, Path], ...]:
    configured = {
        "step1": STEP1_DB_PATH,
        "step2": STEP2_DB_PATH,
        "step3": STEP3_DB_PATH,
    }
    out: list[tuple[str, Path]] = []
    for key in ("step2", "step1", "step3"):
        path = configured.get(key) or _QBANK_DEFAULTS[key]
        if path and path.exists():
            out.append((key, path))
    return tuple(out)


def _qbank_visual_index_path(bank: str) -> Path:
    return Path(__file__).resolve().parents[1] / f"qbank_visual_index_{bank}.sqlite3"


@lru_cache(maxsize=1)
def _uworld_exhibit_catalog() -> tuple[dict, ...]:
    out: list[dict] = []
    for bank, _db_path in _qbank_paths():
        index_path = _qbank_visual_index_path(bank)
        if not index_path.exists():
            continue
        c = sqlite3.connect(f"file:{index_path}?mode=ro", uri=True)
        c.row_factory = sqlite3.Row
        try:
            rows = c.execute(
                "SELECT term, payload FROM visual_terms WHERE kind='exhibit'"
            ).fetchall()
        except sqlite3.Error:
            rows = []
        finally:
            c.close()

        for row in rows:
            try:
                payload = json.loads(row["payload"])
            except Exception:
                continue
            if not isinstance(payload, dict) or payload.get("kind") != "exhibit":
                continue
            exhibit_id = str(payload.get("exhibit_id") or "").strip()
            if not re.fullmatch(r"\d{3,8}", exhibit_id):
                continue
            out.append({
                **payload,
                "db": bank,
                "term": payload.get("term") or row["term"] or "",
                "title": payload.get("title") or payload.get("term") or row["term"] or f"UWorld table {exhibit_id}",
                "exhibit_id": exhibit_id,
            })
    return tuple(out)


@lru_cache(maxsize=4096)
def _qbank_exhibit_table_html(bank: str, exhibit_id: str, qid: int | None) -> str:
    if bank not in {"step1", "step2", "step3"} or not qid:
        return ""
    try:
        from qbank_reader import _clean_html, _decrypt_qbank_html, _rewrite_media_links
    except Exception:
        return ""

    db_path = dict(_qbank_paths()).get(bank)
    if not db_path or not db_path.exists():
        return ""

    c = sqlite3.connect(f"file:{db_path}?mode=ro", uri=True)
    c.row_factory = sqlite3.Row
    try:
        row = c.execute(
            "SELECT question, explanation FROM Questions WHERE id=?",
            (qid,),
        ).fetchone()
    except sqlite3.Error:
        row = None
    finally:
        c.close()
    if not row:
        return ""

    patterns = [
        re.compile(
            rf'(?is)<div\b[^>]*\bid=["\']div_[tT]{re.escape(exhibit_id)}["\'][^>]*>.*?</div>'
        ),
        re.compile(
            rf'(?is)<table\b[^>]*\bid=["\'][^"\']*[tT]{re.escape(exhibit_id)}[^"\']*["\'][^>]*>.*?</table>'
        ),
    ]
    for payload in (row["question"], row["explanation"]):
        source = _decrypt_qbank_html(int(qid), payload)
        if not source or exhibit_id not in source:
            continue
        for pattern in patterns:
            match = pattern.search(source)
            if not match:
                continue
            fragment = _clean_html(_rewrite_media_links(int(qid), match.group(0)))
            table_match = re.search(r"(?is)<table\b.*?</table>", fragment)
            if table_match:
                return table_match.group(0)
    return ""


@lru_cache(maxsize=256)
def _query_uworld_tables(qn: str, limit: int) -> list[dict]:
    if len(qn) < 2:
        return []

    candidates: list[tuple[float, dict]] = []
    for item in _uworld_exhibit_catalog():
        text = " ".join(str(item.get(k) or "") for k in ("term", "title", "db"))
        text_norm = _normalize(text)
        sc = _score(qn, text_norm)
        if sc < 38 and qn not in text_norm:
            continue
        if not _has_meaningful_token_coverage(qn, text_norm) and sc < 90:
            continue
        candidates.append((sc, item))

    candidates.sort(key=lambda pair: (-pair[0], str(pair[1].get("title") or "").lower()))
    out: list[dict] = []
    seen: set[tuple[str, str]] = set()
    seen_titles: set[str] = set()
    for _candidate_score, item in candidates[: max(limit * 8, 48)]:
        bank = str(item.get("db") or "")
        exhibit_id = str(item.get("exhibit_id") or "")
        key = (bank, exhibit_id)
        if key in seen:
            continue
        seen.add(key)
        qid_raw = item.get("qid")
        try:
            qid = int(qid_raw) if qid_raw else None
        except (TypeError, ValueError):
            qid = None
        title = str(item.get("title") or item.get("term") or f"UWorld table {exhibit_id}").strip()
        title_key = _normalize(title)
        if title_key in seen_titles:
            continue
        seen_titles.add(title_key)
        href = f"/qbank/exhibit/{exhibit_id}?db={bank}"
        out.append({
            "id": f"uworld-table:{bank}:{exhibit_id}",
            "title": title,
            "subtitle": f"UWorld table · {bank.upper()}",
            "href": href,
            "scope": "qbank",
            "kind": "uworld_table",
            "search_text": f"{title} {item.get('term') or ''} {bank} {qid or ''}",
            "preview": {
                "type": "frame",
                "title": title,
                "url": href,
                "caption": f"UWorld table · {bank.upper()}",
                "source": "UWorld",
            },
        })
        if len(out) >= limit:
            break
    return out


@lru_cache(maxsize=256)
def _query_qbank(qn: str, limit: int) -> list[dict]:
    match_query = _simple_fts_query(qn)
    if not match_query:
        return []

    out: list[dict] = []
    seen_question_titles: set[str] = set()
    per_bank = max(3, min(10, limit // 2))
    for bank, db_path in _qbank_paths():
        c = sqlite3.connect(f"file:{db_path}?mode=ro", uri=True)
        c.row_factory = sqlite3.Row
        seen_ids: set[int] = set()
        snippets: dict[int, str] = {}
        try:
            try:
                fts_rows = c.execute(
                    """
                    SELECT contentId, content, typeText
                    FROM Search
                    WHERE Search MATCH ?
                    LIMIT ?
                    """,
                    (match_query, per_bank * 8),
                ).fetchall()
            except sqlite3.Error:
                fts_rows = []

            ids: list[int] = []
            for r in fts_rows:
                qid = int(r["contentId"] or 0)
                if qid <= 0 or qid in seen_ids:
                    continue
                seen_ids.add(qid)
                ids.append(qid)
                snippet = re.sub(r"\s+", " ", str(r["content"] or "")).strip()
                if snippet:
                    snippets[qid] = snippet[:180]
                if len(ids) >= per_bank:
                    break

            if ids:
                placeholders = ",".join("?" for _ in ids)
                q_rows = c.execute(
                    f"""
                    SELECT q.id, q.title, subj.name AS subject_name, sys.name AS system_name
                    FROM Questions q
                    LEFT JOIN Subjects subj ON subj.id=q.subId
                    LEFT JOIN Systems sys ON sys.id=q.sysId
                    WHERE q.id IN ({placeholders})
                    """,
                    ids,
                ).fetchall()
                by_id = {int(r["id"]): r for r in q_rows}
                for qid in ids:
                    r = by_id.get(qid)
                    if not r:
                        continue
                    subject = r["subject_name"] or ""
                    system = r["system_name"] or ""
                    snippet = snippets.get(qid, "")
                    title = (r["title"] or f"Question {qid}").strip()
                    title_key = _normalize(title)
                    if title_key in seen_question_titles:
                        continue
                    seen_question_titles.add(title_key)
                    out.append({
                        "id": f"{bank}:{qid}",
                        "title": title,
                        "subtitle": " · ".join(filter(None, [bank.upper(), subject, system])),
                        "href": f"/qbank?db={bank}&qid={qid}",
                        "scope": "qbank",
                        "kind": "question",
                        "search_text": f"{title} {subject} {system} {snippet}",
                    })

            if len(out) >= limit:
                break

            like = f"%{_like_escape(qn)}%"
            fallback_rows = c.execute(
                """
                SELECT q.id, q.title, subj.name AS subject_name, sys.name AS system_name
                FROM Questions q
                LEFT JOIN Subjects subj ON subj.id=q.subId
                LEFT JOIN Systems sys ON sys.id=q.sysId
                WHERE q.title LIKE ? ESCAPE '\\'
                   OR subj.name LIKE ? ESCAPE '\\'
                   OR sys.name LIKE ? ESCAPE '\\'
                ORDER BY q.id
                LIMIT ?
                """,
                (like, like, like, per_bank),
            ).fetchall()
            for r in fallback_rows:
                qid = int(r["id"])
                key = f"{bank}:{qid}"
                if any(item["id"] == key for item in out):
                    continue
                subject = r["subject_name"] or ""
                system = r["system_name"] or ""
                title = (r["title"] or f"Question {qid}").strip()
                title_key = _normalize(title)
                if title_key in seen_question_titles:
                    continue
                seen_question_titles.add(title_key)
                out.append({
                    "id": key,
                    "title": title,
                    "subtitle": " · ".join(filter(None, [bank.upper(), subject, system])),
                    "href": f"/qbank?db={bank}&qid={qid}",
                    "scope": "qbank",
                    "kind": "question",
                    "search_text": f"{title} {subject} {system}",
                })
                if len(out) >= limit:
                    break
        finally:
            c.close()
        if len(out) >= limit:
            break

    out.sort(key=lambda item: (-_score(qn, _normalize(item["search_text"])), item["title"].lower()))
    return out[:limit]


def _query_calcs(qn: str, limit: int) -> list[dict]:
    native = [
        {**c, "scope": "calc", "kind": "calculator"}
        for c in _CALCULATOR_INDEX
        if _has_meaningful_token_coverage(qn, _normalize(c["search_text"]))
        and (qn in _normalize(c["search_text"]) or _score(qn, _normalize(c["search_text"])) >= 35)
    ]
    combined = native + _query_lexi_calcs(qn, max(limit - len(native), 0) or limit)
    seen: set[str] = set()
    out: list[dict] = []
    for item in sorted(combined, key=lambda x: (-_score(qn, _normalize(x["search_text"])), x["title"].lower())):
        key = _normalize(item["title"])
        if not key or key in seen:
            continue
        seen.add(key)
        out.append(item)
        if len(out) >= limit:
            break
    return out


def _query_abbreviations(q: str, limit: int = 8) -> list[dict]:
    """
    Prefix-match query against the SESLHDPR glossary abbreviations.
    Returns result items to show in the 'abbrev' search group.
    Only returns rows that have a non-empty expansion so the result is useful.
    """
    if not GLOSSARY_DB.exists():
        return []
    try:
        c = sqlite3.connect(f"file:{GLOSSARY_DB}?mode=ro", uri=True)
        c.row_factory = sqlite3.Row
        try:
            rows = c.execute(
                """
                SELECT term, expansion, definition, source_rank
                FROM glossary
                WHERE lower(term) LIKE lower(?)
                  AND expansion != ''
                ORDER BY source_rank ASC, length(term) ASC
                LIMIT ?
                """,
                (f"{q.strip()}%", limit),
            ).fetchall()
        finally:
            c.close()
        out: list[dict] = []
        seen: set[str] = set()
        for r in rows:
            if not _looks_like_abbreviation(r["term"]):
                continue
            key = r["term"].upper()
            if key in seen:
                continue
            seen.add(key)
            out.append({
                "id": r["term"],
                "title": r["term"],
                "subtitle": r["expansion"],
                "href": f"#abbrev-{r['term']}",
                "scope": "abbrev",
                "kind": "abbreviation",
                "search_text": f"{r['term']} {r['expansion']}",
            })
        return out
    except Exception:
        return []


def _glossary_chip(term: str) -> Optional[dict]:
    """Return a glossary definition chip if the term matches, or None."""
    if not GLOSSARY_DB.exists():
        return None
    try:
        c = sqlite3.connect(f"file:{GLOSSARY_DB}?mode=ro", uri=True)
        c.row_factory = sqlite3.Row
        try:
            row = c.execute(
                """
                SELECT term, expansion, definition, source, source_id
                FROM glossary
                WHERE lower(term)=lower(?)
                ORDER BY source_rank ASC, CASE lower(source) WHEN 'seslhdpr' THEN 0 ELSE 1 END
                LIMIT 1
                """,
                (term.strip(),),
            ).fetchone()
        finally:
            c.close()
        if row:
            return dict(row)
    except Exception:
        pass
    return None


def warm_search_indexes() -> None:
    """Light warm-up - cheap catalogs + OS page cache for every search SQLite.
    Runs synchronously at boot (~1-2s) so the backend is responsive quickly.
    The heavier query-level warm-up is dispatched to a background thread."""
    try:
        _disease_catalog()
        _cliniccons_image_catalog()
        _uworld_exhibit_catalog()
        _anatomy_catalog()
        _lexi_calc_catalog()
    except Exception:
        pass

    # Touch every per-source SQLite with a tiny query so its pages are hot.
    _touch_queries: list[tuple[Path, str]] = [
        (GLOSSARY_DB,            "SELECT term FROM glossary LIMIT 1"),
        (BOOK_CHAPTER_INDEX_DB,  "SELECT name FROM sqlite_master WHERE type='table' LIMIT 1"),
        (LIBRARY_INDEX_DB,       "SELECT name FROM sqlite_master WHERE type='table' LIMIT 1"),
        (CONCEPT_LINKS_DB,       "SELECT name FROM sqlite_master WHERE type='table' LIMIT 1"),
        (DRUG_REF_DB,            "SELECT name FROM sqlite_master WHERE type='table' LIMIT 1"),
        (LEXI_CALC_DB,           "SELECT name FROM sqlite_master WHERE type='table' LIMIT 1"),
        (STEP1_DB_PATH,          "SELECT name FROM sqlite_master WHERE type='table' LIMIT 1"),
        (STEP2_DB_PATH,          "SELECT name FROM sqlite_master WHERE type='table' LIMIT 1"),
        (STEP3_DB_PATH,          "SELECT name FROM sqlite_master WHERE type='table' LIMIT 1"),
        (ROOT / "data" / "global_search.sqlite",
                                 "SELECT name FROM sqlite_master WHERE type='table' LIMIT 1"),
        (ROOT / "data" / "firstaid_index.sqlite",
                                 "SELECT name FROM sqlite_master WHERE type='table' LIMIT 1"),
    ]
    for db_path, sql in _touch_queries:
        try:
            if not db_path or not Path(db_path).exists():
                continue
            con = sqlite3.connect(f"file:{db_path}?mode=ro", uri=True, timeout=2)
            try:
                con.execute(sql).fetchone()
            finally:
                con.close()
        except Exception:
            pass

    # Run ONE full end-to-end search synchronously so the OS page cache is
    # fully hot for FTS5 indexes BEFORE the backend accepts requests. Without
    # this, the first user query takes 2-3s and the frontend (1800ms timeout)
    # aborts it and shows "No results". Adds ~2-3s to boot but makes every
    # subsequent query - cached or not - finish in single-digit hundreds of ms.
    try:
        unified_search(q="diabetes", scopes="all", grouped=False, limit=36, fast=False)
        unified_search(q="diabetes", scopes="all", grouped=False, limit=12, fast=True)
    except Exception:
        pass

    # Kick the remaining warm-up off in a background thread - it can take its
    # time without affecting either boot or first-search latency.
    import threading
    threading.Thread(target=_warm_full_async, daemon=True, name="search-warm-full").start()


def _warm_full_async() -> None:
    """Background-thread warm-up. Pre-runs the most common medical queries
    against the EXACT parameter shapes the frontend home-page search uses
    (grouped=false + both fast=true,limit=12 AND fast=false,limit=36), so the
    first user keystroke hits a warm cache and returns in single-digit ms."""
    _common_queries = (
        "diabetes", "hypertension", "myocardial infarction", "sepsis",
        "asthma", "pneumonia", "thyroid", "metformin", "aspirin",
        "lupus", "chf", "uti",
    )
    # Frontend home page hits both shapes per keystroke - warm both.
    _shapes = (
        {"grouped": False, "limit": 12, "fast": True},
        {"grouped": False, "limit": 36, "fast": False},
    )
    for warm_query in _common_queries:
        for shape in _shapes:
            try:
                unified_search(q=warm_query, scopes="all", **shape)
            except Exception:
                pass


def _firstaid_ref_from_item(item: dict) -> dict:
    heading_id = int(item.get("heading_id") or item.get("id") or 0)
    return {
        "heading_id": heading_id,
        "title": item.get("title") or "First Aid",
        "page": int(item.get("page") or _page_from_subtitle(str(item.get("subtitle") or "")) or 1),
        "hierarchy": item.get("hierarchy") or "",
    }


def _page_from_subtitle(value: str) -> int | None:
    match = re.search(r"\bp\.\s*(\d+)", value or "")
    return int(match.group(1)) if match else None


def _collapse_firstaid_results(ranked: list[dict], query_label: str, max_refs: int = 3) -> list[dict]:
    firstaid_items = [item for item in ranked if item.get("scope") == "firstaid" and item.get("kind") in {"region", "packet"}]
    if not firstaid_items:
        return ranked

    suggestion = _abbr_suggestion(query_label) or query_label
    preferred_query = suggestion or query_label
    refs: list[dict] = []
    seen: set[int] = set()
    seen_pages: set[int] = set()

    def add_ref(ref: dict) -> bool:
        heading_id = int(ref.get("heading_id") or 0)
        page = int(ref.get("page") or 1)
        if heading_id <= 0 or heading_id in seen or page in seen_pages:
            return False
        seen.add(heading_id)
        seen_pages.add(page)
        refs.append({
            "heading_id": heading_id,
            "title": ref.get("title") or "First Aid",
            "page": page,
            "hierarchy": ref.get("hierarchy") or "",
        })
        return True

    try:
        primary_regions = list(firstaid.search_regions(preferred_query, max(max_refs * 3, 8)))
        for region in primary_regions:
            add_ref({
                "heading_id": int(region.get("heading_id") or 0),
                "title": region.get("title") or "First Aid",
                "page": int(region.get("page") or 1),
                "hierarchy": region.get("hierarchy") or "",
            })
            if len(refs) >= max_refs:
                break
    except Exception:
        pass
    for item in sorted(firstaid_items, key=lambda x: (-float(x.get("score") or 0), str(x.get("title") or "").lower())):
        if len(refs) >= max_refs:
            break
        if item.get("kind") == "packet" and isinstance(item.get("firstaid_refs"), list):
            source_refs = item["firstaid_refs"]
        else:
            source_refs = [_firstaid_ref_from_item(item)]
        for ref in source_refs:
            add_ref(ref)
            if len(refs) >= max_refs:
                break
        if len(refs) >= max_refs:
            break

    if not refs:
        return [item for item in ranked if item not in firstaid_items]

    display = _display_suggestion(suggestion) or "First Aid"
    pages = ", ".join(str(ref["page"]) for ref in refs[:4])
    page_label = "page" if len(refs) == 1 else "pages"
    page_prefix = "p." if len(refs) == 1 else "pp."
    best_score = max(float(item.get("score") or 0) for item in firstaid_items)
    packet = {
        "id": "firstaid:" + ",".join(str(ref["heading_id"]) for ref in refs),
        "title": f"First Aid: {display}",
        "subtitle": f"{len(refs)} {page_label} · FA 2026 · {page_prefix} {pages}",
        "href": f"#firstaid-{refs[0]['heading_id']}",
        "scope": "firstaid",
        "kind": "packet",
        "search_text": " ".join(ref["title"] for ref in refs),
        "score": round(best_score + 260.0, 2),
        "firstaid_refs": refs,
    }
    return [packet] + [item for item in ranked if not (item.get("scope") == "firstaid" and item.get("kind") in {"region", "packet"})]


def _exactish_source_hit(item: dict, qn: str) -> bool:
    title_n = _normalize(item.get("title") or "")
    if not qn or not title_n:
        return False
    if title_n == qn:
        return True
    if len(qn) >= 4 and title_n.startswith(qn):
        return True
    tokens = qn.split()
    title_tokens = title_n.split()
    return bool(tokens) and all(any(tt == qt or tt.startswith(qt) for tt in title_tokens) for qt in tokens)


def _search_intent(qn: str, ranked: list[dict]) -> str:
    drug_hit = any(item.get("scope") == "drugs" and _exactish_source_hit(item, qn) for item in ranked[:12])
    if drug_hit:
        return "drug"
    calc_hit = any(item.get("scope") in {"calc", "lexi"} and _exactish_source_hit(item, qn) for item in ranked[:12])
    if calc_hit:
        return "calc"
    return "clinical"


def _flat_priority(item: dict, intent: str) -> int:
    scope = _source_group(item)
    kind = item.get("kind") or ""
    if intent == "drug":
        if scope == "drugs": return 0
        if scope in {"utd", "amboss"}: return 1
        if scope in {"calc", "lexi"}: return 2
        if scope == "qbank" and kind == "uworld_table": return 3
        if scope == "firstaid": return 4
        if scope == "books": return 5
        if scope == "qbank": return 7
        return 8
    if intent == "calc":
        if scope in {"calc", "lexi"}: return 0
        if scope == "drugs": return 1
        if scope in {"utd", "amboss"}: return 2
        if scope == "qbank" and kind == "uworld_table": return 3
        if scope == "firstaid": return 4
        if scope == "books": return 5
        if scope == "qbank": return 7
        return 8
    if scope == "firstaid": return 0
    if scope == "qbank" and kind == "uworld_table": return 1
    if scope in {"utd", "amboss"}: return 2
    if scope == "drugs": return 3
    if scope == "books": return 4
    if scope in {"diseases", "anatomy"}: return 5
    if scope == "qbank": return 6
    if scope in {"calc", "lexi"}: return 7
    return 8


def _rank_flat_results(ranked: list[dict], query_label: str, qn: str, limit: int) -> list[dict]:
    if limit <= 0 or not ranked:
        return []
    collapsed = _collapse_firstaid_results(ranked, query_label)
    intent = _search_intent(qn, collapsed)
    collapsed.sort(key=lambda item: (
        _flat_priority(item, intent),
        -float(item.get("score") or 0),
        str(item.get("title") or "").lower(),
    ))
    out: list[dict] = []
    seen: set[tuple[str, str]] = set()
    per_source: dict[str, int] = {}
    for item in collapsed:
        source = _source_group(item)
        key = (source, str(item.get("id") or item.get("href") or item.get("title") or ""))
        if key in seen:
            continue
        seen.add(key)
        if source == "qbank" and item.get("kind") == "question" and per_source.get(source, 0) >= 3:
            continue
        if source == "books" and per_source.get(source, 0) >= 5:
            continue
        per_source[source] = per_source.get(source, 0) + 1
        out.append(item)
        if len(out) >= limit:
            break
    return out


def _diversify_flat_results(ranked: list[dict], limit: int) -> list[dict]:
    """Weighted round-robin over ranked results so one source cannot bury all others."""
    if limit <= 0 or not ranked:
        return []

    buckets: dict[str, list[dict]] = {}
    source_rank: dict[str, int] = {}
    for index, item in enumerate(ranked):
        source = _source_group(item)
        buckets.setdefault(source, []).append(item)
        source_rank.setdefault(source, index)

    out: list[dict] = []
    counts: dict[str, int] = {source: 0 for source in buckets}
    used_ids: set[tuple[str, str]] = set()

    def next_choice() -> tuple[str, dict] | None:
        last_two = [_source_group(item) for item in out[-2:]]
        choices: list[tuple[float, int, str, dict]] = []
        for source, items in buckets.items():
            while items and (source, str(items[0].get("id"))) in used_ids:
                items.pop(0)
            if not items:
                continue
            if len(last_two) == 2 and last_two[0] == last_two[1] == source:
                continue
            item = items[0]
            diversity_penalty = counts.get(source, 0) * 42.0
            priority_penalty = _SOURCE_DIVERSITY_ORDER.index(source) if source in _SOURCE_DIVERSITY_ORDER else 99
            value = float(item.get("score") or 0.0) - diversity_penalty - (priority_penalty * 0.5)
            choices.append((value, -source_rank.get(source, 9999), source, item))
        if not choices:
            for source, items in buckets.items():
                if items:
                    return source, items[0]
            return None
        choices.sort(key=lambda x: (-x[0], -x[1], x[2]))
        _, _, source, item = choices[0]
        return source, item

    while len(out) < limit:
        choice = next_choice()
        if not choice:
            break
        source, item = choice
        buckets[source].pop(0)
        used_ids.add((source, str(item.get("id"))))
        counts[source] = counts.get(source, 0) + 1
        out.append(item)

    return out


# ── Concept links ──────────────────────────────────────────────────────────

def _related_for(source: str, doc_id: str | int, limit: int = 20) -> list[dict]:
    """
    Given a source + doc_id, return parallel titles in other sources.
    Uses concept_links.sqlite (built by scripts/concepts/build_links.py).
    Falls back to empty list if DB not built yet.
    """
    if not CONCEPT_LINKS_DB.exists():
        return []
    try:
        c = sqlite3.connect(f"file:{CONCEPT_LINKS_DB}?mode=ro", uri=True)
        c.row_factory = sqlite3.Row
        try:
            rows = c.execute(
                """
                SELECT source_b AS src, id_b AS eid, title_b AS title, similarity
                FROM concept_links
                WHERE source_a=? AND id_a=?
                UNION ALL
                SELECT source_a AS src, id_a AS eid, title_a AS title, similarity
                FROM concept_links
                WHERE source_b=? AND id_b=?
                ORDER BY similarity DESC
                LIMIT ?
                """,
                (source, str(doc_id), source, str(doc_id), limit),
            ).fetchall()
        finally:
            c.close()

        out: list[dict] = []
        for r in rows:
            src = r["src"]
            eid = r["eid"]
            href = (
                f"/amboss?doc={eid}"   if src == "amboss"   else
                f"/uptodate?t={eid}"   if src == "utd"      else
                f"/library?path={eid}" if src == "books"    else
                f"#{eid}"
            )
            out.append({
                "source": src,
                "id": eid,
                "title": r["title"] or "",
                "href": href,
                "similarity": round(float(r["similarity"]), 3),
            })
        return out
    except Exception:
        return []


# ── Endpoints ──────────────────────────────────────────────────────────────

@router.get("")
def unified_search(
    q: str         = Query(..., min_length=1, max_length=200),
    scopes: str    = Query(default="all"),
    grouped: bool  = Query(default=True),
    limit: int     = Query(default=30, ge=1, le=100),
    fast: bool      = Query(default=False),
):
    """
    Unified search across all sources.

    When grouped=true (default) returns:
      { definition, groups: {utd:[...], amboss:[...], books:[...], calc:[...]} }
    When grouped=false returns flat list (legacy dashboard format).
    """
    query   = q.strip()
    qn      = _normalize(query)
    scope_s = _scope_set(scopes)

    cache_key = (query.lower(), scopes, grouped, limit, fast)
    _cached = _cache_get(cache_key)
    if _cached is not None:
        return _cached

    # Definition chip (from abbreviation / exact term match)
    definition = _glossary_chip(query) or _glossary_chip(qn)

    if not grouped:
        index_results = _query_global_index(query, qn, scope_s, limit)
        if index_results is not None:
            suggestions = _search_suggestions(query, qn, scope_s)
            _result = {
                "query": query,
                "suggestion": suggestions[0] if suggestions else _index_suggestion(qn, scope_s),
                "suggestions": suggestions,
                "definition": definition,
                "results": [
                    {
                        "id": r["id"], "title": r["title"], "subtitle": r["subtitle"],
                        "href": r["href"], "scope": r["scope"], "kind": r["kind"], "score": r["score"],
                        **({"preview": r["preview"]} if r.get("preview") else {}),
                        **({"firstaid_refs": r["firstaid_refs"]} if r.get("firstaid_refs") else {}),
                    }
                    for r in index_results
                ],
            }
            _cache_put(cache_key, _result)
            return _result

    query_variants = _query_variants(query)
    if fast and not _looks_like_abbreviation(query):
        query_variants = [query]

    candidates: list[dict] = []
    source_limit = max(8, min(limit, 14 if fast else 36))

    for variant in query_variants:
        vn = _normalize(variant)
        if _enabled(scope_s, "amboss"):
            candidates.extend(_query_amboss(variant, vn, source_limit))
        if _enabled(scope_s, "uptodate"):
            candidates.extend(_query_utd(variant, vn, source_limit))
        if _enabled(scope_s, "firstaid"):
            candidates.extend(_query_firstaid(vn, source_limit))
    if _enabled(scope_s, "books"):
        candidates.extend(_query_books(qn, source_limit))
        candidates.extend(_query_book_chapters(qn, max(limit * (2 if fast else 3), 24 if fast else 42)))
    if _enabled(scope_s, "drugs"):
        candidates.extend(_query_drugs(qn, max(source_limit, 10)))
    if _enabled(scope_s, "calc"):
        candidates.extend(_query_calcs(qn, source_limit))
    if _enabled(scope_s, "lexi"):
        candidates.extend(_query_lexi(query, qn, source_limit))
    if _enabled(scope_s, "anatomy") and (not fast or scope_s == {"anatomy"}):
        candidates.extend(_query_anatomy(qn, source_limit))
    if _enabled(scope_s, "diseases") and (not fast or scope_s == {"diseases"}):
        candidates.extend(_query_diseases(qn, source_limit))
        if not fast or scope_s == {"diseases"}:
            for variant in query_variants:
                vn = _normalize(variant)
                if vn:
                    candidates.extend(_query_cliniccons_images(vn, source_limit))
    if _enabled(scope_s, "qbank"):
        if not fast or scope_s == {"qbank"}:
            for variant in query_variants:
                vn = _normalize(variant)
                if vn:
                    candidates.extend(_query_uworld_tables(vn, source_limit))
        if not fast:
            candidates.extend(_query_qbank(qn, source_limit))
    # Glossary/abbreviation rows intentionally stay out of the result list.
    # They power the definition chip and query expansion above; clicking them
    # led to "#abbrev" dead-ends in the dashboard.

    # Score, deduplicate
    ranked: list[dict] = []
    seen: set[tuple] = set()
    for item in candidates:
        text_n = _normalize(item.get("search_text") or item.get("title") or "")
        sc = _score(qn, text_n)
        for variant in query_variants[1:]:
            vn = _normalize(variant)
            if not vn:
                continue
            variant_tokens = [tok for tok in vn.split() if len(tok) > 2]
            if variant_tokens and not any(tok in text_n.split() for tok in variant_tokens):
                continue
            sc = max(sc, _score(vn, text_n) + 35.0)
            if vn in text_n:
                sc += 35.0
        if sc < 20:
            continue
        if item["scope"] == "drugs":
            q_tokens = [tok for tok in qn.split() if tok]
            text_tokens = text_n.split()
            token_prefix_hit = all(
                any(tt == qt or tt.startswith(qt) for tt in text_tokens)
                for qt in q_tokens
            ) if q_tokens else True
            if not token_prefix_hit:
                sc -= 240.0
            # Medication lookups should put the local drug database ahead of
            # article hits when a generic or brand name is available.
            sc += 360.0 if token_prefix_hit else 80.0
            title_n = _normalize(item.get("title", ""))
            if token_prefix_hit and (title_n == qn or title_n.startswith(qn)):
                sc += 170.0
        elif item["scope"] in {"uptodate", "utd"}:
            sc += 210.0
        elif item["scope"] == "amboss":
            sc += 190.0
        elif item["scope"] == "firstaid":
            sc += 360.0
            title_n = _normalize(item.get("title", ""))
            if title_n == qn:
                sc += 240.0
            elif title_n.startswith(qn):
                sc += 150.0
        elif item["scope"] == "books" and item.get("kind") == "chapter":
            depth = int(item.get("depth") or 0)
            sc += 24.0
            sc += max(0.0, 34.0 - (depth * 7.0))
            sc += _book_authority_bonus(
                item.get("book_title", ""),
                item.get("subtitle", ""),
                item.get("search_text", ""),
            )
            if item.get("has_children"):
                sc += 18.0
        elif item["scope"] == "books":
            sc -= 15.0
            sc += _book_authority_bonus(item.get("title", ""), item.get("subtitle", ""))
        elif item["scope"] == "calc":
            sc += 110.0
        elif item["scope"] == "lexi":
            sc += 95.0
        elif item["scope"] == "anatomy":
            sc += 70.0
        elif item["scope"] == "diseases":
            sc += 85.0
        elif item["scope"] == "qbank":
            if item.get("kind") == "uworld_table":
                sc += 135.0
            elif item.get("kind") == "question":
                sc -= 90.0
            else:
                sc += 10.0
        if sc < 20:
            continue
        key = (
            item["scope"],
            item.get("kind", ""),
            str(item.get("id") or item.get("href") or ""),
            item["title"].lower(),
        )
        if key in seen:
            continue
        seen.add(key)
        ranked.append({**item, "score": round(sc, 2)})

    ranked.sort(key=lambda x: (-x["score"], x["title"].lower()))

    # Spell suggestion
    suggestion = _abbr_suggestion(query)
    titles_n = [_normalize(i["title"]) for i in candidates]
    if not suggestion and qn not in titles_n:
        token_suggestions = sorted(
            {
                word
                for cand in candidates
                for word in re.findall(r"[A-Za-z][A-Za-z0-9-]{2,}", cand.get("title", ""))
                if len(qn) >= 2 and _normalize(word).startswith(qn) and _normalize(word) != qn
            },
            key=lambda title: (len(title), title.lower()),
        )
        prefix_suggestions = sorted(
            [
                cand["title"]
                for cand in candidates
                if _normalize(cand.get("title", "")).startswith(qn)
                and _normalize(cand.get("title", "")) != qn
                and not (" " not in qn and _normalize(cand.get("title", "")).startswith(f"{qn} "))
            ],
            key=lambda title: (len(title), title.lower()),
        )
        if token_suggestions:
            suggestion = token_suggestions[0]
        elif prefix_suggestions:
            suggestion = prefix_suggestions[0]
        else:
            close = difflib.get_close_matches(qn, titles_n, n=1, cutoff=0.74)
            close_value = close[0] if close else ""
            for cand in candidates:
                if _normalize(cand["title"]) == close_value:
                    suggestion = cand["title"]
                    break
        if suggestion:
            for cand in candidates:
                if _normalize(cand["title"]) == _normalize(suggestion):
                    suggestion = cand["title"]
                    break

    if not grouped:
        flat_ranked = _rank_flat_results(ranked, query, qn, limit)
        chapter_hits = [r for r in ranked if r.get("scope") == "books" and r.get("kind") == "chapter"]
        if chapter_hits and not any(r.get("kind") == "chapter" for r in flat_ranked):
            reserve = min(3, len(chapter_hits), max(limit // 5, 1))
            non_chapter = [
                r for r in flat_ranked
                if not (r.get("scope") == "books" and r.get("kind") == "chapter")
            ][:max(limit - reserve, 0)]
            flat_ranked = (non_chapter + chapter_hits[:reserve])[:limit]
        _result = {
            "query": query,
            "suggestion": suggestion,
            "suggestions": _search_suggestions(query, qn, scope_s),
            "definition": definition,
            "results": [
                {
                    "id": r["id"], "title": r["title"], "subtitle": r["subtitle"],
                    "href": r["href"], "scope": r["scope"], "kind": r["kind"], "score": r["score"],
                    **({"preview": r["preview"]} if r.get("preview") else {}),
                    **({"firstaid_refs": r["firstaid_refs"]} if r.get("firstaid_refs") else {}),
                }
                for r in flat_ranked
            ],
        }
        _cache_put(cache_key, _result)
        return _result

    # Group by source
    groups: dict[str, list[dict]] = {
        "firstaid": [], "drugs": [], "utd": [], "amboss": [], "books": [], "calc": [],
        "lexi": [], "anatomy": [], "diseases": [], "qbank": [], "abbrev": [],
    }
    for item in ranked:
        grp = _source_group(item)
        if grp and len(groups[grp]) < 10:
            entry: dict = {
                "id": item["id"], "title": item["title"], "subtitle": item["subtitle"],
                "href": item["href"], "kind": item["kind"], "score": item["score"],
            }
            if item["scope"] == "drugs":
                entry["has_black_box"] = item.get("has_black_box", False)
                entry["dose_snippet"]  = item.get("dose_snippet", "")
                entry["brand_names"]   = item.get("brand_names", "")
                entry["drug_class"]    = item.get("drug_class", "")
            if item.get("preview"):
                entry["preview"] = item["preview"]
            groups[grp].append(entry)

    _result = {
        "query": query,
        "suggestion": suggestion,
        "suggestions": _search_suggestions(query, qn, scope_s),
        "definition": definition,
        "groups": groups,
        "total": sum(len(v) for v in groups.values()),
    }
    _cache_put(cache_key, _result)
    return _result


@router.get("/related")
def related_sources(
    source: str = Query(..., description="Source of the current article: utd | amboss | books"),
    id: str     = Query(..., description="Article / topic ID in that source"),
    limit: int  = Query(default=20, ge=1, le=50),
):
    """
    Return parallel titles in other sources for the same concept.
    Used by RelatedRail component in the reader views.
    """
    related = _related_for(source, id, limit=limit)

    # Group by source
    grouped: dict[str, list[dict]] = {}
    for item in related:
        src = item["source"]
        grouped.setdefault(src, []).append(item)

    return {
        "source": source,
        "id": id,
        "related": grouped,
        "total": len(related),
    }


@router.get("/legacy")
def dashboard_search_legacy(
    q: str     = Query(..., min_length=1, max_length=200),
    scopes: str = Query(default="all"),
    limit: int  = Query(default=18, ge=1, le=50),
):
    """
    Drop-in replacement for the old /dashboard/search endpoint.
    Keeps the flat {results, suggestion} shape the current frontend expects.
    """
    result = unified_search(q=q, scopes=scopes, grouped=False, limit=limit, fast=True)
    return {
        "query": result["query"],
        "suggestion": result.get("suggestion"),
        "suggestions": result.get("suggestions", []),
        "results": result.get("results", []),
    }
