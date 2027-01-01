#!/usr/bin/env python3
"""Runs what select_tests.py chose, on the test Mac, inside one job of the queue (scripts/check.sh starts it).

    run_tests.py job <plan.json> <out>               the build, the JVM tests, then every emulator run, whatever fails
    run_tests.py emulator <run.json> <out> <label>   one run beside a started emulator (scripts/avd-set.sh --run)

One rule for every run, the first and each retry: green needs a normal end, an exit code of 0 and a result for every test that was asked
for. Anything else is red and says why. Every failure gets one more try, alone: a pass there, by the same rule, is FLAKY and is reported.
A crash is never flaky, and a skipped test never counts as passed. <out> gets summary.txt, flaky.txt and the logs.
"""
import json
import os
import re
import shutil
import subprocess
import sys
import threading
import time
import xml.etree.ElementTree as ET
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
GRADLE = ["./gradlew", "--no-daemon", "--console=plain", "--continue"]
BUILD, MEASURED = "DevFullDebug", "DevBrowserBenchmark"
TEST_LIMIT_MS = 180_000                 # one test
POSTURE_LIMIT_S = 10
ENGINE = ":engine:web-webview"           # its test app runs the engine contract
LONGEST = ":ui:shell"                    # half of the cases of all modules on an emulator
INSIDE_LIMIT_MIN = 6                    # one script of the tests inside the app
IDLE_LIMIT_S = 300                      # no line from the emulator for that long
OURS = re.compile(r"com\.plainbrowser(\.\w+)*")
# What a test sends along for each crash that it wants: a part of what the crash says, and the process (IsolatedApp.startThatEnds).
EXPECTED, EXPECTED_IN = "plainExpectedCrash", "plainExpectedProcess"


class Results:
    """What a run says of each test, from its first try and from the one after it."""

    def __init__(self, label):
        self.label, self.passed, self.skipped, self.lines, self.flaky = label, set(), set(), [], []
        self.failed = False

    def fail(self, line, detail=""):
        self.failed = True
        self.lines.append(line)
        self.lines += ["  " + part[:300] for part in detail.strip().splitlines()[:6]]

    def add(self, first, again, crashes=()):
        """[first] and [again]: {test: (state, detail)}, the state passed, failed, skipped or not run. [crashes]: [(test or None, what)]"""
        crashed = {test for test, _ in crashes if test}
        for test, (state, detail) in sorted(first.items()):
            if state == "passed":
                self.passed.add(test)
            elif state == "skipped":
                self.skipped.add(test)
                if detail:              # a run that is green because it skipped has to say so
                    self.lines.append(f"  skipped {test}: {detail.strip().splitlines()[0].split('AssumptionViolatedException: ')[-1][:200]}")
            elif test in crashed:
                pass                    # said below, and never flaky
            elif again.get(test, ("not run", ""))[0] == "passed":
                self.flaky.append(test)
                self.lines.append(f"FLAKY {self.label}: {test} ({state}, then passed alone)")
                self.lines += ["  " + part[:300] for part in detail.strip().splitlines()[:2]]
            else:
                then, why = again.get(test, ("not run", ""))
                self.fail(f"FAIL {self.label}: {test} ({state}, then {then})", detail if why in ("", detail) else detail + "\nalone: " + why)
        for test, what in crashes:
            self.fail(f"CRASH {self.label}: {test or 'between the tests'}", what)

    def summary(self):
        ran = len(self.passed) + len(self.flaky)
        word = "FAIL" if self.failed else "PASS" if ran else "SKIPPED"
        more = f", {len(self.skipped)} skipped" if self.skipped else ""
        return [f"{word} {self.label}: {ran} passed{more}"] + self.lines


# The JVM

def junit(folders):
    """{Class/test: (state, detail)} of the XML files that Gradle leaves. The cases of a parameterized test count as one."""
    found = {}
    for file in sorted(path for folder in folders for path in Path(folder).glob("*.xml")):
        for case in ET.parse(file).getroot().iter("testcase"):
            name = re.split(r"[(\[]", case.get("name"))[0]
            test = f"{case.get('classname')}/{name}"
            wrong = [part for part in case if part.tag in ("failure", "error")]
            state = "failed" if wrong else "skipped" if case.find("skipped") is not None else "passed"
            before = found.get(test)
            if before is None or before[0] == "skipped" or state == "failed" and before[0] == "passed":
                found[test] = (state, (wrong[0].get("message") or wrong[0].text or "") if wrong else "")
    return found


