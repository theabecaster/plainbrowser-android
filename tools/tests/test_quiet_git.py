#!/usr/bin/env python3
"""No test leaves git at work behind it (quiet_git.py)."""
import os
import re
import subprocess
import tempfile
import unittest
from pathlib import Path

import quiet_git  # noqa: F401

TESTS = Path(__file__).resolve().parent


class QuietGit(unittest.TestCase):
    def commit(self, env):
        with tempfile.TemporaryDirectory() as folder:
            git = ["git", "-C", folder, "-c", "user.name=t", "-c", "user.email=t@t.invalid", "-c", "commit.gpgsign=false"]
            subprocess.run([*git, "init", "-q"], check=True, env=env)
            return subprocess.run([*git, "commit", "-q", "--allow-empty", "-m", "a"], check=True, env={**env, "GIT_TRACE": "1"}, capture_output=True, text=True).stderr

    def test_a_commit_starts_no_upkeep(self):
        self.assertNotIn("maintenance run", self.commit(dict(os.environ)))

    def test_every_test_with_a_repository_asks_for_it(self):
        makes = {file.name for file in TESTS.glob("test_*.py") if re.search(r"""["']init["']|git init\b""", file.read_text()) and "git" in file.read_text()}
        self.assertIn("test_play.py", makes)
        self.assertEqual(set(), {name for name in makes if not re.search(r"^import quiet_git\b", (TESTS / name).read_text(), re.M)})


if __name__ == "__main__":
    unittest.main()
