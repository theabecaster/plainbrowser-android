#!/usr/bin/env python3
"""The speed runs against a phone that is a file (adb_double.py): the A/B, the gate, the proofs, and what is left on the phone when one is stopped."""
import contextlib
import io
import json
import os
import shlex
import shutil
import signal
import subprocess
import sys
import tempfile
import time
import unittest
import unittest.mock
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts/lib"))
sys.path.insert(0, str(ROOT / "tools/tests"))
import adb_double  # noqa: E402
import perf  # noqa: E402
import perf_phone  # noqa: E402
import perf_rules as rules  # noqa: E402
import quiet_git  # noqa: E402, F401

# One metric is built here, whatever is built by now: the step that builds the next one changes no test of this file.
BUDGETS = json.loads(rules.BUDGETS.read_text())
for name, spec in BUDGETS["metrics"].items():
    spec.pop("waits", None) if name == "launchDisplayMs" else spec.setdefault("waits", "P3-99")
APP, TESTS = "com.plainbrowser.app.dev", "com.plainbrowser.benchmark"
DISPLAY = "timeToInitialDisplayMs"
SIDE = {"mainSliceMs": [12.0], "binderCalls": [30.0], "binderMs": [4.0]}
CLEAN = {"packages": ["android", "com.android.chrome"], "props": {"perf.drop_caches": "0", "ro.build.version.release": "17", "ro.build.fingerprint": "g/k:17/A"},
         "job": "waiting", "tmp": ["somebodys.txt"], "trace": False, "helpers": {"7": ["root", "traced"], "8": ["shell", "perfetto -o /data/misc/perfetto-traces/somebodys"]}, "web": "1.0", "wakefulness": "Awake"}


# Nothing here may find a real phone: whoever forgets the stand-in gets an adb that is not there. A phone may be in use while these tests run.
NOWHERE = "/nowhere"
os.environ.update(PATH="/usr/bin:/bin:/usr/sbin:/sbin", HOME=NOWHERE, ANDROID_HOME=NOWHERE, ANDROID_SDK_ROOT=NOWHERE, PLAIN_ADB=f"{NOWHERE}/adb", ANDROID_SERIAL="NONE")


class NoRealPhone(unittest.TestCase):
    def test_a_test_that_forgets_the_stand_in_fails(self):
        self.assertIsNone(shutil.which("adb"))
        self.assertEqual(perf_phone.adb_file(), f"{NOWHERE}/adb")
        with self.assertRaises(FileNotFoundError):
            perf_phone.Phone([]).adb("devices")
        self.assertIn("no such file", perf_phone.Phone([]).awake().stderr)

    def test_adb_is_named_in_one_place_and_its_server_left_alone(self):
        for name in ("scripts/lib/perf.py", "scripts/lib/perf_phone.py", "scripts/lib/perf_rules.py", "scripts/perf-ab.sh", "scripts/perf-gate.sh", "scripts/perf-phone.sh"):
            words = (ROOT / name).read_text()
            self.assertEqual(words.count("platform-tools"), 1 if name.endswith("perf_phone.py") else 0, name)
            self.assertNotRegex(words, "(kill|start)-server|reconnect")


class Phone(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name)
        for tool, words in (("adb-double", f"{sys.executable} -B\nimport runpy\nrunpy.run_path('{ROOT}/tools/tests/adb_double.py', run_name='__main__')"), ("build-tools/36.0.0/aapt2", '/bin/sh\nhead -1 "$3"')):
            path = self.folder / "sdk" / tool
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(f"#!{words}\n")
            path.chmod(0o755)
        for arm in ("one", "two"):
            (self.folder / arm).mkdir()
            (self.folder / arm / "app.apk").write_text(f"{APP}\n{arm}")
            (self.folder / arm / "benchmark.apk").write_text(f"{TESTS}\n")
            (self.folder / arm / "revision").write_text("abcdef123456789\n")
        env = {"ANDROID_HOME": str(self.folder / "sdk"), "PLAIN_ADB": str(self.folder / "sdk/adb-double"), "ANDROID_SERIAL": "PHONE", "ADB_DOUBLE": str(self.folder / "phone.json"), "PYTHONDONTWRITEBYTECODE": "1",
               "PLAIN_PERF_NOTES": str(self.folder / "notes")}
        (self.folder / "budgets.json").write_text(json.dumps(BUDGETS))
        for patch in (unittest.mock.patch.dict(os.environ, env), unittest.mock.patch("perf_rules.BUDGETS", self.folder / "budgets.json")):
            patch.start()
            self.addCleanup(patch.stop)
        self.phone(launchDisplay=[])

    def phone(self, does=None, state=None, **results):
        """The phone as it is before a run. A list of results is used up one by one, each with what every result has, and as often as the test measures."""
        def whole(test, said):
            if isinstance(said, list):
                return [whole(test, s) for s in said]
            count = 5 if test in ("launchDisplay", "pageScrollHitches", "linkTapToFirstPaint") else 1 if test == "lateLinkPaint" or "interaction" in results else 3
            return {k: (v * count)[:count] for k, v in {**SIDE, **said}.items()}
        self.start = {**json.loads(json.dumps(CLEAN)), **(state or {})}
        (self.folder / "phone.json").write_text(json.dumps(
            {**self.start, "does": does or {}, "results": {k: whole(k, v) for k, v in results.items()}, "runs": 0, "apks": {}, "log": [], "unknown": [], "file": ""}))

    def now(self):
        return json.loads((self.folder / "phone.json").read_text())

    def as_before(self, but=()):
        now = self.now()
        self.assertEqual(now["unknown"], [])
        self.assertEqual({k: now[k] for k in self.start if k not in but}, {k: v for k, v in self.start.items() if k not in but})

    @contextlib.contextmanager
    def fast(self):
        """The phone inside this process: the lint runs this file beside many others, and a process for each word to the phone is a load (hundreds of
        them). [Scripts] runs the scripts themselves, once each."""
        def adb(_, *asked, limit=60, into=None):
            out = into or io.StringIO()
            with contextlib.redirect_stdout(out):
                ended = adb_double.main(list(asked))
            if into:
                return subprocess.CompletedProcess(asked, ended, None, "")
            return subprocess.CompletedProcess(asked, ended, out.getvalue(), "")
        with unittest.mock.patch.object(perf_phone.Phone, "adb", adb), unittest.mock.patch.object(adb_double, "FILE", self.folder / "phone.json"), \
                unittest.mock.patch.object(perf_phone.Phone, "awake", lambda _: subprocess.CompletedProcess([], int(self.now()["wakefulness"] != "Awake"), "", "")), \
                unittest.mock.patch("perf_phone.package_of", lambda apk, _: apk.read_text().split()[0]):
            yield

    def run_perf(self, *words, code=0):
        said = io.StringIO()
        kept = {name: signal.getsignal(name) for name in (signal.SIGTERM, signal.SIGINT, signal.SIGHUP)}
        try:
            with self.fast(), contextlib.redirect_stdout(said):
                try:
                    ended = perf.main(list(map(str, words)))
                except SystemExit as stopped:
                    ended = stopped.code
        finally:
            for name, handler in kept.items():
                signal.signal(name, handler)
        self.assertEqual(ended, code, said.getvalue())
        return said.getvalue()

    def hung(self, hang, limit=200, code=1, **does):
        """A run whose test does not end by itself: [hang] is what happens instead."""
        self.phone(does={"hangs": True, **does}, display=[])
        with unittest.mock.patch("adb_double.HANG", hang), unittest.mock.patch("perf.PART_LIMIT", limit):
            return self.run_perf("prove", self.folder / "one", "display", "--out", self.folder / "cut", code=code)

    def run_script(self, script, *words, code=0):
        done = subprocess.run([ROOT / "scripts" / script, *map(str, words)], capture_output=True, text=True, timeout=120)
        self.assertEqual(done.returncode, code, done.stdout + done.stderr)
        self.assertEqual(done.stderr, "")
        return done.stdout


