"""scripts/linux/job.py: whose turn it is on the Linux test box, with one and with two emulator places. Nothing here asks the box or the queue."""
import contextlib
import importlib.util
import io
import json
import os
import re
import subprocess
import sys
import tempfile
import threading
import unittest
from pathlib import Path
from unittest import mock

import quiet_git  # noqa: F401

ROOT = Path(__file__).resolve().parents[2]
spec = importlib.util.spec_from_file_location("linux_job", ROOT / "scripts/linux/job.py")
job = importlib.util.module_from_spec(spec)
spec.loader.exec_module(job)
ME = os.getpid()
QUEUE = "/bin/zsh /Users/x/.claude/scripts/plain-remote.zsh linux "
LOCK = "/usr/bin/lockf -s -t 0 -k /tmp/plain-linux%s.lock /bin/sh -c slot=$1 dir=$2"
ROOMY = (40.0, 10.0)


class Line(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.line, self.time, self.all = folder.name, 0, {ME: (1, "python3")}
        for name, value in (("folder", folder.name), ("CLOSED", os.path.join(folder.name, "linux-closed")), ("processes", lambda: self.all), ("asked_box", lambda: ROOMY)):
            patch = mock.patch.object(job, name, value)
            patch.start()
            self.addCleanup(patch.stop)
        self.line = os.path.join(folder.name, "line")
        os.mkdir(self.line)

    def places(self, number):
        Path(job.folder, "linux-emulators").write_text(f"{number}\n")

    def ticket(self, lane, kind="emulator", said="1", rank=1, pid=ME):
        self.time += 1
        name = f"{rank}.{self.time:020d}.{pid}.android-{lane}:{kind}"
        Path(self.line, name).write_text(said)
        return name

    def ahead(self, mine, need=1):
        kind = mine.rsplit(":", 1)[1]
        places = job.emulators() if kind == "emulator" else job.JOBS - job.emulators()
        return job.ahead_of(self.line, mine, kind, need, places, self.all)

    def waits(self, mine, need=1):
        return bool(self.ahead(mine, need)[0])

    def start(self, mine, need=1):
        """Its slot, or the sentence with which it waits."""
        said = io.StringIO()
        with mock.patch.object(job.time, "sleep", side_effect=InterruptedError), contextlib.redirect_stderr(said):
            try:
                return job.wait(self.line, mine, mine.rsplit(":", 1)[1], need)
            except InterruptedError:
                return said.getvalue()

    def test_one_number_says_how_many_and_without_it_there_is_one(self):
        self.assertEqual(job.emulators(), 1)
        for text, places in (("2", 2), ("1", 1), ("3", 1), ("", 1)):
            self.places(text)
            self.assertEqual(job.emulators(), places, text)

    def test_one_place_one_emulator_and_three_builds(self):
        self.ticket("a", said="1 sim")
        self.assertTrue(self.waits(self.ticket("b")))
        for lane in "cde":
            self.assertEqual(self.start(self.ticket(lane, "build")), "build")
        self.assertTrue(self.waits(self.ticket("f", "build")))

    def test_two_places_two_emulators_and_two_builds(self):
        self.places(2)
        self.assertEqual(self.start(self.ticket("a")), "sim")
        self.assertEqual(self.start(self.ticket("b")), "build")
        self.assertTrue(self.waits(self.ticket("c")))
        for lane in "de":
            self.assertEqual(self.start(self.ticket(lane, "build")), "build")
        self.assertTrue(self.waits(self.ticket("f", "build")))

    def test_the_place_that_is_free_is_taken_so_that_one_emulator_at_most_has_a_slot_of_the_builds(self):
        self.places(2)
        self.ticket("a", said="1 build")
        self.assertEqual(self.start(self.ticket("b")), "sim")

    def test_order_of_arrival(self):
        self.places(2)
        self.ticket("a", said="1 sim")
        second, third = self.ticket("b"), self.ticket("c")
        self.assertTrue(self.waits(third))
        self.assertEqual(self.start(second), "build")
        self.assertTrue(self.waits(third))

    def test_the_second_waits_until_the_first_has_its_slot(self):
        self.places(2)
        self.ticket("a")
        self.assertTrue(self.waits(self.ticket("b")))

    def test_never_two_of_one_lane(self):
        self.places(2)
        self.ticket("a", said="1 sim")
        self.assertTrue(self.waits(self.ticket("a")))
        self.assertTrue(self.waits(self.ticket("a", "build")))
        self.assertFalse(self.waits(self.ticket("b")), "one that waits for its own lane holds nobody up")

    def test_a_job_with_two_emulators_has_both_places(self):
        self.places(2)
        pair = self.ticket("a", said="2")
        self.assertEqual(self.start(pair, 2), "sim")
        self.assertTrue(self.waits(self.ticket("b")))
        os.unlink(os.path.join(self.line, pair))
        self.ticket("c", said="1 sim", rank=0)
        self.assertTrue(self.waits(self.ticket("d", said="2", rank=0), 2))

    def test_a_first_counts_what_runs_behind_it(self):
        self.places(2)
        for lane, slot in (("a", "sim"), ("b", "build")):
            self.ticket(lane, said="1 " + slot)
        self.assertTrue(self.waits(self.ticket("c", rank=0)))

    def test_an_empty_ticket_from_before_counts_as_two_and_runs_once_the_queue_is_its_child(self):
        self.places(2)
        old = self.ticket("a", said="")
        self.assertTrue(self.waits(self.ticket("b")))
        first = self.ticket("c", rank=0)
        self.assertFalse(self.waits(first), "the old one only waits")
        self.all[99999] = (ME, QUEUE + "android-a cmd")
        self.assertTrue(self.waits(first))
        self.all = None
        self.assertTrue(self.waits(first), "ps does not say")
        os.unlink(os.path.join(self.line, old))

    def test_a_dead_ticket_goes(self):
        dead = self.ticket("a", said="1 sim", pid=99999999)
        self.assertFalse(self.waits(self.ticket("b")))
        self.assertFalse(os.path.exists(os.path.join(self.line, dead)))

    def second(self, box=ROOMY):
        self.places(2)
        for name in os.listdir(self.line):
            os.unlink(os.path.join(self.line, name))
        self.ticket("a", said="1 sim")
        with mock.patch.object(job, "asked_box", lambda: box):
            return self.start(self.ticket("b"))

    def test_the_second_needs_memory_and_a_low_load(self):
        self.assertEqual(self.second((20.0, 31.9)), "build")
        self.assertIn("19 GB", self.second((19.4, 10.0)))
        self.assertIn("load is 32", self.second((40.0, 32.0)))
        self.assertIn("does not say", self.second(None))

    def test_the_first_needs_14_gb_and_no_answer(self):
        for box, slot in (((14.0, 60.0), "sim"), (None, "sim")):
            with mock.patch.object(job, "asked_box", lambda: box):
                name = self.ticket("a")
                self.assertEqual(self.start(name), slot)
                os.unlink(os.path.join(self.line, name))
        with mock.patch.object(job, "asked_box", lambda: (13.0, 1.0)):
            self.assertIn("13 GB", self.start(self.ticket("b")))

    def test_no_second_beside_a_measuring_job_in_line_or_running(self):
        self.all[7] = (1, QUEUE + "server-load bash job.sh")
        self.assertIn("server-load", self.second())
        self.all[7] = (1, QUEUE + "server-loads-page bash job.sh")
        self.assertEqual(self.second(), "build")

    def test_no_second_beside_a_simulator_job(self):
        self.all.update({7: (1, QUEUE + "matrix cmd"), 8: (7, "/bin/zsh plain"), 9: (8, LOCK % "")})
        self.assertIn("simulator job (matrix)", self.second())
        self.all[9] = (8, LOCK % "-3")
        self.assertEqual(self.second(), "build", "a build of theirs, or a simulator job in line")
        self.all.update({7: (1, QUEUE + "android-a cmd"), 9: (8, LOCK % "")})
        self.assertEqual(self.second(), "build", "the first emulator job itself")
        self.all = None
        self.assertIn("ps does not say", self.second())

    def test_while_the_box_is_closed_a_ticket_keeps_its_place(self):
        name = self.ticket("a")
        with mock.patch.object(job, "CLOSED", os.path.join(job.folder, "linux-closed")):
            Path(job.CLOSED).write_text("")
            self.assertIn("the box is closed", self.start(name))
            self.assertTrue(os.path.exists(os.path.join(self.line, name)))
            self.assertTrue(self.waits(self.ticket("b")), "the next one is still behind it")
            os.unlink(job.CLOSED)
            self.assertEqual(self.start(name), "sim")

    def test_short_of_memory_goes_back_to_one(self):
        self.places(2)
        self.assertIn("BACK TO ONE", job.one_again("LOW MEMORY: 9 GB"))
        self.assertEqual(job.emulators(), 1)
        self.assertEqual(job.one_again("LOW MEMORY: 9 GB"), "LOW MEMORY: 9 GB")

    def test_two_emulators_are_known_from_the_words_and_from_a_script_of_the_kit(self):
        Path(self.line, "carry").mkdir()
        Path(self.line, "carry/two.sh").write_text("$PLAIN_TOOLS/side-by-side.sh 'a' 'b'\n")
        Path(self.line, "carry/one.sh").write_text("scripts/avd-set.sh --run phone:37.2 cmd; scripts/avd-set.sh --run phone:35 cmd a,b\n")
        for command, two in (("PLAIN_EMULATORS=2 python3 x", True), ("scripts/avd-set.sh --run phone:35,phone:37.2 x", True), ("zsh carry/two.sh", True),
                             ("carry/one.sh", False), ("scripts/avd-set.sh --run phone:35 x a,b", False)):
            self.assertEqual(job.wants_two(command, self.line), two, command)
        self.assertFalse(job.wants_two("zsh carry/two.sh", None))

    def test_check_sh_asks_for_two_in_words_that_are_known(self):
        words = re.search(r"^PLAIN_EMULATORS=.*run_tests\.py job.*$", (ROOT / "scripts/check.sh").read_text(), re.M)
        self.assertTrue(job.wants_two(words.group(0), None))


class Reds(unittest.TestCase):
    def test_a_red_says_its_message_and_the_lines_of_the_stack_that_are_ours(self):
        spec = importlib.util.spec_from_file_location("linux_box", ROOT / "scripts/linux/box.py")
        box = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(box)
        ours = "".join(f"\n\tat app//com.plainbrowser.app.Pages.step{n}(Pages.kt:{n})" for n in range(20))
        reports = {
            "TEST-jvm.xml": f"""<testsuite><testcase classname="com.plainbrowser.app.TabPagesTests" name="first"><failure message="the address&#10;expected: &lt;a&gt;{'x' * 5000}">E: the address
\tat org.junit.Assert.fail(Assert.java:89){ours}\nCaused by: java.io.IOException: no answer</failure></testcase><testcase classname="a.B" name="good"/></testsuite>""",
            "TEST-emulator.xml": """<testsuite><testcase classname="a.OnThePhoneTest" name="second"><error>java.lang.AssertionError: never
\tat org.junit.Assert.fail(Assert.java:89)\n\tat com.plainbrowser.ui.Row.press(Row.kt:7)\nCaused by: java.io.IOException: gone\n\tat java.net.Socket.read(Socket.java:1)</error></testcase>
<testcase classname="a.B" name="left"><skipped/></testcase></testsuite>""",
        }
        with tempfile.TemporaryDirectory() as folder:
            for name, text in reports.items():
                Path(folder, name).write_text(text)
            said = io.StringIO()
            with contextlib.redirect_stdout(said):
                box.count_cases(Path(folder), Path(folder, "reports.json"))
        first, *lines = said.getvalue().splitlines()
        self.assertIn("1 passed, 2 failed, 1 skipped", first)
        self.assertEqual(lines[:4], ["  failed: OnThePhoneTest/second", "    java.lang.AssertionError: never", "    at com.plainbrowser.ui.Row.press(Row.kt:7)", "    Caused by: java.io.IOException: gone"])
        self.assertEqual(lines[4:6], ["  failed: TabPagesTests/first", "    the address"])
        self.assertEqual(lines[6][:18], "    expected: <a>x")
        self.assertEqual(len("\n".join(line[4:] for line in lines[5:7])), 4000)
        self.assertEqual(lines[7:], [f"    at app//com.plainbrowser.app.Pages.step{n}(Pages.kt:{n})" for n in range(12)])


class Closing(unittest.TestCase):
    """The part that runs in the queue's slot, with an ssh that plays the box: it says what it was asked, and a job lasts until its client goes."""
    BOX = """#!/bin/sh
case "$*" in
  *box.py*) head -1 >/dev/null; echo started; [ -z "$QUICK" ] || { echo "linux-box: END android-a exit=0 after 1 s"; exit 0; }
            cat >/dev/null; echo "linux-box: END android-a exit=143 after 3 s: its client is gone"; exit 143;;
  *"rm -rf"*) echo tidied >>"$SAID";;
  *tar*) cat >/dev/null;;
esac
"""

    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name).resolve()
        (self.root / "build/lead").mkdir(parents=True)
        (self.root / "bin").mkdir()
        (self.root / "bin/ssh").write_text(self.BOX)
        (self.root / "bin/ssh").chmod(0o755)
        git = ["git", "-C", self.root, "-c", "user.name=t", "-c", "user.email=t@t.invalid"]
        subprocess.run([*git, "init", "-q"], check=True)
        subprocess.run([*git, "commit", "-q", "--allow-empty", "-m", "x"], check=True)
        self.file = self.root / "build/lead/linux-closed"

    def drive(self, lane="android-a", closed=None, **more):
        job = {"lane": lane, "commit": "HEAD", "command": "true", "limit": 60, "with": [], "back": [], "kind": "emulator", "pid": ME, **({"closed": closed} if closed else {})}
        return subprocess.Popen([sys.executable, "-B", ROOT / "scripts/linux/job.py", "--drive", json.dumps(job)], cwd=self.root, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True,
                                env={**os.environ, "PATH": f"{self.root}/bin:{os.environ['PATH']}", "PLAIN_ON_LINUX": "1", "PLAIN_LINUX_HOST": "box", "SAID": str(self.root / "said"), **more})

    def test_a_closed_box_stops_what_runs_and_that_is_no_result(self):
        job = self.drive()
        while "started" not in job.stdout.readline():
            pass
        self.file.write_text("")
        said = job.communicate(timeout=20)[0]
        self.assertEqual(job.returncode, 3, said)
        self.assertIn("NOT RUN", said.strip().splitlines()[-1])
        self.assertIn("tidied", (self.root / "said").read_text())

    def test_one_that_gets_the_queues_slot_as_the_box_closes_waits_again(self):
        (self.root / "gradle").mkdir()
        (self.root / "gradle/modules.tsv").write_text("")
        (self.root / ".claude/scripts").mkdir(parents=True)
        queue = self.root / ".claude/scripts/plain-remote.zsh"
        queue.write_text(f"""#!/bin/sh
[ -e "{self.root}/once" ] || {{ touch "{self.root}/once" "{self.file}"; }}
PLAIN_ON_LINUX=1 exec /bin/sh -c "$3"
""")
        queue.chmod(0o755)
        client = subprocess.Popen([sys.executable, "-B", ROOT / "scripts/linux/job.py", "a", "true"], cwd=self.root, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True,
                                  env={**os.environ, "HOME": str(self.root), "PATH": f"{self.root}/bin:{os.environ['PATH']}", "PLAIN_LINUX_HOST": "box", "SAID": str(self.root / "said"), "QUICK": "1"})
        limit = threading.Timer(90, client.kill)
        limit.start()
        self.addCleanup(limit.cancel)
        said = ""
        while "the box is closed" not in said:
            line = client.stdout.readline()
            self.assertTrue(line, said)
            said += line
        tickets = os.listdir(self.root / "build/lead/linux-line")
        self.assertEqual((len(tickets), (self.root / "build/lead/linux-line" / tickets[0]).read_text()), (1, "1\n"))
        self.file.unlink()
        said += client.communicate(timeout=60)[0]
        self.assertEqual(client.returncode, 0, said)
        self.assertEqual(os.listdir(self.root / "build/lead/linux-line"), [])

    def test_nothing_starts_while_it_is_closed(self):
        self.file.write_text("")
        job = self.drive()
        said = job.communicate(timeout=20)[0]
        self.assertEqual((job.returncode, "started" in said), (3, False))

    def test_a_file_of_its_own_closes_the_box_for_one_ticket_alone(self):
        own = self.root / "own"
        ours, other = self.drive(closed=str(own)), self.drive(lane="android-b", QUICK="1")
        while "started" not in ours.stdout.readline():
            pass
        own.write_text("")
        self.assertIn("NOT RUN", ours.communicate(timeout=20)[0])
        self.assertEqual((ours.returncode, other.wait(timeout=20)), (3, 0))
        other.stdout.close()

    def test_a_job_that_came_to_its_end_keeps_its_result(self):
        job = self.drive(QUICK="1")
        said = job.communicate(timeout=20)[0]
        self.assertEqual(job.returncode, 0, said)


if __name__ == "__main__":
    unittest.main()
