#!/usr/bin/env python3
"""Build the bundled pilot.db as a VERBATIM, traceable subset of the real source DBs.

Every data cell copied here is an exact copy of a source row (no hand-written medical text).
Each table also carries provenance columns so any row can be traced back to its source file
and source id. The schema of `glossary`, `documents` and `document_sections` keeps the original
columns in their original positions so the existing shared repositories keep working unchanged.

Usage:
  python3 tools/build_pilot_db.py --samples DIR --out androidApp/src/main/assets/pilot.db

After building it re-opens the result and asserts every copied row matches the source exactly.
"""
import argparse
import datetime
import os
import sqlite3
import sys

# Verbatim subsets selected for the pilot.
GLOSSARY_LIMIT = 20
READER_REGION_IDS = [4159, 5261, 5253]          # SIADH, AKI, Nephrotic syndrome (First Aid)
PILOT_DRUG_IDS = [27190, 342750, 245190, 928480, 422000]  # amoxicillin, lisinopril, furosemide, azithromycin, omeprazole
QBANK_DB = "medos-mksap19-qbank.db"
QBANK_PER_SUBJECT = 10                          # complete verbatim questions per subject (12 subjects)
QBANK_SRC = "medos-plain:"                      # marker the source uses for plaintext cells

DRUG_TABLES = [
    "drugs", "drug_indications", "drug_dosing_rules",
    "drug_renal_adjust", "drug_hepatic_adjust", "drug_interactions_quick",
]


def ro(path):
    return sqlite3.connect(f"file:{path}?mode=ro", uri=True)


def cols(con, table):
    return [r[1] for r in con.execute(f'PRAGMA table_info("{table}")')]


def qcol(name):
    return '"' + name.replace('"', '""') + '"'


def create_like(dst, src, table, extra=(), dst_table=None):
    # Simplify: use the source's declared types but drop NOT NULL/DEFAULT to avoid PK/AI conflicts.
    clean = []
    for r in src.execute(f'PRAGMA table_info("{table}")'):
        nm, typ = r[1], (r[2] or "TEXT")
        clean.append(f"{qcol(nm)} {typ}")
    for name, decl in extra:
        clean.append(f"{qcol(name)} {decl}")
    dst.execute(f'CREATE TABLE "{dst_table or table}" ({", ".join(clean)})')


def copy_rows(src, dst, table, where, extra_values=None, src_columns=None, dst_columns=None):
    sc = src_columns or cols(src, table)
    dc = dst_columns or sc
    sel = ", ".join(qcol(c) for c in sc)
    sql = f'SELECT {sel} FROM "{table}"' + (f" WHERE {where}" if where else "")
    rows = src.execute(sql).fetchall()
    placeholders = ",".join("?" for _ in dc) + (",?" * (len(extra_values) if extra_values else 0))
    dst.executemany(f'INSERT INTO "{table}" VALUES ({placeholders})',
                    [tuple(r) + tuple(extra_values or ()) for r in rows])
    return rows


