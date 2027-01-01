#!/usr/bin/env python3
"""scripts/lib/run_tests.py: what counts as passed, failed, flaky and crashed."""
import contextlib
import io
import json
import os
import shutil
import sys
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts/lib"))
import run_tests as runs  # noqa: E402


def status(name, code, **more):
    lines = [f"INSTRUMENTATION_STATUS: class=com.plainbrowser.uitests.{name.split('/')[0]}", f"INSTRUMENTATION_STATUS: test={name.split('/')[1]}"]
    return lines + [f"INSTRUMENTATION_STATUS: {key}={value}" for key, value in more.items()] + [f"INSTRUMENTATION_STATUS_CODE: {code}"]


def line(tag, text, level="E", at="1.0"):
    return f"        {at}  100  200 {level} {tag:<8}: {text}"


class ResultsCase(unittest.TestCase):
    def said(self, first, again=None, crashes=()):
        results = runs.Results("phone")
        results.add(first, again or {}, crashes)
        return results.failed, results.summary(), results.flaky

    def test_all_passed(self):
        self.assertEqual(self.said({"A/a": ("passed", "")}), (False, ["PASS phone: 1 passed"], []))

    def test_a_failure_that_passes_alone_is_flaky_and_named(self):
        failed, lines, flaky = self.said({"A/a": ("failed", "why"), "A/b": ("passed", "")}, {"A/a": ("passed", "")})
        self.assertEqual((failed, flaky), (False, ["A/a"]))
        self.assertEqual(lines, ["PASS phone: 2 passed", "FLAKY phone: A/a (failed, then passed alone)", "  why"])

    def test_a_failure_twice_fails(self):
        failed, lines, _ = self.said({"A/a": ("failed", "why")}, {"A/a": ("failed", "why")})
        self.assertTrue(failed)
        self.assertEqual(lines[:2], ["FAIL phone: 0 passed", "FAIL phone: A/a (failed, then failed)"])

    def test_a_retry_that_ran_nothing_or_was_skipped_is_no_pass(self):
        for again in ({}, {"A/a": ("skipped", "")}, {"A/b": ("passed", "")}):
            self.assertTrue(self.said({"A/a": ("failed", "")}, again)[0])

    def test_a_crash_is_never_flaky(self):
        failed, lines, flaky = self.said({"A/a": ("failed", "")}, {"A/a": ("passed", "")}, [("A/a", "java.lang.IllegalStateException: x")])
        self.assertEqual((failed, flaky), (True, []))
        self.assertIn("CRASH phone: A/a", lines)

    def test_a_crash_fails_a_run_whose_tests_passed(self):
        self.assertTrue(self.said({"A/a": ("passed", "")}, crashes=[("A/a", "x")])[0])

    def test_skipped_is_no_pass(self):
        self.assertEqual(self.said({"A/a": ("skipped", "")})[1], ["SKIPPED phone: 0 passed, 1 skipped"])

    def test_a_skipped_test_says_why(self):
        found, _, _ = runs.instrumented([*status("A/a", 1), *status("A/a", -4, stack="org.junit.AssumptionViolatedException: not on a person's phone: b\n\tat c"), "INSTRUMENTATION_CODE: -1"])
        self.assertEqual(self.said(found)[1], ["SKIPPED phone: 0 passed, 1 skipped", "  skipped A/a: not on a person's phone: b"])

    def test_never_ran_fails(self):
        self.assertTrue(self.said({"A/a": ("not run", "")})[0])