JVM_CRASH = re.compile(r"Process 'Gradle Test Executor \d+' finished with non-zero exit value|A fatal error has been detected by the Java Runtime|OutOfMemoryError")


def results_folder(task):
    module, name = task.rsplit(":", 1)
    return module.strip(":").replace(":", "/") + "/build/test-results/" + name


def run_gradle(args, log):
    with open(log, "ab") as file:
        return subprocess.run([*GRADLE, *args], cwd=ROOT, stdout=file, stderr=subprocess.STDOUT).returncode


def went_wrong(text):
    """What Gradle says of each task that failed: with --continue there may be several."""
    return [block.strip() for block in re.findall(r"^\* What went wrong:\n(.*?)(?=^\* |^={20}|\Z)", text, re.M | re.S)]


def gradle_tests(args, tasks, log, gradle, root):
    """One Gradle call: ({task: {Class/test: (state, detail)}}, [what is wrong with it besides failed tests], its output)."""
    for task in tasks:                  # a task that never ran must not leave the results of an earlier job
        shutil.rmtree(root / results_folder(task), ignore_errors=True)
    before = log.stat().st_size if log.is_file() else 0
    code = gradle(args, log)
    text = log.read_bytes()[before:].decode(errors="replace") if log.is_file() else ""
    found, wrong = {}, []
    for task in tasks:
        try:
            found[task] = junit([root / results_folder(task)])
        except ET.ParseError as error:
            found[task] = {}
            wrong.append(f"the results of {task} cannot be read: {error}")
        else:
            if not found[task]:
                wrong.append(f"no result of {task}")
    failing = {f"Execution failed for task '{task}'." for task, tests in found.items() if any(state == "failed" for state, _ in tests.values())}
    said = went_wrong(text)
    wrong += [block for block in said if not (block.split("\n")[0] in failing and "There were failing tests" in block)]
    if code and not said:
        wrong.append(f"Gradle ended with {code} and does not say why: " + text[-1000:])
    if not code and failing:
        wrong.append("Gradle ended with 0 beside failed tests")
    return found, wrong, text


def jvm(tasks, out, gradle=run_gradle, root=ROOT):
    results = Results("JVM")
    found, wrong, text = gradle_tests(tasks, tasks, out / "jvm.log", gradle, root)
    first = {test: value for tests in found.values() for test, value in tests.items()}
    dead, again = JVM_CRASH.search(text), {}
    if dead:
        results.fail("CRASH JVM: a test process died", dead.group(0))
    for reason in wrong:
        results.fail("FAIL JVM: the build failed", reason)
    if not dead:
        for task, tests in found.items():
            for test in [test for test, (state, _) in tests.items() if state == "failed"]:
                alone, reasons, _ = gradle_tests([task, "--rerun", "--tests", test.replace("/", ".")], [task], out / "jvm-again.log", gradle, root)
                again[test] = clean(alone[task], test, reasons)
    results.add(first, again)
    return results


def clean(found, test, reasons):
    """What a retry says of [test]: passed only when nothing at all went wrong in it."""
    if reasons:
        return "failed", "\n".join(reasons)
    others = [name for name, (state, _) in found.items() if state not in ("passed", "skipped")]
    return ("failed", f"{others[0]} failed beside it") if others and test not in others else found.get(test, ("not run", ""))


# The emulator

def instrumented(lines):
    """Reads `am instrument -r`: ({Class/test: (state, detail)}, {test: [(process, text) of a crash it expected]}, whether it reached its end)."""
    found, expected, values, key, ended = {}, {}, {}, None, False
    for line in lines:
        line = line.rstrip("\n")
        status = re.match(r"INSTRUMENTATION_STATUS: (\w+)=(.*)", line)
        code = re.match(r"INSTRUMENTATION_STATUS_CODE: (-?\d+)", line)
        if status:
            key = status.group(1)
            values[key] = status.group(2)
        elif code:
            test = f"{values.get('class', '').rsplit('.', 1)[-1]}/{values.get('test', '')}"
            number = int(code.group(1))
            if EXPECTED in values:
                expected.setdefault(running(found), []).append((values.get(EXPECTED_IN, ""), values[EXPECTED]))
            elif number == 1:
                found[test] = ("not run", "it started and never ended")
            elif number in (0, -1, -2, -3, -4):
                state = {0: "passed", -3: "skipped", -4: "skipped"}.get(number, "failed")
                found[test] = (state, values.get("stack", "") if state != "passed" else "")
            values, key = {}, None
        elif line.startswith("INSTRUMENTATION_CODE: -1"):
            ended, key = True, None
        elif line.startswith("INSTRUMENTATION_"):
            key = None
        elif key:
            values[key] += "\n" + line
    return found, expected, ended


