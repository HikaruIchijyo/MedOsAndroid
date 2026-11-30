"""Build an Android-compatible FTS4 accelerator from MedOS' desktop index.

The desktop index remains read-only and unchanged.  The output is built beside its
destination, validated, and atomically replaced so a failed conversion cannot
destroy the last usable phone index.
"""

from __future__ import annotations

import argparse
import hashlib
import os
import re
import sqlite3
import unicodedata
import uuid
from collections import Counter
from contextlib import closing
from dataclasses import dataclass
from pathlib import Path
from typing import Iterable, Iterator, Sequence


ENTRY_COLUMNS = (
    "id",
    "source",
    "kind",
    "external_id",
    "title",
    "title_norm",
    "subtitle",
    "href",
    "search_text",
    "preview_json",
    "weight",
)
COPY_BATCH = 2_000
MIN_TOKEN_LENGTH = 3
MAX_TOKEN_LENGTH = 48


@dataclass(frozen=True)
class BuildReport:
    entry_count: int
    suggestion_count: int
    abbreviation_count: int
    sources: dict[str, int]
    input_sha256: str
    output_sha256: str


def _normalize(value: str) -> str:
    decomposed = unicodedata.normalize("NFKD", value or "").lower()
    ascii_marks_removed = "".join(ch for ch in decomposed if not unicodedata.combining(ch))
    return re.sub(r"\s+", " ", re.sub(r"[^a-z0-9]+", " ", ascii_marks_removed)).strip()


def _sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def _columns(db: sqlite3.Connection, table: str) -> set[str]:
    if not re.fullmatch(r"[A-Za-z_][A-Za-z0-9_]*", table):
        return set()
    return {str(row[1]).lower() for row in db.execute(f"PRAGMA table_info({table})")}


def _rows(cursor: sqlite3.Cursor, batch_size: int = COPY_BATCH) -> Iterator[Sequence[object]]:
    while True:
        batch = cursor.fetchmany(batch_size)
        if not batch:
            return
        yield from batch


def _batches(rows: Iterable[Sequence[object]], size: int = COPY_BATCH) -> Iterator[list[Sequence[object]]]:
    batch: list[Sequence[object]] = []
    for row in rows:
        batch.append(row)
        if len(batch) >= size:
            yield batch
            batch = []
    if batch:
        yield batch


def _open_read_only(path: Path) -> sqlite3.Connection:
    uri = f"file:{path.resolve().as_posix()}?mode=ro"
    return sqlite3.connect(uri, uri=True)


def _validate_source(db: sqlite3.Connection) -> None:
    actual = _columns(db, "entries")
    missing = set(ENTRY_COLUMNS) - actual
    if missing:
        raise ValueError(f"Unsupported entries schema; missing {sorted(missing)}")


def _create_schema(db: sqlite3.Connection) -> None:
    db.executescript(
        """
        PRAGMA page_size=4096;
        PRAGMA journal_mode=OFF;
        PRAGMA synchronous=OFF;
        PRAGMA temp_store=MEMORY;

        CREATE TABLE entries (
          id INTEGER PRIMARY KEY,
          source TEXT NOT NULL,
          kind TEXT NOT NULL,
          external_id TEXT NOT NULL,
          title TEXT NOT NULL,
          title_norm TEXT NOT NULL,
          subtitle TEXT NOT NULL,
          href TEXT NOT NULL,
          search_text TEXT NOT NULL,
          preview_json TEXT NOT NULL DEFAULT '',
          weight REAL NOT NULL DEFAULT 0
        );
        CREATE VIRTUAL TABLE entries_fts USING fts4(
          title, subtitle, search_text, content='entries'
        );
        CREATE TABLE suggestions (
          term TEXT NOT NULL,
          term_norm TEXT NOT NULL,
          weight REAL NOT NULL,
          source TEXT NOT NULL
        );
        CREATE TABLE abbr_suggestions (
          abbr_norm TEXT NOT NULL,
          expansion TEXT NOT NULL,
          expansion_norm TEXT NOT NULL,
          weight REAL NOT NULL,
          source TEXT NOT NULL
        );
        CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT NOT NULL);
        CREATE INDEX idx_entries_source_title_norm ON entries(source, title_norm);
        CREATE INDEX idx_entries_title_norm ON entries(title_norm);
        CREATE UNIQUE INDEX idx_suggestions_source_term_norm
          ON suggestions(source, term_norm);
        CREATE INDEX idx_suggestions_term_norm_source
          ON suggestions(term_norm, source);
        CREATE INDEX idx_abbr_source_norm
          ON abbr_suggestions(source, abbr_norm);
        CREATE INDEX idx_abbr_norm_source
          ON abbr_suggestions(abbr_norm, source);
        """,
    )