class Leaving(Phone):
    """The lead's condition: whatever a run does to the phone is gone afterwards."""

    def same(self, code=5):
        return self.run_perf("ab", "--device", self.folder / "one", "--steps", 1, "--out", self.folder / "out", code=code)

    def test_a_run_leaves_the_phone_as_it_was(self):
        self.phone(launchDisplay=[{DISPLAY: [400.0]}])
        said = self.same()
        self.as_before()
        self.assertIn('before: compile job planned, perf.drop_caches "0"', said)
        self.assertIn('after: compile job planned, perf.drop_caches "0"', said)
        self.assertNotIn("put back", said)
        self.assertNotIn("planned again", said)
        log = self.now()["log"]
        self.assertTrue(any("killExistingPerfettoRecordings false" in line for line in log))
        self.assertFalse(any("SideEffect" in line or "settings" in line or "suppressErrors" in line for line in log))

    def test_a_job_that_was_taken_off_the_plan_is_put_back(self):
        self.phone(does={"disables": True}, launchDisplay=[{DISPLAY: [400.0]}])
        self.assertIn("after: the compile job was absent, planned again", self.same())
        self.as_before()

    def test_a_job_that_was_absent_before_stays_so(self):
        self.phone(state={"job": "unknown(1000/jid27873780)"}, launchDisplay=[{DISPLAY: [400.0]}])
        self.assertNotIn("planned again", self.same())
        self.as_before()

    def test_the_property_is_put_back(self):
        self.phone(does={"drop": "3"}, launchDisplay=[{DISPLAY: [400.0]}])
        self.assertIn('after: perf.drop_caches was "3", put back to "0"', self.same())
        self.as_before()

    def test_a_property_that_was_never_set_may_read_0(self):
        system = {"ro.build.fingerprint": "g/k:17/A"}
        self.phone(state={"props": system}, launchDisplay=[{DISPLAY: [400.0]}])
        self.assertNotIn("put back", self.same())
        self.as_before(but=["props"])
        self.assertEqual(self.now()["props"], {**system, "perf.drop_caches": "0"})

    def test_what_cannot_be_put_back_is_named_and_fails(self):
        self.phone(does={"disables": True, "stays disabled": True}, launchDisplay=[{DISPLAY: [400.0]}])
        self.assertIn("NOT PUT BACK: the background compile job", self.same(code=1))
        self.phone(does={"keeps files": True}, launchDisplay=[{DISPLAY: [400.0]}])
        said = self.same(code=1)
        self.assertIn("NOT PUT BACK: /data/local/tmp/trace_processor_shell", said)
        self.assertIn("NOT PUT BACK: /data/misc/perfetto-traces/trace_output.pb", said)
        self.phone(does={"keeps apps": True}, launchDisplay=[{DISPLAY: [400.0]}])
        self.assertIn("NOT PUT BACK: our apps are still installed", self.same(code=2))

    def test_what_somebody_else_starts_meanwhile_stays_and_is_named(self):
        theirs = {"903": ["shell", "perfetto -c mine -o /data/misc/perfetto-traces/theirs", "/system/bin/perfetto", 50900],
                  "904": ["shell", "trace_processor_shell -D --http-port 9001", "/data/local/tmp/x/trace_processor_shell", 50900],
                  "906": ["shell", "perfetto -c mine -o /data/misc/perfetto-traces/trace_output.pb", "/system/bin/perfetto", 50900]}
        for hangs in (False, True):
            does = {"somebody starts": theirs, "litter": ["strange.bin", "config.pb", "trace_output.pb"]}
            if hangs:
                said = self.hung(self.over, **does)
            else:
                self.phone(does=does, launchDisplay=[{DISPLAY: [400.0]}])
                said = self.same()
            now = self.now()
            self.assertEqual(now["helpers"], {**self.start["helpers"], **theirs})
            self.assertEqual(now["tmp"], ["somebodys.txt", "strange.bin", "config.pb", "trace_output.pb"])
            self.assertIn("not ours, left alone: perfetto (pid 903), trace_processor_shell (pid 904), perfetto (pid 906)", said)
            self.assertIn("not ours, left alone: config.pb, strange.bin, trace_output.pb in /data/local/tmp", said)
            self.assertNotIn("NOT PUT BACK", said)

    def test_a_macrobenchmark_that_is_there_already_stops_the_run(self):
        """It would be measured alongside. Whose it is nobody knows here, so it stays."""
        reader = ["shell", "trace_processor_shell -D --http-port 9001", "/data/local/tmp/trace_processor_shell (deleted)", 100]
        recorder = ["shell", "perfetto --background-wait -c - -o /data/misc/perfetto-traces/trace_output.pb --txt", "/system/bin/perfetto", 100]
        for before, named in (({"9": reader}, "trace_processor_shell (pid 9)"), ({"10": recorder}, "perfetto (pid 10)"),
                              ({"10": [recorder[0], recorder[1].removesuffix(" --txt").replace("-wait", ""), *recorder[2:]]}, "perfetto (pid 10)")):
            self.phone(state={"helpers": before}, launchDisplay=[{DISPLAY: [400.0]}])
            said = self.same(code=2)
            self.assertIn("refused", said)
            self.assertIn(named, said)
            self.assertEqual(self.now()["helpers"], before)
            self.assertFalse(any(line.startswith(("install", "shell kill")) for line in self.now()["log"]))

    def test_what_ran_before_a_run_that_was_cut_off_is_not_ended_by_the_next(self):
        """The note of the cut off run says since when things are its own."""
        def pulled():
            self.change(gone=True)
            raise subprocess.TimeoutExpired("adb", 1)
        self.hung(pulled, code=2)
        older = {"11": ["shell", "trace_processor_shell -D --http-port 9001", "/data/local/tmp/trace_processor_shell (deleted)", 100]}
        self.change(gone=False, does={}, helpers={**self.now()["helpers"], **older})
        said = self.same(code=2)
        self.assertIn("after: ended perfetto, trace_processor_shell", said)
        self.assertIn("trace_processor_shell (pid 11)", said)
        self.assertEqual(self.now()["helpers"], {**self.start["helpers"], **older})

    def test_a_recording_that_starts_as_the_others_end_is_ended_too(self):
        """The tool's shell script goes on for a moment without the tests."""
        self.assertIn("after: ended perfetto, perfetto, trace_processor_shell", self.hung(self.over, **{"one more recording": True}))
        self.as_before()

    def test_a_recording_that_starts_later_still_is_named(self):
        self.assertIn("NOT PUT BACK: still running: perfetto (pid 905)", self.hung(self.over, code=1, **{"a late recording": True}))

    def test_a_phone_that_does_not_answer_is_not_touched(self):
        """No answer is not "nothing there": what was there before would be taken for the run's own."""
        for silent in ("ps -A", "/proc/uptime", "/proc/$p", "ls -A", "getprop perf", "get-job-state", "pm list", "trace_output.pb", "getprop ro.build.fingerprint"):
            self.phone(does={"silent": [silent]}, launchDisplay=[{DISPLAY: [400.0]}])
            self.assertIn("refused", self.same(code=2), silent)
            self.assertFalse(any(line.startswith(("install", "uninstall", "shell rm", "shell kill", "shell setprop", "shell am")) for line in self.now()["log"]), silent)

    def test_a_cable_that_is_pulled_is_made_good_by_the_next_run(self):
        def pulled():
            self.change(gone=True)
            raise subprocess.TimeoutExpired("adb", 1)
        said = self.hung(pulled, code=2, disables=True)
        self.assertIn("the next run of this script tidies up first", said)
        self.assertEqual(self.now()["packages"][-2:], [APP, TESTS])
        start = self.start
        self.change(gone=False, does={}, results={"launchDisplay": [{**{k: v * 5 for k, v in SIDE.items()}, DISPLAY: [400.0] * 5}]})
        said = self.same()
        self.assertIn("a run was cut off here: tidying up after it", said)
        self.assertIn("after: ended perfetto, trace_processor_shell", said)
        self.assertIn("planned again", said)
        self.assertEqual(self.now()["runs"], 1)
        self.start = start
        self.as_before()
        self.assertEqual(list((self.folder / "notes").glob("*.json")), [])

    def test_a_run_that_still_goes_on_is_not_tidied_up(self):
        """A second call beside a first one finds its note and its apps, and must not end them."""
        said = []
        def second():
            with unittest.mock.patch("adb_double.HANG", self.over):
                said.append(self.run_perf("prove", self.folder / "one", "display", "--out", self.folder / "second", code=2))
            raise subprocess.TimeoutExpired("adb", 1)
        self.hung(second)
        self.assertIn("refused: another run measures on this device", said[0])
        self.assertNotIn("tidying up", said[0])
        self.as_before()

    def test_only_the_build_of_that_run_is_tidied_up(self):
        """Somebody may have installed an app of that name since, with data in it."""
        def pulled():
            self.change(gone=True)
            raise subprocess.TimeoutExpired("adb", 1)
        self.hung(pulled, code=2)
        self.change(gone=False, does={}, apks={TESTS: self.now()["apks"][TESTS], APP: "b" * 64})
        said = self.same(code=2)
        self.assertIn(f"NOT PUT BACK: {APP} is another build than the one of the run, so it stays", said)
        self.assertEqual(self.now()["packages"], [*CLEAN["packages"], APP])
        self.assertFalse(any(line == f"shell am force-stop {APP}" for line in self.now()["log"]))

    def change(self, **what):
        phone = self.now()
        phone.update(what)
        (self.folder / "phone.json").write_text(json.dumps(phone))

    def test_a_stop_while_the_phone_is_put_back_waits(self):
        real = perf_phone.Phone.keep
        def keep(phone):
            os.kill(os.getpid(), signal.SIGTERM)
            real(phone)
        self.phone(does={"disables": True}, launchDisplay=[{DISPLAY: [400.0]}])
        with unittest.mock.patch.object(perf_phone.Phone, "keep", keep):
            self.same(code=128 + signal.SIGTERM)
        self.as_before()

    def test_a_failed_test_is_over_before_the_next_one_begins(self):
        budgets = json.loads(json.dumps(BUDGETS))
        budgets["metrics"]["memoryMB"].pop("waits")
        self.phone(does={"fails": [1]}, launchDisplay=[{DISPLAY: [400.0]}], memoryWithTenTabs=[{"memoryRssAnonLastKb": [2048.0]}])
        log = self.folder / "log.md"
        log.write_text(rules.header(budgets) + "\n")
        with self.fast():
            perf.gate(perf.arguments(["gate", "--device", str(self.folder / "one")]), budgets, lambda line: None, log)
        log = [line for line in self.now()["log"] if line.startswith(("shell am", "uninstall", "install"))]
        starts = [i for i, line in enumerate(log) if "am instrument" in line]
        self.assertEqual(len(starts), 2)
        between = log[starts[0] + 1:starts[1]]
        self.assertEqual(between[:4], [f"shell am force-stop {TESTS}", f"shell am force-stop {APP}", f"uninstall {APP}", f"uninstall {TESTS}"])

    def test_no_next_test_when_one_cannot_be_ended(self):
        self.phone(does={"keeps apps": True}, launchDisplay=[{DISPLAY: [400.0]}] * 6)
        self.run_perf("ab", "--device", self.folder / "one", "--out", self.folder / "out", code=2)
        self.assertEqual(sum("am instrument" in line for line in self.now()["log"]), 1)

    def test_only_our_two_apps_are_installed(self):
        for app, tests in (("org.somebody.app", TESTS), (APP, "org.somebody.tests"), (TESTS, APP), ("com.plainbrowser.android", TESTS)):
            (self.folder / "two/app.apk").write_text(f"{app}\n")
            (self.folder / "two/benchmark.apk").write_text(f"{tests}\n")
            self.phone(launchDisplay=[{DISPLAY: [400.0]}])
            self.assertIn("refused", self.run_perf("ab", "--device", self.folder / "one", self.folder / "two", "--out", self.folder / "pair", code=2))
            self.assertEqual(self.now()["log"], [])

    def test_a_run_that_is_stopped_leaves_the_phone_as_it_was(self):
        for how in (signal.SIGTERM, signal.SIGINT, signal.SIGHUP):
            def hang():
                self.assertEqual(self.now()["props"]["perf.drop_caches"], "3")
                os.kill(os.getpid(), how)
                time.sleep(5)
            said = self.hung(hang, code=128 + how, disables=True)
            self.as_before()
            self.assertIn("after: ended perfetto, trace_processor_shell, which the run left behind", said)
            self.assertIn('after: perf.drop_caches was "3", put back to "0"', said)
            self.assertIn("after: the compile job was absent, planned again", said)
            self.assertIn("test=half", self.kept(next((self.folder / "cut").glob("*/kept")))["instrument"])
            self.assertIn("kept: kept/", said)

    def test_a_stop_during_an_install_leaves_no_app(self):
        """Android goes on with an install whose adb has gone, so the stop waits for its end."""
        def stop():
            os.kill(os.getpid(), signal.SIGTERM)
            time.sleep(0.2)
        self.hung(stop, code=128 + signal.SIGTERM, hangs=False, **{"hangs at the install": True})
        self.assertNotIn("coming", self.now())
        self.as_before()

    @staticmethod
    def over():
        raise subprocess.TimeoutExpired("adb", 1)

    def test_the_tests_end_before_anything_is_put_back(self):
        self.hung(self.over)
        log = [line for line in self.now()["log"] if "force-stop" in line or "uninstall" in line or line.startswith("shell kill") or "rm -f" in line]
        self.assertEqual(log[:2], [f"shell am force-stop {TESTS}", f"shell am force-stop {APP}"])
        self.assertIn("rm -f", log[-1])

    def test_a_helper_that_does_not_end_is_named(self):
        with unittest.mock.patch("perf_phone.KILL_SECONDS", 0.5):
            self.assertIn("NOT PUT BACK: still running: perfetto (pid 901), trace_processor_shell (pid 902)", self.hung(self.over, code=2, deaf=True))

    def kept(self, folder):
        """What a run brought back: {kind: text}."""
        return {file.stem.rsplit("-", 1)[1]: file.read_text() for file in folder.glob("*.txt")}

    def test_a_run_that_is_cut_off_brings_back_what_it_has(self):
        said = self.hung(self.over)
        self.as_before()
        self.assertIn("the tests did not end in 200 s", said)
        kept = self.kept(next((self.folder / "cut").glob("*/kept")))
        self.assertIn("test=half", kept["instrument"])
        self.assertIn("TestRunner: started: sections", kept["logcat"])
        self.assertIn("Timeout waiting for all data sources", kept["logcat"])
        self.assertIn("Start proc 4001", kept["logcat"])
        self.assertNotIn("somebody", kept["logcat"])
        self.assertIn("trace_processor_shell", kept["files"])
        self.assertIn("half.perfetto-trace", kept["files"])
        self.assertNotIn("somebodys.txt", kept["files"])
        log = self.now()["log"]
        self.assertLess(next(i for i, line in enumerate(log) if line.startswith("logcat")), next(i for i, line in enumerate(log) if line.startswith("uninstall")))

    def test_a_helper_that_ends_slowly_is_waited_for(self):
        self.assertNotIn("NOT PUT BACK", self.hung(self.over, **{"slow to end": 1}))

    def test_a_good_run_is_kept_too(self):
        self.phone(launchDisplay=[{DISPLAY: [400.0]}])
        self.same()
        kept = self.kept(self.folder / "out/kept")
        self.assertIn("OK (1 test)", kept["instrument"])
        self.assertIn("half.perfetto-trace", kept["files"])
        self.assertEqual([], list(self.folder.glob("out/kept/*-traces")), "an A/B makes gigabytes of them")

    def test_a_proof_brings_its_traces_back(self):
        self.hung(self.over)
        self.assertEqual(["a trace"], [file.read_text() for file in self.folder.glob("cut/*/kept/*-traces/*.perfetto-trace")])

    def test_a_device_with_our_app_is_refused_and_not_touched(self):
        for state in ({"packages": ["android", APP]}, {"packages": []}, {"wakefulness": "Asleep"}):
            self.phone(state=state)
            self.assertIn("refused", self.run_perf("gate", "--device", self.folder / "one", code=2))
            self.as_before()
            self.assertFalse(any(line.startswith(("install", "uninstall", "shell rm", "shell kill", "shell setprop", "shell am")) for line in self.now()["log"]))

    def test_only_an_emulator_may_pass_over_being_one(self):
        with unittest.mock.patch.dict(os.environ, {"ANDROID_SERIAL": "emulator-5554"}), unittest.mock.patch("perf.Host") as host, self.fast():
            host.return_value.had_a_neighbour.return_value = False
            self.phone(launchDisplay=[{DISPLAY: [400.0]}])
            given = perf.arguments(["ab", "--device", str(self.folder / "one"), "--steps", "1", "--out", str(self.folder / "out")])
            self.assertEqual(perf.compare(given, BUDGETS, lambda line: None), perf.MORE)
            host.return_value.quiet.assert_called_once()
        asked = next(line for line in self.now()["log"] if "am instrument" in line)
        self.assertIn("suppressErrors EMULATOR -e class", asked)