def running(found):
    return next((test for test, (state, _) in reversed(found.items()) if state == "not run"), None)


HEAD = re.compile(r"^\s*(\d+\.\d+)\s+\d+\s+\d+ ([A-Z]) ([^:]*?)\s*: ?(.*)$")


def crashes(log, expected):
    """The crashes of Plain in `logcat -b main,crash,system -v epoch`, as [(test, what)], without those that their test expected. Each expectation
    takes one crash away, of that process and with that text."""
    test, open_, found = None, None, []
    left = {name: list(values) for name, values in expected.items()}

    def close():
        nonlocal open_
        if open_ and open_["ours"]:
            what = "\n".join(open_["lines"])
            wanted = left.get(open_["test"], [])
            fits = next((value for value in wanted if value[1] in what and f"Process: {value[0]}," in what), None)
            if fits:
                wanted.remove(fits)
            else:
                found.append((open_["test"], what))
        open_ = None

    for line in log.splitlines():
        parts = HEAD.match(line)
        if not parts:
            continue
        _, level, tag, text = parts.groups()
        if tag == "TestRunner":
            began = re.match(r"started: (\w+)(?:\[.*\])?\(([\w.$]+)\)", text)
            if began:
                close()
                test = f"{began.group(2).rsplit('.', 1)[-1]}/{began.group(1)}"
        elif tag == "AndroidRuntime" and level == "E":
            if text.startswith("FATAL EXCEPTION"):
                close()
                open_ = {"test": test, "lines": [], "ours": False}
            elif open_:
                open_["lines"].append(text)
                open_["ours"] |= text.startswith("Process: ") and bool(OURS.match(text[9:]))
        elif tag == "DEBUG" and ">>>" in text:
            close()
            open_ = {"test": test, "lines": ["native: " + text], "ours": bool(re.search(r">>> " + OURS.pattern, text))}
        elif tag == "ActivityManager" and re.match(r"ANR in " + OURS.pattern, text):
            close()
            open_ = {"test": test, "lines": ["not responding: " + text], "ours": True}
            close()
    close()
    return found


