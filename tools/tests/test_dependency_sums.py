"""scripts/lib/dependency_sums.py: a file that Gradle loaded and the sums do not know is found, and so is one with another sum."""
import hashlib
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts/lib"))
import dependency_sums as sums  # noqa: E402

XML = """<verification-metadata xmlns="https://schema.gradle.org/dependency-verification"><components>
<component group="a.b" name="c" version="1"><artifact name="c-1.pom"><sha256 value="{}" origin="x"/></artifact></component></components></verification-metadata>"""


class Sums(unittest.TestCase):
    def test_what_an_empty_home_loaded(self):
        good = sums.known(XML.format(hashlib.sha256(b"x").hexdigest()))
        with tempfile.TemporaryDirectory() as home:
            self.assertEqual((sums.holes(home, good), sums.main([home])), ((0, []), 2))
            file = Path(home, "caches/modules-2/files-2.1/a.b/c/1/0f/c-1.pom")
            file.parent.mkdir(parents=True)
            file.write_bytes(b"x")
            self.assertEqual(sums.holes(home, good), (1, []))
            file.write_bytes(b"y")
            self.assertEqual(sums.holes(home, good)[1], [f"ANOTHER SUM\ta.b:c:1\tc-1.pom\t{hashlib.sha256(b'y').hexdigest()}"])
            file.rename(file.with_name("c-1.jar"))
            self.assertTrue(sums.holes(home, good)[1][0].startswith("missing\ta.b:c:1\tc-1.jar"))
            self.assertEqual(sums.main([home]), 1)


if __name__ == "__main__":
    unittest.main()
