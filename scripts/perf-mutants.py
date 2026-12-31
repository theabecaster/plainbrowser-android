#!/usr/bin/env python3
"""Breaks the rules of the speed runs one by one and checks that a test notices each (steps F5.2 and F5.3).

scripts/perf-mutants.py trace [part of a name ...]     the arithmetic of a trace, :testing:support. Runs in the job queue
scripts/perf-mutants.py scripts [part of a name ...]   perf_rules.py, perf_phone.py, perf.py, profile_drives.py and profile.sh, by their tests in tools/tests. No Gradle, up to 22 s for each

Exit 1: a broken rule that no test noticed, or a rule whose line is gone.
"""
import pathlib
import shutil
import subprocess
import sys
import tempfile

ROOT = pathlib.Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "scripts/lib"))
import mutants  # noqa: E402

TRACE, OWN = "TraceRules.kt", "OwnProfile.kt"
KOTLIN = [
    ("a frame that was not shown counts as shown", TRACE, "if (frame.isShown) frame.end else", "if (true) frame.end else"),
    ("frames in the order of the trace", TRACE, "for (frame in frames.sortedBy { it.deadline })", "for (frame in frames)"),
    ("the last frame that was not shown is lost", TRACE, "?: frame.end\n", "?: frame.deadline\n"),
    ("a frame ready before the lost one takes its place", TRACE, " && it.end >= frame.end", ""),
    ("a lost frame takes the place of one", TRACE, "it.isShown && ", ""),
    ("an older frame takes the place of a lost one", TRACE, "it.deadline >= frame.deadline && ", ""),
    ("only equal deadlines are one refresh", TRACE, "< ONE_REFRESH }", "== 0L }"),
    ("frames of one refresh count one by one", TRACE, "it.deadline < ONE_REFRESH }", "it.deadline < 0 }"),
    ("the last frame of a refresh speaks for it", TRACE, "maxOf(same.late, late)", "late"),
    ("the first frame of a refresh speaks for it", TRACE, "maxOf(same.late, late)", "same.late"),
    ("one frame is a motion", TRACE, "if (late.size < 2)", "if (late.isEmpty())"),
    ("an early frame is taken off", TRACE, ".map { it.coerceAtLeast(0) }", ""),
    ("each late frame counts whole", TRACE, "(now - before).coerceAtLeast(0)", "now"),
    ("a frame that catches up is taken off", TRACE, "(now - before).coerceAtLeast(0)", "now - before"),
    ("the first frame counts for nothing", TRACE, "(listOf(0L) + late)", "late"),
    ("hitches by the frame", TRACE, "(frames.maxOf { it.end } - frames.minOf { it.start })", "(frames.size * 10_000_000L)"),
    ("the longest gap is the period", TRACE, "apart.getOrNull(apart.size / 2)", "apart.lastOrNull()"),
    ("a frame is work", TRACE, "\"Choreographer#\", ", ""),
    ("input is work", TRACE, "\"deliverInputEvent\", ", ""),
    ("input that Compose sends on is work", TRACE, ", \"dispatchInputEvent\"", ""),
    ("the first work, not the longest", TRACE, "maxByOrNull { it.length }", "firstOrNull()"),
    ("a call without an answer counts", TRACE, "it.name == \"binder transaction\"", "it.name.startsWith(\"binder transaction\")"),
    ("profile: none of its lines will do", OWN, "?: 0) > 0", "?: 0) >= 0"),
    ("profile: a library's will do", OWN, "Lcom/plainbrowser/app/PlainApplication;", "Landroidx/"),
]