class Emulator:
    def __init__(self, out):
        self.adb = [str(Path(os.environ["ANDROID_HOME"]) / "platform-tools/adb"), "-s", os.environ["ANDROID_SERIAL"]]
        self.out, self.stuck = out, []

    def shell(self, *words, limit=60):
        return subprocess.run([*self.adb, "shell", *words], capture_output=True, text=True, timeout=limit, errors="replace").stdout

    def install(self, apk):
        done = subprocess.run([*self.adb, "install", "-r", "-t", str(apk)], capture_output=True, text=True, timeout=180)
        if "Success" not in done.stdout:
            raise RuntimeError(f"{apk.name} was not installed: {done.stdout.strip()} {done.stderr.strip()}")

    def posture(self, wanted):
        """A fold opened or closed, by the names Android gives its states."""
        name = {"open": "OPENED", "closed": "CLOSED"}[wanted]
        states = self.shell("cmd", "device_state", "print-states")
        state = re.search(r"identifier=(\d+), name='" + name + "'", states)
        if not state:
            raise RuntimeError(f"this emulator has no state {name}: {states.strip()}")
        self.shell("cmd", "device_state", "state", state.group(1))
        if not poll(lambda: self.shell("cmd", "device_state", "print-state").strip() == state.group(1), POSTURE_LIMIT_S):
            said = [self.shell("cmd", "device_state", word).strip() for word in ("print-state", "state")]
            raise RuntimeError(f"the emulator did not become {name} ({state.group(1)}): " + "; ".join(said))

    def watch_system(self, end):
        """Android's own bars can stop answering; every later step then waits for them. They are started again once, and the summary names it."""
        reader = subprocess.Popen([*self.adb, "logcat", "-b", "system,main", "-v", "epoch", "-T", "1", "-s", "ActivityManager:E"], stdout=subprocess.PIPE, text=True, errors="replace")
        threading.Thread(target=lambda: (end.wait(), reader.kill()), daemon=True).start()
        for line in reader.stdout:
            if "ANR in com.android.systemui" in line:
                self.stuck.append(line.strip())
                if len(self.stuck) == 1:
                    self.shell("am", "crash", "com.android.systemui")
        reader.stdout.close()
        reader.wait()

    def instrument(self, component, arguments, log):
        """One `am instrument`, ended when the emulator says nothing for IDLE_LIMIT_S: its lines and its exit code."""
        words = [f"-e {name} {quoted(value)}" for name, value in arguments.items()]
        run = subprocess.Popen([*self.adb, "shell", f"am instrument -w -r --no-hidden-api-checks {' '.join(words)} {component}"], stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, errors="replace")
        last = [time.monotonic()]
        lines = []

        def guard():
            while run.poll() is None:
                if time.monotonic() - last[0] > IDLE_LIMIT_S:
                    lines.append(f"no line for {IDLE_LIMIT_S} s: ended\n")
                    run.kill()
                time.sleep(1)

        threading.Thread(target=guard, daemon=True).start()
        with open(log, "a", encoding="utf-8") as file:
            for line in run.stdout:
                last[0] = time.monotonic()
                lines.append(line)
                file.write(line)
        run.stdout.close()
        return lines, run.wait()

    def tests(self, component, arguments, log):
        """One run of tests: ({Class/test: (state, detail)}, [crashes that nobody expected], what is wrong with the run itself or None)."""
        began = float(self.shell("date", "+%s.%N").strip())
        lines, code = self.instrument(component, arguments, log)
        found, expected, ended = instrumented(lines)
        died = crashes(self.shell("logcat", "-d", "-b", "main,crash,system", "-v", "epoch", "-T", f"{began:.3f}", limit=120), expected)
        return found, died, None if ended and not code else f"it ended early, with exit code {code}: " + "".join(lines[-3:]).strip()


def poll(look, limit):
    end = time.monotonic() + limit
    while time.monotonic() < end:
        if look():
            return True
        time.sleep(0.5)
    return False


def quoted(value):
    return "'" + str(value).replace("'", "'\\''") + "'"


def names(ids, package):
    """Class or Class/test, as AndroidJUnitRunner takes it."""
    return ",".join(package + "." + entry.replace("/", "#") for entry in ids)


def suite(emulator, component, arguments, label, results, attempts=2):
    """Lists the tests, runs them, runs what is left when the test process died, and tries each failure alone."""
    out = emulator.out
    log = out / f"{re.sub(r'[^A-Za-z0-9.-]+', '-', label)}.log"
    package = component.split("/")[0]
    asked, _, wrong = emulator.tests(component, {**arguments, "log": "true"}, out / "listed.log")
    if wrong or not asked:
        results.fail(f"FAIL {label}: no test was found" if asked == {} else f"FAIL {label}: the tests could not be listed", wrong or "")
        return
    # A class with a runner of its own (JupiterRunner) is listed as one test without a name, and names its tests only as it runs them.
    whole = [test for test in asked if test.endswith("/null")]
    asked = [test for test in asked if test not in whole]
    alone = {name: value for name, value in arguments.items() if name not in ("class", "notClass", "package")}

    def chosen(tests):
        return {**alone, "class": full(tests, emulator, component, arguments), "timeout_msec": TEST_LIMIT_MS}

    def missing():
        return [test for test in asked if test not in first] + (whole if set(first) <= set(asked) else [])

    first, died = {}, []
    for attempt in range(attempts):
        found, dead, wrong = emulator.tests(component, chosen(missing()) if attempt else {**arguments, "timeout_msec": TEST_LIMIT_MS}, log)
        first.update(found)
        died += dead
        if wrong:
            results.fail(f"CRASH {label}: the test process of {package} ended early", f"{running(found) or 'between the tests'}: {wrong}")
        if not wrong or not missing():
            break
    for test in missing():
        first[test] = ("not run", "")
    gone = {test for test, _ in died}
    again = {}
    for test in [test for test, (state, _) in first.items() if state in ("failed", "not run") and test not in gone and (test in asked or whole)]:
        found, dead, wrong = emulator.tests(component, chosen([test] if test in asked else whole), out / "again.log")
        died += dead
        again[test] = clean(found, test, [wrong] if wrong else [what for _, what in dead])
    results.add(first, again, died)


