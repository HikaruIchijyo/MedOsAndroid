import base64
import pathlib
import shutil
import subprocess
import tempfile
import unittest
import zipfile


class AssessmentPackTest(unittest.TestCase):
    def test_nbme_and_cms_ship_with_canonical_keys_and_plain_media(self):
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            png = base64.b64decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+a5XcAAAAASUVORK5CYII=")
            for name in ("nbme-2-12", "nbme-Ob-Gyn-1"):
                source = root / "data" / "Assesment" / name
                (source / "media-E").mkdir(parents=True)
                (source / f"{name}.db").write_bytes(b"fixture-db")
                (source / "media-E" / "figure.png").write_bytes(png)
                (source / f"{name}.db-wal").write_bytes(b"excluded")
            output = root / "bundle.zip"
            result = subprocess.run([shutil.which("pwsh") or "powershell", "-NoProfile", "-File", str(pathlib.Path(__file__).with_name("pack_phone.ps1")), "-MedOSRoot", str(root), "-Mode", "zip", "-Only", "assessments", "-Out", str(output)], capture_output=True, text=True)
            self.assertEqual(0, result.returncode, result.stdout + result.stderr)
            with zipfile.ZipFile(output) as archive:
                self.assertEqual({"data/qbank/nbme-2-12/nbme-2-12.db", "data/qbank/nbme-2-12/media/figure.png", "data/qbank/cms-ob-gyn-1/nbme-Ob-Gyn-1.db", "data/qbank/cms-ob-gyn-1/media/figure.png"}, set(archive.namelist()))
                self.assertEqual(png, archive.read("data/qbank/nbme-2-12/media/figure.png"))


if __name__ == "__main__":
    unittest.main()