RULES, PHONE, RUNS = "scripts/lib/perf_rules.py", "scripts/lib/perf_phone.py", "scripts/lib/perf.py"
DRIVES, RECORDER = "scripts/lib/profile_drives.py", "scripts/profile.sh"
PYTHON = [
    ("a metric that waits is measured", RULES, 'if "waits" not in spec}', "}"),
    ("a change of tests moves the app", RULES, r' and not re.search(r"/src/(test|androidTest)\w*/", p)', ""),
    ("one launch-only file is enough", RULES, "only_launch = all(", "only_launch = any("),
    ("a folder's name is only a beginning", RULES, 'path.startswith(entry) if entry.endswith("/") else path == entry', 'path.startswith(entry.rstrip("/"))'),
    ("hitches are judged on an emulator", RULES, 'if not spec.get("deviceOnly") and (', "if ("),
    ("any class's result will do", RULES, 'b["className"] == f"{PACKAGE}.{name}" and ', ""),
    ("a result with fewer iterations passes", RULES, "if len(runs or []) != iterations(test):", "if not runs:"),
    ("what is no finite number passes", RULES, "not math.isfinite(value) or ", ""),
    ("no time at all is a time", RULES, " or value == 0 and key not in MAY_BE_ZERO", ""),
    ("a time below zero passes", RULES, "(value < 0 or value == 0", "(value == 0"),
    ("99 of 100 are not enough", RULES, "math.ceil(len(samples) * int(name[1:]) / 100) - 1", "int(len(samples) * int(name[1:]) / 100)"),
    ("kilobytes for megabytes", RULES, "scale = 1 / 1024 if", "scale = 1 if"),
    ("an iteration without samples passes", RULES, "    if not all(runs):\n", "    if False:\n"),
    ("the A/A is turned only whole", RULES, "itertools.product((False, True), repeat=len(whole))", "((t,) * len(whole) for t in (False, True))"),
    ("only worse counts when sides are swapped", RULES, 'wrong += verdict["verdict"] in ("worse", "better")', 'wrong += verdict["verdict"] == "worse"'),
    ("half a round is turned too", RULES, 'if rounds[n].get("base") and rounds[n].get("cand")]', "]"),
    ("inconclusive is no difference", RULES, 'any(v != "same" for v in verdicts.values()) or not verdicts', "not verdicts"),
    ("nothing measured is no difference", RULES, " or not verdicts:", ":"),
    ("swapped sides may say anything", RULES, "wrong > SWAPS_ALLOWED * total", "wrong > total"),
    ("the budget itself is good", RULES, 'value >= spec["fail"]', 'value > spec["fail"]'),
    ("the ratchet takes the smaller", RULES, 'best + max(best', 'best + min(best'),
    ("a small jitter runs again", RULES, ' and sd >= ratchet["rerunFloorSlacks"] * spec["slack"]', ""),
    ("a failed row is a best", RULES, ' and r[-2].startswith("pass")', ""),
    ("another system's row counts", RULES, " and r[-3] == system", ""),
    ("an emulator's row counts", RULES, 'r[3] == "device" and ', ""),
    ("every old row counts", RULES, '[-budgets["ratchet"]["window"]:]', ""),
    ("a section of any length is read right", RULES, "abs(value - length) <= 4", "value > 0"),
    ("a start of any length is late enough", RULES, "near(second - first, delay, 0.2)", "second > first"),
    ("a frame's work counts as other work", RULES, "0 < slice_ms < delay", "0 < slice_ms"),
    ("one late frame is enough", RULES, 'after = min(series(', 'after = max(series('),
    ("the hold needs no more than the run without", RULES, "(after > before,", "(True,"),
    ("one period is enough", RULES, "(after >= 2 * period", "(after >= period"),
    ("a phone with our app is taken", PHONE, "        if there:\n            raise Refused(f\"this device", "        if False:\n            raise Refused(f\"this device"),
    ("no answer means nothing is installed", PHONE, 'if "android" not in found:', "if False:"),
    ("a sleeping phone is taken", PHONE, "if awake.returncode:", "if False:"),
    ("the apps stay", PHONE, 'self.adb("uninstall", name)', "pass"),
    ("the app ends before its tests", PHONE, "for name in (TESTS, APP):", "for name in (APP, TESTS):"),
    ("what stays installed is not said", PHONE, 'wrong.append("our apps are still installed")', "pass"),
    ("a recording runs on", PHONE, "self.shell(f\"kill {' '.join(new)}\", may_fail=True)", "pass"),
    ("somebody's recording is ended", PHONE, 'if is_the_tools(words) and start >=', 'if start >='),
    ("a recording from before is ended", PHONE, ' and start >= self.before["tick"]}', "}"),
    ("the reader is known by the name that ps shows", PHONE, '" ".join([c[2], *found[c[0]]])', '" ".join([name_of(c[2]), *found[c[0]]])'),
    ("a stop breaks off an install", PHONE, "            with unstopped():\n                done = self.adb(\"install\"", "            if True:\n                done = self.adb(\"install\""),
    ("a recording is known by its last words", PHONE, "( --txt)?", ""),
    ("any recording into the tool's file is the tool's", PHONE, "perfetto --background(-wait)? -c - -o", "perfetto .*-o"),
    ("a run begins beside another's recording", PHONE, "        if running:\n            raise Refused", "        if False:\n            raise Refused"),
    ("one that starts as the others end runs on", PHONE, "            if new:\n                self.shell", "            if new and not ended:\n                self.shell"),
    ("one that starts later is not named", PHONE, "        if late:\n", "        if False:\n"),
    ("the property stays", PHONE, 'self.shell(f"setprop perf.drop_caches {wanted}")', "pass"),
    ("a property never set is put back", PHONE, ' and not (before["drop"] == "" and now["drop"] == "0")', ""),
    ("the job stays off the plan", PHONE, 'self.shell("cmd package bg-dexopt-job --enable", may_fail=True)', "pass"),
    ("a job off the plan before is planned", PHONE, 'if before["job"] == "planned" and now["job"] != "planned":', 'if now["job"] != "planned":'),
    ("a job that stays off is not said", PHONE, 'wrong.append("the background compile job")', "pass"),
    ("the tool's files stay", PHONE, 'self.shell("rm -f " + " ".join(ours), may_fail=True)', "pass"),
    ("a file of the tool that stays is not said", PHONE, "wrong += [name for name in ours if", "wrong += [name for name in [] if"),
    ("a stranger's file is taken away", PHONE, 'if name not in before["tmp"] and OF_THE_TOOL.match(name)]', 'if name not in before["tmp"]]'),
    ("what is not put back is no fault", PHONE, "return not wrong", "return True"),
    ("other recordings are ended", PHONE, 'killExistingPerfettoRecordings", "false"', 'killExistingPerfettoRecordings", "true"'),
    ("a phone may be an emulator", PHONE, "        if self.is_emulator:\n            words", "        if True:\n            words"),
    ("a failed test is measured", PHONE, "        if not re.search(rf", "        if False and re.search(rf"),
    ("a run that is cut off brings nothing back", PHONE, "                with unstopped():\n                    self.keep()\n", "                with unstopped():\n"),
    ("a proof leaves its traces", RUNS, 'say, traces=True)', 'say)'),
    ("every run brings its traces", PHONE, "if self.traces:", "if True:"),
    ("an old second half is judged with a new first", RUNS, "unlink(missing_ok=True)", "exists()"),
    ("a run that is stopped brings nothing back", PHONE, "                self.keep()\n                wrong", "                wrong"),
    ("no answer is an answer", PHONE, "if done.returncode and not may_fail:", "if False:"),
    ("a job that cannot be read is no fault", PHONE, 'if before["job"] not in ("planned", "absent"):', "if False:"),
    ("any two apps are installed", PHONE, "if self.ids != [APP, TESTS]:", "if False:"),
    ("nothing is noted before the install", PHONE, "        write(self.note, json", "        (lambda *_: None)(self.note, json"),
    ("the note goes when the phone is not as before", PHONE, "            if not wrong:\n                self.note.unlink", "            if True:\n                self.note.unlink"),
    ("a run that goes on is tidied up", PHONE, "        self.alone()\n", "        self.note.parent.mkdir(parents=True, exist_ok=True)\n"),
    ("a note is never read", PHONE, "        self.tidy_up()\n", ""),
    ("somebody's build of the app is taken away", PHONE, "if self.build_of(name) not in self.apks[name]}", "if False}"),
    ("a stop ends the putting back", PHONE, "signal.signal(number, lambda n, _: came.append(n))", "signal.getsignal(number)"),
    ("a stop is forgotten", PHONE, "        if came:\n", "        if False:\n"),
    ("the next test begins beside a failed one", PHONE, "            if not self.stopped:\n", "            if False:\n"),
    ("a test that cannot be ended is no fault", PHONE, "                if wrong:\n                    raise Refused(f\"the test", "                if False:\n                    raise Refused(f\"the test"),
    ("whether it is awake is waited for without end", PHONE, "text=True, timeout=AWAKE_SECONDS)", "text=True)"),
    ("what is not ours is not named", PHONE, "        if strange:\n            self.say(f\"not ours, left alone: {', '.join(strange)}\")", "        if False:\n            self.say(f\"not ours, left alone: {', '.join(strange)}\")"),
    ("a test that failed counts as measured", RUNS, "{'FAIL' if faults else 'pass'}, {len(medians)} of {whole}", "{'FAIL' if faults else 'pass'}, {whole - missing} of {whole}"),
    ("what is not built is not said", RUNS, "    if missing:\n", "    if False:\n"),
    ("the window's calls are not asked for", RULES, "(calls > 0, f\"interaction", "(True, f\"interaction"),
    ("any frames are the window's", RULES, "(6 < period < 42,", "(True,"),
    ("any memory is the window's", RULES, "(memory > 10,", "(True,"),
    ("the window is not judged", RUNS, "        said = rules.prove_window(result)\n", "        pass\n"),
    ("an emulator passes the gate", RUNS, 'if phone.is_emulator or phone.prop("ro.boot.qemu") == "1":', "if False:"),
    ("an emulator is known by its name only", RUNS, ' or phone.prop("ro.boot.qemu") == "1"', ""),
    ("somebody's words are kept", PHONE, "if is_ours(line))", ")"),
    ("somebody's files are kept", PHONE, ' - set(self.before["tmp"])))', "))"),
    ("a recording gets no time to end", PHONE, "self._until(all_ended, KILL_SECONDS)", "self._until(all_ended, 0)"),
    ("the order never turns", RUNS, "ARMS[::-1] if good % 2 else ARMS", "ARMS"),
    ("the order turns with every round", RUNS, "ARMS[::-1] if good % 2 else ARMS", "ARMS if number % 2 else ARMS[::-1]"),
    ("another phone's comparison is this one's", RUNS, 'digest(folders, where)', 'digest(folders)'),
    ("another phone's half is this one's", RUNS, 'digest([given.folder], {**phone.about(), "settings": settings(budgets)})', 'digest([given.folder])'),
    ("other settings are the same measurement", RUNS, 'where = {**phone.about(), "settings": settings(budgets)}', 'where = phone.about()'),
    ("another Android is the same phone", PHONE, '"system": self.known("ro.build.fingerprint")', '"system": self.known("ro.build.fingerprint")[:1]'),
    ("a phone need not say what it runs", PHONE, "        if not found:\n            raise Refused(f\"the device does not say its", "        if False:\n            raise Refused(f\"the device does not say its"),
    ("a state is written in place", PHONE, 'new.replace(file)', 'file.write_text(text)'),
    ("an attempt that does not count is no step", RUNS, '            steps = None if steps is None else steps - 1\n            try:', '            try:'),
    ("no more rounds when it cannot tell", RUNS, 'in ("inconclusive", "no data")}', 'in ("no data",)}'),
    ("another comparison's folder is taken", RUNS, "if {key: self.state[key] for key in about} != about:", "if False:"),
    ("a dropped round counts", RUNS, 's["round"] not in self.state["dropped"] and ', ""),
    ("a new web view counts", RUNS, 'self.drop(number, f"the web view became {web}", say)\n                continue', "pass"),
    ("a failed candidate is no fault", RUNS, ' or failed["cand"] - failed["base"]', ""),
    ("a failed base is no fault", RUNS, 'failed["base"] or not set(verdicts)', "not set(verdicts)"),
    ("a run that was not put back passes", RUNS, "        if not clean:\n            return WORSE\n", ""),
    ("a stop is not tidied up", RUNS, "raise SystemExit(128 + number)", "os._exit(128 + number)"),
    ("a loaded Mac measures", RUNS, "if self.load() < self.most:", "if True:"),
    ("a neighbour that runs is not seen", RUNS, "held > 1 or ", ""),
    ("this job is its own neighbour", RUNS, "held > 1", "held > 0"),
    ("a neighbour that ended is not seen", RUNS, " or self._lines() > self.lines", ""),
    ("nothing to measure is measured", RUNS, "    if not metrics:\n        say(f\"no code", "    if False:\n        say(f\"no code"),
    ("a failed build is measured", RUNS, 'if step == "build" and code:', "if False:"),
    ("a path is no word", RUNS, "path = shlex.quote(self.path + inside)", "path = self.path + inside"),
    ("any folder here is deleted", RUNS, """ or folder.parent.parent != ROOT / "build/perf-ab\"""", ""),
    ("a way up is followed", RUNS, """\"..\" in folder.parts or """, ""),
    ("any folder of another Mac is deleted", RUNS, "if not re.fullmatch(r\"plain-lanes", "if False and not re.fullmatch(r\"plain-lanes"),
    ("a busy Mac is a verdict", RUNS, "if code == 75:", "if False:"),
    ("a stopped comparison is logged", RUNS, "if code in (GOOD, WORSE, UNSURE) and", "if"),
    ("the gate never measures again", RUNS, "if any(rules.noisy(found[name]", "if False and any(rules.noisy(found[name]"),
    ("a fault passes the gate", RUNS, "return WORSE if faults else GOOD", "return GOOD"),
    ("a log with other columns is taken", RUNS, "if rules.header(budgets) not in log.read_text().splitlines():", "if False:"),
    ("a late frame passes the gate", RUNS, 'if late > overrun["fail"]:', "if False:"),
    ("profile: a finished step needs no drive", DRIVES, "if step in done and drive not in there]", "if False]"),
    ("profile: a later step is asked for", DRIVES, "if step in done and drive not in there]", "if drive not in there]"),
    ("profile: a drive needs no line", DRIVES, "for drive in sorted(there - {drive for _, drive, _ in rows})]", "for drive in ()]"),
    ("profile: a drive waits for its step's name", DRIVES, "if step in done or drive in there]", "if step in done]"),
    ("profile: a word after the line counts", DRIVES, "steps, re.M)[1]", "steps, re.M | re.S)[1]"),
    ("profile: a phone is taken", RECORDER, "[[ $ANDROID_SERIAL == emulator-* ]] ||", "true ||"),
    ("profile: a device with Plain is taken", RECORDER, "(( $packages[(Ie)package:$id] )) &&", "false &&"),
    ("profile: only what Android calls hot is hot", RECORDER, "s/^H?(S?P?)L/H\\1L/", "s/^$//"),
    ("profile: Plain's start need not be in it", RECORDER, "print \"FAILED: $1 does not hold the start of Plain\"; head -3 $folder/$1; exit 1", "true"),
    ("a proof of two builds", RUNS, ") / digest([given.folder], {**phone", ") / digest([], {**phone"),
]