class InstrumentCase(unittest.TestCase):
    def test_each_state(self):
        lines = [*status("A/ok", 1), *status("A/ok", 0), *status("A/bad", 1), *status("A/bad", -2, stack="java.lang.AssertionError: no"), "\tat x"]
        lines[-2], lines[-1] = "\tat x", lines[-2]      # a stack goes on over the next lines
        lines += [*status("A/off", 1), *status("A/off", -3), *status("A/assumed", 1), *status("A/assumed", -4), "INSTRUMENTATION_CODE: -1"]
        found, _, ended = runs.instrumented(lines)
        self.assertTrue(ended)
        self.assertEqual({test: state for test, (state, _) in found.items()}, {"A/ok": "passed", "A/bad": "failed", "A/off": "skipped", "A/assumed": "skipped"})
        self.assertEqual(found["A/bad"][1], "java.lang.AssertionError: no\n\tat x")

    def test_a_process_that_died(self):
        found, _, ended = runs.instrumented([*status("A/a", 1), "INSTRUMENTATION_RESULT: shortMsg=Process crashed.", "INSTRUMENTATION_CODE: 0"])
        self.assertFalse(ended)
        self.assertEqual(found["A/a"][0], "not run")

    def test_an_expected_crash_belongs_to_the_running_test(self):
        lines = [*status("A/a", 1), *status("A/a", 0), *status("A/b", 1), "INSTRUMENTATION_STATUS: plainExpectedCrash=needs a store", "INSTRUMENTATION_STATUS: plainExpectedProcess=x.y:z", "INSTRUMENTATION_STATUS_CODE: 2", *status("A/b", 0)]
        found, expected, _ = runs.instrumented(lines)
        self.assertEqual(expected, {"A/b": [("x.y:z", "needs a store")]})
        self.assertEqual(found["A/b"][0], "passed")


class CrashCase(unittest.TestCase):
    START = line("TestRunner", "started: aCase(com.plainbrowser.uitests.TabsTests)", "I")
    CRASH = [line("AndroidRuntime", "FATAL EXCEPTION: main"), line("AndroidRuntime", "Process: com.plainbrowser.dev, PID: 7"),
             line("AndroidRuntime", "java.lang.IllegalStateException: needs a store"), line("AndroidRuntime", "\tat com.plainbrowser.X.y(X.kt:1)")]

    def found(self, lines, expected=None):
        return runs.crashes("\n".join(lines), expected or {})

    def test_named_with_its_test(self):
        found = self.found(["--------- beginning of crash", self.START, *self.CRASH])
        self.assertEqual(found[0][0], "TabsTests/aCase")
        self.assertIn("needs a store", found[0][1])

    def test_an_expected_one_counts_only_for_its_test_process_and_text(self):
        for test, process, text, left in [("aCase", "com.plainbrowser.dev", "needs a store", 0), ("other", "com.plainbrowser.dev", "needs a store", 1),
                                          ("aCase", "com.plainbrowser.dev", "something else", 1), ("aCase", "com.plainbrowser", "needs a store", 1)]:
            self.assertEqual(len(self.found([self.START, *self.CRASH], {f"TabsTests/{test}": [(process, text)]})), left, (test, process, text))

    def test_an_expectation_takes_one_crash_away(self):
        wanted = ("com.plainbrowser.dev", "needs a store")
        self.assertEqual(len(self.found([self.START, *self.CRASH, *self.CRASH], {"TabsTests/aCase": [wanted]})), 1)
        self.assertEqual(self.found([self.START, *self.CRASH, *self.CRASH], {"TabsTests/aCase": [wanted, wanted]}), [])

    def test_another_apps_crash_is_not_ours(self):
        self.assertEqual(self.found([self.START, *[part.replace("com.plainbrowser.dev", "com.android.launcher") for part in self.CRASH]]), [])

    def test_two_crashes_are_two(self):
        self.assertEqual(len(self.found([self.START, *self.CRASH, *self.CRASH])), 2)

    def test_native_and_not_responding(self):
        self.assertEqual(len(self.found([line("DEBUG", "pid: 1, tid: 1, name: plain  >>> com.plainbrowser.dev <<<", "F")])), 1)
        self.assertEqual(len(self.found([line("ActivityManager", "ANR in com.plainbrowser.dev (com.plainbrowser.dev/.X)")])), 1)
        self.assertEqual(self.found([line("ActivityManager", "ANR in com.android.systemui")]), [])


