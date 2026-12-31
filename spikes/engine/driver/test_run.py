"""What run.py does before it measures, against stand-ins: python3 -B test_run.py. No device is used."""
import base64
import contextlib
import io
import json
import os
import signal
import subprocess
import sys
import time
import unittest
from unittest import mock

import judge
import run
import tied

APP = "  mCurrentFocus=Window{1a2b u0 com.other.app/com.other.app.Main}\n"
SHADE = "  mCurrentFocus=Window{3c4d u0 NotificationShade}\n"
DIALOG = "  mCurrentFocus=Window{5e6f u0 Application Not Responding: com.other.app}\n"
NONE = "  mCurrentFocus=null\n"
# Says who it is, then serves nobody until its input ends, as the server does.
SERVER = "import json, os, sys; print(json.dumps([os.getpid(), os.getppid(), os.getsid(0), sorted(os.environ)]), flush=True); sys.stdin.read()"


class Clock:
    """time.time and time.sleep without waiting."""
    def __init__(self):
        self.now = 0

    def time(self):
        return self.now

    def sleep(self, seconds):
        self.now += seconds


class Detached(unittest.TestCase):
    def begin(self):
        process = tied.detached([sys.executable, "-S", "-c", SERVER])
        self.addCleanup(process.stdout.close)
        return process, json.loads(process.stdout.readline())

    def test_nothing_ties_it_to_the_terminal(self):
        with mock.patch.dict(os.environ, REX_SERVER="x", REX_BLOCK="y", TERM_PROGRAM="z", KEPT="1"):
            process, (pid, _, session, names) = self.begin()
        process.wait(10)                # the shell between is gone, and the server is not
        parent = subprocess.run(["/bin/ps", "-o", "ppid=", "-p", str(pid)], capture_output=True, text=True).stdout.strip()
        self.assertEqual(parent, "1")
        self.assertNotEqual(session, os.getsid(0))
        self.assertIn("KEPT", names)
        self.assertEqual([n for n in names if n.startswith(("REX", "TERM"))], [])
        self.assertTrue(tied.let_end(process, 10))
        with self.assertRaises(ProcessLookupError):
            os.kill(pid, 0)

    def test_it_ends_with_a_driver_that_is_killed(self):
        code = "import sys, time; sys.path.insert(0, %r); import tied; p = tied.detached([sys.executable, '-S', '-c', %r]); print(p.stdout.readline(), flush=True); time.sleep(60)"
        driver = subprocess.Popen([sys.executable, "-B", "-c", code % (os.path.dirname(tied.__file__), SERVER)], stdout=subprocess.PIPE, text=True)
        self.addCleanup(driver.stdout.close)
        pid = json.loads(driver.stdout.readline())[0]
        driver.send_signal(signal.SIGKILL)
        driver.wait(10)
        end = time.time() + 10
        while time.time() < end:
            try:
                os.kill(pid, 0)
            except ProcessLookupError:
                return
            time.sleep(0.05)
        self.fail("the server outlived its driver")


