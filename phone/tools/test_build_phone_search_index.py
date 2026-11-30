import hashlib
import sqlite3
import tempfile
import unittest
from contextlib import closing
from pathlib import Path

from phone.tools.build_phone_search_index import build_phone_search_index


ENTRY_SCHEMA = """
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
)
"""


class BuildPhoneSearchIndexTest(unittest.TestCase):
    def setUp(self) -> None:
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.source = self.root / "desktop.sqlite"
        self.output = self.root / "search" / "global_search.sqlite"

    def tearDown(self) -> None:
        self.temp.cleanup()

    def test_complete_desktop_rows_become_android_fts4_with_owned_suggestions(self) -> None:
        with closing(sqlite3.connect(self.source)) as db, db:
            db.execute(ENTRY_SCHEMA)
            db.executemany(
                """
                INSERT INTO entries(
                  id, source, kind, external_id, title, title_norm,
                  subtitle, href, search_text, preview_json, weight
                ) VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, '', ?)
                """,
                [
                    (1, "amboss", "article", "101", "Myocardial infarction", "myocardial infarction", "AMBOSS", "/amboss?doc=101", "acute coronary syndrome", 500),
                    (2, "utd", "topic", "202", "Sepsis in adults", "sepsis in adults", "UpToDate", "/uptodate?t=202", "infection organ dysfunction", 420),
                    (3, "sanford", "drug", "303", "Amoxicillin", "amoxicillin", "Sanford", "/sanford?id=303", "antimicrobial dosing", 700),
                ],
            )
            db.execute("CREATE TABLE suggestions(term TEXT, term_norm TEXT, weight REAL)")
            db.executemany(
                "INSERT INTO suggestions(term, term_norm, weight) VALUES(?, ?, ?)",
                [
                    ("Myocardial infarction", "myocardial infarction", 700),
                    ("Sepsis in adults", "sepsis in adults", 600),
                ],
            )
            db.execute(
                """
                CREATE TABLE abbr_suggestions(
                  abbr_norm TEXT, expansion TEXT, expansion_norm TEXT,
                  weight REAL, source TEXT
                )
                """,
            )
            db.execute(
                "INSERT INTO abbr_suggestions VALUES('mi', 'Myocardial infarction', 'myocardial infarction', 900, 'amboss')",
            )
            db.execute("CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT)")
            db.execute("INSERT INTO meta VALUES('built_at', 'fixture')")

        source_hash = self._sha256(self.source)
        report = build_phone_search_index(self.source, self.output)

        self.assertEqual(3, report.entry_count)
        self.assertEqual({"amboss": 1, "sanford": 1, "utd": 1}, report.sources)
        self.assertEqual(source_hash, self._sha256(self.source))
        with closing(sqlite3.connect(self.output)) as db:
            fts_sql = db.execute(
                "SELECT sql FROM sqlite_master WHERE name='entries_fts'",
            ).fetchone()[0].lower()
            self.assertIn("using fts4", fts_sql)
            titles = [
                row[0]
                for row in db.execute(
                    """
                    SELECT e.title
                    FROM entries_fts f
                    JOIN entries e ON e.id = f.docid
                    WHERE entries_fts MATCH 'myocard*'
                    ORDER BY e.title
                    """,
                )
            ]
            self.assertEqual(["Myocardial infarction"], titles)
            owned = db.execute(
                """
                SELECT source, term FROM suggestions
                WHERE term_norm >= 'myo' AND term_norm < 'myp'
                ORDER BY source, term
                """,
            ).fetchall()
            self.assertEqual(("amboss", "Myocardial infarction"), owned[0])
            self.assertEqual({"amboss"}, {source for source, _ in owned})
            abbreviation = db.execute(
                "SELECT source, expansion FROM abbr_suggestions WHERE abbr_norm='mi'",
            ).fetchall()
            self.assertEqual([("amboss", "Myocardial infarction")], abbreviation)
            ordinary_word = db.execute(
                "SELECT term FROM suggestions WHERE source='utd' AND term_norm='adults'",
            ).fetchone()
            self.assertEqual(("adults",), ordinary_word)
            self.assertEqual("ok", db.execute("PRAGMA integrity_check").fetchone()[0])
            self.assertEqual(
                "fts4-phone-v1",
                db.execute("SELECT value FROM meta WHERE key='phone_schema'").fetchone()[0],
            )

    def test_source_owned_suggestions_are_preserved_without_cross_source_leakage(self) -> None:
        with closing(sqlite3.connect(self.source)) as db, db:
            db.execute(ENTRY_SCHEMA)
            db.executemany(
                """
                INSERT INTO entries VALUES(?, ?, 'article', ?, ?, ?, '', '', ?, '', ?)
                """,
                [
                    (1, "amboss", "a", "Heart failure", "heart failure", "cardiac syndrome", 100),
                    (2, "utd", "u", "Heart failure", "heart failure", "clinical topic", 90),
                ],
            )
            db.execute(
                "CREATE TABLE suggestions(term TEXT, term_norm TEXT, weight REAL, source TEXT)",
            )
            db.executemany(
                "INSERT INTO suggestions VALUES(?, ?, ?, ?)",
                [
                    ("Heart failure", "heart failure", 500, "amboss"),
                    ("Heart failure", "heart failure", 450, "utd"),
                ],
            )
            db.execute(
                "CREATE TABLE abbr_suggestions(abbr_norm TEXT, expansion TEXT, expansion_norm TEXT, weight REAL, source TEXT)",
            )

        build_phone_search_index(self.source, self.output)

        with closing(sqlite3.connect(self.output)) as db:
            rows = db.execute(
                "SELECT source, weight FROM suggestions WHERE term_norm='heart failure' ORDER BY source",
            ).fetchall()
        self.assertEqual([("amboss", 500.0), ("utd", 450.0)], rows)

    def test_invalid_input_never_replaces_an_existing_validated_output(self) -> None:
        self.output.parent.mkdir(parents=True)
        self.output.write_bytes(b"known-good-index")
        before = self._sha256(self.output)
        with closing(sqlite3.connect(self.source)) as db, db:
            db.execute("CREATE TABLE wrong_schema(value TEXT)")

        with self.assertRaisesRegex(ValueError, "entries schema"):
            build_phone_search_index(self.source, self.output)

        self.assertEqual(before, self._sha256(self.output))
        self.assertEqual([], list(self.output.parent.glob("*.tmp")))

    @staticmethod
    def _sha256(path: Path) -> str:
        digest = hashlib.sha256()
        with path.open("rb") as stream:
            for chunk in iter(lambda: stream.read(64 * 1024), b""):
                digest.update(chunk)
        return digest.hexdigest()


if __name__ == "__main__":
    unittest.main()
