"""tools/blocklists/snapshot.py: the raw filter lists against their record and the pinned iOS lists."""
import hashlib
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools/blocklists"))
import snapshot  # noqa: E402

TEXT = "[Adblock Plus 2.0]\n! Version: 7\n! Title: LIST one\n||a.example^\n!#if x\nb\n!#endif\n##.ad\n"


class Snapshot(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        self.raw = self.root / "tools/blocklists/raw"
        self.raw.mkdir(parents=True)
        (self.root / "contract/blocklists").mkdir(parents=True)
        (self.root / "contract.lock").write_text("# a line\nios abc123\nfile 00 contract/x\n")
        url = "https://lists.example/one.txt"
        self.sources = [{"name": "List One", "url": url, "license": "MIT"}]
        self.pinned = [{"name": "List One", "url": url, "version": "6", "ruleLines": 9}]
        self.record = {"iosCommit": "abc123", "sameAsIOS": False, "sources": [{
            "name": "List One", "url": url, "file": "one.txt", "sha256": "", "version": "7", "ruleLines": 2, "iosVersion": "6", "iosRuleLines": 9}]}
        self.text(TEXT)

    def text(self, text):
        (self.raw / "one.txt").write_bytes(text.encode())
        self.record["sources"][0]["sha256"] = hashlib.sha256(text.encode()).hexdigest()

    def run_check(self):
        (self.root / "contract/blocklists/sources.json").write_text(json.dumps(self.sources))
        (self.root / "contract/blocklists/manifest.json").write_text(json.dumps({"sources": self.pinned}))
        (self.raw / "inputs.json").write_text(json.dumps(self.record))
        return subprocess.run([sys.executable, ROOT / "tools/blocklists/snapshot.py", "check", self.root], capture_output=True, text=True)

    def fails(self, *numbers):
        done = self.run_check()
        self.assertEqual(done.returncode, 1, done.stdout)
        self.assertNotIn("Traceback", done.stderr)
        self.assertEqual([line.split()[1] for line in done.stderr.splitlines()], [f"{n}:" for n in numbers], done.stderr)

    def test_a_right_snapshot(self):
        done = self.run_check()
        self.assertEqual(done.returncode, 0, done.stderr)

    def test_1_other_bytes(self):
        (self.raw / "one.txt").write_text(TEXT + "! a comment more\n")
        self.fails(1)

    def test_2_another_commit(self):
        self.record["iosCommit"] = "abc124"
        self.fails(2)

    def test_3_other_lists(self):
        ours = self.record["sources"][0]
        for change in ({"name": "List Two"}, {"url": "https://lists.example/two/one.txt"}, {"file": "two.txt"}):
            was = dict(ours)
            ours.update(change)
            self.assertEqual({line.split()[1] for line in self.run_check().stderr.splitlines()}, {"3:"}, change)
            ours.update(was)
        self.pinned[0]["name"] = "List Two"
        self.fails(3)

    def test_3_a_file_nobody_recorded(self):
        (self.raw / "two.txt").write_text(TEXT)
        self.fails(3)

    def test_4_another_title(self):
        self.text(TEXT.replace("LIST one", "List Two"))
        self.fails(4)
        self.text("x\n" * 2 + "! Version: 7\n" + "! y\n" * 37 + "! Title: List One\n")
        self.fails(4)
        self.text("x\n" * 2 + "! Version: 7\n" + "\n! y\n" * 36 + "! Title: List One\n")
        self.assertEqual(self.run_check().returncode, 0, "line 40 counts, and empty lines do not")

    def test_5_another_version(self):
        self.text(TEXT.replace("Version: 7", "Version: 8"))
        self.fails(5)
        self.text(TEXT.replace("Version: 7", "Last modified: 7"))
        self.assertEqual(self.run_check().returncode, 0)
        self.text(TEXT.replace("! Version: 7\n", ""))
        self.record["sources"][0]["version"] = "unknown"
        self.assertEqual(self.run_check().returncode, 0)

    def test_6_another_count(self):
        self.text(TEXT + "##.more\n")
        self.fails(6)

    def test_a_snapshot_that_is_ios_own_is_held_against_the_pinned_manifest(self):
        self.record["sameAsIOS"] = True
        self.fails(5, 6)
        self.pinned[0].update(version="7", ruleLines=2)
        self.record["sources"][0].update(iosVersion="7", iosRuleLines=2)
        self.assertEqual(self.run_check().returncode, 0)

    def test_a_record_of_another_ios_version(self):
        self.record["sources"][0]["iosVersion"] = "5"
        self.fails(5)

    def test_the_count_is_the_iphones(self):
        """lines-count.txt is what the pinned Swift function printed for lines.txt; blocker/tests/lists.rs asks the Rust port the same."""
        folder = ROOT / "tools/blocklists/fixture"
        lines = snapshot.rule_lines((folder / "lines.txt").read_bytes().decode())
        self.assertEqual(len(lines), int((folder / "lines-count.txt").read_text()))
        self.assertEqual([line for line in lines if not line.startswith("keep")], [])


if __name__ == "__main__":
    unittest.main()
