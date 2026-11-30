import hashlib
import json
import shutil
import sqlite3
import subprocess
import sys
import tempfile
import unittest
import zipfile
from contextlib import closing
from pathlib import Path


BUILDER = Path(__file__).with_name("build_phone_firstaid_index.py")
SCHEMA = """
CREATE TABLE firstaid_regions(
 id INTEGER PRIMARY KEY, heading_id INTEGER, book_id TEXT, page INTEGER, page_end INTEGER,
 x0 REAL, y0 REAL, x1 REAL, y1 REAL, title TEXT, hierarchy TEXT, body_text TEXT,
 keywords TEXT, edition TEXT, figure_refs TEXT, custom_source_field TEXT
);
CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT);
INSERT INTO meta VALUES('edition','2026'),('book_id','USMLE/First Aid 2026.pdf'),('custom','retained');
CREATE INDEX region_heading ON firstaid_regions(heading_id,edition);
CREATE VIRTUAL TABLE firstaid_fts USING fts5(title,hierarchy,body_text,keywords,content='firstaid_regions',content_rowid='id');
"""


class BuildPhoneFirstAidIndexTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.source = self.root / "desktop.sqlite"
        self.output = self.root / "phone" / "firstaid_index.sqlite"
        with closing(sqlite3.connect(self.source)) as db, db:
            db.executescript(SCHEMA)
            db.executemany(
                "INSERT INTO firstaid_regions VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                [
                    (7, 42, "USMLE/First Aid 2026.pdf", 12, 13, 1.0, 2.0, 90.0, 80.0,
                     "Behçet disease", "Rheumatology", "vasculitis", "oral ulcers", "2026", '["figure-1"]', "keep-a"),
                    (19, 999, "USMLE/First Aid 2026.pdf", 20, 20, 3.0, 4.0, 95.0, 85.0,
                     "Acute coronary syndrome", "Cardiology", "myocardial infarction", "ischemia", "2026", "[]", "keep-b"),
                    (25, 42, "USMLE/First Aid 2025.pdf", 11, 11, 1.0, 2.0, 90.0, 80.0,
                     "Previous edition", "", "vasculitis", "", "2025", "[]", "keep-old"),
                ],
            )
            db.execute("INSERT INTO firstaid_fts(firstaid_fts) VALUES('rebuild')")

    def tearDown(self):
        self.temp.cleanup()

    def invoke(self, output=None):
        return subprocess.run(
            [sys.executable, str(BUILDER), "--input", str(self.source), "--output", str(output or self.output)],
            capture_output=True, text=True,
        )

    def test_converter_preserves_every_region_field_metadata_and_source_bytes(self):
        before = hashlib.sha256(self.source.read_bytes()).hexdigest()
        result = self.invoke()
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(3, json.loads(result.stdout)["region_count"])
        self.assertEqual(before, hashlib.sha256(self.source.read_bytes()).hexdigest())
        with closing(sqlite3.connect(self.source)) as source, closing(sqlite3.connect(self.output)) as output:
            self.assertEqual(source.execute("SELECT * FROM firstaid_regions ORDER BY id").fetchall(),
                             output.execute("SELECT * FROM firstaid_regions ORDER BY id").fetchall())
            for key, value in source.execute("SELECT * FROM meta"):
                self.assertEqual((value,), output.execute("SELECT value FROM meta WHERE key=?", (key,)).fetchone())
            declaration = output.execute("SELECT sql FROM sqlite_master WHERE name='firstaid_fts'").fetchone()[0]
            self.assertIn("using fts4", declaration.lower())
            self.assertEqual("ok", output.execute("PRAGMA integrity_check").fetchone()[0])
            self.assertEqual([(7,)], output.execute("SELECT docid FROM firstaid_fts WHERE firstaid_fts MATCH 'behcet*'").fetchall())
            # Space-separated terms require both tokens in basic and enhanced FTS4
            # grammars. Explicit AND is a literal token in basic-grammar builds.
            self.assertEqual([(19,)], output.execute("SELECT docid FROM firstaid_fts WHERE firstaid_fts MATCH 'myocardial* infarction*'").fetchall())

    def test_fts4_strict_and_relaxed_prefix_queries_preserve_token_semantics(self):
        result = self.invoke()
        self.assertEqual(0, result.returncode, result.stderr)
        with closing(sqlite3.connect(self.output)) as db:
            def matches(expression):
                return db.execute(
                    "SELECT docid FROM firstaid_fts WHERE firstaid_fts MATCH ? ORDER BY docid", (expression,),
                ).fetchall()
            self.assertEqual([(7,)], matches("behc* disea*"))
            self.assertEqual([(19,)], matches("coronar* infarct*"))
            self.assertEqual([], matches("vasculitis* ischemia*"))
            self.assertEqual([(7,), (19,), (25,)], matches("vasculitis* OR ischemia*"))

    def test_missing_optional_desktop_fts_is_rebuilt_from_exact_regions(self):
        with closing(sqlite3.connect(self.source)) as db, db:
            db.execute("DROP TABLE firstaid_fts")
        result = self.invoke()
        self.assertEqual(0, result.returncode, result.stderr)
        with closing(sqlite3.connect(self.output)) as db:
            self.assertEqual([(19,)], db.execute("SELECT docid FROM firstaid_fts WHERE firstaid_fts MATCH 'ischemi*'").fetchall())

    def test_unsupported_schema_leaves_the_last_output_untouched(self):
        self.output.parent.mkdir()
        self.output.write_bytes(b"previous-good-output")
        with closing(sqlite3.connect(self.source)) as db, db:
            db.execute("DROP TABLE firstaid_regions")
        result = self.invoke()
        self.assertNotEqual(0, result.returncode)
        self.assertEqual(b"previous-good-output", self.output.read_bytes())
        self.assertEqual([], list(self.output.parent.glob("*.building-*")))

    def test_input_and_output_must_be_different_files(self):
        before = self.source.read_bytes()
        result = self.invoke(self.source)
        self.assertNotEqual(0, result.returncode)
        self.assertIn("different", result.stderr.lower())
        self.assertEqual(before, self.source.read_bytes())

    @unittest.skipUnless(shutil.which("pwsh"), "PowerShell 7 is required for phone packaging")
    def test_pack_ships_derived_fts4_and_keeps_the_desktop_index_unchanged(self):
        medos = self.root / "medos"
        data = medos / "data"
        data.mkdir(parents=True)
        source = data / "firstaid_index.sqlite"
        shutil.copy2(self.source, source)
        before = source.read_bytes()
        bundle = self.root / "phone.zip"
        derived = self.root / "derived"
        result = subprocess.run([
            "pwsh", "-NoProfile", "-File", str(BUILDER.with_name("pack_phone.ps1")),
            "-Mode", "zip", "-Only", "firstaid", "-MedOSRoot", str(medos),
            "-Out", str(bundle), "-FirstAidBuildRoot", str(derived),
        ], capture_output=True, text=True)
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(before, source.read_bytes())
        with zipfile.ZipFile(bundle) as archive:
            self.assertEqual(["data/firstaid/firstaid_index.sqlite"], archive.namelist())
            extracted = self.root / "extracted.sqlite"
            extracted.write_bytes(archive.read(archive.namelist()[0]))
        with closing(sqlite3.connect(extracted)) as db:
            declaration = db.execute("SELECT sql FROM sqlite_master WHERE name='firstaid_fts'").fetchone()[0]
            self.assertIn("using fts4", declaration.lower())


if __name__ == "__main__":
    unittest.main()