def build(samples: str, out: str):
    gl = os.path.join(samples, "glossary.db")
    fa = os.path.join(samples, "firstaid_index.sqlite")
    dr = os.path.join(samples, "drug_reference.sqlite")
    qb = os.path.join(samples, QBANK_DB)
    for p in (gl, fa, dr, qb):
        if not os.path.exists(p):
            raise SystemExit(f"missing source DB: {p}")

    if os.path.exists(out):
        os.remove(out)
    dst = sqlite3.connect(out)

    # ---- glossary: verbatim term + definition + the source's own provenance ----
    gsrc = ro(gl)
    dst.execute('CREATE TABLE glossary(term TEXT PRIMARY KEY, definition TEXT NOT NULL, '
                'source TEXT, source_id TEXT, pilot_file TEXT)')
    gsel = """SELECT term, definition, source, cast(source_id AS TEXT) FROM glossary
              WHERE definition IS NOT NULL AND length(definition) BETWEEN 30 AND 260
                AND term NOT LIKE '%,%' AND length(term) < 30
              GROUP BY term ORDER BY term LIMIT ?"""
    grows = gsrc.execute(gsel, (GLOSSARY_LIMIT,)).fetchall()
    dst.executemany("INSERT INTO glossary(term,definition,source,source_id,pilot_file) VALUES (?,?,?,?,?)",
                    [r + ("glossary.db",) for r in grows])
    dst.execute("CREATE VIRTUAL TABLE glossary_fts USING fts5(term, definition, "
                "content='glossary', content_rowid='rowid', tokenize='unicode61 remove_diacritics 2')")
    dst.execute("INSERT INTO glossary_fts(rowid, term, definition) SELECT rowid, term, definition FROM glossary")
    gsrc.close()

    # ---- documents/sections: verbatim First Aid region title + body_text ----
    fsrc = ro(fa)
    dst.execute('CREATE TABLE documents(id TEXT PRIMARY KEY, title TEXT NOT NULL, subtitle TEXT NOT NULL, '
                'source TEXT, source_id TEXT, pilot_file TEXT)')
    dst.execute('CREATE TABLE document_sections(id INTEGER PRIMARY KEY AUTOINCREMENT, doc_id TEXT NOT NULL, '
                'ord INTEGER NOT NULL, heading TEXT NOT NULL, body TEXT NOT NULL, '
                'source TEXT, source_id TEXT, pilot_file TEXT)')
    region_sql = "SELECT id,title,body_text,page FROM firstaid_regions WHERE id=?"
    for rid in READER_REGION_IDS:
        r = fsrc.execute(region_sql, (rid,)).fetchone()
        if not r:
            raise SystemExit(f"reader region {rid} not found in firstaid_index.sqlite")
        _id, title, body, page = r
        doc_id = f"fa-{rid}"
        dst.execute("INSERT INTO documents VALUES (?,?,?,?,?,?)",
                    (doc_id, title, f"First Aid 2026 · p. {page}", "firstaid_index.sqlite", str(rid), "firstaid_index.sqlite"))
        # Split body_text into <=3 verbatim sentence chunks (each body is an exact substring).
        chunks = split_verbatim(body, 3)
        for i, chunk in enumerate(chunks):
            dst.execute("INSERT INTO document_sections(doc_id,ord,heading,body,source,source_id,pilot_file) "
                        "VALUES (?,?,?,?,?,?,?)",
                        (doc_id, i, title, chunk, "firstaid_index.sqlite", str(rid), "firstaid_index.sqlite"))
    fsrc.close()

    # ---- drug subset: full verbatim rows from drug_reference.sqlite ----
    dsrc = ro(dr)
    where = "drug_id IN (%s)" % ",".join(str(x) for x in PILOT_DRUG_IDS)
    for table in DRUG_TABLES:
        create_like(dst, dsrc, table, extra=[("pilot_file", "TEXT")])
        copy_rows(dsrc, dst, table, "rowid IN (SELECT rowid FROM %s WHERE %s)" % (qcol(table), where) if False else where,
                  extra_values=("drug_reference.sqlite",))
    dsrc.close()

    # ---- Q-bank subset: complete verbatim MKSAP 19 questions, answers, refs and metadata ----
    # Every cell below is copied exactly as stored in the source (including its `medos-plain:`
    # HTML marker); the app renders that text at display time. Selection is deterministic.
    qsrc = ro(qb)
    subjects = qsrc.execute("SELECT id, name, count FROM Subjects ORDER BY id").fetchall()
    qids = []
    for (sid,) in qsrc.execute("SELECT id FROM Subjects ORDER BY id"):
        qids += [r[0] for r in qsrc.execute(
            "SELECT id FROM Questions WHERE subId = ? ORDER BY id LIMIT ?", (sid, QBANK_PER_SUBJECT))]
    src_ids = {r[0]: r[1] for r in qsrc.execute("SELECT qId, sourceId FROM SourceMetadata")}
    in_qids = ",".join("?" for _ in qids)

    def copy_quiz(src_table, dst_table, where_sql, params, qid_col):
        create_like(dst, qsrc, src_table,
                    extra=[("source", "TEXT"), ("source_id", "TEXT"), ("pilot_file", "TEXT")],
                    dst_table=dst_table)
        scols = cols(qsrc, src_table)
        sel = ", ".join(qcol(c) for c in scols)
        rows = qsrc.execute(f'SELECT {sel} FROM "{src_table}" WHERE {where_sql}', params).fetchall()
        ins = ",".join("?" for _ in scols) + ",?,?,?"
        data = []
        for r in rows:
            sid = src_ids.get(r[qid_col]) if qid_col is not None else str(r[0])
            data.append(tuple(r) + (QBANK_DB, sid, QBANK_DB))
        dst.executemany(f'INSERT INTO "{dst_table}" VALUES ({ins})', data)
        return len(rows)

    subject_cols = cols(qsrc, "Subjects")
    question_cols = cols(qsrc, "Questions")
    answer_cols = cols(qsrc, "Answers")
    ref_cols = cols(qsrc, "Refs")
    meta_cols = cols(qsrc, "SourceMetadata")
    n_subj = copy_quiz("Subjects", "quiz_subjects", "1=1", (), None)
    n_q = copy_quiz("Questions", "quiz_questions", f"id IN ({in_qids})", qids, question_cols.index("id"))
    n_a = copy_quiz("Answers", "quiz_answers", f"qId IN ({in_qids})", qids, answer_cols.index("qId"))
    n_r = copy_quiz("Refs", "quiz_refs", f"qId IN ({in_qids})", qids, ref_cols.index("qId"))
    n_m = copy_quiz("SourceMetadata", "quiz_source_meta", f"qId IN ({in_qids})", qids, meta_cols.index("qId"))
    qsrc.close()

    # ---- provenance ledger ----
    dst.execute("CREATE TABLE pilot_provenance(dataset TEXT, source_file TEXT, selector TEXT, rows INTEGER, built_at TEXT)")
    prov = [
        ("glossary", "glossary.db", f"first {GLOSSARY_LIMIT} distinct terms with verbatim definitions", len(grows), datetime.date.today().isoformat()),
        ("documents", "firstaid_index.sqlite", f"firstaid_regions ids {READER_REGION_IDS}", len(READER_REGION_IDS), datetime.date.today().isoformat()),
        ("drug_subset", "drug_reference.sqlite", f"drug_ids {PILOT_DRUG_IDS}", len(PILOT_DRUG_IDS), datetime.date.today().isoformat()),
        ("qbank_subset", QBANK_DB, f"first {QBANK_PER_SUBJECT} questions per subject ({len(subjects)} subjects); complete answers/refs",
         len(qids), datetime.date.today().isoformat()),
    ]
    dst.executemany("INSERT INTO pilot_provenance VALUES (?,?,?,?,?)", prov)
    dst.commit()
    dst.close()

    verify(samples, out)


