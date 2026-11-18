#!/usr/bin/env python3
"""Convert a source SQLite DB's FTS3/FTS4 tables to FTS5 and drop spellfix1 tables.

Android's bundled SQLite has FTS5 but neither FTS3, FTS4 nor spellfix1, so any source DB using
those modules must be rewritten before it ships. This tool:

  * rebuilds each FTS3/FTS4 virtual table as an equivalent FTS5 table (same columns/tokenizer,
    'porter' -> 'porter unicode61', plus prefix='2 3 4' for prefix search),
  * drops every spellfix1 virtual table and its shadow tables,
  * copies all other tables verbatim,
  * writes to a NEW file (the input is opened read-only and never modified).

Usage:
  python3 tools/convert_fts.py INPUT.db OUTPUT.db
  python3 tools/convert_fts.py --check INPUT.db            # report, no output needed

A database with no FTS3/FTS4 and no spellfix1 is reported as clean and left alone by the pack
builder, which only rewrites files that need it.
"""
import argparse
import os
import re
import sqlite3
import sys

FTS5_QUERY = "SELECT name FROM sqlite_master WHERE type='table' AND sql LIKE 'CREATE VIRTUAL TABLE%' AND lower(sql) LIKE '%using fts5%'"

# FTS3 and FTS4 declare their columns the same way and keep the same shadow tables; both are
# absent from Android's bundled SQLite, so both are rebuilt as FTS5.
FTS4_RE = re.compile(
    r"CREATE\s+VIRTUAL\s+TABLE\s+['\"]?([^'\"\s(]+)['\"]?\s+USING\s+fts[34]\s*\((.*)\)",
    re.IGNORECASE | re.DOTALL,
)


def tokenize_for_fts5(opts: str) -> str:
    """Translate an FTS4 tokenize= clause into a valid FTS5 one."""
    m = re.search(r"tokenize\s*=\s*([A-Za-z0-9_]+)", opts, re.IGNORECASE)
    if not m:
        return "tokenize = 'unicode61 remove_diacritics 2'"
    tok = m.group(1).lower()
    if tok == "porter":
        return "tokenize = 'porter unicode61 remove_diacritics 2'"
    if tok in ("unicode61", "simple"):
        return "tokenize = 'unicode61 remove_diacritics 2'"
    return "tokenize = 'unicode61 remove_diacritics 2'"


def parse_fts4(sql: str):
    m = FTS4_RE.search(sql)
    if not m:
        return None
    name, body = m.group(1), m.group(2)
    # Column defs are comma-separated; options contain '='.
    cols, opts = [], []
    for part in body.split(","):
        part = part.strip()
        if not part:
            continue
        (opts if "=" in part else cols).append(part)
    # Strip tokenize from opts (we build our own); keep other harmless options out.
    return name, cols, tokenize_for_fts5(",".join(opts))


def find_virtual(src: sqlite3.Connection):
    fts4, spell = [], []
    for name, sql in src.execute(
        "SELECT name, sql FROM sqlite_master WHERE type='table' AND sql LIKE 'CREATE VIRTUAL TABLE%'"
    ):
        low = (sql or "").lower()
        if "using fts4" in low or "using fts3" in low:
            fts4.append((name, sql))
        elif "using spellfix1" in low:
            spell.append(name)
    return fts4, spell


def shadow_tables(src: sqlite3.Connection, base: str):
    prefix = base + "_"
    return [
        r[0]
        for r in src.execute("SELECT name FROM sqlite_master WHERE type='table'")
        if r[0].startswith(prefix)
        and re.search(r"_(content|docsize|segdir|segments|stat|vocab|idx|data|config)$", r[0])
    ]


def report(src: sqlite3.Connection, label: str):
    fts4, spell = find_virtual(src)
    print(f"  {label}: {len(fts4)} FTS3/FTS4 table(s), {len(spell)} spellfix1 table(s)")
    for name, sql in fts4:
        n = src.execute(f'SELECT count(*) FROM "{name}"').fetchone()[0]
        print(f"    - {name}: {n} rows -> {parse_fts4(sql)[2]}")
    for name in spell:
        print(f"    - {name}: spellfix1 -> DROP")