class JvmCase(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        self.calls = []

    def leave(self, module, cases):
        folder = self.root / f"core/{module}/build/test-results/test"
        folder.mkdir(parents=True, exist_ok=True)
        inner = {"passed": "", "failed": '<failure message="no"/>', "skipped": "<skipped/>"}
        body = cases if isinstance(cases, str) else "<testsuite>" + "".join(
            f'<testcase classname="{name.split("/")[0]}" name="{name.split("/")[1]}">{inner[state]}</testcase>' for name, state in cases) + "</testsuite>"
        (folder / "TEST-A.xml").write_text(body)

    def run_jvm(self, *turns, modules=("http",)):
        """[turns]: what each Gradle call leaves for core:http (or for each module by name), its code and its log."""
        turns = list(turns)

        def gradle(args, log):
            self.calls.append(args)
            cases, code, text = turns.pop(0)
            for module, left in (cases if isinstance(cases, dict) else {"http": cases}).items():
                if left is not None:
                    self.leave(module, left)
            with open(log, "a") as file:
                file.write(text)
            return code

        return runs.jvm([f":core:{module}:test" for module in modules], self.root, gradle, self.root)

    FAILING = "* What went wrong:\nExecution failed for task ':core:http:test'.\n> There were failing tests. See the report at: file:///x\n\n* Try:\n> Run\n"
    COMPILE = "* What went wrong:\nExecution failed for task ':core:json:compileKotlin'.\n> Compilation error\n\n* Try:\n> Run\n"
    RED, GREEN = [("a.A/x()", "failed"), ("a.A/y()", "passed")], [("a.A/x()", "passed")]

    def test_a_green_run(self):
        self.assertEqual(self.run_jvm((self.GREEN, 0, "")).summary(), ["PASS JVM: 1 passed"])

    def test_a_failure_is_tried_alone(self):
        results = self.run_jvm((self.RED, 1, self.FAILING), (self.GREEN, 0, ""))
        self.assertEqual((results.failed, results.flaky), (False, ["a.A/x"]))
        self.assertEqual(self.calls[1], [":core:http:test", "--rerun", "--tests", "a.A.x"])

    def test_one_failed_case_of_a_parameterized_test_fails_it(self):
        failed = [("a.A/x(int)[1]", "passed"), ("a.A/x(int)[2]", "failed"), ("a.A/x(int)[3]", "passed")]
        self.assertTrue(self.run_jvm((failed, 1, self.FAILING), (failed, 1, self.FAILING)).failed)

    def test_a_compile_error_beside_a_failing_test_stays(self):
        results = self.run_jvm(({"http": self.RED}, 1, self.FAILING + "=" * 78 + "\n" + self.COMPILE), (self.GREEN, 0, ""), modules=("http", "json"))
        self.assertTrue(results.failed)
        self.assertIn("  Execution failed for task ':core:json:compileKotlin'.", results.lines)
        self.assertIn("  no result of :core:json:test", results.lines)

    def test_a_retry_that_gradle_calls_failed_is_no_pass(self):
        for alone in [(self.GREEN, 1, self.COMPILE), (self.GREEN, 1, ""), (None, 0, ""), ([], 0, ""), ("<testsuite", 0, "")]:
            results = self.run_jvm((self.RED, 1, self.FAILING), alone)
            self.assertEqual((results.failed, results.flaky), (True, []), alone)

    def test_each_task_needs_a_result_of_this_run(self):
        self.leave("json", self.GREEN)          # of an earlier job
        for left in ({}, {"json": []}, {"json": ""}, {"json": "<testsuite"}):
            self.assertTrue(self.run_jvm(({"http": self.GREEN, **left}, 0, ""), modules=("http", "json")).failed, left)

    def test_an_exit_code_is_believed(self):
        self.assertTrue(self.run_jvm((self.GREEN, 1, "")).failed)
        self.assertTrue(self.run_jvm((self.RED, 0, ""), (self.GREEN, 0, "")).failed)

    def test_a_dead_process_is_a_crash_and_not_tried_again(self):
        results = self.run_jvm(([("a.A/x()", "failed")], 1, "Process 'Gradle Test Executor 3' finished with non-zero exit value 134"))
        self.assertTrue(results.failed)
        self.assertIn("CRASH JVM: a test process died", results.lines)
        self.assertEqual(len(self.calls), 1)

    def test_a_build_that_failed_and_a_run_of_nothing_are_failures(self):
        self.assertTrue(self.run_jvm((None, 1, "* What went wrong:\nno\n")).failed)
        self.assertTrue(self.run_jvm((None, 0, "")).failed)


FAKE_ADB = r"""#!/usr/bin/env python3
# Stands in for adb: every call goes to calls.txt; "am instrument" takes the next turn of turns.json; the crash log is log.txt.
import json, os, sys, time
from pathlib import Path
from types import SimpleNamespace
here = Path(os.environ["FAKE"])
words = " ".join(sys.argv[3:])
with open(here / "calls.txt", "a") as file:
    file.write(words + "\n")
def status(test, code):
    print(f"INSTRUMENTATION_STATUS: class=com.plainbrowser.uitests.{test.split('/')[0]}\nINSTRUMENTATION_STATUS: test={test.split('/')[1]}\nINSTRUMENTATION_STATUS_CODE: {code}")
if words.startswith("install"):
    print("Success")
elif "am instrument" in words and "-e log" in words:
    for test in json.loads((here / "tests.json").read_text()):
        status(test, 1), status(test, 0)
    print("INSTRUMENTATION_CODE: -1")
    sys.exit(int(os.environ.get("LISTING", "0")))
elif "am instrument" in words:
    turns = json.loads((here / "turns.json").read_text())
    turn = turns.pop(0)
    (here / "turns.json").write_text(json.dumps(turns))
    time.sleep(turn.get("takes", 0))
    for test, code in turn["tests"]:
        status(test, 1)
        if code is not None:
            status(test, code)
    (here / "log.txt").write_text(turn.get("log", ""))
    print("INSTRUMENTATION_CODE: " + ("-1" if turn.get("ends", True) else "0"))
    sys.exit(turn.get("code", 0))
elif words.startswith("logcat") and "ActivityManager:E" in words:
    print((here / "system.txt").read_text() if (here / "system.txt").exists() else "", end="", flush=True)
    time.sleep(30)
elif "logcat -d" in words:
    print((here / "log.txt").read_text() if (here / "log.txt").exists() else "")
elif "date" in words:
    print("1.000000000")
elif "print-states" in words:
    # The form is what an emulator of Android 17 printed, a phone, whose one state is DEFAULT; the names are a fold's.
    more = "app_accessible=true, cancel_when_requester_not_on_top=false"
    print(f"Supported states: [\n  DeviceState{{identifier=0, name='CLOSED', {more}}},\n  DeviceState{{identifier=2, name='OPENED', {more}}},\n]")
elif "print-state" in words:
    print("2")
"""


class EmulatorCase(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.here = Path(folder.name)
        adb = self.here / "platform-tools/adb"
        adb.parent.mkdir()
        adb.write_text(FAKE_ADB)
        adb.chmod(0o755)
        before = dict(os.environ)
        self.addCleanup(lambda: (os.environ.clear(), os.environ.update(before)))
        os.environ.update(ANDROID_HOME=str(self.here), ANDROID_SERIAL="emulator-1", FAKE=str(self.here))

    def go(self, *turns, tests=("A/a", "A/b"), system="", **run):
        (self.here / "tests.json").write_text(json.dumps(tests))
        (self.here / "turns.json").write_text(json.dumps(turns))
        (self.here / "summary.txt").unlink(missing_ok=True)
        (self.here / "system.txt").write_text(system)
        with contextlib.redirect_stdout(io.StringIO()):
            code = runs.on_emulator({"install": [], "component": "x/y", "only": ["A"], **run}, self.here, "phone 37.2")
        return code, (self.here / "summary.txt").read_text().splitlines()

    def calls(self, word):
        return [line for line in (self.here / "calls.txt").read_text().splitlines() if word in line]

    def test_green(self):
        self.assertEqual(self.go({"tests": [["A/a", 0], ["A/b", 0]]}), (0, ["PASS phone 37.2: 2 passed"]))

    def test_a_failure_is_tried_alone(self):
        code, lines = self.go({"tests": [["A/a", -2], ["A/b", 0]]}, {"tests": [["A/a", 0]]})
        self.assertEqual((code, lines[1]), (0, "FLAKY phone 37.2: A/a (failed, then passed alone)"))
        self.assertIn("-e class 'com.plainbrowser.uitests.A#a'", self.calls("am instrument")[-1])
        self.assertEqual((self.here / "flaky.txt").read_text(), "phone 37.2 A/a\n")

    def test_the_tests_after_a_dead_test_process_still_run_and_the_run_fails(self):
        code, lines = self.go({"tests": [["A/a", None]], "ends": False}, {"tests": [["A/b", 0]]}, {"tests": [["A/a", 0]]})
        self.assertEqual(code, 1)
        self.assertIn("CRASH phone 37.2: the test process of x ended early", lines)
        self.assertEqual(lines[0], "FAIL phone 37.2: 2 passed")

    def test_a_crash_of_the_app_beside_passing_tests_fails_the_run(self):
        code, lines = self.go({"tests": [["A/a", 0], ["A/b", 0]], "log": "\n".join(CrashCase.CRASH)})
        self.assertEqual((code, lines[1]), (1, "CRASH phone 37.2: between the tests"))

    def test_a_retry_counts_only_when_all_of_it_went_well(self):
        first = {"tests": [["A/a", -2], ["A/b", 0]]}
        for alone in [{"tests": [["A/a", 0]], "ends": False}, {"tests": [["A/a", 0]], "code": 1}, {"tests": []}, {"tests": [["A/a", -3]]},
                      {"tests": [["A/a", 0]], "log": "\n".join(CrashCase.CRASH)}, {"tests": [["A/a", 0], ["B/x", None]]}]:
            code, lines = self.go(first, alone)
            self.assertEqual((code, [line for line in lines if line.startswith("FLAKY")]), (1, []), alone)

    def test_a_first_run_needs_its_exit_code_and_every_result(self):
        self.assertEqual(self.go({"tests": [["A/a", 0], ["A/b", 0]], "code": 1})[0], 1)
        self.assertEqual(self.go({"tests": [["A/a", 0]]}, {"tests": []}, {"tests": []})[0], 1)
        os.environ["LISTING"] = "1"
        self.assertEqual(self.go({"tests": [["A/a", 0], ["A/b", 0]]})[0], 1)

    def test_no_test_found_is_a_failure(self):
        self.assertEqual(self.go(tests=())[0], 1)

    def test_a_class_that_names_its_tests_only_as_it_runs_them(self):
        listed = ("A/a", "Suite/null")
        self.assertEqual(self.go({"tests": [["A/a", 0], ["B/x", 0], ["C/y", 0]]}, tests=listed), (0, ["PASS phone 37.2: 3 passed"]))
        self.assertEqual(self.go({"tests": [["A/a", 0]]}, {"tests": []}, tests=listed)[0], 1)      # it ran none
        code, lines = self.go({"tests": [["A/a", 0], ["B/x", -2]]}, {"tests": [["B/x", 0]]}, tests=listed)
        self.assertEqual((code, lines[1]), (0, "FLAKY phone 37.2: B/x (failed, then passed alone)"))
        self.assertIn("-e class 'com.plainbrowser.uitests.Suite'", self.calls("am instrument")[-1])

    def test_a_posture_is_set_by_its_name(self):
        self.addCleanup(setattr, runs, "POSTURE_LIMIT_S", runs.POSTURE_LIMIT_S)
        runs.POSTURE_LIMIT_S = 0.2
        self.assertEqual(self.go({"tests": [["A/a", 0]]}, tests=["A/a"], posture="open")[0], 0)
        self.assertEqual(self.calls("device_state state"), ["shell cmd device_state state 2"])
        self.assertEqual(self.go({"tests": [["A/a", 0]]}, tests=["A/a"], posture="closed")[0], 1)     # it stayed open

    def test_a_stuck_system_is_started_again_once_and_named(self):
        stuck = line("ActivityManager", "ANR in com.android.systemui") + "\n"
        code, lines = self.go({"tests": [["A/a", 0]], "takes": 2}, tests=["A/a"], system=stuck * 2)
        self.assertEqual((code, len(self.calls("am crash com.android.systemui"))), (0, 1))
        self.assertTrue(lines[-1].startswith("SYSTEM UI STUCK phone 37.2"))

    def test_an_anr_of_plain_does_not_start_the_system_again(self):
        self.go({"tests": [["A/a", 0]], "takes": 1}, tests=["A/a"], system=line("ActivityManager", "ANR in com.plainbrowser.dev") + "\n")
        self.assertEqual(self.calls("am crash"), [])


class InsideCase(unittest.TestCase):
    """One script of the tests inside the app."""

    def go(self, text):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        root = Path(folder.name)
        (root / "scripts/lib").mkdir(parents=True)
        shutil.copy(ROOT / "scripts/lib/limit.pl", root / "scripts/lib")
        (root / "scripts/a.sh").write_text(text)
        self.addCleanup(setattr, runs, "ROOT", runs.ROOT)
        runs.ROOT = root
        results = runs.Results("phone 35")
        runs.inside({"script": "scripts/a.sh", "words": ["app"]}, SimpleNamespace(out=root), "phone 35", root, results)
        return results

    def test_it_gets_its_folder_and_words(self):
        results = self.go('[[ -d $1 && $2 == app ]]\n')
        self.assertEqual((results.failed, results.passed), (False, {"a-app"}))
        # How long it takes is the computer's affair.
        self.assertRegex("\n".join(results.lines), r"\A  phone 35 a-app: \d+ s\Z")

    def test_red_twice_is_red_and_red_once_is_flaky(self):
        results = self.go("print 'FAILED the window'; exit 1\n")
        self.assertTrue(results.failed)
        self.assertIn("FAILED the window", "\n".join(results.lines))
        results = self.go("[[ -f $1/seen ]] && exit 0; touch $1/seen; exit 1\n")
        self.assertEqual((results.failed, results.flaky), (False, ["a-app"]))


class JobCase(unittest.TestCase):
    """The runs on emulators as one job: each must leave its summary and an exit code of 0."""

    def go(self, summary, code=0, built=0, plan=None):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        root = Path(folder.name)
        for apk in (root / "app/build/outputs/apk/devFull/debug", root / "uitests/build/outputs/apk/devFull/debug", root / "app/build/outputs/apk/androidTest/devFull/debug",
                    root / "engine/web-webview/build/outputs/apk/androidTest/debug"):
            apk.mkdir(parents=True)
            (apk / "x.apk").touch()
            (apk / "output-metadata.json").write_text('{"applicationId": "a.b"}')
        script = root / "scripts/avd-set.sh"
        script.parent.mkdir()
        script.write_text("#!/bin/sh\n" + code if isinstance(code, str) else "#!/bin/sh\n" + (f"printf '{summary}' > \"$7/summary.txt\"\n" if summary is not None else "") + f"exit {code}\n")
        script.chmod(0o755)
        for name, value in (("ROOT", root), ("run_gradle", lambda args, log: log.write_text("") and 0 or built)):
            self.addCleanup(setattr, runs, name, getattr(runs, name))
            setattr(runs, name, value)
        with contextlib.redirect_stdout(io.StringIO()):
            ended = runs.job(plan or {"jvm": [], "phone": [], "ui": [{"profiles": ["phone:37.2"], "only": ["A"], "skip": []}]}, root / "out")
        return ended, (root / "out/summary.txt").read_text()

    def test_a_run_needs_its_summary_and_its_exit_code(self):
        self.assertEqual(self.go("PASS phone 37.2: 1 passed\\n"), (0, "PASS phone 37.2: 1 passed\n"))
        self.assertEqual(self.go(None), (1, "FAIL phone 37.2: no result (exit 0)\n"))
        self.assertEqual(self.go(""), (1, "FAIL phone 37.2: no result (exit 0)\n"))
        self.assertEqual(self.go("PASS phone 37.2: 1 passed\\n", code=3)[0], 1)

    def test_the_tests_inside_the_app_get_a_run_of_their_own_with_every_apk(self):
        plan = {"jvm": [], "phone": [], "ui": [], "inside": [{"profile": "phone:35", "scripts": [{"script": "scripts/a.sh", "words": ["app"]}]}]}
        # --run <profile> python3 run_tests.py emulator <run.json> <folder> <label>
        code = 'grep -q scripts/a.sh "$6" && ls "$7/../inside" | tr "\\n" " " > "$7/summary.txt"; echo "$8" >> "$7/summary.txt"\n'
        self.assertEqual(self.go(None, plan=plan, code=code), (0, "app-test.apk app.apk uitests.apk web-webview.apk phone 35 inside the app 1\n"))

    def test_the_measurements_that_no_tier_runs_are_there(self):
        for module, classes in runs.MEASURES.items():
            for name in classes:
                self.assertTrue(list((ROOT / module.strip(":").replace(":", "/")).glob(f"src/androidTest/**/{name}.kt")), name)

    def test_nothing_runs_on_an_emulator_after_a_build_that_failed(self):
        self.assertEqual(self.go("PASS x\\n", built=1), (1, "FAIL the emulator tests' build: 0 passed\nFAIL: nothing ran on an emulator\n"))


class PhoneCase(unittest.TestCase):
    """check.sh --phone: a script's exit code is not believed alone."""
    WHY = "org.junit.AssumptionViolatedException: "

    def setUp(self):
        self.out = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.out)

    @staticmethod
    def log(*said):
        return "\n".join(line("TestRunner", text) for text in said)

    def test_each_state_is_read_from_androids_log(self):
        found = runs.told(self.log(
            "run started: 6 tests", "started: a(com.plain.A)", "finished: a(com.plain.A)", "started: b(com.plain.A)", "failed: b(com.plain.A)", "finished: b(com.plain.A)",
            "started: c(com.plain.A)", "assumption failed: c(com.plain.A)", "----- begin exception -----", self.WHY + "no page opens here", "finished: c(com.plain.A)",
            "started: d(com.plain.A)", "assumption failed: d(com.plain.A)", self.WHY + "got: <false>, expected: is <true>", "finished: d(com.plain.A)",
            "started: e(com.plain.A)", "started: a(com.plain.B)", "finished: a(com.plain.B)"))
        self.assertEqual(found, {"A/a": ("passed", ""), "A/b": ("failed", ""), "A/c": ("skipped", "no page opens here"), "A/d": ("skipped", ""), "A/e": ("not ended", ""), "B/a": ("passed", "")})

    def test_a_case_that_was_red_once_stays_red(self):
        self.assertEqual(runs.told(self.log("started: a(x.A)", "failed: a(x.A)", "finished: a(x.A)", "started: a(x.A)", "finished: a(x.A)")), {"A/a": ("failed", "")})

    def go(self, log, code=0, cases=("A/a",), wrong="why"):
        """One script that ends with [code] and calls [wrong] what failed, on a phone that says [log]."""
        kept, runs.script = runs.script, lambda *_: (code, wrong)
        self.addCleanup(setattr, runs, "script", kept)
        folder = self.out / "ticket-1"
        folder.mkdir()
        emulator = SimpleNamespace(out=folder, shell=lambda *words, **_: log if words[0] == "logcat" else "1.5\n")
        entry, results = {"script": "scripts/links-phone.sh", "words": [], "cases": list(cases)}, runs.Results("phone 35")
        runs.counted(entry, emulator, "phone 35", self.out, results)
        said = io.StringIO()
        with contextlib.redirect_stdout(said):
            end = runs.tally({"seconds": 270, "tickets": [{"profile": "phone:35", "scripts": [entry]}]}, self.out)
        self.assertEqual(bool(end), results.failed)
        return end, said.getvalue().strip()

    def test_green(self):
        self.assertEqual(self.go(self.log("started: a(x.A)", "finished: a(x.A)")), (0, "check: GREEN on the phones: links phone 35: 1 cases, 0 red, 0 skipped"))

    def test_a_case_that_did_not_run_is_red_though_the_script_is_content(self):
        self.assertEqual(self.go(self.log("started: a(x.A)", "finished: a(x.A)"), cases=("A/a", "A/b")), (1, "check: RED on the phones: links phone 35: 2 cases, 1 red, 0 skipped"))

    def test_a_skip_needs_a_reason(self):
        skip = ("started: a(x.A)", "assumption failed: a(x.A)")
        self.assertEqual(self.go(self.log(*skip, self.WHY + "no page opens here")), (0, "check: GREEN on the phones: links phone 35: 1 cases, 0 red, 1 skipped"))
        shutil.rmtree(self.out / "ticket-1")
        self.assertEqual(self.go(self.log(*skip)), (1, "check: RED on the phones: links phone 35: 1 cases, 1 red, 1 skipped"))

    def test_only_a_case_that_is_known_to_end_itself_may_stay_open(self):
        known, other = ("x.WindowThroughRecentsTest", "threeWindowsAreLeft"), ("x.A", "a")
        for (name, test), code, wrong, red in ((known, 0, "ok threeWindowsAreLeft", 0), (known, 1, "FAILED another", 0), (known, 1, "FAILED threeWindowsAreLeft", 1), (other, 0, "", 1)):
            _, said = self.go(self.log(f"started: {test}({name})"), cases=(f"{name[2:]}/{test}",), code=code, wrong=wrong)
            self.assertIn(f"1 cases, {red} red", said, (name, wrong))
            shutil.rmtree(self.out / "ticket-1")

    def test_a_script_that_fails_beside_its_tests_is_red(self):
        self.assertEqual(self.go(self.log("started: a(x.A)", "finished: a(x.A)"), code=1), (1, "check: RED on the phones: links phone 35: 1 cases, 0 red, 0 skipped, exit 1"))

    def test_a_job_without_disk_is_neither_red_nor_green(self):
        entry = lambda name: {"profile": "phone:37.2", "scripts": [{"script": f"scripts/{name}-phone.sh", "words": []}]}
        (self.out / "ticket-1").mkdir()
        (self.out / "ticket-1" / "no-disk").touch()
        for names, end, word in ((["links"], 3, "NOT RUN"), (["links", "pages"], 1, "RED")):
            said = io.StringIO()
            with contextlib.redirect_stdout(said):
                self.assertEqual(runs.tally({"seconds": 270, "tickets": [entry(name) for name in names]}, self.out), end)
            self.assertIn(f"check: {word} on the phones: links phone 37.2: not started: disk", said.getvalue())

    def test_a_fold_and_a_phone_of_one_android_do_not_hide_each_other(self):
        profiles = ("fold:37.2", "phone:37.2")
        for red in profiles:
            for number, profile in enumerate(profiles, 1):
                kept, runs.script = runs.script, lambda *_: (0, "")
                self.addCleanup(setattr, runs, "script", kept)
                folder = self.out / f"ticket-{number}"
                folder.mkdir()
                log = self.log("started: a(x.A)", f"{'failed' if profile == red else 'finished'}: a(x.A)")
                emulator = SimpleNamespace(out=folder, shell=lambda *words, **_: log if words[0] == "logcat" else "1.5\n")
                label = profile.replace(":", " ")
                runs.counted({"script": "scripts/folds-emulator.sh", "words": [], "cases": ["A/a"]}, emulator, label, self.out, runs.Results(label))
            said = io.StringIO()
            with contextlib.redirect_stdout(said):
                self.assertEqual(runs.tally({"seconds": 270, "tickets": [{"profile": profile, "scripts": [{"script": "scripts/folds-emulator.sh", "words": []}]} for profile in profiles]}, self.out), 1)
            self.assertIn(f"folds {red.replace(':', ' ')}: 1 cases, 1 red", said.getvalue())
            self.assertEqual(said.getvalue().count("1 red"), 1)
            for number in (1, 2):
                shutil.rmtree(self.out / f"ticket-{number}")

    def test_two_rows_of_one_script_do_not_hide_each_other(self):
        rows = [{"script": "scripts/pages-phone.sh", "words": [word], "cases": ["A/a"]} for word in ("pages", "sheets")]
        kept, runs.script = runs.script, lambda *_: (0, "")
        self.addCleanup(setattr, runs, "script", kept)
        folder = self.out / "ticket-1"
        folder.mkdir()
        for row, end in zip(rows, ("failed", "finished")):
            log = self.log("started: a(x.A)", f"{end}: a(x.A)")
            runs.counted(row, SimpleNamespace(out=folder, shell=lambda *words, **_: log if words[0] == "logcat" else "1.5\n"), "phone 37.2", self.out, runs.Results("phone 37.2"))
        said = io.StringIO()
        with contextlib.redirect_stdout(said):
            self.assertEqual(runs.tally({"seconds": 270, "tickets": [{"profile": "phone:37.2", "scripts": rows}]}, self.out), 1)
        self.assertIn("pages pages phone 37.2: 1 cases, 1 red, 0 skipped; pages sheets phone 37.2: 1 cases, 0 red", said.getvalue())

    def test_a_job_that_has_grown_past_its_emulator_is_named(self):
        rows = [{"script": f"scripts/{name}-phone.sh", "words": []} for name in ("links", "bar")]
        (self.out / "ticket-1").mkdir()
        for seconds, is_named in ((70, False), (71, True)):
            lines = [{"name": f"{name} phone 35", "cases": 1, "red": 0, "skipped": 0, "exit": 0, "took": took} for name, took in (("links", 200), ("bar", seconds))]
            (self.out / "ticket-1" / "cases.jsonl").write_text("\n".join(map(json.dumps, lines)))
            said = io.StringIO()
            with contextlib.redirect_stdout(said):
                self.assertEqual(runs.tally({"seconds": 270, "tickets": [{"profile": "phone:35", "scripts": rows}]}, self.out), 0)
            self.assertEqual("check: TOO LONG, job 1: links phone 35 200 s, bar phone 35 71 s, and 270 s" in said.getvalue(), is_named)

    def test_a_script_that_no_job_told_of_is_red(self):
        said = io.StringIO()
        with contextlib.redirect_stdout(said):
            end = runs.tally({"seconds": 270, "tickets": [{"profile": "phone:37.2", "scripts": [{"script": "scripts/links-phone.sh", "words": []}]}]}, self.out)
        self.assertEqual((end, said.getvalue().strip()), (1, "check: RED on the phones: links phone 37.2: did not run"))


if __name__ == "__main__":
    unittest.main()