def full(tests, emulator, component, arguments):
    """The tests with their packages, which the listing names."""
    packages = {}
    for line in (emulator.out / "listed.log").read_text(encoding="utf-8").splitlines():
        found = re.match(r"INSTRUMENTATION_STATUS: class=([\w.]+)\.(\w+)$", line)
        if found:
            packages[found.group(2)] = found.group(1)
    return ",".join(f"{packages[test.split('/')[0]]}.{test.removesuffix('/null').replace('/', '#')}" for test in tests)


# The emulator stands at 420, the commonest density. A bar whose parts fall between two pixels has to be right at another one too.
AT_ANOTHER_DENSITY = {":ui:shell": (360, "com.plainbrowser.ui.shell.PhoneBarViewTest")}
# Measurements and records of the module's test app: they take minutes, and their numbers count on a phone in the hand alone. Somebody runs them by name.
MEASURES = {ENGINE: ["WebViewCosts", "WebViewBackCosts", "WebViewClosedTabs"]}


def at_another_density(module, emulator, label, out):
    density, tests = AT_ANOTHER_DENSITY[module["name"]]
    results = Results(f"{label} {module['name']} at density {density}")
    emulator.shell("wm", "density", str(density))
    try:
        suite(emulator, module["component"], {"class": tests}, results.label, results)
    finally:
        emulator.shell("wm", "density", "reset")
    write(out, results)
    return results.failed


def on_emulator(run, out, label):
    emulator = Emulator(out)
    emulator.shell("logcat", "-G", "16M")
    # A dialog "Plain has stopped" would lie over the next test's screen.
    emulator.shell("settings", "put", "global", "hide_error_dialogs", "1")
    end = threading.Event()
    watcher = threading.Thread(target=emulator.watch_system, args=(end,), daemon=True)
    watcher.start()
    results = Results(label)
    try:
        if run.get("posture"):
            emulator.posture(run["posture"])
        for apk in run["install"]:
            emulator.install(ROOT / apk)
        for module in run.get("modules", ()):
            emulator.install(ROOT / module["apk"])
            measures = names(MEASURES.get(module["name"], ()), module["component"].split(".test/")[0])
            suite(emulator, module["component"], {"notClass": measures} if measures else {}, f"{label} {module['name']}", results)
            if module["name"] in AT_ANOTHER_DENSITY:
                results.failed |= at_another_density(module, emulator, label, out)
        for entry in run.get("scripts", ()):
            (counted if "cases" in entry else inside)(entry, emulator, label, ROOT / run["apks"], results)
        if run.get("only"):
            arguments = {"annotation" if run.get("measured") else "notAnnotation": "com.plainbrowser.uitests.Measured", "class": names(run["only"], "com.plainbrowser.uitests")}
            if run.get("skip"):
                arguments["notClass"] = names(run["skip"], "com.plainbrowser.uitests")
            if run.get("slow"):
                arguments["PLAIN_SLOW_TESTS"] = "1"
            if run.get("dropActivities"):
                arguments["plainDropActivities"] = "true"
            suite(emulator, run["component"], arguments, label, results)
    except (RuntimeError, OSError, subprocess.SubprocessError, ValueError) as error:
        results.fail(f"FAIL {label}: the run broke off", f"{type(error).__name__}: {error}")
    finally:
        end.set()
        watcher.join(10)
    if emulator.stuck:
        results.lines.append(f"SYSTEM UI STUCK {label}: Android's own bars stopped answering {len(emulator.stuck)} times, not Plain; started again once")
    write(out, results)
    return 1 if results.failed else 0


def write(out, results):
    with open(out / "summary.txt", "a", encoding="utf-8") as file:
        file.write("\n".join(results.summary()) + "\n")
    if results.flaky:
        with open(out / "flaky.txt", "a", encoding="utf-8") as file:
            file.writelines(f"{results.label} {test}\n" for test in results.flaky)
    print("\n".join(results.summary()), flush=True)


def script(entry, emulator, label, apks, results, name):
    """One run of a script: (its exit code, the lines that say what was wrong)."""
    began, log = time.monotonic(), emulator.out / f"{name}.log"
    with open(log, "w", encoding="utf-8") as file:
        code = subprocess.run(["perl", "scripts/lib/limit.pl", str(INSIDE_LIMIT_MIN), "zsh", entry["script"], str(apks), *entry["words"]], cwd=ROOT, stdout=file, stderr=subprocess.STDOUT).returncode
    said = log.read_text(encoding="utf-8", errors="replace")
    results.lines.append(f"  {label} {name}: {time.monotonic() - began:.0f} s")
    return code, "\n".join(line for line in said.splitlines() if re.search(r"FAILED|refused|NOT |Caused by|limit:", line)) or said[-600:]


