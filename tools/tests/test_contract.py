"""tools/contract/contract.py: the pinned copy and its lint, on a small iOS repo made here."""
import fcntl
import os
import re
import shutil
import signal
import subprocess
import sys
import tempfile
import unittest
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

import quiet_git  # noqa: F401

ROOT = Path(__file__).resolve().parents[2]
TOOL = ROOT / "tools/contract/contract.py"
sys.path.insert(0, str(TOOL.parent))
import contract  # noqa: E402
HEAD = "\t".join(["kind", "source", "state", "destination", "ios path", "writer", "readers", "owner", "group", "blocks", "direction"])


def row(kind, destination, ios, source="ios", state="ready", direction="-"):
    return "\t".join([kind, source, state, destination, ios, "iOS", "-", "01", "-", "-", direction])


class Contract(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root, self.ios = Path(folder.name, "android"), Path(folder.name, "ios")
        self.ios.mkdir()
        self.git("init", "-q")
        self.write(self.ios / "docs/spec.md", "The spec.\n")
        self.write(self.ios / "fixtures/a.json", "{}\n")
        self.write(self.ios / "fixtures/deep/b.json", "[]\n")
        self.write(self.ios / "Reader.js", "code\n")
        self.first = self.commit()
        self.rows = [row("asset", "contract/docs/spec.md", "docs/spec.md"),
                     row("folder", "contract/fixtures/", "fixtures/"),
                     row("vector", "contract/fixtures/a.json", "fixtures/a.json", direction="swift"),
                     row("vector", "contract/fixtures/deep/b.json", "fixtures/deep/b.json", direction="swift"),
                     row("source", "-", "Reader.js")]
        self.manifest()

    def git(self, *args):
        return subprocess.run(["git", "-C", self.ios, "-c", "user.name=t", "-c", "user.email=t@t.invalid", *args],
                              check=True, capture_output=True, text=True).stdout.strip()

    def commit(self):
        self.git("add", "-A")
        self.git("commit", "-qm", "x")
        return self.git("rev-parse", "HEAD")

    def write(self, path, text):
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text)

    def manifest(self):
        self.write(self.root / "contract/manifest.tsv", "\n".join(["# note", HEAD, *self.rows]) + "\n")

    def run_tool(self, *args):
        return subprocess.run([sys.executable, TOOL, "--root", self.root, *args], capture_output=True, text=True)

    def sync(self, ref):
        return self.run_tool("sync", "--ios", self.ios, ref)

    def synced(self, ref=None):
        done = self.sync(ref or self.first)
        self.assertEqual(done.returncode, 0, done.stderr)
        return done.stdout

    def tree(self, root=None):
        root = root or self.root
        return {str(p.relative_to(root)): p.read_bytes() for p in root.rglob("*")
                if p.is_file() and ".ios-ref" not in p.parts}

    def fails(self, *words):
        done = self.run_tool("lint")
        self.assertEqual(done.returncode, 1, done.stdout)
        for word in words:
            self.assertIn(word, done.stderr)

    def test_the_copy_is_exact_locked_and_passes_the_lint(self):
        self.synced()
        self.assertEqual((self.root / "contract/fixtures/deep/b.json").read_text(), "[]\n")
        lock = (self.root / "contract.lock").read_text()
        self.assertIn(self.first, lock)
        self.assertIn("contract/manifest.tsv", lock)
        self.assertIn("Reader.js", lock)
        done = self.run_tool("lint")
        self.assertEqual(done.returncode, 0, done.stderr)

    def test_a_second_run_changes_nothing(self):
        self.synced()
        before = self.tree()
        self.assertIn("nothing changed", self.synced())
        self.assertEqual(self.tree(), before)

    def test_what_the_ios_working_tree_holds_is_never_read(self):
        self.write(self.ios / "docs/spec.md", "Work in progress.\n")
        self.synced()
        self.assertEqual((self.root / "contract/docs/spec.md").read_text(), "The spec.\n")
        self.assertEqual((self.ios / "docs/spec.md").read_text(), "Work in progress.\n")

    def test_one_edited_byte_fails_in_every_file(self):
        self.synced()
        for name in ("contract/docs/spec.md", "contract/fixtures/deep/b.json", "contract/manifest.tsv"):
            with self.subTest(name):
                path = self.root / name
                good = path.read_bytes()
                path.write_bytes(good.replace(b"\n", b" ", 1))
                self.fails(name)
                path.write_bytes(good)
        self.assertEqual(self.run_tool("lint").returncode, 0)

    def test_a_missing_an_extra_and_a_linked_file_fail(self):
        self.synced()
        extra = self.root / "contract/extra.json"
        self.write(extra, "{}")
        self.fails("contract/extra.json", "no row")
        extra.unlink()
        self.write(self.root / "contract/fixtures/new.json", "{}")
        self.fails("contract/fixtures/new.json")
        (self.root / "contract/fixtures/new.json").unlink()
        spec = self.root / "contract/docs/spec.md"
        spec.unlink()
        self.fails("contract/docs/spec.md")
        self.write(self.root / "copy.md", "The spec.\n")
        os.symlink(self.root / "copy.md", spec)
        self.fails("contract/docs/spec.md")

    def test_a_file_of_contract_android_needs_a_row(self):
        self.synced()
        self.write(self.root / "contract-android/x.json", "{}")
        self.fails("contract-android/x.json")

    def test_what_is_held_back_is_an_older_file_with_its_row(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            self.assertEqual(contract.held(root), [])
            def write(name, text):
                (root / name).parent.mkdir(parents=True, exist_ok=True)
                (root / name).write_text(text)
            head, row = "\t".join(contract.HELD_COLUMNS) + "\n", "a/b.json\t%s\t%s\tP3-33\n" % ("1" * 40, contract.digest(b"old"))
            write("contract/a/b.json", "new")
            write("parity/held/a/b.json", "old")
            self.assertRegex(contract.held(root)[0], "no parity/held/held.tsv")
            write(contract.HELD_LIST, head + row)
            self.assertEqual(contract.held(root), [])
            for text, fault in ((head, "has no row"), (head + row + row, "or two"), (head + row.replace("\tP3-33", "\t"), "the columns"), (row, "the columns"),
                                (head + row.replace("a/b", "a/c"), "not the file of the earlier pin")):
                write(contract.HELD_LIST, text)
                self.assertRegex("\n".join(contract.held(root)), fault)
            write(contract.HELD_LIST, head + row)
            write("contract/a/b.json", "old")
            self.assertRegex(contract.held(root)[0], "nothing is held back")
            write("contract/a/b.json", "new")
            write("parity/held/a/b.json", "edited")
            self.assertRegex(contract.held(root)[0], "not the file of the earlier pin")

    def test_a_file_from_the_design_is_named_and_not_there_yet(self):
        name, state = "contract/vectors/design/keys.json", "pending E1"
        for line in (row("vector", name, "-", source="design", state="ready", direction="both"), row("vector", name, "docs/spec.md", source="design", state=state, direction="both"),
                     row("vector", "contract/keys.json", "-", source="design", state=state, direction="both")):
            self.rows.append(line)
            self.manifest()
            self.assertEqual(self.sync(self.first).returncode, 1, line)
            self.rows.pop()
        self.rows.append(row("vector", name, "-", source="design", state=state, direction="both"))
        self.manifest()
        self.synced()
        self.assertEqual(self.run_tool("lint").returncode, 0)
        self.write(self.root / name, "{}")
        self.fails(name)

    def test_no_file_and_no_watched_hash_can_go_unseen(self):
        self.synced()
        lock = self.root / "contract.lock"
        good = lock.read_text()
        for line in good.splitlines()[2:]:
            word, _, name = line.split(" ", 2)
            with self.subTest(name):
                kept = (self.root / name).read_bytes() if word == "file" else None
                lock.write_text(good.replace(line + "\n", ""))
                if kept is not None:
                    (self.root / name).unlink()
                self.fails(name)
                if kept is not None:
                    (self.root / name).write_bytes(kept)
        zero = re.sub(r"(?m)^source \w+", "source " + "0" * 63, good)
        lock.write_text(zero)
        self.fails("contract.lock")
        lock.write_text(good)
        self.assertEqual(self.run_tool("lint").returncode, 0)

    # A run of the tool as a program of its own, with one part of it swapped for the test's: the test sees where the run is and
    # says when it goes on, so nothing here depends on how fast a Mac is.
    START = "import fcntl, os, sys\nsys.path.insert(0, %r)\nimport contract\n" % str(TOOL.parent)
    # Stops in the middle of its work, with its temp folder on the disk, until a line comes in.
    HOLDS = START + """
real = contract.export
def export(*a):
    print("inside", flush=True)
    sys.stdin.readline()
    return real(*a)
contract.export = export
sys.exit(contract.main())
"""
    # Says "waits" when another run has the turn, and "free" when none has.
    ASKS = START + """
real = fcntl.flock
def flock(folder, how):
    try:
        real(folder, how | fcntl.LOCK_NB)
        print("free", flush=True)
    except BlockingIOError:
        print("waits", flush=True)
        real(folder, how)
fcntl.flock = flock
sys.exit(contract.main())
"""

    def start(self, code, *args):
        job = subprocess.Popen([sys.executable, "-c", code, "--root", str(self.root), *args],
                               stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
        self.addCleanup(job.communicate)
        self.addCleanup(lambda: job.poll() is None and job.kill())
        return job

    def turn_is_taken(self):
        folder = os.open(str(self.root), os.O_RDONLY)
        try:
            fcntl.flock(folder, fcntl.LOCK_EX | fcntl.LOCK_NB)
            return False
        except BlockingIOError:
            return True
        finally:
            os.close(folder)

    def left_over(self, root=None):
        """What is in .ios-ref/ and is no finished export."""
        folder = (root or self.root) / ".ios-ref"
        return [path.name for path in folder.iterdir() if not re.fullmatch(r"[0-9a-f]{40}(\.commit)?", path.name)] if folder.is_dir() else []

    def test_a_second_run_waits_for_the_first(self):
        self.synced()
        self.write(self.ios / "docs/spec.md", "Second.\n")
        second = self.commit()
        for words in (["sync", "--ios", str(self.ios), self.first], ["clean"], ["lint"]):
            with self.subTest(words[0]):
                first = self.start(self.HOLDS, "sync", "--ios", str(self.ios), second)
                self.assertEqual(first.stdout.readline(), "inside\n")
                self.assertTrue(self.turn_is_taken())
                other = self.start(self.ASKS, *words)
                self.assertEqual(other.stdout.readline(), "waits\n")
                self.assertEqual(len(self.left_over()), 1)              # the first one's temp folder: nobody took it away
                _, said = first.communicate("go on\n")
                self.assertEqual((first.returncode, said), (0, ""))
                _, said = other.communicate()
                self.assertEqual((other.returncode, said), (0, ""))
                self.assertEqual((self.root / "contract/docs/spec.md").read_text(), "The spec.\n" if words[0] == "sync" else "Second.\n")
                self.assertEqual(self.left_over(), [])
                self.assertEqual(self.run_tool("lint").returncode, 0)

    def test_a_killed_run_frees_its_turn(self):
        self.synced()
        before = self.tree()
        job = self.start(self.HOLDS, "sync", "--ios", str(self.ios), self.first)
        self.assertEqual(job.stdout.readline(), "inside\n")
        self.assertTrue(self.turn_is_taken())
        job.kill()
        self.assertEqual(job.wait(), -signal.SIGKILL)
        self.assertFalse(self.turn_is_taken())
        self.assertEqual(len(self.left_over()), 1)
        next_run = self.start(self.ASKS, "sync", "--ios", str(self.ios), self.first)
        self.assertEqual(next_run.stdout.readline(), "free\n")
        next_run.communicate()
        self.assertEqual((next_run.returncode, self.left_over(), self.tree()), (0, [], before))

    # The run ends without a word at its n-th step that changes a folder or a file.
    DIES = START + """
left = [int(sys.argv.pop(1))]
def dying(real):
    def step(*a, **k):
        left[0] -= 1
        if left[0] < 0:
            os._exit(9)
        return real(*a, **k)
    return step
for name in ("replace", "rename", "unlink", "mkdir", "rmdir"):
    setattr(os, name, dying(getattr(os, name)))
sys.exit(contract.main())
"""

    def dies_everywhere(self, old, new):
        """A sync from one state to the other, stopped at each of its steps in turn. old and new: (commit, manifest rows). What a
        lint lets pass is all of the old state or all of the new one, and both sync and clean go on from any point."""
        trees = {}
        for name, (commit, rows) in (("new", new), ("old", old)):
            self.rows = rows
            self.manifest()
            self.synced(commit)
            self.assertEqual(self.run_tool("clean").returncode, 0)
            trees[name] = self.tree()
        self.rows = new[1]
        self.manifest()
        trees["edited"] = self.tree()                   # nothing has happened yet, but the manifest is edited already

        def dies(step, after):
            """The run's exit code, and in which state the next run left the folder."""
            with tempfile.TemporaryDirectory() as folder:
                root = Path(folder, "android")
                shutil.copytree(self.root, root)
                sync = ["--root", str(root), "sync", "--ios", str(self.ios), new[0]]
                tool = lambda *args: subprocess.run([sys.executable, *args], capture_output=True, text=True)
                where = "step %d, then %s: " % (step, after)
                done = tool("-c", self.DIES, str(step), *sync)
                self.assertIn(done.returncode, (0, 9), where + done.stderr)
                if tool(TOOL, "--root", root, "lint").returncode == 0:
                    self.assertIn(self.tree(root), (trees["old"], trees["new"]), where + "the lint lets a mix pass")
                again = tool(TOOL, "--root", root, "clean") if after == "clean" else tool(TOOL, *sync)
                self.assertEqual(again.returncode, 0, where + again.stderr)
                self.assertEqual(self.left_over(root), [], where)
                state = [name for name in ("new", "old", "edited") if trees[name] == self.tree(root)]
                self.assertTrue(state, where + "neither the old state nor the new one")
                return done.returncode, state[0]

        with ThreadPoolExecutor(4) as pool:
            for first in range(0, 200, 8):
                steps = range(first, first + 8)
                cleaned = list(pool.map(lambda step: dies(step, "clean"), steps))
                synced = list(pool.map(lambda step: dies(step, "sync"), steps))
                self.assertEqual({state for _, state in synced}, {"new"})
                if first == 0:
                    self.assertNotEqual(cleaned[0][1], "new")
                if cleaned[-1] == (0, "new"):
                    return first + [code for code, _ in cleaned].index(0)
        self.fail("the run has more steps than this test tries")

    def test_a_run_that_dies_anywhere_is_put_right_by_the_next(self):
        self.write(self.ios / "docs/spec.md", "The new spec.\n")
        self.write(self.ios / "fixtures/a.json", "1\n")
        steps = self.dies_everywhere((self.first, self.rows), (self.commit(), self.rows))
        self.assertGreaterEqual(steps, 7)               # the temp folder, the export, the ready set, 2 files, the lock, the end

    def test_a_file_that_becomes_a_folder_and_back(self):
        flat = (self.first, [row("asset", "contract/part", "docs/spec.md"), row("asset", "contract/other", "Reader.js")])
        deep = (self.first, [row("asset", "contract/part/one/spec.md", "docs/spec.md"), row("asset", "contract/part/two/Reader.js", "Reader.js")])
        self.dies_everywhere(flat, deep)
        self.dies_everywhere(deep, flat)

    def test_a_missing_or_broken_lock_fails(self):
        self.fails("contract.lock")
        self.synced()
        lock = self.root / "contract.lock"
        lock.write_text(lock.read_text() + "surprise\n")
        self.fails("contract.lock")

    def test_a_manifest_with_a_wrong_row_fails(self):
        wrong = {
            "kind": row("picture", "contract/docs/spec.md", "docs/spec.md"),
            "state": row("asset", "contract/docs/spec.md", "docs/spec.md", state="soon"),
            "direction": row("vector", "contract/docs/spec.md", "docs/spec.md"),
            "cells": "asset\tios",
            "place": row("asset", "elsewhere/spec.md", "docs/spec.md"),
            "way out": row("asset", "contract/../spec.md", "docs/spec.md"),
            "source": row("asset", "contract/docs/spec.md", "docs/spec.md", source="web"),
            "a folder without its files": row("asset", "contract/docs/", "docs/"),
            "a watched folder": row("source", "-", "docs/"),
        }
        good = list(self.rows)
        for name, line in wrong.items():
            with self.subTest(name):
                self.rows = [line] + good[1:]
                self.manifest()
                self.assertEqual(self.sync(self.first).returncode, 1)
        self.rows = good + [good[0]]
        self.manifest()
        self.assertEqual(self.sync(self.first).returncode, 1)

    def test_a_listed_file_that_the_pin_does_not_have_fails_and_changes_nothing(self):
        self.synced()
        before = self.tree()
        self.rows.append(row("asset", "contract/gone.md", "docs/gone.md"))
        self.manifest()
        done = self.sync(self.first)
        self.assertEqual(done.returncode, 1)
        self.assertIn("docs/gone.md", done.stderr)
        self.assertEqual({k: v for k, v in self.tree().items() if k != "contract/manifest.tsv"},
                         {k: v for k, v in before.items() if k != "contract/manifest.tsv"})

    def test_a_bump_reports_what_changed_and_removes_what_is_gone(self):
        self.synced()
        self.write(self.ios / "docs/spec.md", "The new spec.\n")
        self.write(self.ios / "Reader.js", "newer\n")
        (self.ios / "fixtures/a.json").unlink()
        self.write(self.ios / "fixtures/c.json", "3\n")
        new = self.commit()
        done = self.sync(new)
        self.assertEqual(done.returncode, 1)
        self.assertIn("ios:fixtures/a.json", done.stderr)
        self.assertIn("ios:fixtures/c.json", done.stderr)
        self.rows = [line.replace("a.json", "c.json") for line in self.rows]
        self.manifest()
        out = self.synced(new)
        for line in ("changed  contract/docs/spec.md", "removed  contract/fixtures/a.json", "added    contract/fixtures/c.json",
                     "changed  ios:Reader.js"):
            self.assertIn(line, out)
        self.assertFalse((self.root / "contract/fixtures/a.json").exists())
        self.assertEqual(self.run_tool("lint").returncode, 0)

    def test_an_edited_copy_is_put_right_and_a_strange_file_stops_the_run(self):
        self.synced()
        self.write(self.root / "contract/docs/spec.md", "Mine.\n")
        self.assertIn("changed  contract/docs/spec.md", self.synced())
        self.write(self.root / "contract/mine.txt", "x")
        done = self.sync(self.first)
        self.assertEqual(done.returncode, 1)
        self.assertTrue((self.root / "contract/mine.txt").exists())

    def test_the_export_is_whole_and_cleaned_on_request(self):
        self.synced()
        copy = self.root / ".ios-ref" / self.first
        self.assertEqual((copy / "Reader.js").read_text(), "code\n")
        self.write(copy / "Reader.js", "changed by an overlay\n")
        self.write(copy / "left.txt", "x")
        self.synced()
        self.assertEqual((copy / "Reader.js").read_text(), "code\n")
        self.assertFalse((copy / "left.txt").exists())
        self.assertEqual(self.run_tool("clean").returncode, 0)
        self.assertFalse((self.root / ".ios-ref").exists())
        self.assertEqual(self.run_tool("lint").returncode, 0)

    def test_an_unknown_commit_fails(self):
        self.assertEqual(self.sync("no-such-ref").returncode, 1)


class OurContract(unittest.TestCase):
    """The real copy in this repo."""

    def test_the_messages_fixtures_are_the_48(self):
        files = [p for p in (ROOT / "contract/messages-fixtures").rglob("*") if p.is_file()]
        self.assertEqual(len(files), 48)

    def test_copied_work_of_others_keeps_its_notice(self):
        for name in ("soundtrack/NOTICE.txt", "blocklists/NOTICE.txt", "blocklists/rules-NOTICE.txt", "blocklists/MPL-2.0.txt"):
            self.assertTrue((ROOT / "contract" / name).is_file(), name)
        self.assertIn("Mozilla Public", (ROOT / "contract/public-suffix/PublicSuffixRules.swift").read_text()[:200])


if __name__ == "__main__":
    unittest.main()
