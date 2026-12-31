"""What the three parity test files share: a made-up iOS tree and Android repo, and the tools run on them as commands."""
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]


class ParityCase(unittest.TestCase):
    tool = ""       # tools/parity/<tool>
    output = ""     # contract/generated/<output>

    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.ios, self.root = Path(folder.name, "ios"), Path(folder.name, "android")
        self.ios.mkdir()

    def put(self, base, name, text):
        path = base / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text)

    def run_tool(self, *args):
        return subprocess.run([sys.executable, ROOT / "tools/parity" / self.tool] + list(args), capture_output=True, text=True)

    def write(self):
        out = self.root / "contract/generated" / self.output
        out.parent.mkdir(parents=True, exist_ok=True)
        done = self.run_tool("write", self.ios, out)
        self.assertEqual(done.returncode, 0, done.stderr)
        return json.loads(out.read_text())

    def refuses(self, *words):
        """The generator stops, names the file and the line, and writes nothing."""
        out = self.root / "out.json"
        self.root.mkdir(exist_ok=True)
        done = self.run_tool("write", self.ios, out)
        self.assertEqual(done.returncode, 1, "it wrote " + (out.read_text() if out.exists() else "nothing"))
        self.assertRegex(done.stderr, r"\.(swift|xctestplan|yml)(:\d+)?: ")
        self.assertNotIn("Traceback", done.stderr)
        for word in words:
            self.assertIn(word, done.stderr)
        self.assertFalse(out.exists())

    def check(self):
        return self.run_tool("check", self.root)

    def passes(self, word=""):
        done = self.check()
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertIn(word, done.stdout)

    def fails(self, *words):
        done = self.check()
        self.assertEqual(done.returncode, 1, done.stdout)
        self.assertNotIn("Traceback", done.stderr)
        for word in words:
            self.assertIn(word, done.stderr)