def inside(entry, emulator, label, apks, results):
    """One row of uitests/plans/app-phone.tsv. Its script installs, judges and removes by itself; a failure gets one more try, whole."""
    # One script may have several rows.
    name = re.sub(r"[^\w.-]+", "-", " ".join([Path(entry["script"]).stem, *entry["words"]]))

    def go(turn):
        code, wrong = script(entry, emulator, label, apks, results, name + turn)
        return {name: ("passed", "") if code == 0 else ("failed", f"exit {code}\n{wrong}")}

    first = go("")
    results.add(first, go(" again") if first[name][0] != "passed" else {})


# These end their own process as their last act, so the test runner never says that they finished. Their script knows by what they noted, and names one that failed.
ENDS_ITSELF = {"WindowThroughRecentsTest/threeWindowsAreLeft"}
CASE = re.compile(r"TestRunner: (started|finished|failed|assumption failed|ignored): (\w+)\(([\w.$]+)\)")


def told(log):
    """{Class/test: (state, reason)} of every test that ran on the phone, in whatever process and by whatever script: the test runner's own lines in Android's log."""
    found, asked = {}, None
    for line in log.splitlines():
        case = CASE.search(line)
        if case:
            word, test, name = case.groups()
            key = f"{name.rsplit('.', 1)[-1]}/{test}"
            state = found.get(key, ("", ""))[0]
            if word == "failed":
                found[key] = ("failed", "")
            elif word == "started" and state != "failed":
                found[key] = ("not ended", "")
            elif word in ("assumption failed", "ignored") and state != "failed":
                found[key], asked = ("skipped", ""), key
            elif word == "finished" and state == "not ended":
                found[key] = ("passed", "")
        elif asked and "AssumptionViolatedException: " in line:
            said = line.split("AssumptionViolatedException: ", 1)[1].strip()
            # What JUnit says by itself is no reason: only what it saw.
            found[asked], asked = ("skipped", "" if said.startswith("got: ") else said), None
    return found


def named(entry, label):
    """A script with its words and its emulator, the form too: a fold and a phone can have the same Android, and one script several rows."""
    return " ".join([Path(entry["script"]).stem.removesuffix("-phone").removesuffix("-emulator"), *entry["words"], label])


def counted(entry, emulator, label, apks, results):
    """A script of `check.sh --phone`: once, and what it says counts as little as its exit code alone. Every one of its cases has to be among those that the phone ran."""
    name = named(entry, label)
    since, began = float(emulator.shell("date", "+%s.%N").strip()), time.monotonic()
    code, wrong = script(entry, emulator, label, apks, results, name.replace(" ", "-"))
    took = round(time.monotonic() - began)
    cases = told(emulator.shell("logcat", "-d", "-b", "main", "-v", "epoch", "-T", f"{since:.3f}", "-s", "TestRunner", limit=120))
    cases |= {test: ("passed", "") for test in ENDS_ITSELF if cases.get(test, ("", ""))[0] == "not ended" and (code == 0 or test.split("/")[1] not in wrong)}
    red = [f"{test} ({state})" for test, (state, _) in cases.items() if state in ("failed", "not ended")]
    red += [f"{test} (skipped without a reason)" for test, (state, why) in cases.items() if state == "skipped" and not why]
    red += [f"{test} (did not run)" for test in entry["cases"] if test not in cases]
    skipped = {test: why for test, (state, why) in cases.items() if state == "skipped"}
    for test in red:
        results.fail(f"FAIL {name}: {test}")
    if code:
        results.fail(f"FAIL {name}: exit {code}", wrong)
    results.lines += [f"  skipped {test}: {why[:200]}" for test, why in skipped.items() if why]
    results.passed |= {f"{name} {test}" for test, (state, _) in cases.items() if state == "passed"}
    results.skipped |= {f"{name} {test}" for test in skipped}
    with open(emulator.out / "cases.jsonl", "a", encoding="utf-8") as file:
        file.write(json.dumps({"name": name, "cases": len(set(cases) | set(entry["cases"])), "red": len(red), "skipped": len(skipped), "exit": code, "took": took}) + "\n")


