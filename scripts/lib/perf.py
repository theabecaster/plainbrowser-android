#!/usr/bin/env python3
"""The speed runs (docs/testing.md, "Speed"): behind scripts/perf-ab.sh, perf-gate.sh and perf-phone.sh. The rules are in perf_rules.py, the device is
in perf_phone.py. Exit codes of all three: 0 good, 1 worse or failed, 2 cannot start, 3 the host is busy or the time is over, 4 inconclusive,
5 not finished: call it again."""
import argparse
import hashlib
import json
import math
import os
import re
import shlex
import shutil
import signal
import subprocess
import sys
import time
from datetime import datetime
from pathlib import Path

import perf_rules as rules
from perf_phone import Failed, Phone, Refused, write

ROOT = rules.ROOT
GOOD, WORSE, SETUP, BUSY, UNSURE, MORE = 0, 1, 2, 3, 4, 5
ARMS = ("base", "cand")
# One test: its warm-up runs, five starts and their traces.
TEST_LIMIT = 240
PART_LIMIT = 200  # a part of perf-phone.sh, which must end within four minutes with everything put back


class Busy(Exception):
    pass


def settings(budgets):
    """How it is measured, in 12 signs: what a measurement or its judgement goes by."""
    return hashlib.sha256(json.dumps(budgets, sort_keys=True).encode()).hexdigest()[:12]


def digest(folders, where=None):
    """What is measured, and [where] and how, in 12 signs: a result never meets another build's, or another phone's."""
    whole = hashlib.sha256(json.dumps(where, sort_keys=True).encode())
    for folder in folders:
        for name in ("app.apk", "benchmark.apk"):
            whole.update(hashlib.sha256(Path(folder, name).read_bytes()).digest())
    return whole.hexdigest()[:12]


# ------------------------------------------------------------------ the host

