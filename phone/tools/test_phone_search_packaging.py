import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]


class PhoneSearchPackagingTest(unittest.TestCase):
    def test_all_phone_packaging_paths_use_the_android_fts4_output(self) -> None:
        expectations = {
            "phone/tools/build_phone_bundle.ps1": 'search\\global_search.sqlite',
            "phone/tools/pack_phone.ps1": "'search/global_search.sqlite'",
            "phone/tools/sync_emulator_data.ps1": 'data\\search\\global_search.sqlite',
        }
        for relative, expected in expectations.items():
            content = (ROOT / relative).read_text(encoding="utf-8")
            with self.subTest(script=relative):
                self.assertIn(expected, content)
                self.assertNotIn('data\\global_search.sqlite', content)


if __name__ == "__main__":
    unittest.main()
