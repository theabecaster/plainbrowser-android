"""scripts/lib/papers.py: where the maintainers' papers are."""
import os
import subprocess
import sys
import tempfile
import unittest
import unittest.mock
from pathlib import Path

import quiet_git  # noqa: F401

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts/lib"))
from papers import papers_of  # noqa: E402


class Papers(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name).resolve()
        told = unittest.mock.patch.dict(os.environ)
        told.start()
        self.addCleanup(told.stop)
        os.environ.pop("PLAIN_PAPERS", None)

    def git(self, *words):
        who = ("-c", "user.name=a", "-c", "user.email=a@example.com")
        subprocess.run(["git", "-C", self.root / "main", *who, *words], check=True, capture_output=True)

    def test_a_worktree_finds_those_of_the_main_checkout(self):
        (self.root / "main/papers/docs/plan").mkdir(parents=True)
        self.git("init")
        self.git("commit", "--allow-empty", "-m", "a")
        self.git("worktree", "add", self.root / "tree")
        self.assertEqual(self.root / "main/papers", papers_of(self.root / "main").resolve())
        self.assertEqual(self.root / "main/papers", papers_of(self.root / "tree").resolve())

    def test_there_may_be_none(self):
        self.assertIsNone(papers_of(self.root))
        (self.root / "main").mkdir()
        self.git("init")
        self.assertIsNone(papers_of(self.root / "main"))

    def test_the_folder_can_be_named(self):
        os.environ["PLAIN_PAPERS"] = str(self.root)
        self.assertIsNone(papers_of(ROOT))
        (self.root / "docs/plan").mkdir(parents=True)
        self.assertEqual(self.root, papers_of(ROOT))


if __name__ == "__main__":
    unittest.main()