class Scripts(Phone):
    """What only a process of its own can show: each script starts, and a run that is stopped from outside tidies up."""

    def test_what_adb_has_said_is_there_when_the_time_is_over(self):
        talker = self.folder / "talker"
        talker.write_text("#!/bin/sh\necho half\nexec sleep 30\n")
        talker.chmod(0o755)
        phone = perf_phone.Phone([])
        with unittest.mock.patch.dict(os.environ, {"PLAIN_ADB": str(talker)}), (self.folder / "said").open("w") as said, self.assertRaises(subprocess.TimeoutExpired):
            phone.adb("shell", limit=0.5, into=said)
        self.assertEqual((self.folder / "said").read_text(), "half\n")

    def test_a_look_whether_it_is_awake_has_an_end(self):
        slow = self.folder / "slow"
        slow.write_text("#!/bin/sh\nexec sleep 20\n")
        slow.chmod(0o755)
        began = time.monotonic()
        with unittest.mock.patch.dict(os.environ, {"PLAIN_ADB": str(slow)}), unittest.mock.patch("perf_phone.AWAKE_SECONDS", 0.5), self.assertRaises(perf_phone.Refused):
            perf_phone.Phone([]).awake()
        self.assertLess(time.monotonic() - began, 10)

    def test_the_scripts_start_and_look_whether_the_phone_is_awake(self):
        self.assertIn("not built", self.run_script("perf-ab.sh", "--device", self.folder / "one", "--metrics", "galleryMs", code=2))
        self.phone(state={"wakefulness": "Asleep"})
        self.assertIn("refused", self.run_script("perf-gate.sh", "--device", self.folder / "one", code=2))
        self.as_before()

    def test_a_stop_from_outside_is_tidied_up(self):
        self.phone(does={"hangs": True, "disables": True}, display=[])
        run = subprocess.Popen([ROOT / "scripts/perf-phone.sh", self.folder / "one", "display"], stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
        end = time.monotonic() + 30
        while "901" not in self.now()["helpers"] and time.monotonic() < end:
            time.sleep(0.05)
        run.send_signal(signal.SIGTERM)
        said, wrong = run.communicate(timeout=60)
        self.assertEqual((run.returncode, wrong), (128 + signal.SIGTERM, ""), said)
        self.as_before()


class Comparing(Phone):
    def ab(self, *words, base="one", cand="two", code=0):
        return self.run_perf("ab", "--device", self.folder / base, self.folder / cand, "--out", self.folder / "out", *words, code=code)

    def values(self, *numbers):
        return [{DISPLAY: [n, n + 1, n + 2]} for n in numbers]

    def arms(self):
        return [(s["round"], s["arm"]) for s in json.loads((self.folder / "out/state.json").read_text())["samples"]]

    def test_the_order_turns_and_a_slower_candidate_is_worse(self):
        self.phone(launchDisplay=self.values(400, 460, 461, 401, 400, 460))
        self.assertIn("verdict: FAIL", self.ab(code=1))
        self.assertEqual(self.arms(), [(1, "base"), (1, "cand"), (2, "cand"), (2, "base"), (3, "base"), (3, "cand")])
        self.as_before()

    def test_a_faster_or_equal_candidate_passes(self):
        self.phone(launchDisplay=self.values(400, 340, 341, 401, 400, 340))
        said = self.ab()
        self.assertIn("| better |", said)
        self.assertNotIn("Sides swapped", said)

    def test_the_same_build_says_no_difference_and_how_often_swapped_sides_say_otherwise(self):
        self.phone(launchDisplay=self.values(400, 401, 402, 400, 401, 401))
        said = self.ab(cand="one")
        self.assertIn("| 3 | same | 0 of 8 (0.0%) |", said)
        self.assertIn("verdict: A/A, the same build against itself: no difference", said)

    def test_it_goes_on_where_it_stopped_and_says_when_it_is_done(self):
        self.phone(launchDisplay=self.values(400, 401, 402, 400, 401, 401))
        for runs in range(1, 6):
            self.assertIn(f"{runs} runs done, more to come", self.ab("--steps", 1, cand="one", code=5))
            self.as_before()
        self.assertIn("no difference", self.ab("--steps", 1, cand="one"))
        self.assertEqual(self.now()["runs"], 6)
        self.assertIn("no difference", self.ab("--steps", 1, cand="one"))
        self.assertEqual(self.now()["runs"], 6)

    def test_what_cannot_tell_gets_more_rounds_up_to_the_most(self):
        self.phone(launchDisplay=self.values(*[400, 400, 500, 400] * 4))
        said = self.ab("--max-rounds", 5, code=4)
        self.assertEqual(self.now()["runs"], 10)
        self.assertIn("verdict: inconclusive", said)

    def test_a_folder_of_another_comparison_is_refused(self):
        self.phone(launchDisplay=self.values(400, 401))
        self.ab("--steps", 1, code=5)
        self.assertIn("holds another comparison", self.ab("--steps", 1, cand="one", code=2))

    def test_a_finished_comparison_is_not_the_answer_for_another_phone(self):
        (self.folder / "contract").symlink_to(ROOT / "contract")
        with unittest.mock.patch("perf.ROOT", self.folder):
            def ab():
                self.phone(state=state, launchDisplay=self.values(400, 401, 402, 400, 401, 401))
                return self.run_perf("ab", "--device", self.folder / "one")
            state = {}
            ab()
            self.assertEqual(self.now()["runs"], 6)
            ab()
            self.assertEqual(self.now()["runs"], 0)
            with unittest.mock.patch.dict(os.environ, {"ANDROID_SERIAL": "ANOTHER"}):
                ab()
            self.assertEqual(self.now()["runs"], 6)
            state = {"props": {**CLEAN["props"], "ro.build.fingerprint": "g/k:18/B"}}
            ab()
            self.assertEqual(self.now()["runs"], 6)
            state = {}
            with unittest.mock.patch("perf.settings", lambda budgets: "other"):
                ab()
            self.assertEqual(self.now()["runs"], 6)
            self.assertFalse(any("ANOTHER" in p.read_text() or "PHONE" in p.read_text() for p in self.folder.glob("build/**/*.json")), "no device id is written down")

    def test_what_a_phone_does_not_say_of_itself_stops_the_run(self):
        self.phone(state={"props": {"perf.drop_caches": "0"}}, launchDisplay=[])
        self.assertIn("refused", self.ab(code=2))

    def test_the_order_turns_with_the_rounds_that_count(self):
        """Whichever runs second is slower, and rounds 2 and 4 do not count: three rounds in one order would make that a difference of the builds."""
        ran = []
        class Mac(perf.Host):
            def quiet(self):
                pass
            def had_a_neighbour(self):
                return ran[-1][0] in (2, 4)
        with unittest.mock.patch.dict(os.environ, {"ANDROID_SERIAL": "emulator-5554"}), unittest.mock.patch("perf.Host", Mac):
            self.phone(launchDisplay=self.values(*[400] * 12))
            real = perf.Rounds.next
            def noted(rounds):
                found = real(rounds)
                ran.append(found)
                return found
            with unittest.mock.patch("perf.Rounds.next", noted):
                self.ab()
        orders = {}
        for n, _, arm in [r for r in ran if r]:
            orders.setdefault(n, []).append(arm)
        first = {n: arms[0] for n, arms in orders.items()}
        self.assertEqual(first, {1: "base", 2: "cand", 3: "cand", 4: "base", 5: "base"})

    def test_a_run_and_its_numbers_are_kept_together(self):
        """Stopped between any two writes, the next call counts nothing twice."""
        self.phone(launchDisplay=self.values(400, 401, 402, 400, 401, 401))
        real, left = Path.replace, [2]
        def stops(file, to):
            if to.name == "state.json":
                left[0] -= 1
                if left[0] == 0:
                    raise KeyboardInterrupt
            return real(file, to)
        with unittest.mock.patch.object(Path, "replace", stops), self.assertRaises(KeyboardInterrupt):
            self.ab(cand="one")
        self.assertEqual(self.arms(), [(1, "base")])
        self.ab("--steps", 1, cand="one", code=5)
        self.assertEqual(self.arms(), [(1, "base"), (1, "cand")])

    def test_an_attempt_that_does_not_count_is_a_step(self):
        self.phone(does={"web view changes after": 1}, launchDisplay=self.values(400, 401, 402))
        self.ab("--steps", 1, code=5)
        self.assertEqual(self.now()["runs"], 1)
        self.phone(does={"fails": [1]}, launchDisplay=self.values(400, 401, 402))
        self.run_perf("ab", "--device", self.folder / "one", self.folder / "two", "--steps", 1, "--out", self.folder / "fails", code=4)

    def test_a_round_with_another_web_view_does_not_count(self):
        self.phone(does={"web view changes after": 2}, launchDisplay=self.values(400, 401, 402, 400))
        said = self.ab(cand="one", code=2)
        self.assertIn("round 1 does not count: the web view became 2.0", said)
        self.assertIn("its web view changed from 1.0 to 2.0", said)
        self.as_before(but=["web"])

    def test_a_test_that_fails_is_worse_for_the_candidate_and_no_ground_for_a_verdict_on_the_base(self):
        self.phone(does={"fails": [2]}, launchDisplay=self.values(400, 400))
        self.assertIn("round 1 cand: PerfTests#launchDisplay FAILED", self.ab(code=1))
        self.as_before()
        self.phone(does={"fails": [1]}, launchDisplay=self.values(400, 400))
        self.assertIn("verdict: inconclusive", self.run_perf("ab", "--device", self.folder / "one", self.folder / "two", "--out", self.folder / "other", code=4))

    def finished(self, name, **state):
        """Three equal rounds of two builds, and what else is known of them."""
        with self.fast():
            rounds = perf.Rounds(self.folder / name, [self.folder / "one", self.folder / "two"], ["launchDisplayMs"], BUDGETS, 3, 8, {})
        rounds.state.update(state, samples=[{"arm": arm, "round": n, "metric": "launchDisplayMs", "values": [400.0, 401.0]} for n in (1, 2, 3) for arm in ("base", "cand")])
        return rounds

    def test_a_dropped_round_is_not_judged(self):
        self.assertEqual({s["round"] for s in self.finished("a", dropped=[2]).lines()}, {1, 3})

    def test_a_base_that_failed_once_gives_no_pass(self):
        self.assertEqual(self.finished("a").report(lambda line: None), perf.GOOD)
        self.assertEqual(self.finished("b", failed=[["base", "PerfTests#launchDisplay", 4]]).report(lambda line: None), perf.UNSURE)

    def test_a_metric_that_waits_is_not_measured(self):
        self.assertIn("galleryMs: not built, step P3-22 builds it", self.ab("--metrics", "galleryMs", code=2))
        self.assertIn("no metric nonsense", self.ab("--metrics", "nonsense", code=2))
        self.assertEqual(self.now()["log"], [])


class Mac(unittest.TestCase):
    """The host of an emulator."""
    AB = {**BUDGETS["simAb"], "loadWaitSeconds": 30}

    def test_a_loaded_mac_is_waited_for_and_then_refused(self):
        slept = []
        loads = iter([1e6, 1e6, 0.0])
        perf.Host(self.AB, False, load=lambda: next(loads), sleep=slept.append).quiet()
        self.assertEqual(slept, [15, 15])
        with self.assertRaises(perf.Busy):
            perf.Host(self.AB, False, load=lambda: 1e6, sleep=slept.append).quiet()

    def test_a_neighbour_is_seen_while_it_runs_and_after_it_has_ended(self):
        with tempfile.TemporaryDirectory() as folder:
            log = Path(folder, "queue.log")
            log.write_text("an old job\n")
            for name in ("plain-local.lock", "plain-local-2.lock"):
                Path(folder, name).touch()
            host = perf.Host(self.AB, True, tmp=folder, log=log)
            host.begin()
            self.assertFalse(host.had_a_neighbour())
            holding = [subprocess.Popen(["/usr/bin/lockf", "-k", Path(folder, name), "sleep", "30"]) for name in ("plain-local.lock", "plain-local-2.lock")]
            try:
                end = time.monotonic() + 10
                while not host.had_a_neighbour() and time.monotonic() < end:
                    time.sleep(0.05)
                self.assertTrue(host.had_a_neighbour())
                holding[1].terminate()
                holding[1].wait()
                self.assertFalse(host.had_a_neighbour())  # the lock that is left is this job's own
            finally:
                for one in holding:
                    one.terminate()
                    one.wait()
            log.write_text("an old job\nanother\n")
            self.assertTrue(host.had_a_neighbour())
            self.assertFalse(perf.Host(self.AB, False, tmp=folder, log=log).had_a_neighbour())


class Revisions(unittest.TestCase):
    """The A/B of two commits without a Mac: a queue that writes down what it is asked."""

    def ab(self, *words, changed="ui/shell/src/main/kotlin/A.kt", queue_ends=(0, 0)):
        said, jobs, ends = [], [], iter(queue_ends)
        real = subprocess.run
        def run(command, **options):
            if command[0] == "zsh" and "queue.zsh" in str(command[1]):
                jobs.append((command[2:], {k: v for k, v in options["env"].items() if k.startswith("PLAIN_REMOTE")}))
                code = next(ends)
                if len(jobs) == 2:
                    out = Path(shlex.split(command[4].split(" --out ")[1])[0])
                    out.mkdir(parents=True)
                    (out / "table.md").write_text("the table\n")
                    (out / "summary.json").write_text(json.dumps({"launchDisplayMs": {"verdict": "same", "base": 400.0, "cand": 401.0}}))
                return subprocess.CompletedProcess(command, code)
            return real(command, **options)
        def git(*words):
            return changed if words[0] == "diff" else {"base": "b" * 40}.get(words[-1].split("^")[0], "c" * 40)
        log = self.folder / "log.md"
        with unittest.mock.patch("perf.subprocess.run", run), unittest.mock.patch("perf.git", git), unittest.mock.patch("perf.ROOT", self.folder), \
                unittest.mock.patch("perf.ship", self.ship), unittest.mock.patch("perf_rules.LOG", log), \
                unittest.mock.patch.dict(os.environ, {"PLAIN_QUEUE": "queue.zsh"}):
            log.write_text(rules.header(BUDGETS) + "\n")
            try:
                code = perf.revisions(perf.arguments(["ab", *words]), BUDGETS, said.append)
            except (perf.Busy, perf.Refused) as fault:
                code = type(fault).__name__
        return code, "\n".join(said), jobs, log.read_text().splitlines()[1:]

    def ship(self, sha, place):
        self.assertIsNone(place.ssh)
        Path(place.path).mkdir(parents=True)

    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name).resolve() / "Plain $(touch hit); Android"
        self.folder.mkdir()

    def test_a_folder_with_a_space_loses_nothing_beside_it(self):
        """The folder's name stands in shell commands. What a break of it names stays, and nothing in it runs."""
        beside = self.folder.parent / "Plain"
        beside.mkdir()
        (beside / "somebodys").write_text("x")
        self.assertEqual(self.ab("base", "--host", "local")[0], 0)
        self.assertEqual(self.ab("base", "--host", "local", queue_ends=(1, 0))[0], "Refused")
        self.assertTrue((beside / "somebodys").is_file())
        self.assertEqual([p.name for p in (*self.folder.parent.rglob("hit"), *Path.cwd().glob("hit"))], [])
        self.assertEqual([p for p in self.folder.rglob("work")], [])

    def test_the_words_for_the_queue_name_the_folder_whole(self):
        given = perf.arguments(["ab", "base"])
        given.chosen = ["launchDisplayMs"]
        for step in ("build", "rounds"):
            for place in (perf.Place("/a b/$(x)"), perf.Place("plain-lanes/a", "host")):
                words = shlex.split(perf.queue_words("mac2", step, place, given))
                self.assertIn(("/a b/$(x)" if place.ssh is None else "$HOME/plain-lanes/a") + "/cand", [w.rstrip("/") for w in words])

    def test_only_our_own_folder_is_deleted(self):
        ours = self.folder / "build/perf-ab/20270101-100000-1/work"
        ours.mkdir(parents=True)
        others = [self.folder / "build", self.folder / "build/perf-ab", self.folder / "build/perf-ab/20270101-100000-1", self.folder / "elsewhere/x/work", self.folder / "build/perf-ab/../work", self.folder.parent, "/", ""]
        asked = []
        with unittest.mock.patch("perf.ROOT", self.folder), unittest.mock.patch("perf.subprocess.run", lambda *a, **k: asked.append(a[0])):
            for place in [*(perf.Place(str(p)) for p in others), *(perf.Place(p, "host") for p in ("", "plain-lanes", "plain-lanes/android-x", "plain-lanes/android-x-ab-20270101-100000-1/..", "plain-lanes/android-x y-ab-20270101-100000-1"))]:
                with self.assertRaises(perf.Refused, msg=place.path):
                    place.delete()
            self.assertEqual(asked, [])
            perf.Place(str(ours)).delete()
            self.assertEqual((ours.exists(), ours.parent.exists()), (False, True))
            perf.Place("plain-lanes/android-x-ab-20270101-100000-1", "host").delete()
            self.assertEqual([a[-1] for a in asked], ['rm -rf -- "$HOME"/plain-lanes/android-x-ab-20270101-100000-1'])

    def test_a_commit_is_unpacked_whole(self):
        repo = self.folder / "repo"
        (repo / "scripts").mkdir(parents=True)
        (repo / "scripts/check.sh").write_text("x")
        for words in (["init", "-q"], ["add", "."], ["-c", "user.name=a", "-c", "user.email=a@example.com", "-c", "commit.gpgsign=false", "commit", "-qm", "a"]):
            subprocess.run(["git", "-C", repo, *words], check=True)
        patch = unittest.mock.patch("perf.ROOT", repo)
        patch.start()
        self.addCleanup(patch.stop)
        perf.ship("HEAD", perf.Place(f"{self.folder}/new/base"))
        self.assertTrue((self.folder / "new/base/scripts/check.sh").is_file())
        with self.assertRaises(perf.Refused):
            perf.ship("0" * 40, perf.Place(f"{self.folder}/new/cand"))

    def test_a_change_outside_the_app_measures_nothing(self):
        code, said, jobs, _ = self.ab("base", "--host", "local", changed="docs/a.md\nscripts/b.sh")
        self.assertEqual((code, jobs), (0, []))
        self.assertIn("nothing to measure", said)

    def test_both_are_built_in_one_job_and_measured_in_the_next(self):
        code, said, jobs, log = self.ab("base", "--host", "local", "--rounds", "4")
        self.assertEqual(code, 0)
        (build, build_env), (rounds, rounds_env) = jobs
        self.assertEqual(build[:2], ["local", "android-Plain---touch-hit---Android"])
        self.assertEqual(build[2].count(":app:assembleDevBrowserBenchmark :benchmark:assembleDevBrowserBenchmark"), 2)
        self.assertEqual((build_env["PLAIN_REMOTE_KIND"], rounds_env["PLAIN_REMOTE_KIND"]), ("build", "sim"))
        self.assertIn("PLAIN_PERF_ONE_SLOT=1 scripts/avd-set.sh --run phone:37.2 scripts/perf-ab.sh --device", rounds[2])
        self.assertIn("--metrics launchDisplayMs --rounds 4", rounds[2])
        self.assertNotIn("PLAIN_REMOTE_SLOTS", rounds_env)
        self.assertIn("the table", said)
        self.assertEqual(len(log), 2)
        self.assertRegex(log[0], r"\| bbbbbbbb \| sim-ab \|.* 400\.0 \|.*A/B base for cccccccc")
        self.assertRegex(log[1], r"\| cccccccc \| sim-ab \|.* 401\.0 \|.*pass \(A/B against the row above")
        self.assertEqual([p.name for p in next((self.folder / "build/perf-ab").iterdir()).iterdir()], ["out"])

    def test_its_ends(self):
        self.assertEqual(self.ab("base", "--host", "local", queue_ends=(0, 1))[0], 1)
        self.assertIn("inconclusive", self.ab("base", "--host", "local", queue_ends=(0, 4))[3][1])
        self.assertEqual(self.ab("base", "--host", "local", queue_ends=(1, 0))[0], "Refused")
        self.assertEqual(self.ab("base", "--host", "local", queue_ends=(0, 75))[0], "Busy")
        code, _, _, log = self.ab("base", "--host", "local", queue_ends=(0, 3))
        self.assertEqual((code, log), (3, []))
        self.assertEqual(self.ab("base", "--host", "elsewhere")[0], "Refused")

    def test_a_test_mac_is_taken_whole(self):
        self.assertEqual(self.ab("base", "--host", "mac1", "--dry-run")[2], [])
        given = perf.arguments(["ab", "base"])
        given.chosen = ["launchDisplayMs"]
        self.assertNotIn("ONE_SLOT", perf.queue_words("mac2", "rounds", perf.Place("x", "host"), given))


