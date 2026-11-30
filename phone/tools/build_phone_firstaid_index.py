"""Derive an Android FTS4 First Aid index without changing desktop content or region IDs."""

from __future__ import annotations

import argparse
import hashlib
import itertools
import json
import os
import sqlite3
import uuid
from contextlib import closing
from pathlib import Path


REQUIRED_COLUMNS = {
    "id", "heading_id", "book_id", "page", "page_end", "edition", "title",
    "hierarchy", "body_text", "keywords", "x0", "y0", "x1", "y1",
}


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def build_phone_firstaid_index(input_path: Path, output_path: Path) -> dict:
    source_path = input_path.resolve(strict=True)
    target = output_path.resolve()
    if source_path == target or (target.exists() and os.path.samefile(source_path, target)):
        raise ValueError("Input and output must be different files; desktop content is read-only.")
    before_hash = sha256(source_path)
    target.parent.mkdir(parents=True, exist_ok=True)
    partial = target.with_name(target.name + ".building-" + uuid.uuid4().hex)
    try:
        with closing(sqlite3.connect(source_path.as_uri() + "?mode=ro", uri=True)) as source:
            source.execute("PRAGMA query_only=ON")
            columns = {row[1].lower() for row in source.execute("PRAGMA table_info(firstaid_regions)")}
            if not REQUIRED_COLUMNS.issubset(columns):
                raise ValueError("Unsupported First Aid region schema; missing " + ", ".join(sorted(REQUIRED_COLUMNS - columns)))
            count = source.execute("SELECT count(*) FROM firstaid_regions").fetchone()[0]
            with closing(sqlite3.connect(partial)) as output:
                # SQLite backup preserves every source table, index, extra column and metadata
                # value. Only the disposable full-text accelerator is replaced below.
                source.backup(output)
                output.execute("PRAGMA journal_mode=DELETE")
                output.execute("PRAGMA temp_store=MEMORY")
                with output:
                    output.execute("DROP TABLE IF EXISTS firstaid_fts")
                    output.execute("""CREATE VIRTUAL TABLE firstaid_fts USING fts4(
                        title, hierarchy, body_text, keywords, content='firstaid_regions',
                        tokenize=unicode61 "remove_diacritics=2", prefix='2,3,4'
                    )""")
                    output.execute("INSERT INTO firstaid_fts(firstaid_fts) VALUES('rebuild')")
                    output.execute("INSERT INTO firstaid_fts(firstaid_fts) VALUES('integrity-check')")
                    output.execute("CREATE TABLE IF NOT EXISTS meta(key TEXT PRIMARY KEY, value TEXT NOT NULL)")
                    output.executemany("INSERT OR REPLACE INTO meta(key,value) VALUES(?,?)", [
                        ("phone_firstaid_schema", "fts4-phone-v1"),
                        ("phone_firstaid_source_sha256", before_hash),
                        ("phone_firstaid_region_count", str(count)),
                    ])
                # Verify the actual complete row values, not just titles or row counts.
                original = source.execute("SELECT * FROM firstaid_regions ORDER BY id")
                derived = output.execute("SELECT * FROM firstaid_regions ORDER BY id")
                if original.description != derived.description or any(
                    left != right for left, right in itertools.zip_longest(original, derived)
                ):
                    raise ValueError("Derived First Aid regions do not exactly match their source.")
                if output.execute("PRAGMA integrity_check").fetchone()[0] != "ok":
                    raise ValueError("Derived First Aid database failed integrity validation.")
        if sha256(source_path) != before_hash:
            raise ValueError("Source changed during conversion; last usable output was retained.")
        output_hash = sha256(partial)
        os.replace(partial, target)
        return {
            "region_count": count,
            "input_sha256": before_hash,
            "output_sha256": output_hash,
            "output_bytes": target.stat().st_size,
            "output": str(target),
        }
    finally:
        # This is only the unique sibling file created by this invocation, never the source
        # or last successful output. Atomic replacement leaves no partial artifact to ship.
        partial.unlink(missing_ok=True)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--input", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    try:
        report = build_phone_firstaid_index(args.input, args.output)
    except (OSError, ValueError, sqlite3.Error) as error:
        parser.error(str(error))
    print(json.dumps(report, sort_keys=True))


if __name__ == "__main__":
    main()