def convert(inp: str, out: str):
    src = sqlite3.connect(f"file:{inp}?mode=ro", uri=True)
    if os.path.exists(out):
        os.remove(out)
    dst = sqlite3.connect(out)
    print(f"Converting {os.path.basename(inp)} -> {os.path.basename(out)}")
    report(src, "source")

    fts4, spell = find_virtual(src)
    fts4_names = {n for n, _ in fts4}
    spell_names = set(spell)
    skip = fts4_names | spell_names
    # Shadow tables of virtual tables are recreated by SQLite; skip the originals.
    for n in fts4_names | spell_names:
        skip |= set(shadow_tables(src, n))
    # spellfix1 also creates helpers like spellfix1_index_<hash> that reference its shadow
    # tables; skip any object named for these modules so silent WARNs don't pile up.
    for typ, name in src.execute("SELECT type, name FROM sqlite_master WHERE sql IS NOT NULL"):
        if name.startswith("spellfix1_") or name.startswith("fts3") or name.startswith("fts4"):
            skip.add(name)

    # Plain tables + indexes (except virtual/shadow) copied verbatim.
    objs = src.execute(
        "SELECT type, name, sql FROM sqlite_master "
        "WHERE sql IS NOT NULL AND name NOT LIKE 'sqlite_%' ORDER BY rowid"
    ).fetchall()
    # Indexes/views/triggers are created after their tables (see below).
    for typ, name, sql in objs:
        if name in skip or typ != "table":
            continue
        try:
            dst.execute(sql)
        except sqlite3.Error as e:
            print(f"  WARN skip table {name}: {e}", file=sys.stderr)

    # Copy every plain table's rows verbatim.
    for typ, name, sql in objs:
        if name in skip or typ != "table":
            continue
        cols = [r[1] for r in src.execute(f'PRAGMA table_info("{name}")')]
        if not cols:
            continue
        rows = src.execute(f'SELECT {", ".join(chr(34)+c+chr(34) for c in cols)} FROM "{name}"').fetchall()
        if rows:
            ph = ",".join("?" for _ in cols)
            dst.executemany(f'INSERT INTO "{name}" VALUES ({ph})', rows)

    # Rebuild FTS3/FTS4 tables as FTS5.
    for name, sql in fts4:
        parsed = parse_fts4(sql)
        if not parsed:
            print(f"  WARN could not parse {name}, skipping", file=sys.stderr)
            continue
        _, cols, tok = parsed
        rows = src.execute(
            f'SELECT {", ".join(chr(34)+c.strip(chr(34))+chr(34) for c in cols)} FROM "{name}"'
        ).fetchall()
        dst.execute(f'CREATE VIRTUAL TABLE "{name}" USING fts5({", ".join(cols)}, {tok}, prefix=\'2 3 4\')')
        ph = ",".join("?" for _ in cols)
        dst.executemany(f'INSERT INTO "{name}" VALUES ({ph})', rows)
        print(f"  rebuilt {name}: {len(rows)} rows as FTS5")

    # Recreate indexes/views/triggers now that all tables exist.
    for typ, name, sql in objs:
        if name in skip or typ not in ("index", "view", "trigger"):
            continue
        try:
            dst.execute(sql)
        except sqlite3.Error as e:
            print(f"  WARN skip {typ} {name}: {e}", file=sys.stderr)

    src.close()
    dst.commit()
    print("  destination:")
    report(dst, "result")
    dst.close()
    s0, s1 = os.path.getsize(inp), os.path.getsize(out)
    print(f"  size: {s0/1e6:.1f} MB -> {s1/1e6:.1f} MB")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("inp")
    ap.add_argument("out", nargs="?")
    ap.add_argument("--check", action="store_true", help="only report, do not write")
    a = ap.parse_args()
    if a.check:
        src = sqlite3.connect(f"file:{a.inp}?mode=ro", uri=True)
        print(os.path.basename(a.inp))
        report(src, "source")
        src.close()
        return
    if not a.out:
        ap.error("OUTPUT.db required unless --check is used")
    convert(a.inp, a.out)


if __name__ == "__main__":
    main()