class Gate(Phone):
    def test_a_motion_is_judged_by_its_frames_too(self):
        budgets = json.loads(json.dumps(BUDGETS))
        budgets["metrics"]["launchDisplayMs"].update(unit="ms/s", reads="hitchMsPerS")
        for late, many, code in ((-1.0, 4, 0), (0.0, 4, 0), (0.5, 4, 1), (0.5, 1, 0)):
            said = self.gate([1.0], code=code, budgets=budgets, hitchMsPerS=[0.0], frameOverrunMs=[[-3.0] * (100 - many) + [late] * many])
            self.assertEqual(any("of the frames is" in line for line in said), code == 1)

    def gate(self, *numbers, does=None, rows=(), code=0, budgets=BUDGETS, **more):
        self.phone(does=does, launchDisplay=[{DISPLAY: n, **more} for n in numbers])
        log, said = self.folder / "log.md", []
        log.write_text("\n".join([rules.header(budgets), *rows]) + "\n")
        given = perf.arguments(["gate", "--device", str(self.folder / "one")])
        with self.fast():
            self.assertEqual(perf.gate(given, budgets, said.append, log), code, said)
        self.as_before()
        return "\n".join(said), log.read_text().splitlines()

    def row(self, value, system="Android 17 (g/k:17/A)"):
        return rules.row(BUDGETS, "2027-01-01 10:00", "abc", "device", {"launchDisplayMs": value}, system, "pass")

    def test_a_good_run_writes_its_row(self):
        said, log = self.gate([400.0, 401.0, 402.0])
        self.assertIn("galleryMs: not built, step P3-22 builds it", said)
        self.assertIn("no earlier row of this system", said)
        self.assertIn("the longest work on the main thread that is no frame: 12.0 ms, 30 calls to other processes, 4.0 ms", said)
        self.assertRegex(log[-1], r"\| abcdef123456 \| device \| not built \|.* 401\.0 \| not built \| Android 17 \(g/k:17/A\) \| pass, 1 of 22 \|$")
        self.assertIn("1 of 22 metrics measured; the other 21 are not built and have passed nothing", said)
        self.assertIn("a row in log.md: pass, 1 of 22", said)

    def test_a_metric_without_a_number_is_not_counted_as_measured(self):
        budgets = json.loads(json.dumps(BUDGETS))
        budgets["metrics"]["memoryMB"].pop("waits")
        self.phone(does={"fails": [1]}, launchDisplay=[{DISPLAY: [400.0]}], memoryWithTenTabs=[])
        log = self.folder / "log.md"
        log.write_text(rules.header(budgets) + "\n")
        said = []
        with self.fast():
            perf.gate(perf.arguments(["gate", "--device", str(self.folder / "one")]), budgets, said.append, log)
        self.assertTrue(log.read_text().endswith("| FAIL, 1 of 22 |\n"), log.read_text())
        self.assertIn("1 of 22 metrics measured; the other 20 are not built and have passed nothing", said)
    def test_the_ratchet_holds_a_run_against_the_best(self):
        _, log = self.gate([500.0], rows=[self.row(420), self.row(440)], code=1)
        self.assertTrue(log[-1].endswith("| FAIL, 1 of 22 |"))
        self.gate([500.0], rows=[self.row(420, system="Android 16 (x)")])

    def test_no_emulator_makes_a_row(self):
        for serial, props in (("emulator-5554", {}), ("PHONE", {"ro.boot.qemu": "1"})):
            self.phone(state={"props": {**CLEAN["props"], **props}}, launchDisplay=[{DISPLAY: [400.0]}])
            log = self.folder / "log.md"
            log.write_text(rules.header(BUDGETS) + "\n")
            with unittest.mock.patch.dict(os.environ, {"ANDROID_SERIAL": serial}), self.fast(), self.assertRaises(perf.Refused):
                perf.gate(perf.arguments(["gate", "--device", str(self.folder / "one")]), BUDGETS, lambda line: None, log)
            self.assertEqual(self.now()["runs"], 0)
            self.assertEqual(log.read_text(), rules.header(BUDGETS) + "\n")

    def test_a_result_that_is_not_whole_is_a_fault(self):
        for wrong in ([400.0] * 4, [400.0] * 4 + [float("nan")], [0.0] * 5):
            with unittest.mock.patch.object(self, "phone", lambda **given: (Phone.phone(self, **given), self.cut(wrong))):
                said, log = self.gate([400.0], code=1)
            self.assertIn("FAIL: PerfTests#launchDisplay", said)

    def cut(self, runs):
        phone = self.now()
        phone["results"]["launchDisplay"][0][DISPLAY] = runs
        (self.folder / "phone.json").write_text(json.dumps(phone))

    def test_a_wide_spread_runs_once_more_and_that_counts(self):
        said, log = self.gate([300.0, 400.0, 500.0], [400.0, 401.0, 402.0])
        self.assertIn("once more", said)
        self.assertIn(" 401.0 |", log[-1])
        self.assertEqual(self.now()["runs"], 2)

    def test_a_test_that_fails_is_a_fault_with_a_row(self):
        said, log = self.gate([400.0], does={"fails": [1]}, code=1)
        self.assertIn("FAIL: PerfTests#launchDisplay", said)
        self.assertTrue(log[-1].endswith("| FAIL, 0 of 22 |"))

    def test_a_log_with_other_columns_is_refused(self):
        log = self.folder / "log.md"
        log.write_text("| Date |\n")
        with self.assertRaises(perf.Refused):
            perf.gate(perf.arguments(["gate", "--device", str(self.folder / "one")]), BUDGETS, print, log)