def tally(plan, out):
    """The end of `check.sh --phone`: one line of every script and phone. One that no ticket told of did not run, and that is red.
    Unless its job found the disk too full each time: that says nothing of the app, and is neither red nor green."""
    rows = {}
    for file in sorted(out.glob("ticket-*/cases.jsonl")):
        rows |= {row["name"]: row for row in map(json.loads, file.read_text(encoding="utf-8").splitlines())}
    said, bad, refused = [], 0, 0
    for number, ticket in enumerate(plan["tickets"], 1):
        took = []
        for entry in ticket["scripts"]:
            name = named(entry, ticket["profile"].replace(":", " "))
            row = rows.get(name)
            took.append((name, row["took"] if row else 0))
            if row is None and (out / f"ticket-{number}" / "no-disk").exists():
                refused += 1
                said.append(f"{name}: not started: disk")
                continue
            is_red = row is None or row["red"] or row["exit"]
            bad += bool(is_red)
            said.append(f"{name}: did not run" if row is None else f"{name}: {row['cases']} cases, {row['red']} red, {row['skipped']} skipped" + (f", exit {row['exit']}" if row["exit"] else ""))
        # The plan goes by the seconds that somebody wrote down once.
        if sum(seconds for _, seconds in took) > plan["seconds"]:
            print(f"check: TOO LONG, job {number}: {', '.join(f'{name} {seconds} s' for name, seconds in took)}, and {plan['seconds']} s is what one emulator has: write these into uitests/plans/app-phone.tsv, and split a script that is longer alone")
    print(f"check: {'RED' if bad else 'NOT RUN' if refused else 'GREEN'} on the phones: " + "; ".join(said))
    return 1 if bad else 3 if refused else 0


def kit(folder):
    """The apps that the scripts of app-phone.tsv install, built and laid into [folder]."""
    folder.mkdir(parents=True)
    log = folder / "build.log"
    if run_gradle([*app_tasks(BUILD), f":app:assemble{BUILD}AndroidTest"], log):
        print("\n".join(went_wrong(log.read_text(errors="replace"))))
        return 1
    lay(folder)
    return 0


def lay(folder, *more):
    for name, place in (("app", apk_folder("app", BUILD)), ("app-test", "app/build/outputs/apk/androidTest/devFull/debug"), ("uitests", apk_folder("uitests", BUILD)), *more):
        shutil.copy(ROOT / only_apk(place), folder / f"{name}.apk")


def app_tasks(build):
    return [f":app:assemble{build}", f":uitests:assemble{build}"]


def apk_folder(module, build):
    flavor, kind = re.fullmatch(r"(Dev\w+?)(Debug|Benchmark)", build).groups()
    return f"{module}/build/outputs/apk/{flavor[0].lower()}{flavor[1:]}/{kind.lower()}"


def only_apk(folder):
    apks = sorted((ROOT / folder).glob("*.apk"))
    if len(apks) != 1:
        raise RuntimeError(f"{folder} holds {len(apks)} APKs, one expected")
    return apks[0].relative_to(ROOT).as_posix()


def built_module(task):
    """:core:http:connectedDebugAndroidTest -> the APK that the build left, and how `am instrument` calls it."""
    module = task.rsplit(":", 1)[0]
    apk = only_apk(module.strip(":").replace(":", "/") + "/build/outputs/apk/androidTest/debug")
    return {"name": module, "apk": apk, "component": identifier(apk) + "/androidx.test.runner.AndroidJUnitRunner"}


def identifier(apk):
    return json.loads((ROOT / apk).with_name("output-metadata.json").read_text())["applicationId"]


