"""scripts/lib/slot-lines.zsh: our slot lines against the iOS repo's, and the names of our lanes."""
import os
import subprocess
import tempfile
import unittest
from pathlib import Path

import quiet_git  # noqa: F401

ROOT = Path(__file__).resolve().parents[2]
LINES = {"PLAIN_BUILD_HOSTS": "mac1=alpha.test mac2=beta.test", "PLAIN_LOCAL_SLOTS": "2", "PLAIN_SIM_SLOTS": "mac2=1 local=1"}


class SlotLines(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root, self.ios = Path(folder.name, "android"), Path(folder.name, "ios")
        for repo in (self.root, self.ios):
            (repo / "scripts").mkdir(parents=True)

    def put(self, repo, lines, extra=""):
        text = "".join(f'{name}="{value}"\n' for name, value in lines.items())
        (repo / "scripts/local.env").write_text(text + extra)

    def run_lint(self, **env):
        return subprocess.run([ROOT / "scripts/lib/slot-lines.zsh", self.root], env={**os.environ, **env},
                              capture_output=True, text=True)

    def ours(self, **changed):
        self.put(self.root, {**LINES, "PLAIN_IOS_REPO": str(self.ios), **changed})

    def test_the_same_lines_pass(self):
        self.ours()
        self.put(self.ios, LINES, "PLAIN_DEVICE=1\n")
        done = self.run_lint()
        self.assertEqual((done.returncode, done.stderr), (0, ""))
        self.assertIn("same slot lines", done.stdout)

    def test_each_line_that_differs_fails_and_no_value_is_shown(self):
        for name in LINES:
            with self.subTest(name):
                self.ours(**{name: "other.test"})
                self.put(self.ios, LINES)
                done = self.run_lint()
                self.assertEqual(done.returncode, 1)
                self.assertIn(name, done.stderr)
                for secret in ("alpha", "beta", "other.test", str(self.ios)):
                    self.assertNotIn(secret, done.stdout + done.stderr)

    def test_a_line_only_ios_has_fails(self):
        self.ours()
        (self.root / "scripts/local.env").write_text(f'PLAIN_IOS_REPO="{self.ios}"\n')
        self.put(self.ios, LINES)
        self.assertEqual(self.run_lint().returncode, 1)

    def test_the_environment_hides_no_difference(self):
        (self.root / "scripts/local.env").write_text(f'PLAIN_IOS_REPO="{self.ios}"\n')
        self.put(self.ios, LINES)
        self.assertEqual(self.run_lint(**LINES).returncode, 1)

    def test_no_slots_line_means_one_slot_as_in_the_queue(self):
        self.ours(PLAIN_LOCAL_SLOTS="1")
        self.put(self.ios, {name: value for name, value in LINES.items() if name != "PLAIN_LOCAL_SLOTS"})
        self.assertEqual(self.run_lint().returncode, 0)

    def test_a_missing_file_is_said_and_passes(self):
        done = self.run_lint()
        self.assertEqual(done.returncode, 0)
        self.assertIn("not compared", done.stdout)
        self.ours()
        done = self.run_lint()
        self.assertEqual(done.returncode, 0)
        self.assertIn("not compared", done.stdout)

    def worktree(self):
        """A worktree of our repo whose main checkout has the same lines as iOS."""
        git = ["git", "-C", str(self.root), "-c", "user.name=t", "-c", "user.email=t@t.invalid"]
        subprocess.run(git + ["init", "-q"], check=True)
        subprocess.run(git + ["commit", "-q", "--allow-empty", "-m", "x"], check=True)
        tree = self.root.parent / "tree"
        subprocess.run(git + ["worktree", "add", "-q", str(tree)], check=True, capture_output=True)
        (tree / "scripts").mkdir()
        self.ours()
        self.put(self.ios, LINES)
        self.main, self.root = self.root, tree

    def test_a_worktree_file_is_compared_without_a_path_of_its_own(self):
        self.worktree()
        self.assertIn("same slot lines", self.run_lint().stdout)
        for name in LINES:
            with self.subTest(name):
                self.put(self.root, {name: "other.test"})
                done = self.run_lint()
                self.assertEqual(done.returncode, 1, done.stdout)
                self.assertIn(name, done.stderr)

    def test_slot_counts_count_only_in_the_main_checkout_as_in_the_queue(self):
        self.worktree()
        self.put(self.root, LINES)
        (self.main / "scripts/local.env").write_text(f'PLAIN_IOS_REPO="{self.ios}"\n')
        done = self.run_lint()
        self.assertEqual(done.returncode, 1)
        self.assertNotIn("PLAIN_BUILD_HOSTS", done.stderr)
        self.assertIn("PLAIN_LOCAL_SLOTS", done.stderr)
        self.assertIn("PLAIN_SIM_SLOTS", done.stderr)

    def test_a_setting_of_the_environment_is_compared_too(self):
        self.ours()
        self.put(self.ios, LINES)
        self.assertEqual(self.run_lint(PLAIN_SIM_SLOTS="mac2=2").returncode, 1)

    def test_a_file_that_does_not_load_fails(self):
        self.ours()
        (self.ios / "scripts/local.env").write_text('PLAIN_LOCAL_SLOTS="2\n')
        self.assertEqual(self.run_lint().returncode, 1)

    def test_a_lane_without_our_prefix_fails(self):
        job = self.root / "scripts/job.sh"
        job.write_text("PLAIN_REMOTE_KIND=build ~/.claude/scripts/plain-remote.zsh local android-x 'true'\n")
        self.assertEqual(self.run_lint().returncode, 0)
        job.write_text("~/.claude/scripts/plain-remote.zsh auto:mac2 matrix 'true'\n")
        done = self.run_lint()
        self.assertEqual(done.returncode, 1)
        self.assertIn("scripts/job.sh:1", done.stderr)


if __name__ == "__main__":
    unittest.main()
