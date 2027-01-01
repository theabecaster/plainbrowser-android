"""tools/contract/keeper.py: nothing of a run is left when it ends, however it ends. `swift` is a stand-in that starts its test helper as the real one does,
in a process group of its own; each break says by its name what it does to the helper."""
import os
import signal
import subprocess
import sys
import tempfile
import time
import unittest
from pathlib import Path
from unittest import mock

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools/contract"))
import keeper  # noqa: E402
import mutants  # noqa: E402
import overlay  # noqa: E402

SWIFT = """#!%s
import os, subprocess, sys
place = os.environ["PLACE"]
os.makedirs(place + "/.build", exist_ok=True)
helper = subprocess.Popen([sys.executable, place + "/helper.py", place + "/.build/Tests.xctest"], preexec_fn=lambda: os.setpgid(0, 0))
sys.exit(helper.wait())
""" % sys.executable
HELPER = """import os, signal, subprocess, sys, time
def forever():
    while True: time.sleep(0.05)
out = os.environ["PLAIN_MUTANTS_OUT"] + "/log"
for job in os.environ["PLAIN_MUTANTS"].split(";"):
    with open(out, "a") as log: log.write(job + "\\t")
    way = job.split(":")[2]
    if way == "stubborn": signal.signal(signal.SIGTERM, signal.SIG_IGN)
    if way == "leaves":
        # A child in a session of its own, whose parent goes: only who saw it before knows it, so the parent waits until the keeper has.
        child = subprocess.Popen([sys.executable, "-c", "import signal, sys, time; signal.signal(signal.SIGTERM, signal.SIG_IGN); time.sleep(600)", sys.argv[1]], start_new_session=True)
        seen = os.environ["PLACE"] + "/seen"
        while not os.path.exists(seen) or str(child.pid) not in open(seen).read().split(): time.sleep(0.05)
        open(os.environ["PLACE"] + "/left", "w").close()
        sys.exit(1)
    if way in ("never", "stubborn"): forever()
    if way == "dies": os.abort()
    with open(out, "a") as log: log.write(("same" if way == "same" else "differs") + "\\t\\n")
"""
# The keeper itself, which also writes down whom it knows each time it has looked.
TELLS = """import os, sys
sys.path.insert(0, %r)
import keeper
looks = keeper.Tree.left
def left(tree):
    here = looks(tree)
    seen = os.environ["PLACE"] + "/seen"
    with open(seen + ".new", "w") as file: file.write(" ".join(map(str, tree.known)))
    os.replace(seen + ".new", seen)
    return here
keeper.Tree.left = left
sys.exit(keeper.keep(sys.argv[1:]))
""" % str(ROOT / "tools/contract")