class Proofs(Phone):
    def prove(self, part, code=0, **results):
        self.phone(**results)
        said = self.run_perf("prove", self.folder / "one", part, "--out", self.folder / "proof", code=code)
        self.as_before()
        return said

    def test_two_halves_are_judged_when_both_are_there(self):
        self.assertIn("the other half", self.prove("display", display={DISPLAY: [400.0]}))
        self.assertIn("ok     display: 400.0 ms, and 705.0 ms", self.prove("displayLate", displayLate={DISPLAY: [705.0]}))
        self.assertIn("FAILED display", self.prove("displayLate", code=1, displayLate={DISPLAY: [500.0]}))

    def test_the_hold_is_four_frames_of_the_run_without_it(self):
        self.assertIn("the part motion comes first", self.prove("motionHeld", code=2))
        frames = {"framePeriodMs": [8.4], "latestFrameMs": [-1.0], "hitchMsPerS": [0.0], "frameOverrunMs": [[-1.0]]}
        self.prove("motion", motion=frames)
        said = self.prove("motionHeld", motionHeld={**frames, "latestFrameMs": [26.0], "hitchMsPerS": [30.0], "frameOverrunMs": [[26.0]]})
        self.assertEqual(said.count("ok     "), 5)
        self.assertTrue(any("-e plainHoldMs 34 " in line for line in self.now()["log"]))

    def test_the_real_window_is_proved_in_one_run(self):
        frames = {"framePeriodMs": [8.4], "latestFrameMs": [-1.0], "hitchMsPerS": [0.0], "frameOverrunMs": [[-1.0]]}
        said = self.prove("window", interaction={}, motion=frames, memory={"memoryRssAnonLastKb": [51200.0]})
        self.assertEqual(said.count("ok     "), 5)
        self.assertEqual(self.now()["runs"], 1)
        self.assertIn("FAILED memory", self.prove("window", code=1, interaction={}, motion=frames, memory={"memoryRssAnonLastKb": [512.0]}))

    def test_the_search_is_judged_by_its_frames_and_the_hold_by_them(self):
        self.assertIn("the part search comes first", self.prove("searchHeld", code=2))
        frames = {"framePeriodMs": [8.4], "latestFrameMs": [-1.0], "hitchMsPerS": [0.0], "frameOverrunMs": [[-1.0] * 40]}
        self.assertEqual(self.prove("search", open=frames, openWhileAPageLoads=frames, openAtOnce=frames, openFirst=frames, close=frames, drag=frames).count("ok     "), 16)
        held = self.prove("searchHeld", openHeld={**frames, "latestFrameMs": [26.0], "hitchMsPerS": [30.0], "frameOverrunMs": [[26.0]]})
        self.assertEqual(held.count("ok     "), 5)
        late = {**frames, "frameOverrunMs": [[-1.0] * 39 + [2.0]]}
        self.assertIn("FAILED close: P99", self.prove("search", code=1, open=frames, openWhileAPageLoads=frames, openAtOnce=frames, openFirst=frames, close=late, drag=frames))

    def test_a_drag_at_half_the_displays_rate_is_no_drag(self):
        frames = {"framePeriodMs": [16.7], "latestFrameMs": [-1.0], "hitchMsPerS": [0.0], "frameOverrunMs": [[-1.0] * 40]}
        self.assertIn("FAILED drag: 40 frames in the shortest run, one every 33.3 ms",
            self.prove("search", code=1, open=frames, openWhileAPageLoads=frames, openAtOnce=frames, openFirst=frames, close=frames, drag={**frames, "framePeriodMs": [33.3]}))

    def test_one_run_with_too_few_frames_is_not_hidden_by_the_others(self):
        short = {"framePeriodMs": [8.4] * 3, "latestFrameMs": [-1.0] * 3, "hitchMsPerS": [0.0] * 3, "frameOverrunMs": [[-1.0] * 5, [-1.0] * 80, [-1.0] * 80]}
        whole = {**short, "frameOverrunMs": [[-1.0] * 80] * 3}
        self.assertIn("FAILED drag: 5 frames", self.prove("search", code=1, open=whole, openWhileAPageLoads=whole, openAtOnce=whole, openFirst=whole, close=whole, drag=short))
        self.assertIn("FAILED scroll: 5 frames", self.prove("scroll", code=1, pageScrollHitches=short))

    def test_a_page_that_did_not_move_proves_nothing(self):
        frames = {"framePeriodMs": [8.4], "latestFrameMs": [-1.0], "hitchMsPerS": [0.0], "frameOverrunMs": [[-1.0] * 90]}
        self.assertEqual(self.prove("scroll", pageScrollHitches=frames).count("ok     "), 3)
        self.assertIn("FAILED scroll: 6.00 ms/s", self.prove("scroll", code=1, pageScrollHitches={**frames, "hitchMsPerS": [6.0]}))
        self.assertIn("FAILED scroll: 3 frames", self.prove("scroll", code=1, pageScrollHitches={**frames, "frameOverrunMs": [[-1.0] * 3]}))

    def test_a_paint_that_does_not_see_a_late_text_proves_nothing(self):
        def of(first, late, code=0):
            return self.prove("linkPaint", code=code, linkTapToFirstPaint={"linkPaintMs": [first]}, lateLinkPaint={"linkPaintMs": [late]})
        self.assertEqual(of(60.0, 365.0).count("ok     "), 3)
        self.assertIn("FAILED linkPaint: 62.0 ms with a text 300 ms late: +2.0 ms", of(60.0, 62.0, code=1))
        self.assertIn("FAILED linkPaint: 210.0 ms", of(210.0, 510.0, code=1))

    def test_a_first_half_made_anew_is_not_judged_with_an_old_second(self):
        self.prove("display", display={DISPLAY: [400.0]})
        self.prove("displayLate", displayLate={DISPLAY: [705.0]})
        self.assertIn("the other half", self.prove("display", display={DISPLAY: [500.0]}))

    def test_the_halves_of_two_phones_are_never_one_proof(self):
        self.prove("display", display={DISPLAY: [400.0]})
        with unittest.mock.patch.dict(os.environ, {"ANDROID_SERIAL": "ANOTHER"}):
            self.assertIn("the other half", self.prove("displayLate", displayLate={DISPLAY: [705.0]}))
            self.assertIn("the part motion comes first", self.prove("motionHeld", code=2))

    def test_another_build_starts_anew(self):
        self.prove("display", display={DISPLAY: [400.0]})
        (self.folder / "one/app.apk").write_text(f"{APP}\nnewer")
        self.assertIn("the other half", self.prove("displayLate", displayLate={DISPLAY: [705.0]}))


if __name__ == "__main__":
    unittest.main()