def split_verbatim(text: str, max_parts: int):
    """Split into <=max_parts chunks on sentence boundaries; chunks are exact substrings."""
    import re
    bounds = [m.end() for m in re.finditer(r"[.!?]\s+", text)]
    targets = [len(text) * i // max_parts for i in range(1, max_parts)]
    cuts = sorted({min(bounds, key=lambda b: abs(b - t)) for t in targets if bounds})
    parts, start = [], 0
    for c in cuts:
        if start < c < len(text):
            parts.append(text[start:c]); start = c
    parts.append(text[start:])
    return parts


def verify(samples: str, out: str):
    p = ro(out)
    problems = []

    # glossary cells match source exactly
    g = ro(os.path.join(samples, "glossary.db"))
    for term, definition, source, sid, pfile in p.execute("SELECT * FROM glossary"):
        row = g.execute("SELECT term,definition,source,cast(source_id AS TEXT) FROM glossary "
                        "WHERE term=? AND definition=? LIMIT 1", (term, definition)).fetchone()
        if row is None or row != (term, definition, source, sid):
            problems.append(f"glossary {term!r} not verbatim")
    g.close()

    # document bodies are exact substrings of source body_text
    f = ro(os.path.join(samples, "firstaid_index.sqlite"))
    for did, ord_, heading, body, source, sid, pfile in p.execute(
        "SELECT doc_id,ord,heading,body,source,source_id,pilot_file FROM document_sections"
    ):
        src_body = f.execute("SELECT body_text FROM firstaid_regions WHERE id=?", (int(sid),)).fetchone()[0]
        if body not in src_body:
            problems.append(f"section {did}/{ord_} not verbatim")
    f.close()

    # drug rows match source exactly (compare all original columns)
    d = ro(os.path.join(samples, "drug_reference.sqlite"))
    for table in DRUG_TABLES:
        pc = [c for c in cols(p, table) if c != "pilot_file"]
        sc = cols(d, table)
        if pc != sc:
            problems.append(f"{table}: column mismatch {pc} vs {sc}"); continue
        src_rows = set(d.execute(f'SELECT {",".join(qcol(c) for c in sc)} FROM "{table}" WHERE drug_id IN (%s)'
                                 % ",".join(str(x) for x in PILOT_DRUG_IDS)).fetchall())
        dst_rows = set(p.execute(f'SELECT {",".join(qcol(c) for c in pc)} FROM "{table}"').fetchall())
        if src_rows != dst_rows:
            problems.append(f"{table}: {len(dst_rows)} dst vs {len(src_rows)} src rows differ")
    d.close()

    # Q-bank rows are exact copies of source rows (original columns, ignoring provenance extras).
    qb = ro(os.path.join(samples, QBANK_DB))
    for st, dt in [("Subjects", "quiz_subjects"), ("Questions", "quiz_questions"),
                   ("Answers", "quiz_answers"), ("Refs", "quiz_refs"),
                   ("SourceMetadata", "quiz_source_meta")]:
        sc = cols(qb, st)
        dc = [c for c in cols(p, dt) if c not in ("source", "source_id", "pilot_file")]
        if dc != sc:
            problems.append(f"{dt}: column mismatch {dc} vs {sc}")
            continue
        sel = ",".join(qcol(c) for c in sc)
        src_all = set(qb.execute(f'SELECT {sel} FROM "{st}"').fetchall())
        dst_rows = set(p.execute(f'SELECT {sel} FROM "{dt}"').fetchall())
        if not dst_rows or not dst_rows <= src_all:
            problems.append(f"{dt}: {len(dst_rows)} rows not verbatim copies of source")
    qb.close()

    fts_bad = p.execute("SELECT count(*) FROM glossary_fts WHERE glossary_fts MATCH 'hyponatremia*'").fetchone()[0]
    p.close()
    print(f"pilot.db verification: {len(problems)} problem(s); fts smoke hits={fts_bad}")
    for x in problems:
        print("  FAIL", x)
    if problems:
        raise SystemExit("pilot DB verification FAILED")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--samples", required=True)
    ap.add_argument("--out", required=True)
    a = ap.parse_args()
    build(a.samples, a.out)
    print(f"built {a.out} ({os.path.getsize(a.out)/1024:.0f} KB)")


if __name__ == "__main__":
    main()
