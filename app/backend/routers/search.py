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
    LEXI_DB_PATH,
    LIBRARY_INDEX_DB,
    UTD_DB_PATH,
)

router = APIRouter(prefix="/search", tags=["search"])

# ── Text helpers (shared across the module) ────────────────────────────────

_MEDICAL_NORMALIZATION = {
    "haem": "hem", "haemo": "hemo", "anaemia": "anemia",
    "paediatric": "pediatric", "oesophagus": "esophagus",
    "foetus": "fetus", "diarrhoea": "diarrhea",
    "tumour": "tumor", "oedema": "edema", "leukaemia": "leukemia",
    "glycaemia": "glycemia", "glycaemic": "glycemic",
}

_DASHBOARD_SCOPE_ALIASES = {
    "all": "all", "uptodate": "uptodate", "amboss": "amboss",
    "books": "books", "anatomy": "anatomy", "calc": "calc",
    "calculators": "calc", "meds": "drugs", "diseases": "meds",
    "drugs": "drugs", "drug": "drugs", "medications": "drugs",
    "lexi": "lexi", "lexicomp": "lexi", "databases": "all",
    "qbank": "qbank", "q-bank": "qbank",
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


def _normalize(text: str) -> str:
    v = (text or "").lower()
    for src, dst in _MEDICAL_NORMALIZATION.items():
        v = v.replace(src, dst)
    v = re.sub(r"[^a-z0-9]+", " ", v)
    return re.sub(r"\s+", " ", v).strip()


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
        prefix_term = len(query_norm) >= 5 and _normalize(expansion).startswith(query_norm)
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
    for expansion in _glossary_expansions(query):
        pieces = [expansion]
        if "/" in expansion:
            m = re.match(r"^([^/\s]+)/([^/\s]+)(\s+.+)$", expansion)
            if m:
                left, right, rest = m.groups()
                pieces.extend([f"{left}{rest}", f"{right}{rest}"])
        for piece in pieces:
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
        out: list[dict] = []
        for pat in (f"{q}%", f"%{q}%"):
            rows = c.execute(
                "SELECT id, title FROM Docs WHERE title LIKE ? ESCAPE '\\' ORDER BY title LIMIT ?",
                (pat, limit),
            ).fetchall()
            for r in rows:
                rid = int(r["id"])
                if rid in seen:
                    continue
                seen.add(rid)
                out.append({"id": rid, "title": r["title"] or "", "subtitle": "AMBOSS article",
                             "href": f"/amboss?doc={rid}", "scope": "amboss", "kind": "article",
                             "search_text": r["title"] or ""})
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
                (f"%{qn}%", f"{qn}%", limit),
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
                (f"{qn}%", limit),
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
                (f"{qn}%", f"{qn}%"),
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
            (f"%{qn}%", limit),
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
                    (fts_q, limit),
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
                    if len(out) >= limit:
                        break
            # LIKE fallback
            if not out:
                rows2 = c.execute(
                    """
                    SELECT qi.drug_id, qi.generic_name, qi.brand_names,
                           qi.drug_class, qi.dose_snippet, d.has_black_box
                    FROM drug_quick_info qi
                    JOIN drugs d ON d.drug_id = qi.drug_id
                    WHERE lower(qi.generic_name) LIKE ?
                       OR lower(qi.brand_names)  LIKE ?
                    ORDER BY lower(qi.generic_name)
                    LIMIT ?
                    """,
                    (f"{qn}%", f"%{qn}%", limit),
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
                    if len(out) >= limit:
                        break
        finally:
            c.close()
        return out
    except Exception:
        return []


def _query_calcs(qn: str) -> list[dict]:
    return [
        {**c, "scope": "calc", "kind": "calculator"}
        for c in _CALCULATOR_INDEX
        if qn in _normalize(c["search_text"])
    ]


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
                "SELECT term, expansion, definition, source FROM glossary WHERE lower(term)=lower(?) ORDER BY source_rank LIMIT 1",
                (term.strip(),),
            ).fetchone()
        finally:
            c.close()
        if row:
            return dict(row)
    except Exception:
        pass
    return None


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

    # Definition chip (from abbreviation / exact term match)
    definition = _glossary_chip(query) or _glossary_chip(qn)
    query_variants = _query_variants(query)

    candidates: list[dict] = []

    for variant in query_variants:
        vn = _normalize(variant)
        if _enabled(scope_s, "amboss"):
            candidates.extend(_query_amboss(variant, vn, limit))
        if _enabled(scope_s, "uptodate"):
            candidates.extend(_query_utd(variant, vn, limit))
    if _enabled(scope_s, "books"):
        candidates.extend(_query_books(qn, limit))
    if _enabled(scope_s, "drugs"):
        candidates.extend(_query_drugs(qn, max(limit, 8)))
    if _enabled(scope_s, "calc"):
        candidates.extend(_query_calcs(qn))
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
            # Medication lookups should put the local drug database ahead of
            # article hits when a generic or brand name is available.
            sc += 360.0
        key = (item["scope"], item["title"].lower())
        if key in seen:
            continue
        seen.add(key)
        ranked.append({**item, "score": round(sc, 2)})

    ranked.sort(key=lambda x: (-x["score"], x["title"].lower()))

    # Spell suggestion
    suggestion = None
    titles_n = [_normalize(i["title"]) for i in candidates]
    close = difflib.get_close_matches(qn, titles_n, n=1, cutoff=0.74)
    if close:
        for cand in candidates:
            if _normalize(cand["title"]) == close[0]:
                suggestion = cand["title"]
                break

    if not grouped:
        return {
            "query": query,
            "suggestion": suggestion,
            "definition": definition,
            "results": [
                {"id": r["id"], "title": r["title"], "subtitle": r["subtitle"],
                 "href": r["href"], "scope": r["scope"], "kind": r["kind"], "score": r["score"]}
                for r in ranked[:limit]
            ],
        }

    # Group by source
    groups: dict[str, list[dict]] = {"drugs": [], "utd": [], "amboss": [], "books": [], "calc": [], "qbank": [], "abbrev": []}
    group_map = {"uptodate": "utd", "utd": "utd", "amboss": "amboss",
                 "books": "books", "calc": "calc", "qbank": "qbank", "abbrev": "abbrev", "drugs": "drugs"}
    for item in ranked[:limit]:
        grp = group_map.get(item["scope"])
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
            groups[grp].append(entry)

    return {
        "query": query,
        "suggestion": suggestion,
        "definition": definition,
        "groups": groups,
        "total": sum(len(v) for v in groups.values()),
    }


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
    result = unified_search(q=q, scopes=scopes, grouped=False, limit=limit)
    return {
        "query": result["query"],
        "suggestion": result.get("suggestion"),
        "results": result.get("results", []),
    }