def job(plan, out):
    shutil.rmtree(out, ignore_errors=True)
    out.mkdir(parents=True)
    bad = 0
    if plan["jvm"]:
        results = jvm(plan["jvm"], out)
        write(out, results)
        bad |= results.failed
    runs = [dict(run) for run in plan["ui"]]
    phone, scripts = plan["phone"], plan.get("inside", [])
    if phone or runs or scripts:
        builds = {}         # the app and the tests' APK of each build that a run needs
        turns = [[task.replace(":connected", ":assemble") for task in phone] + (app_tasks(BUILD) if scripts or any(not run.get("measured") for run in runs) else [])
                 + ([f":app:assemble{BUILD}AndroidTest", f"{ENGINE}:assembleDebugAndroidTest"] if scripts else [])]
        if any(run.get("measured") for run in runs):
            turns.append(["-Pplain.uitests=benchmark", *app_tasks(MEASURED)])
        for number, tasks in enumerate(turns):
            log = out / f"build{number or ''}.log"
            if tasks and run_gradle(tasks, log):
                results = Results("the emulator tests' build")
                results.fail("FAIL: nothing ran on an emulator", "\n".join(went_wrong(log.read_text(errors="replace"))))
                write(out, results)
                return 1
        for run in runs:
            name = MEASURED if run.get("measured") else BUILD
            if name not in builds:
                test = only_apk(apk_folder("uitests", name))
                builds[name] = {"install": [only_apk(apk_folder("app", name)), test], "component": identifier(test) + "/androidx.test.runner.AndroidJUnitRunner"}
            run.update(builds[name])
        if phone and not (runs and "phone:37.2" in runs[0]["profiles"]):
            runs.insert(0, {"profiles": ["phone:37.2"], "only": [], "skip": [], "install": []})
        if scripts:
            apks = out / "inside"
            apks.mkdir()
            lay(apks, ("web-webview", ENGINE.strip(":").replace(":", "/") + "/build/outputs/apk/androidTest/debug"))
            runs += [{"profiles": [run["profile"]], "install": [], "scripts": run["scripts"], "apks": str(apks.relative_to(ROOT)), "part": f"inside the app {number}"} for number, run in enumerate(scripts, 1)]
        side_by_side = int(os.environ.get("PLAIN_EMULATORS", "1"))
        # Side by side, the module with half of all cases gets an emulator to itself.
        apart = [task for task in phone if task.startswith(LONGEST + ":")] if side_by_side > 1 and len(phone) > 1 else []
        if apart:
            runs.append({"profiles": ["phone:37.2"], "only": [], "skip": [], "install": [], "part": "beside", "apart": apart})
        turns = []
        for index, run in enumerate(runs):
            for profile in run["profiles"]:
                label = " ".join([profile.replace(":", " "), *filter(None, [run.get("posture"), "without kept activities" if run.get("dropActivities") else None, "measured build" if run.get("measured") else None, run.get("part")])])
                folder = out / label.replace(" ", "-")
                folder.mkdir()
                here = {**run, "modules": [built_module(task) for task in (run.get("apart") or ([task for task in phone if task not in apart] if index == 0 and profile == "phone:37.2" else []))]}
                (folder / "run.json").write_text(json.dumps(here))
                turns.append((folder, label, ["scripts/avd-set.sh", "--run", profile, "python3", "scripts/lib/run_tests.py", "emulator", str(folder / "run.json"), str(folder), label]))
        # One emulator after the other, or as many side by side as the machine is made for (scripts/check.sh, --host linux).
        with ThreadPoolExecutor(side_by_side) as pool:
            codes = pool.map(lambda turn: subprocess.run(turn[2], cwd=ROOT).returncode, turns)
            for (folder, label, _), code in zip(turns, codes):
                file = folder / "summary.txt"
                said = file.read_text(encoding="utf-8") if file.is_file() else ""
                with open(out / "summary.txt", "a", encoding="utf-8") as file:
                    file.write(said if said.strip() else f"FAIL {label}: no result (exit {code})\n")
                if (folder / "flaky.txt").is_file():
                    with open(out / "flaky.txt", "a", encoding="utf-8") as file:
                        file.write((folder / "flaky.txt").read_text(encoding="utf-8"))
                bad |= code != 0 or not said.strip()
    return 1 if bad else 0


def main():
    if len(sys.argv) == 4 and sys.argv[1] == "job":
        return job(json.loads(Path(sys.argv[2]).read_text()), Path(sys.argv[3]).resolve())
    if len(sys.argv) == 3 and sys.argv[1] == "kit":
        return kit(Path(sys.argv[2]).resolve())
    if len(sys.argv) == 4 and sys.argv[1] == "tally":
        return tally(json.loads(Path(sys.argv[2]).read_text()), Path(sys.argv[3]))
    if len(sys.argv) == 5 and sys.argv[1] == "emulator":
        return on_emulator(json.loads(Path(sys.argv[2]).read_text()), Path(sys.argv[3]), sys.argv[4])
    sys.exit(__doc__)


if __name__ == "__main__":
    sys.exit(main())