class TheWord(unittest.TestCase):
    """Log.wait: the word came, or the run is no result."""
    def log(self, *lines, clock=None):
        log = run.Log.__new__(run.Log)
        log.run, log.lines, log.events = "r1", run.queue.Queue(), []
        for line in lines:
            log.lines.put(line)
        with mock.patch.object(run, "time", clock or Clock()):
            log.wait("end", 100)
        return log

    def test_the_word_comes(self):
        self.assertEqual([e["kind"] for e in self.log('r1 {"kind": "ready"}', 'r2 {"kind": "x"}', 'r1 {"kind": "end"}').events], ["ready", "end"])

    def test_a_wait_that_ran_out_is_a_fault_and_says_what_came_last(self):
        clock = Clock()
        with self.assertRaises(run.RanOut) as end:
            self.log('r1 {"kind": "ready"}', 'r1 {"kind": "finished"}', clock=clock)
        self.assertIn("'end' did not come within 100 s; the last word was 'finished'", str(end.exception))
        self.assertGreaterEqual(clock.now, 100)

    def test_a_crash_is_named_at_once(self):
        clock = Clock()
        with self.assertRaises(run.RanOut) as end:
            self.log('r1 {"kind": "finished"}', "FATAL EXCEPTION: main", "Process: com.plainbrowser.spike.engine.webview, PID: 7", "java.lang.IllegalStateException: 1 tabs are still open", clock=clock)
        self.assertIn("the app crashed: java.lang.IllegalStateException: 1 tabs are still open", str(end.exception))
        self.assertLess(clock.now, 5)

    def test_another_app_that_crashes_is_none(self):
        self.assertEqual(len(self.log("Process: com.other.app, PID: 7", "java.lang.Error", 'r1 {"kind": "end"}').events), 1)

    def test_an_app_that_ended_without_the_word_is_not_waited_for(self):
        log, clock = run.Log.__new__(run.Log), Clock()
        log.run, log.lines, log.events = "r1", run.queue.Queue(), []
        for line in ('r1 {"kind": "late", "step": ["list", "all"]}', 'r1 {"kind": "end"}'):
            log.lines.put(line)
        with mock.patch.object(run, "time", clock), self.assertRaises(run.RanOut) as end:
            log.wait("kills itself", 60)
        self.assertIn("the app came to its end without the word 'kills itself'; no answer to [\"list\", \"all\"]", str(end.exception))
        self.assertLess(clock.now, 5)

    def test_a_driver_that_is_ended_clears_up_first(self):
        """Also one that was started in the background, where the shell has SIGINT ignored."""
        code = "import sys, time; sys.path.insert(0, %r); import run\ndef main():\n  try: print('on', flush=True); time.sleep(30)\n  finally: print('cleared', flush=True)\nrun.guarded(main)" % os.path.dirname(run.__file__)
        for sent in (signal.SIGINT, signal.SIGTERM):
            driver = subprocess.Popen([sys.executable, "-B", "-c", code], stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True, preexec_fn=lambda: signal.signal(signal.SIGINT, signal.SIG_IGN))
            self.addCleanup(driver.stdout.close)
            self.assertEqual(driver.stdout.readline(), "on\n")
            driver.send_signal(sent)
            try:
                self.assertEqual(driver.communicate(timeout=5)[0], "cleared\n", sent)
            except subprocess.TimeoutExpired:
                driver.kill()
                self.fail("%s did not end it" % sent)

    def test_a_part_ends_with_the_fault_and_a_code(self):
        said = io.StringIO()
        with contextlib.redirect_stdout(said), self.assertRaises(SystemExit) as end:
            run.guarded(mock.Mock(side_effect=run.RanOut("no word")))
        self.assertEqual(end.exception.code, 1)
        self.assertIn("FAULT no word", said.getvalue())