class Host:
    """The Mac that an emulator runs on. A phone does its own work: for one, nothing here is asked."""

    def __init__(self, ab, one_slot, tmp="/tmp", log=Path.home() / "Library/Logs/plain-queue.log", load=lambda: os.getloadavg()[0], sleep=time.sleep):
        self.most, self.wait = ab["maxLoadPerCore"] * os.cpu_count(), ab["loadWaitSeconds"]
        self.one_slot, self.log, self.load, self.sleep = one_slot, Path(log), load, sleep
        self.locks = [Path(tmp, name) for name in ("plain-local.lock", "plain-local-2.lock")]
        self.lines = 0

    def quiet(self):
        for _ in range(self.wait // 15 + 1):
            if self.load() < self.most:
                return
            self.sleep(15)
        raise Busy(f"the load stayed over {self.most:.0f} for {self.wait} s")

    def _lines(self):
        return self.log.read_bytes().count(b"\n") if self.log.is_file() else 0

    def begin(self):
        self.lines = self._lines()

    def had_a_neighbour(self):
        """With one slot held (this Mac), another job may run beside a round: it holds the other lock, or it has ended and stands in the queue's log."""
        if not self.one_slot:
            return False
        held = sum(lock.exists() and subprocess.run(["/usr/bin/lockf", "-s", "-k", "-t", "0", lock, "true"]).returncode != 0 for lock in self.locks)
        return held > 1 or self._lines() > self.lines


# ------------------------------------------------------------------ the A/B

class Rounds:
    """Both builds, each test in turn, in rounds; the order flips after every round that counts. All it knows is in its folder, so that it can stop after any run."""

    def __init__(self, out, folders, metrics, budgets, rounds, most, where):
        self.out, self.budgets, self.metrics, self.rounds, self.most = Path(out), budgets, metrics, rounds, most
        self.out.mkdir(parents=True, exist_ok=True)
        self.file = self.out / "state.json"
        about = {"arms": [digest([f]) for f in folders], "metrics": metrics, "rounds": rounds, "most": most, "where": where}
        self.state = json.loads(self.file.read_text()) if self.file.is_file() else {**about, "web": None, "runs": [], "samples": [], "dropped": [], "failed": []}
        if {key: self.state[key] for key in about} != about:
            raise Refused(f"{self.out} holds another comparison")
        self.is_same = about["arms"][0] == about["arms"][1]
        self.tests = list(dict.fromkeys(budgets["metrics"][m]["test"] for m in metrics))

    def save(self):
        write(self.file, json.dumps(self.state))

    def round_of(self, number, good, tests):
        """[good]: how many rounds before it count. One that is dropped is made up for in its own order, or the order would weigh on one side."""
        order = ARMS[::-1] if good % 2 else ARMS
        return [[number, test, arm] for test in tests for arm in order]

    def next(self):
        """The next run, or None: the rounds asked for, then more of the tests whose metrics cannot tell yet."""
        good = number = 0
        while True:
            number += 1
            if number > self.most:
                return None
            if number in self.state["dropped"]:
                continue
            tests = [t for t in self.tests if t not in [f[1] for f in self.state["failed"]]]
            if good >= self.rounds:
                unsure = {self.budgets["metrics"][m]["test"] for m, e in self.decide(before=number).items() if e["verdict"] in ("inconclusive", "no data")}
                tests = [t for t in tests if t in unsure]
            if not tests:
                return None
            for run in self.round_of(number, good, tests):
                if run not in self.state["runs"]:
                    return run
            good += 1

    def lines(self, before=None):
        return [s for s in self.state["samples"] if s["round"] not in self.state["dropped"] and (before is None or s["round"] < before)]

    def decide(self, before=None):
        """perf_ab.py's word on the rounds so far; its table is in table.md."""
        (self.out / "counted.jsonl").write_text("".join(json.dumps(s) + "\n" for s in self.lines(before)))
        done = subprocess.run([sys.executable, "-I", "-B", ROOT / "contract/tools/perf_ab.py", self.out / "counted.jsonl", rules.BUDGETS, self.out / "summary.json",
                               str(self.rounds), *self.metrics], capture_output=True, text=True, check=True)
        (self.out / "table.md").write_text(done.stdout)
        return json.loads((self.out / "summary.json").read_text())

    def drop(self, number, why, say):
        self.state["dropped"].append(number)
        self.save()
        say(f"round {number} does not count: {why}")

    def run(self, phone, host, steps, deadline, say):
        """Runs until it is decided, or [steps] runs are over, whether they count or not. True when nothing is left to run."""
        web, limit = phone.web_view(), TEST_LIMIT if steps is None else PART_LIMIT
        self.state["web"] = self.state["web"] or web
        while (run := self.next()) is not None:
            if steps is not None and steps <= 0:
                return False
            number, test, arm = run
            if time.monotonic() > deadline:
                raise Busy("the time for the whole comparison is over")
            if (web := phone.web_view()) != self.state["web"]:
                raise Refused(f"its web view changed from {self.state['web']} to {web} in the middle") if not phone.is_emulator else Busy(f"the web view is {web} now, the first round had {self.state['web']}")
            if host:
                host.quiet()
                host.begin()
            began = time.monotonic()
            steps = None if steps is None else steps - 1
            try:
                result = phone.measure(phone.arms[ARMS.index(arm)], [test], limit)
                found = {m: rules.values(result, self.budgets["metrics"][m]) for m in self.metrics if self.budgets["metrics"][m]["test"] == test}
            except (Failed, rules.Unreadable) as fault:
                self.state["failed"].append([arm, test, number])
                self.save()
                say(f"round {number} {arm}: {test} FAILED: {fault}")
                continue
            if host and host.had_a_neighbour():
                self.drop(number, "another job ran beside it", say)
                continue
            if (web := phone.web_view()) != self.state["web"]:
                self.drop(number, f"the web view became {web}", say)
                continue
            self.state["samples"] += [{"arm": arm, "round": number, "metric": metric, "values": values} for metric, values in found.items()]
            self.state["runs"].append(run)
            self.save()
            say(f"round {number} {arm}: " + ", ".join(f"{m} {rules.spread(v)[0]:.1f}" for m, v in found.items()) + f" ({time.monotonic() - began:.0f} s)")
        return True

    def report(self, say):
        """The table and the exit code."""
        summary = self.decide()
        table = (self.out / "table.md").read_text()
        failed = {arm: {f[1] for f in self.state["failed"] if f[0] == arm} for arm in ARMS}
        if self.is_same:
            runs = {}
            for s in self.lines():
                runs.setdefault(s["metric"], {}).setdefault(s["round"], {})[s["arm"]] = s["values"]
            specs = self.budgets["metrics"]
            shares = {m: rules.swaps(runs.get(m, {}), specs[m]["slack"], self.budgets["simAb"], self.rounds) for m in self.metrics}
            table = rules.with_swaps(table, shares, {m: specs[m]["label"] for m in self.metrics})
            code, words = rules.same_build(summary, shares)
            words = f"A/A, the same build against itself: {words}"
            if failed["base"] or failed["cand"]:
                code, words = WORSE, "A/A: a test failed"
        else:
            verdicts = [entry["verdict"] for entry in summary.values()]
            if "worse" in verdicts or failed["cand"] - failed["base"]:
                code, words = WORSE, "FAIL"
            elif failed["base"] or not set(verdicts) <= {"same", "better"}:
                code, words = UNSURE, "inconclusive"
            else:
                code, words = GOOD, "pass"
        (self.out / "table.md").write_text(table.strip() + "\n")
        say(table.strip())
        for arm, test, number in self.state["failed"]:
            say(f"failed: {test}, {arm}, round {number}")
        say(f"web view {self.state['web']}, {len(self.state['dropped'])} rounds dropped")
        say(f"verdict: {words}")
        return code


def compare(given, budgets, say):
    folders = [given.base, given.cand or given.base]
    metrics = pick(given, budgets, list(rules.built(budgets)), say)
    if not metrics:
        return SETUP
    for folder in folders:
        if not Path(folder, "app.apk").is_file() or not Path(folder, "benchmark.apk").is_file():
            raise Refused(f"no app.apk and benchmark.apk in {folder}")
    ab = budgets["simAb"]
    phone = Phone(folders, say)
    where = {**phone.about(), "settings": settings(budgets)}
    rounds = Rounds(given.out or ROOT / "build/perf-ab" / digest(folders, where), folders, metrics, budgets, given.rounds or ab["rounds"],
                    given.max_rounds or ab["maxRounds"], where)
    phone.kept = rounds.out / "kept"
    if rounds.next() is not None:
        host = Host(ab, os.environ.get("PLAIN_PERF_ONE_SLOT") == "1") if phone.is_emulator else None
        clean = False
        try:
            phone.enter()
            ended = rounds.run(phone, host, given.steps, time.monotonic() + ab["deadlineSeconds"], say)
        finally:
            clean = phone.leave()
        if not clean:
            return WORSE
        if not ended and rounds.next() is not None:
            say(f"{len(rounds.state['runs'])} runs done, more to come: call it again")
            return MORE
    return rounds.report(say)


def pick(given, budgets, metrics, say):
    """The metrics of [metrics] that perf_ab.py judges and that were asked for."""
    asked = given.metrics.split(",") if given.metrics else metrics
    waits = rules.waiting(budgets)
    for name in asked:
        if name in waits:
            say(f"{name}: not built, step {waits[name]} builds it")
        elif name not in budgets["metrics"]:
            raise Refused(f"no metric {name} in perf/budgets.json")
    found = [m for m in asked if m not in waits and not budgets["metrics"][m].get("deviceOnly")]
    if not found:
        say("nothing to measure")
    return found


# ------------------------------------------------------------------ the A/B of two revisions, on an emulator

BUILD = ("./gradlew --no-daemon --console=plain --project-cache-dir build/gradle-cache "
         ":app:assembleDevBrowserBenchmark :benchmark:assembleDevBrowserBenchmark")
EMULATOR = "phone:37.2"


def git(*words):
    return subprocess.run(["git", "-C", ROOT, *words], capture_output=True, text=True, check=True).stdout.strip()


class Place:
    """The folder of one comparison: a whole path on this Mac, or one under the home folder behind [ssh]."""

    def __init__(self, path, ssh=None):
        self.path, self.ssh = path, ssh

    def words(self, inside=""):
        """The folder, or what is [inside] it, as one word for a shell. The queue gives a command the host's own home folder."""
        path = shlex.quote(self.path + inside)
        return path if self.ssh is None else f'"$HOME"/{path}'

    def delete(self):
        """Only what [revisions] makes, by its whole form: a delete never goes by a name that something else could have."""
        if self.ssh is None:
            folder = Path(self.path)
            if ".." in folder.parts or folder.name != "work" or folder.parent.parent != ROOT / "build/perf-ab":
                raise Refused(f"{self.path} is no folder of a comparison, so it is not deleted")
            shutil.rmtree(folder, ignore_errors=True)
        else:
            if not re.fullmatch(r"plain-lanes/android-[A-Za-z0-9_.-]+-ab-\d{8}-\d{6}-\d+", self.path):
                raise Refused(f"{self.path} is no folder of a comparison, so it is not deleted")
            subprocess.run(["ssh", "-o", "ConnectTimeout=10", self.ssh, f"rm -rf -- {self.words()}"], timeout=600, check=False)


def queue_words(host, step, place, given):
    """The command of one job on [host], where both revisions lie in base and cand of [place]: the build, or the rounds."""
    if step == "build":
        parts = []
        for arm in ARMS:
            apks = f"/apk/{arm}"
            parts.append(f"cd {place.words('/' + arm)} && {BUILD} && mkdir -p {place.words(apks)} && "
                         f"cp app/build/outputs/apk/devBrowser/benchmark/*.apk {place.words(apks + '/app.apk')} && "
                         f"cp benchmark/build/outputs/apk/devBrowser/benchmark/*.apk {place.words(apks + '/benchmark.apk')}")
        return " && ".join(parts)
    # The candidate's scripts and budgets judge both.
    more = "".join(f" --{name} {value}" for name, value in (("metrics", ",".join(given.chosen)), ("rounds", given.rounds), ("max-rounds", given.max_rounds)) if value)
    one = "PLAIN_PERF_ONE_SLOT=1 " if host == "local" else ""
    return (f"cd {place.words('/cand')} && {one}scripts/avd-set.sh --run {EMULATOR} scripts/perf-ab.sh --device {place.words('/apk/base')} {place.words('/apk/cand')} "
            f"--out {place.words('/out')}{more}")


def revisions(given, budgets, say):
    """perf-ab.sh <base> [<candidate>]: both are built in one job, and measured in a second one that has the Mac for itself."""
    ab = budgets["simAb"]
    try:
        base, cand = (git("rev-parse", "--verify", f"{ref}^{{commit}}") for ref in (given.base, given.cand or "HEAD"))
    except subprocess.CalledProcessError as fault:
        raise Refused(fault.stderr.strip()) from None
    changed = git("diff", "--no-renames", "--name-only", base, cand).splitlines()
    metrics = rules.scope(budgets, changed) if not given.force else [m for m, s in rules.built(budgets).items() if not s.get("deviceOnly")]
    if not metrics:
        say(f"no code of the app that a built metric can see changed between {base[:8]} and {cand[:8]} ({len(changed)} files): nothing to measure (--force measures)")
        return GOOD
    given.chosen = pick(given, budgets, metrics, say)
    if not given.chosen:
        return SETUP
    say(f"base {base[:8]}, candidate {cand[:8]}: {', '.join(given.chosen)}")
    if given.dry_run:
        return GOOD
    if given.host not in ("mac1", "mac2", "local"):
        raise Refused("--host is mac1, mac2 or local")
    # The lane's name stands in folder names of the queue and of the other Macs.
    lane, stamp = "android-" + re.sub(r"[^A-Za-z0-9_.-]", "-", ROOT.name), f"{datetime.now():%Y%m%d-%H%M%S-%f}"
    out = ROOT / "build/perf-ab" / stamp
    out.mkdir(parents=True)
    local = given.host == "local"
    place = Place(str(out / "work")) if local else Place(f"plain-lanes/{lane}-ab-{stamp}", ssh_name(given.host))
    try:
        for arm, sha in zip(ARMS, (base, cand)):
            ship(sha, Place(f"{place.path}/{arm}", place.ssh))
        queue = os.environ.get("PLAIN_QUEUE", str(Path.home() / ".claude/scripts/plain-remote.zsh"))
        exports = "export JAVA_HOME=${JAVA_HOME:-/Library/Java/JavaVirtualMachines/zulu-17.jdk/Contents/Home} ANDROID_HOME=$HOME/Library/Android/sdk; "
        for step, slots, kind, wait, limit in (("build", 1, "build", 3600, 3600), ("rounds", 1 if local else 2, "sim", ab["quietWaitSeconds"], ab["deadlineSeconds"])):
            env = {**os.environ, "PLAIN_REMOTE_KIND": kind, "PLAIN_REMOTE_SYNC": "0", "PLAIN_REMOTE_SLOTS": str(slots), "PLAIN_REMOTE_WAIT": str(wait)}
            if local:
                env = {k: v for k, v in env.items() if k not in ("PLAIN_REMOTE_SYNC", "PLAIN_REMOTE_SLOTS")}
            code = subprocess.run(["zsh", queue, given.host, lane, exports + queue_words(given.host, step, place, given)], cwd=ROOT, env=env, timeout=wait + limit + 300).returncode
            if code == 75:
                raise Busy(f"no free slot on {given.host} in {wait} s")
            if step == "build" and code:
                raise Refused(f"the builds ended with {code}")
        fetch = ["cp", "-R", f"{place.path}/out", str(out / "out")] if local else ["scp", "-q", "-r", f"{place.ssh}:{place.path}/out", str(out / "out")]
        subprocess.run(fetch, check=True, timeout=600)
    except subprocess.TimeoutExpired:
        raise Busy("the time for the whole comparison is over") from None
    finally:
        place.delete()
    say((out / "out/table.md").read_text().strip())
    if code in (GOOD, WORSE, UNSURE) and not given.no_log:
        summary = json.loads((out / "out/summary.json").read_text())
        system = "Android 17 (emulator)"
        verdict = {GOOD: "pass", WORSE: "FAIL", UNSURE: "inconclusive"}[code]
        for arm, sha, words in zip(ARMS, (base, cand), (f"A/B base for {cand[:8]}", f"{verdict} (A/B against the row above, on {given.host})")):
            medians = {m: e[arm] for m, e in summary.items() if arm in e}
            rules.append(rules.LOG, rules.row(budgets, f"{datetime.now():%Y-%m-%d %H:%M}", sha[:8], "sim-ab", medians, system, words))
    return code


def ship(sha, place):
    """The files of a commit, unpacked in a new folder of the Mac that measures."""
    if place.ssh is None:
        Path(place.path).mkdir(parents=True, exist_ok=True)
        unpack = ["tar", "-x", "-C", place.path]
    else:
        unpack = ["ssh", "-o", "ConnectTimeout=10", place.ssh, f"mkdir -p {place.words()} && tar -x -C {place.words()}"]
    with subprocess.Popen(["git", "-C", ROOT, "archive", sha], stdout=subprocess.PIPE, stderr=subprocess.DEVNULL) as pack:
        subprocess.run(unpack, stdin=pack.stdout, check=True, timeout=600)
    if pack.returncode:
        raise Refused(f"git archive {sha[:8]} failed")


def ssh_name(alias):
    """The ssh host behind mac1 or mac2, from scripts/local.env of the main checkout. It is never printed."""
    main = Path(git("rev-parse", "--path-format=absolute", "--git-common-dir")).parent
    text = (main / "scripts/local.env").read_text() if (main / "scripts/local.env").is_file() else ""
    found = re.search(rf"^PLAIN_BUILD_HOSTS=.*?\b{alias}=([^\s\"]+)", text, re.M)
    if not found:
        raise Refused(f"scripts/local.env names no {alias}")
    return found[1]


# ------------------------------------------------------------------ the device gate

def gate(given, budgets, say, log=None):
    log = log or rules.LOG
    if rules.header(budgets) not in log.read_text().splitlines():
        raise Refused(f"the header of {log.name} does not match perf/budgets.json. It should be:\n{rules.header(budgets)}")
    revision = Path(given.folder, "revision")
    if not revision.is_file():
        raise Refused(f"no {revision}: one line with the commit of the two APKs")
    metrics, ratchet = rules.built(budgets), budgets["ratchet"]
    for name, step in rules.waiting(budgets).items():
        say(f"{name}: not built, step {step} builds it")
    phone, faults, medians = Phone([given.folder], say, ROOT / "build/perf-gate"), [], {}
    if phone.is_emulator or phone.prop("ro.boot.qemu") == "1":
        raise Refused("an emulator's numbers are no numbers of a device")
    arm, clean = phone.arms[0], False
    system = f"Android {phone.known('ro.build.version.release')} ({phone.known('ro.build.fingerprint')})"
    try:
        phone.enter()
        for test in dict.fromkeys(spec["test"] for spec in metrics.values()):
            mine = {name: spec for name, spec in metrics.items() if spec["test"] == test}
            try:
                result = phone.measure(arm, [test], TEST_LIMIT)
                found = {name: rules.values(result, spec) for name, spec in mine.items()}
                if any(rules.noisy(found[name], spec, ratchet) for name, spec in mine.items()):
                    say(f"{test}: a wide spread, once more")
                    result = phone.measure(arm, [test], TEST_LIMIT)
                    found = {name: rules.values(result, spec) for name, spec in mine.items()}
                say(f"{test}: the longest work on the main thread that is no frame: {max(rules.series(result, test, 'mainSliceMs')):.1f} ms, "
                    f"{rules.spread(rules.series(result, test, 'binderCalls'))[0]:.0f} calls to other processes, {rules.spread(rules.series(result, test, 'binderMs'))[0]:.1f} ms")
                if any(spec["unit"] == "ms/s" for spec in mine.values()):
                    overrun = budgets["frameOverrun"]
                    late = rules.percentile(rules.sampled(result, test, overrun["reads"]), overrun["percentile"])
                    say(f"{test}: {overrun['percentile']} of the frames {late:+.1f} ms against their deadline")
                    if late > overrun["fail"]:
                        faults.append(f"{test}: {overrun['percentile']} of the frames is {late:.1f} ms late")
            except (Failed, rules.Unreadable) as fault:
                faults.append(f"{test}: {fault}")
                continue
            for name, spec in mine.items():
                medians[name], _, rsd = rules.spread(found[name])
                best = rules.best(budgets, log.read_text(), name, system)
                say(f"{spec['label']}: {medians[name]:.1f}, spread {rsd:.0%}, target {spec.get('target', 'not set')}, fails at {spec.get('fail', 'not set')}, "
                    + (f"past {rules.limit(best, spec, ratchet):.1f} by the ratchet" if best is not None else "no earlier row of this system"))
                faults += rules.faults(name, medians[name], best, spec, ratchet)
    finally:
        clean = phone.leave()
    if not clean:
        faults.append("the device was not put back")
    whole, missing = len(budgets["metrics"]), len(rules.waiting(budgets))
    verdict = f"{'FAIL' if faults else 'pass'}, {len(medians)} of {whole}"
    rules.append(log, rules.row(budgets, f"{datetime.now():%Y-%m-%d %H:%M}", revision.read_text().strip()[:12], "device", medians, system, verdict))
    for fault in faults:
        say(f"FAIL: {fault}")
    if missing:
        say(f"{len(medians)} of {whole} metrics measured; the other {missing} are not built and have passed nothing")
    say(f"a row in {log.name}: {verdict}")
    return WORSE if faults else GOOD


# ------------------------------------------------------------------ the proofs of the readers (F5.2)

PROOFS = ("trial", "sections", "display", "displayLate", "motion", "motionHeld", "window", "scroll", "search", "searchHeld", "typing", "linkPaint")
WINDOW = ["WindowProofs#interaction", "WindowProofs#motion", "WindowProofs#memory"]
SEARCH = [f"SearchProofs#{name}" for name in (*rules.SEARCH, rules.AT_ONCE)]


def hold(file, test):
    """Four frames of the run without it, in ms."""
    return math.ceil(4 * rules.spread(rules.series(json.loads(file.read_text()), test, "framePeriodMs"))[0])


def prove(given, budgets, say):
    """One test of ReaderProofs on a device; what its numbers must say is judged as soon as both sides of it are there."""
    phone, clean = Phone([given.folder], say, traces=True), False
    out = Path(given.out or ROOT / "build/metrics-proof") / digest([given.folder], {**phone.about(), "settings": settings(budgets)})
    phone.kept = out / "kept"
    tests, told = {"window": WINDOW, "scroll": [rules.SCROLL], "search": SEARCH, "searchHeld": ["SearchProofs#openHeld"], "typing": rules.TYPING, "linkPaint": rules.LINK_PAINT}.get(given.part, [f"ReaderProofs#{given.part}"]), {}
    if given.part == "motionHeld":
        if not (out / "motion.json").is_file():
            raise Refused("the part motion comes first: it says how long a frame lasts")
        told["plainHoldMs"] = hold(out / "motion.json", "ReaderProofs#motion")
    if given.part == "searchHeld":
        if not (out / "search.json").is_file():
            raise Refused("the part search comes first: it says how long a frame lasts")
        told["plainHoldMs"] = hold(out / "search.json", SEARCH[0])
    try:
        phone.enter()
        began = time.monotonic()
        result = phone.measure(phone.arms[0], tests, PART_LIMIT, told)
        say(f"{', '.join(tests)} ran in {time.monotonic() - began:.0f} s")
    finally:
        clean = phone.leave()
    out.mkdir(parents=True, exist_ok=True)
    # The second half is measured against the first: with a new first one it has to come again.
    for late in {"display": ["displayLate"], "motion": ["motionHeld"], "search": ["searchHeld"]}.get(given.part, []):
        (out / f"{late}.json").unlink(missing_ok=True)
    write(out / f"{given.part}.json", json.dumps(result))
    there = {name: json.loads((out / f"{name}.json").read_text()) for name in PROOFS if (out / f"{name}.json").is_file()}
    said = []
    if given.part in ("trial", "sections"):
        said = [(True, "both apps went on, the window got plain.args whole, the result file came back")] + rules.prove_sections(budgets, result, given.part)
    elif given.part == "window":
        said = rules.prove_window(result)
    elif given.part == "scroll":
        said = rules.prove_scroll(budgets, result)
    elif given.part == "search":
        said = rules.prove_search(budgets, result)
    elif given.part == "searchHeld":
        said = rules.prove_held(there["search"], there["searchHeld"], SEARCH[0], "SearchProofs#openHeld")
    elif given.part == "typing":
        said = rules.prove_typing(budgets, result)
    elif given.part == "linkPaint":
        said = rules.prove_link_paint(budgets, result)
    elif given.part.startswith("display") and {"display", "displayLate"} <= there.keys():
        said = rules.prove_display(there["display"], there["displayLate"])
    elif given.part.startswith("motion") and {"motion", "motionHeld"} <= there.keys():
        said = rules.prove_motion(there["motion"], there["motionHeld"])
    else:
        say("kept; the other half of this proof judges both")
    said.append((clean, "the device is as it was before"))
    for good, words in said:
        say(("ok     " if good else "FAILED ") + words)
    return GOOD if clean and all(good for good, _ in said) else WORSE


# ------------------------------------------------------------------ the three commands

def arguments(words):
    parser = argparse.ArgumentParser(prog="perf.py")
    commands = parser.add_subparsers(dest="command", required=True)
    ab = commands.add_parser("ab")
    ab.add_argument("base")
    ab.add_argument("cand", nargs="?")
    ab.add_argument("--device", action="store_true")
    ab.add_argument("--host", default="mac2")
    ab.add_argument("--metrics")
    ab.add_argument("--rounds", type=int)
    ab.add_argument("--max-rounds", type=int)
    ab.add_argument("--steps", type=int)
    ab.add_argument("--out")
    for switch in ("--force", "--dry-run", "--no-log"):
        ab.add_argument(switch, action="store_true")
    device = commands.add_parser("gate")
    device.add_argument("--device", action="store_true", required=True)
    device.add_argument("folder")
    proof = commands.add_parser("prove")
    proof.add_argument("folder")
    proof.add_argument("part", choices=PROOFS)
    proof.add_argument("--out")
    given = parser.parse_args(words)
    if given.command == "ab" and given.rounds is not None and given.rounds < 2:
        parser.error("--rounds is 2 or more")
    return given


def main(words):
    given = arguments(words)
    # A run that is told to stop still puts the device back.
    for name in (signal.SIGTERM, signal.SIGINT, signal.SIGHUP):
        signal.signal(name, stop)
    def say(line):
        print(line, flush=True)
    budgets = json.loads(rules.BUDGETS.read_text())
    try:
        if given.command == "ab":
            return (compare if given.device else revisions)(given, budgets, say)
        return {"gate": gate, "prove": prove}[given.command](given, budgets, say)
    except (Refused, KeyError, OSError, subprocess.SubprocessError) as fault:
        say(f"refused: {fault}")
        return SETUP
    except Busy as fault:
        say(f"stopped: {fault}")
        return BUSY
    except (Failed, rules.Unreadable) as fault:
        say(f"FAILED: {fault}")
        return WORSE


def stop(number, _frame):
    # Once is enough: a second signal must not end the tidying up.
    for name in (signal.SIGTERM, signal.SIGINT, signal.SIGHUP):
        signal.signal(name, signal.SIG_IGN)
    raise SystemExit(128 + number)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