def _copy_entries(source: sqlite3.Connection, output: sqlite3.Connection) -> Counter[str]:
    select = "SELECT " + ", ".join(ENTRY_COLUMNS) + " FROM entries ORDER BY id"
    insert = (
        "INSERT INTO entries(" + ", ".join(ENTRY_COLUMNS) + ") VALUES(" +
        ",".join("?" for _ in ENTRY_COLUMNS) + ")"
    )
    counts: Counter[str] = Counter()
    cursor = source.execute(select)
    for batch in _batches(_rows(cursor)):
        output.executemany(insert, batch)
        counts.update(str(row[1]).strip().lower() for row in batch if str(row[1]).strip())
    output.execute("INSERT INTO entries_fts(entries_fts) VALUES('rebuild')")
    return counts


def _suggestion_terms(title: str, title_norm: str, weight: float) -> Iterator[tuple[str, str, float]]:
    display = (title or "").strip()
    normalized = _normalize(title_norm or display)
    displayed_acronyms = {
        _normalize(word)
        for word in re.findall(r"[A-Za-z0-9]+", display)
        if 2 <= len(word) <= 6 and word.isupper() and any(ch.isalpha() for ch in word)
    }
    if display and normalized:
        yield display, normalized, float(weight) + 40.0
    seen = {normalized}
    for token in normalized.split():
        if len(token) not in range(MIN_TOKEN_LENGTH, MAX_TOKEN_LENGTH + 1) or token in seen:
            continue
        seen.add(token)
        yield token.upper() if token in displayed_acronyms else token, token, float(weight) + 20.0


def _copy_suggestions(source: sqlite3.Connection, output: sqlite3.Connection) -> None:
    best: dict[tuple[str, str], tuple[str, str, float, str]] = {}

    def add(term: str, normalized: str, weight: float, owner: str) -> None:
        display = (term or "").strip()
        canonical = _normalize(normalized or display)
        source_key = (owner or "").strip().lower()
        if not display or not canonical or not source_key:
            return
        candidate = (display, canonical, float(weight), source_key)
        previous = best.get((source_key, canonical))
        if previous is None or candidate[2] > previous[2] or (
            candidate[2] == previous[2] and len(candidate[0]) < len(previous[0])
        ):
            best[(source_key, canonical)] = candidate

    suggestion_columns = _columns(source, "suggestions")
    if {"term", "term_norm", "weight", "source"}.issubset(suggestion_columns):
        for term, term_norm, weight, owner in source.execute(
            "SELECT term, term_norm, weight, source FROM suggestions",
        ):
            add(str(term or ""), str(term_norm or ""), float(weight or 0), str(owner or ""))

    for owner, title, title_norm, weight in output.execute(
        "SELECT source, title, title_norm, weight FROM entries",
    ):
        for term, canonical, term_weight in _suggestion_terms(
            str(title or ""),
            str(title_norm or ""),
            float(weight or 0),
        ):
            add(term, canonical, term_weight, str(owner or ""))

    output.executemany(
        "INSERT INTO suggestions(term, term_norm, weight, source) VALUES(?, ?, ?, ?)",
        sorted(best.values(), key=lambda row: (row[3], row[1], -row[2], row[0].lower())),
    )


def _copy_abbreviations(source: sqlite3.Connection, output: sqlite3.Connection) -> None:
    columns = _columns(source, "abbr_suggestions")
    required = {"abbr_norm", "expansion", "expansion_norm", "weight"}
    if not required.issubset(columns):
        return
    best: dict[tuple[str, str, str], tuple[str, str, str, float, str]] = {}

    def add(abbr: object, expansion: object, expansion_norm: object, weight: object, owner: object) -> None:
        abbr_key = _normalize(str(abbr or "")).replace(" ", "")
        display = str(expansion or "").strip()
        canonical = _normalize(str(expansion_norm or display))
        source_key = str(owner or "").strip().lower()
        if not abbr_key or not display or not canonical or not source_key:
            return
        candidate = (abbr_key, display, canonical, float(weight or 0), source_key)
        key = (source_key, abbr_key, canonical)
        previous = best.get(key)
        if previous is None or candidate[3] > previous[3]:
            best[key] = candidate

    if "source" in columns:
        rows = source.execute(
            "SELECT abbr_norm, expansion, expansion_norm, weight, source FROM abbr_suggestions",
        )
        for row in rows:
            add(*row)
    else:
        for abbr, expansion, expansion_norm, weight in source.execute(
            "SELECT abbr_norm, expansion, expansion_norm, weight FROM abbr_suggestions",
        ):
            owners = output.execute(
                "SELECT DISTINCT source FROM entries WHERE title_norm=?",
                (_normalize(str(expansion_norm or expansion or "")),),
            ).fetchall()
            for (owner,) in owners:
                add(abbr, expansion, expansion_norm, weight, owner)

    output.executemany(
        """
        INSERT INTO abbr_suggestions(
          abbr_norm, expansion, expansion_norm, weight, source
        ) VALUES(?, ?, ?, ?, ?)
        """,
        sorted(best.values(), key=lambda row: (row[0], -row[3], row[4], row[2])),
    )