class Keeper(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.place = Path(folder.name).resolve() / "package"
        self.place.mkdir()
        (self.place / "helper.py").write_text(HELPER)
        tools = self.place.parent / "bin"
        tools.mkdir()
        (tools / "swift").write_text(SWIFT)
        (tools / "swift").chmod(0o755)
        self.out = self.place.parent / "out"
        self.out.mkdir()
        self.log = self.place.parent / "said"
        self.environment = {"PLACE": str(self.place), "PATH": "%s:%s" % (tools, os.environ["PATH"])}
        changed = mock.patch.dict(os.environ, self.environment)
        changed.start()
        self.addCleanup(changed.stop)
        self.addCleanup(lambda: [os.kill(pid, signal.SIGKILL) for pid in self.running()])

    def running(self):
        """Every process that names the package: the helper, what it started, `swift` and the keeper."""
        lines = subprocess.run(["/bin/ps", "-axww", "-o", "pid=,command="], capture_output=True, text=True, errors="replace", check=True).stdout.splitlines()
        return [int(line.split()[0]) for line in lines if str(self.place.parent) in line]

    def until(self, wanted, seconds):
        end = time.monotonic() + seconds
        while time.monotonic() < end:
            if wanted():
                return True
            time.sleep(0.1)
        return wanted()

    def tried(self, *ways, seconds=2):
        jobs = ["tabs:%d:%s" % (n, way) for n, way in enumerate(ways)]
        with mock.patch.object(mutants, "PATIENCE", seconds - 10):         # ten seconds come on top
            found = mutants.attempt(self.place, self.out, jobs, self.out, self.log)
        return [found[job][0] for job in jobs]

    ENDED = "ended the program or the time"

    def test_a_break_that_never_ends_is_ended_with_its_helper_and_the_rest_is_tried(self):
        self.assertEqual(self.tried("same", "never", "differs", "dies", "same"), ["same", self.ENDED, "differs", self.ENDED, "same"])
        self.assertEqual(self.running(), [])

    def test_one_that_ignores_the_first_signal_is_ended_too(self):
        self.assertEqual(self.tried("stubborn", "same"), [self.ENDED, "same"])
        self.assertEqual(self.running(), [])

    def test_a_child_in_a_session_of_its_own_whose_parent_is_gone_is_ended_too(self):
        tells = self.place / "tells.py"
        tells.write_text(TELLS)
        with mock.patch.object(keeper, "__file__", str(tells)):
            self.assertEqual(self.tried("leaves", "same", seconds=60), [self.ENDED, "same"])
        self.assertTrue((self.place / "left").exists(), "the keeper never saw the child while its parent was there")
        self.assertEqual(self.running(), [])

    def test_a_process_whose_words_are_no_utf8_hides_no_helper(self):
        odd = subprocess.Popen([b"/bin/sh", b"-c", b"read x; : \xe6\x97"], stdin=subprocess.PIPE)
        self.addCleanup(odd.communicate)
        job = self.job("never")
        self.assertEqual(len(keeper.helpers([self.place])), 1)
        job.terminate()
        job.wait(timeout=30)
        self.assertTrue(self.until(lambda: not self.running(), 20))

    def job(self, way):
        """A run in a program of its own, as in a job of the queue, with its helper at work."""
        code = "import sys; sys.path.insert(0, %r); import mutants; from pathlib import Path; mutants.attempt(Path(%r), Path(%r), ['tabs:1:%s'], Path(%r), %r)" % (
            str(ROOT / "tools/contract"), str(self.place), str(self.out), way, str(self.out), str(self.log))
        job = subprocess.Popen([sys.executable, "-c", code], start_new_session=True)
        self.addCleanup(lambda: job.poll() is None and job.kill())
        self.assertTrue(self.until(lambda: keeper.helpers([self.place]), 20), "the helper never started")
        return job

    def test_a_job_that_is_stopped_in_the_middle_leaves_nothing(self):
        for number in (signal.SIGTERM, signal.SIGKILL):
            for way in ("never", "stubborn"):
                with self.subTest(number=number, way=way):
                    job = self.job(way)
                    os.killpg(job.pid, number)          # as the queue does; the keeper is in another group, and only sees the pipe close
                    job.wait()
                    self.assertTrue(self.until(lambda: not self.running(), 20), "left: %s" % self.running())

    def test_a_queue_that_also_signals_the_keeper_leaves_nothing(self):
        job = self.job("stubborn")
        for pid in self.running():
            os.kill(pid, signal.SIGTERM)                # the queue's watchdog signals the whole tree at once
        job.wait()
        self.assertTrue(self.until(lambda: not self.running(), 20), "left: %s" % self.running())

    def test_a_step_that_takes_too_long_leaves_nothing(self):
        given = {"PLAIN_MUTANTS": "tabs:1:stubborn", "PLAIN_MUTANTS_OUT": str(self.out)}
        with mock.patch.dict(overlay.SECONDS, {"test": 2}), self.assertRaisesRegex(overlay.Fault, "stopped after 2 s"):
            overlay.execute("test", ["swift", "test"], self.place, self.log, given)
        self.assertEqual(self.running(), [])

    def test_the_code_of_a_command_comes_through(self):
        overlay.execute("test", ["sh", "-c", "exit 0"], self.place, self.log, {})
        with self.assertRaisesRegex(overlay.Fault, "ended with 7"):
            overlay.execute("test", ["sh", "-c", "exit 7"], self.place, self.log, {})

    def test_a_helper_that_is_left_fails_the_run_and_is_stopped(self):
        def stray():
            """One that no keeper stands beside."""
            subprocess.Popen(["swift", "test"], env={**os.environ, "PLAIN_MUTANTS": "tabs:1:never", "PLAIN_MUTANTS_OUT": str(self.out)}, start_new_session=True)
            self.assertTrue(self.until(lambda: keeper.helpers([self.place]), 20))
        with self.assertRaisesRegex(overlay.Fault, "after this run a test helper"):
            overlay.alone([self.place], stray)
        self.assertTrue(self.until(lambda: not self.running(), 5))
        stray()
        with self.assertRaisesRegex(overlay.Fault, "before this run a test helper"):
            overlay.alone([self.place], lambda: self.fail("it ran"))
        self.assertTrue(self.until(lambda: not self.running(), 5))
        self.assertEqual(overlay.alone([self.place], lambda: 5), 5)

        def fails():
            stray()
            raise overlay.Fault("its own fault")
        with self.assertRaisesRegex(overlay.Fault, "(?s)its own fault.*after this run"):
            overlay.alone([self.place], fails)

    def test_no_more_than_half_of_the_cores(self):
        self.assertLessEqual(mutants.AT_ONCE, max(1, os.cpu_count() // 2))
        self.assertLessEqual(overlay.CORES, max(1, os.cpu_count() // 2))


if __name__ == "__main__":
    unittest.main()