def scripts(wanted):
    breaks = [b for b in PYTHON if not wanted or any(w in b[0] for w in wanted)]
    bad = []
    with tempfile.TemporaryDirectory() as folder:
        copy = pathlib.Path(folder, "copy")
        skip = shutil.ignore_patterns("build", ".gradle", ".git", ".claude", ".kotlin", "spikes", "carry", "__pycache__")
        shutil.copytree(ROOT, copy, ignore=skip, symlinks=True)
        def fails():
            """Stops at the first test that notices."""
            for test in ("test_perf_rules.py", "test_perf.py", "test_profile_drives.py", "test_profile.py"):
                done = subprocess.run([sys.executable, "-B", copy / "tools/tests" / test, "-f"], cwd=copy, capture_output=True, text=True, timeout=300)
                if done.returncode:
                    return done.stderr or "failed"
            return ""
        if said := fails():
            print("FAILED before anything was broken", said)
            return 1
        for name, file, old, new in breaks:
            path = copy / file
            good = path.read_text()
            if good.count(old) != 1:
                print(f"GONE {name}: its line is there {good.count(old)} times", flush=True)
                bad.append(name)
                continue
            path.write_text(good.replace(old, new))
            noticed = fails()
            path.write_text(good)
            print(f"{'noticed ' if noticed else 'SURVIVED'} {name}", flush=True)
            if not noticed:
                bad.append(name)
    print(f"SCRIPT mutants: {len(breaks)} broken, {len(bad)} not noticed {bad}")
    return 1 if bad else 0


if __name__ == "__main__":
    part, *rest = sys.argv[1:] or [""]
    if part == "scripts":
        sys.exit(scripts(rest))
    if part != "trace":
        sys.exit(__doc__)
    sys.argv[1:] = rest
    sys.exit(mutants.main("perf-mutants", KOTLIN, {TRACE: ["TraceRulesTests"], OWN: ["OwnProfileTests"]}, "testing/support", sources="testing/support/src/main/kotlin/com/plainbrowser/testing/support/",
                          only=["*TraceRulesTests", "*OwnProfileTests"]))