class BeforeARun(unittest.TestCase):
    def spike(self, *looks):
        """A Spike without a device: adb gives these answers one after the other, the last one for good."""
        spike, left = run.Spike.__new__(run.Spike), list(looks)
        spike.device = mock.Mock()
        spike.device.adb = lambda *words: (left.pop(0) if len(left) > 1 else left[0]).encode()
        return spike

    def view(self, *looks):
        """The exit code, or None when it goes on; what was said; and how long it took."""
        clock, said, code = Clock(), io.StringIO(), None
        with mock.patch.object(run, "time", clock), contextlib.redirect_stdout(said):
            try:
                self.spike(*looks).clear_view()
            except SystemExit as end:
                code = end.code
        return code, said.getvalue(), clock.now

    def test_a_clear_view_costs_nothing_and_says_nothing(self):
        self.assertEqual(self.view(APP), (None, "", 0))

    def test_a_moment_without_focus_is_no_window(self):
        self.assertEqual(self.view(NONE, APP), (None, "", 1))

    def test_the_shade_is_waited_for(self):
        code, said, took = self.view(SHADE, SHADE, SHADE, SHADE, APP)
        self.assertIsNone(code)
        self.assertEqual(said.count("the notification shade lies over the apps"), 1)
        self.assertIn("clear again", said)
        self.assertLess(took, 10)

    def test_a_shade_that_stays_ends_it(self):
        code, said, took = self.view(SHADE)
        self.assertEqual(code, tied.GIVE_UP)
        self.assertIn("still lies over the apps", said)
        self.assertTrue(60 <= took <= 63, took)

    def test_what_lies_over_the_apps(self):
        for text, over in ((APP, None), (NONE + APP, None), (SHADE, "the notification shade"), (DIALOG, "a window of the system"),
                           (NONE, "something that the system does not name"), ("", "something that the system does not name")):
            self.assertEqual(judge.covered(text), over, text)

    def settle(self, requests):
        spike, clock, said = self.spike("cpu 0 0 0 0 0 0 0 0"), Clock(), io.StringIO()
        spike.engines, spike.versions, asked = ["webview"], dict(webview="1"), []
        spike.ask = lambda path: asked.append(path) or (dict(run=7) if path == "/begin" else dict(requests=requests))
        with mock.patch.object(run, "time", clock), mock.patch.object(judge, "busy", lambda a, b: 0), contextlib.redirect_stdout(said):
            try:
                spike.settle()
                code = None
            except SystemExit as end:
                code = end.code
        self.assertEqual(asked, ["/begin", "/end?7"])
        return code, said.getvalue()

    def test_a_program_that_asks_before_any_browser_ends_it(self):
        code, said = self.settle([dict(method="GET", request="/", headers=["Host: localhost:5000"])] * 2)
        self.assertEqual(code, tied.GIVE_UP)
        self.assertIn("no browser runs yet: GET /, User-Agent: none. Nothing was measured", said)

    def test_nobody_asks(self):
        code, said = self.settle([])
        self.assertIsNone(code)
        self.assertIn("webview: 1", said)

    def test_the_ways_to_the_next_page_are_told_apart(self):
        ten, asked = ["/%d" % n for n in range(10)], []

        def journey(engine, requests, paired, elsewhere):
            """An engine whose page is 100 ms late after a slow one, but only in a new tab from another site."""
            asked.append((paired, elsewhere))
            late = lambda before: 100 if before == judge.HELD[1] and not paired and elsewhere else 0
            return ["fault"] if len(asked) == 1 else [], [dict(request=page, before=[before], content=200 + late(before), leave=5, take=20 + late(before))
                                                          for before, page in zip(requests, requests[1:])]
        spike, said = run.Spike.__new__(run.Spike), io.StringIO()
        spike.journey = journey
        with contextlib.redirect_stdout(said):
            self.assertEqual(spike.ways("webview", ten, 1), ["fault"])
        ways = [(True, False), (True, True), (False, False), (False, True)]
        self.assertEqual(asked, ways + ways[::-1])
        lines = said.getvalue().splitlines()
        self.assertEqual([("no difference" in line, "later after a slow page, by 100 ms" in line) for line in lines[::3]], [(True, False)] * 3 + [(False, True)])
        self.assertIn("new tab, from another site", lines[9])
        self.assertIn("after slow  content  300, leave   5, take 120 ms (medians of 10 pages)", lines[11])

    def trial(self, journey, wrong=(), gap=None):
        spike, asked, kinds = run.Spike.__new__(run.Spike), [], []
        spike.rows = {}
        spike.journey = lambda engine, requests, **how: asked.append((requests, how)) or journey(len(asked), requests)
        spike.sound = lambda make: make()
        spike.one = lambda engine, kind, request: kinds.append(kind) or {}
        spike.judge_pages = lambda record: list(wrong)
        with mock.patch.object(judge, "milestones", lambda record, rows: [dict(gap=gap, from_start=300)]), mock.patch.object(judge, "judge_kind", lambda record: []), \
                contextlib.redirect_stdout(io.StringIO()):
            return spike.trial("webview", "/a"), asked, kinds

    def test_the_trial(self):
        timed = lambda n, requests: ([], [dict(request=requests[-1], content=200, leave=5, take=20)])
        faults, asked, kinds = self.trial(timed)
        self.assertEqual((faults, kinds), ([], ["cold", "warm"]))
        self.assertEqual({tuple(sorted(how.items())) for _, how in asked}, {(("elsewhere", e), ("paired", p)) for e in (False, True) for p in (False, True)})
        self.assertEqual({tuple(requests) for requests, _ in asked}, {("/spike/quick", "/spike/quick", judge.HELD[1], "/a")})
        # One lost picture is tried again; one that never comes, a fault of a page and a fault of a start are named.
        faults, asked, _ = self.trial(lambda n, requests: ([], []) if n == 1 else timed(n, requests))
        self.assertEqual((faults, len(asked)), ([], 5))
        faults, asked, _ = self.trial(lambda n, requests: ([], []))
        self.assertEqual((len(faults), len(asked)), (4, 4 * run.TRIES))
        self.assertIn("never timed", faults[0])
        self.assertEqual(self.trial(lambda n, requests: (["bad"], []))[0][0], "same tab, from the same site: bad")
        self.assertEqual(self.trial(timed, wrong=["bad"])[0], ["cold start: bad", "warm start: bad"])
        self.assertEqual(self.trial(timed, gap="lost")[0], ["cold start: lost", "warm start: lost"])

    def test_where_the_pages_of_a_pair_come_from(self):
        """The job that the app gets."""
        spike, sent = self.spike(APP), []
        spike.device = mock.Mock(build="measure")
        spike.device.app = lambda engine: "app"
        spike.clear_view = lambda: None
        spike.ask = lambda path, lines=(): dict(port=5, run=1, token="t")
        spike.titles, spike.rows, spike.reversed, spike.eye, spike.where = {}, {"/a": mock.Mock(areas=[])}, set(), mock.Mock(), None

        def adb(*words):
            if "job" in words:
                sent.append(json.loads(base64.b64decode(words[-1])))
                raise InterruptedError
            return b""
        spike.device.adb = adb
        for elsewhere in (False, True):
            with mock.patch.object(run, "Log"), self.assertRaises(InterruptedError):
                spike.run("webview", "pages", ["/a", "/a"], paired=True, elsewhere=elsewhere)
        self.assertEqual([(job["paired"], job["base"], job["first_base"]) for job in sent],
                         [(True, "http://localhost:5", ""), (True, "http://localhost:5", "http://127.0.0.1:5")])


if __name__ == "__main__":
    unittest.main()