def _copy_meta(source: sqlite3.Connection, output: sqlite3.Connection) -> None:
    if {"key", "value"}.issubset(_columns(source, "meta")):
        output.executemany(
            "INSERT OR REPLACE INTO meta(key, value) VALUES(?, ?)",
            [(str(key), str(value)) for key, value in source.execute("SELECT key, value FROM meta")],
        )


def _validate_output(db: sqlite3.Connection, expected_entries: int) -> tuple[int, int]:
    actual_entries = int(db.execute("SELECT count(*) FROM entries").fetchone()[0])
    fts_entries = int(db.execute("SELECT count(*) FROM entries_fts").fetchone()[0])
    if actual_entries != expected_entries or fts_entries != expected_entries:
        raise ValueError(
            f"Phone index row-count mismatch: entries={actual_entries}, fts={fts_entries}, expected={expected_entries}",
        )
    integrity = str(db.execute("PRAGMA integrity_check").fetchone()[0])
    if integrity.lower() != "ok":
        raise ValueError(f"Phone index integrity check failed: {integrity}")
    suggestions = int(db.execute("SELECT count(*) FROM suggestions").fetchone()[0])
    abbreviations = int(db.execute("SELECT count(*) FROM abbr_suggestions").fetchone()[0])
    return suggestions, abbreviations


def build_phone_search_index(input_path: Path | str, output_path: Path | str) -> BuildReport:
    source_path = Path(input_path).resolve()
    destination = Path(output_path).resolve()
    if not source_path.is_file():
        raise FileNotFoundError(source_path)
    if source_path == destination:
        raise ValueError("Desktop input and phone output must be different files")
    destination.parent.mkdir(parents=True, exist_ok=True)
    temporary = destination.with_name(f"{destination.name}.{uuid.uuid4().hex}.tmp")
    input_hash = _sha256(source_path)

    try:
        with closing(_open_read_only(source_path)) as source:
            _validate_source(source)
            expected_entries = int(source.execute("SELECT count(*) FROM entries").fetchone()[0])
            with closing(sqlite3.connect(temporary)) as output:
                _create_schema(output)
                counts = _copy_entries(source, output)
                _copy_suggestions(source, output)
                _copy_abbreviations(source, output)
                _copy_meta(source, output)
                output.executemany(
                    "INSERT OR REPLACE INTO meta(key, value) VALUES(?, ?)",
                    [
                        ("phone_schema", "fts4-phone-v1"),
                        ("desktop_input_sha256", input_hash),
                        ("entry_count", str(expected_entries)),
                        ("source_counts", ";".join(f"{key}={counts[key]}" for key in sorted(counts))),
                    ],
                )
                suggestion_count, abbreviation_count = _validate_output(output, expected_entries)
                output.commit()
        output_hash = _sha256(temporary)
        os.replace(temporary, destination)
        return BuildReport(
            entry_count=expected_entries,
            suggestion_count=suggestion_count,
            abbreviation_count=abbreviation_count,
            sources=dict(sorted(counts.items())),
            input_sha256=input_hash,
            output_sha256=output_hash,
        )
    finally:
        temporary.unlink(missing_ok=True)


def _main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--input", required=True, type=Path, help="Desktop global_search.sqlite")
    parser.add_argument("--output", required=True, type=Path, help="Android FTS4 output path")
    args = parser.parse_args()
    report = build_phone_search_index(args.input, args.output)
    print(f"PASS entries={report.entry_count}")
    print(f"PASS suggestions={report.suggestion_count}")
    print(f"PASS abbreviations={report.abbreviation_count}")
    print("PASS sources=" + ",".join(f"{key}:{value}" for key, value in report.sources.items()))
    print(f"PASS input_sha256={report.input_sha256.upper()}")
    print(f"PASS output_sha256={report.output_sha256.upper()}")
    return 0


if __name__ == "__main__":
    raise SystemExit(_main())
