#!/usr/bin/env python3
"""Picks the tests a change needs, for scripts/check.sh (docs/testing.md). A port of the iPhone's scripts/lib/check_select.py.

    select_tests.py --tier 1|2|3 [--base <ref>] [--wide] [--head] [--files <path>...]   JSON on stdout
    select_tests.py --lint                                                      faults on stderr, exit 1

It only reads files and git. Module tests: a changed file of a module selects the tests of every module that depends on it, directly or
through others (gradle/module-graph.json, which the build writes and its lint compares). UI tests: uitests/features.json maps paths to test
classes; a changed test file selects its own classes; an app or UI file that no feature claims selects the Check plan.
"""
import argparse
import functools
import importlib.util
import json
import os
import re
import subprocess
import sys
from pathlib import Path

from papers import WITHOUT_PAPERS, papers_of

ROOT = Path(__file__).resolve().parents[2]
UI = "uitests"
PLANS = ("Check", "Wide", "Smoke", "Perf", "Proofs")
# One run of an emulator, and what its start takes of it.
EMULATOR_LIMIT_S, EMULATOR_START_S = 290, 20
# No test of their own: the lint reads these, or nothing of the app does.
NO_TESTS = ["docs/**", "*.md", "**/*.md", "LICENSE*", "scripts/**", "tools/**", "spikes/**", "parity/**", ".gitignore", "**/.gitignore", ".claude/**", ".github/**",
            "build-logic/**", "contract.lock", "contract/manifest.tsv", "contract/docs/**", "contract/tools/**", f"{UI}/features.json", f"{UI}/quarantine.txt",
            f"{UI}/plans/suites.tsv", f"{UI}/plans/app-phone.tsv", f"{UI}/plans/Smoke.txt", f"{UI}/plans/Perf.txt", f"{UI}/plans/Proofs.txt", f"{UI}/android-15.txt", "benchmark/**", "baselineprofile/**",
            "gradle/*.tsv", "gradle/plugins.txt", "gradle/module-graph.json"]
# What can break on Android 15 alone: code and resources that ship, attributes of a manifest, a library. uitests/android-15.txt and the script run there with a lane's head.
ANDROID_15 = ["app/src/main/**", "ui/**/src/main/**", "platform/android/**/src/main/**", "engine/web-webview/src/main/**", "gradle/libs.versions.toml",
              "**/AndroidManifest.xml", f"{UI}/android-15.txt"]
# A part of a script that runs only with a word, `(|<word>)` also without one.
WORDS_BRANCH = re.compile(r"\$\{2:-\} == (\([\w|-]*\)|[\w-]+) \]\]; then .*?(?=\b(?:elif|else|fi)\b)", re.S)
ANDROID_15_SCRIPT = "scripts/first-window-phone.sh"
# What every module is built with, or reads.
EVERY_MODULE = ["gradle/libs.versions.toml", "gradle/verification-metadata.xml", "gradle/wrapper/**", "gradle.properties", "settings.gradle.kts", "build.gradle.kts"]


@functools.lru_cache(maxsize=None)
def glob_re(pattern):
    """A glob as a regex: ** crosses folders, * and ? stay inside one."""
    out, i = "", 0
    while i < len(pattern):
        for sign, regex in (("**/", "(?:.*/)?"), ("**", ".*"), ("*", "[^/]*"), ("?", "[^/]")):
            if pattern.startswith(sign, i):
                out, i = out + regex, i + len(sign)
                break
        else:
            out, i = out + re.escape(pattern[i]), i + 1
    return re.compile(out + r"\Z")


def matches(path, patterns):
    return any(glob_re(p).match(path) for p in patterns)


@functools.lru_cache(maxsize=None)
def parity():
    """tools/parity/ui-tests.py: the one reader of Kotlin tests."""
    sys.path[:0] = [str(ROOT / "tools/contract"), str(ROOT / "tools/parity")]
    made = importlib.util.spec_from_file_location("ui_tests", ROOT / "tools/parity/ui-tests.py")
    module = importlib.util.module_from_spec(made)
    made.loader.exec_module(module)
    return module


class Repo:
    """The files the choice is made from."""

    def __init__(self, root=ROOT):
        self.root = Path(root)

    def text(self, path):
        file = self.root / path
        return file.read_text(encoding="utf-8") if file.is_file() else ""

    def lines(self, path):
        return [line for line in (raw.split("#")[0].rstrip() for raw in self.text(path).splitlines()) if line.strip()]

    @functools.cached_property
    def modules(self):
        """{":core:http": {"dir", "kind", "uses", "jvm": [tasks], "phone": [tasks, none for the app: app_phone], "reads": [folders outside the module]}}"""
        found = json.loads(self.text("gradle/module-graph.json"))
        for name, module in found.items():
            folder = self.root / module["dir"] / "src"
            app = module["kind"] == "app"
            module["jvm"] = [f"{name}:" + ("test" if module["kind"] == "jvm" else "testDevFullDebugUnitTest" if app else "testDebugUnitTest")] \
                if any(folder.glob("test*/**/*.kt")) else []
            module["phone"] = [f"{name}:connectedDebugAndroidTest"] if not app and any(folder.glob("androidTest*/**/*.kt")) else []
            build = self.text(module["dir"] + "/build.gradle.kts")
            module["reads"] = re.findall(r'"((?:contract|contract-android|parity|gradle)/[^"]*)"', build)
            # build-logic names the folders for it.
            if re.search(r"^webScripts\(\)", build, re.M):
                module["reads"] += ["contract/web-scripts", "tools/web-scripts"]
            # A test may open a file by its path from the module's folder.
            module["reads"] += [path for file in sorted(folder.glob("test*/**/*.kt")) for path in re.findall(r'"(?:\.\./)+((?:contract|contract-android)/[^"]*)"', file.read_text(encoding="utf-8"))]
        return found

    @functools.cached_property
    def papers(self):
        return papers_of(self.root)

    @functools.cached_property
    def features(self):
        return json.loads(self.text(f"{UI}/features.json"))["features"]

    @functools.cached_property
    def classes(self):
        """{class: (file, [tests])} of :uitests, as the parity lint reads them."""
        out = {}
        for file in sorted((self.root / UI / "src/main").rglob("*.kt")):
            path = file.relative_to(self.root).as_posix()
            for name in parity().kotlin_tests(file.read_text(encoding="utf-8"), path):
                name, test = name.split("/")
                out.setdefault(name, (path, []))[1].append(test)
        return out

    @functools.cached_property
    def measured(self):
        """The classes that test the measured build (`@Measured`)."""
        return {name for name, (path, _) in self.classes.items() if re.search(r"^@Measured\b", self.text(path), re.M)}

    @functools.cached_property
    def opens_pages(self):
        """The classes that open a page (`@OpensPages`)."""
        return {name for name, (path, _) in self.classes.items() if re.search(r"^@OpensPages\b", self.text(path), re.M)}

    def plan(self, name):
        return self.lines(f"{UI}/plans/{name}.txt")

    @functools.cached_property
    def suites(self):
        """[(suite, test, step, state)]"""
        return [tuple(line.split("\t")) for line in self.lines(f"{UI}/plans/suites.tsv")]

    @functools.cached_property
    def app_phone(self):
        """[(script, words, [phones], seconds, why not on both)]: what runs the tests inside the app."""
        rows = [line.split("\t") for line in self.lines(f"{UI}/plans/app-phone.tsv")]
        return [(row[0], [] if row[1] == "-" else row[1].split(), row[2].split(","), int(row[3]), row[4]) if len(row) == 5 and row[3].isdigit() else tuple(row) for row in rows]

    @functools.cached_property
    def app_classes(self):
        """{class: (file, [tests])} of app/src/androidTest*, for those that have tests."""
        out = {}
        for file in sorted((self.root / "app/src").glob("androidTest*/**/*.kt")):
            tests = re.findall(r"^\s*@Test\b.*?\bfun (\w+)", file.read_text(encoding="utf-8"), re.M | re.S)
            if tests:
                out[file.stem] = (file.relative_to(self.root).as_posix(), tests)
        return out

    def runs_in(self, script, name, test, words=()):
        """Whether [script] runs this test with these words: it names the whole class, or the class and the test. What it names behind `${2:-} == <word>` counts for that word alone."""
        text = "\n".join(line for line in self.text(script).splitlines() if not line.lstrip().startswith("#"))
        text = WORDS_BRANCH.sub(lambda branch: branch[0] if (words[0] if words else "") in branch[1].strip("()").split("|") else "", text)
        return bool(re.search(rf"\b{name}\b(?!#)", text) or re.search(rf"\b{name}#", text) and re.search(rf"\b{test}\b", text))

    @functools.cached_property
    def android_15(self):
        return self.lines(f"{UI}/android-15.txt")

    @functools.cached_property
    def quarantine(self):
        return [line.strip() for line in self.lines(f"{UI}/quarantine.txt")]

    @functools.cached_property
    def test_files(self):
        """The Kotlin files of all tests, by name. Looked up once, and without build output and hidden folders: a worktree in .claude has its own tests, which say nothing of these."""
        found = {}
        for folder, below, files in os.walk(self.root):
            below[:] = sorted(name for name in below if not name.startswith(".") and name != "build")
            if re.search(r"/src/(test|androidTest)[^/]*(/|$)", folder):
                for file in sorted(files):
                    if file.endswith(".kt"):
                        found.setdefault(file[:-3], []).append(Path(folder, file))
        return found

    def git(self, *args):
        return subprocess.run(["git", *args], cwd=self.root, capture_output=True, text=True, check=True).stdout

    def changed(self, base):
        files = set(self.git("diff", "--name-only", "-z", "HEAD").split("\0")) | set(self.git("ls-files", "--others", "--exclude-standard", "-z").split("\0"))
        if base:
            files |= set(self.git("diff", "--name-only", "-z", f"{base}...HEAD").split("\0"))
        return sorted(files - {""})

    def default_base(self):
        known = subprocess.run(["git", "rev-parse", "--verify", "-q", "dev"], cwd=self.root, capture_output=True).returncode == 0
        return "dev" if known else None


def reached(modules, name):
    """Every module that [name] uses, through others too."""
    seen, waiting = set(), [name]
    while waiting:
        for used in modules.get(waiting.pop(), {}).get("uses", ()):
            if used not in seen:
                seen.add(used)
                waiting.append(used)
    return seen


def module_of(modules, path):
    inside = [name for name, m in modules.items() if path.startswith(m["dir"] + "/")]
    return max(inside, key=lambda name: len(modules[name]["dir"]), default=None)


def overlaps(a, b):
    """One id holds the other (a class holds its tests)."""
    return a == b or a.startswith(b + "/") or b.startswith(a + "/")


def batches(rows, only_first):
    """The scripts of app-phone.tsv as runs: as many on one emulator as fit under the limit with its start."""
    every = []
    for phone in dict.fromkeys(phone for row in rows for phone in row[2]):
        runs = []           # [seconds left, scripts]
        for script, words, phones, seconds, _ in rows:
            if phone not in (phones[:1] if only_first else phones):
                continue
            run = next((run for run in runs if run[0] >= seconds), None)
            if run is None:
                run = [EMULATOR_LIMIT_S - EMULATOR_START_S, []]
                runs.append(run)
            run[0] -= seconds
            run[1].append({"script": script, "words": words})
        every += [{"profile": phone if ":" in phone else f"phone:{phone}", "scripts": scripts} for _, scripts in runs]
    return every


def phone_tickets(repo):
    """check.sh --phone: every script of the tests inside Plain on each of its phones, with the cases that have to run. The engine's contract and its profiles run without Plain."""
    rows = [row for row in repo.app_phone if not row[0].endswith(("engine-pages-phone.sh", "engine-profiles-phone.sh"))]
    tickets = batches(rows, only_first=False)
    for ticket in tickets:
        for entry in ticket["scripts"]:
            entry["cases"] = sorted(f"{name}/{test}" for name, (_, tests) in repo.app_classes.items() for test in tests if repo.runs_in(entry["script"], name, test, entry["words"]))
    return {"tickets": tickets, "seconds": EMULATOR_LIMIT_S - EMULATOR_START_S}


def select(repo, tier, files, want_wide=False, is_head=False):
    modules = repo.modules
    reasons, ui, affected, direct = [], set(), set(), set()
    every = tier >= 2
    for file in files:
        why = []
        readers = sorted(name for name, m in modules.items() if any(file.startswith(folder + "/") or file == folder for folder in m.get("reads", ())))
        if matches(file, NO_TESTS) and not readers:
            reasons.append(f"{file}: no tests needed")
            continue
        if matches(file, EVERY_MODULE):
            every = True
            ui.add("@Check")
            reasons.append(f"{file}: every module's tests, the Check plan")
            continue
        module = module_of(modules, file)
        if module == ":uitests":
            own = sorted(name for name, (path, _) in repo.classes.items() if path == file)
            if own:
                ui.update(own)
                why.append("its classes " + ", ".join(own))
            elif file == f"{UI}/plans/Wide.txt":
                ui.update(repo.plan("Wide"))
                why.append("the Wide plan")
            else:
                ui.add("@Check")
                why.append("every UI test builds on it: the Check plan")
        elif module:
            (direct if re.match(re.escape(modules[module]["dir"]) + r"/src/(test|androidTest)\w*/", file) else affected).add(module)
            why.append(f"module {module}")
        if readers:
            direct.update(readers)
            why.append("read by " + ", ".join(readers))
        hits = [name for name, feature in repo.features.items() if matches(file, feature["paths"])]
        for name in hits:
            ui.update(repo.features[name]["classes"])
        if hits:
            why.append("features " + ", ".join(hits))
        elif module in (":app",) or (module or "").startswith(":ui:"):
            if not re.search(r"/src/(test|androidTest)\w*/", file):
                ui.add("@Check")
                why.append("no feature claims it: the Check plan")
        elif not module and not readers and file.startswith(("contract/", "contract-android/")):
            why.append("no module reads it")
        elif not module and not readers:
            ui.add("@Check")
            why.append("nobody claims it: the Check plan")
        reasons.append(f"{file}: " + "; ".join(why))

    chosen = sorted(modules if every else (m for m in modules if m in direct or m in affected or reached(modules, m) & affected))
    jvm = [task for m in chosen for task in modules[m]["jvm"]]
    phone = [task for m in chosen for task in modules[m]["phone"]]

    ids = set()
    for entry in ui:
        ids.update(repo.plan("Check") if entry == "@Check" else [entry])
    if ids and tier == 1:       # a case of a suite runs only when what it needs is built
        ids -= {test for _, test, _, state in repo.suites if state == "waits"}
    wide = repo.plan("Wide")
    wide_only = {entry for entry in wide if "/" not in entry}
    narrow = sorted(i for i in ids if i not in wide and not any(overlaps(i, w) and i.count("/") >= w.count("/") for w in wide_only))
    touched_wide = sorted(w for w in wide if any(overlaps(i, w) for i in ids))
    on = sorted({test for _, test, _, state in repo.suites if state == "on" and test.split("/")[0] in repo.classes})
    waits = sorted({test for _, test, _, state in repo.suites if state == "waits"})
    skip = repo.quarantine if tier <= 2 else []

    def whole(entries):         # a class stands for its tests
        return sorted(i for i in entries if "/" not in i or i.split("/")[0] not in entries)

    # The tests inside the app take minutes, and nearly every change reaches the app: only tier 3 runs them all.
    touched = {script for file in files for feature in repo.features.values() if matches(file, feature["paths"]) for script in feature.get("inside", ())} | set(files)
    touched |= {row[0] for row in repo.app_phone for name, (path, tests) in repo.app_classes.items() if path in files and any(repo.runs_in(row[0], name, test, row[1]) for test in tests)}
    scripts = [row for row in repo.app_phone if tier == 3 or row[0] in touched]
    inside = batches(scripts, only_first=tier == 1)
    on_15 = tier == 1 and any(matches(file, ANDROID_15) for file in files)

    def ui_run(profiles, only, **more):
        return {"profiles": profiles, "only": only, "skip": skip, **more}

    what, runs = [], []
    if jvm:
        what.append(f"JVM tests of {len(set(t.rsplit(':', 1)[0] for t in jvm))} modules")
    if phone:
        what.append("tests on phone 37.2 of " + ", ".join(sorted({t.rsplit(':', 1)[0] for t in phone})))
    if scripts:
        what.append(f"tests inside the app, on phone 37.2{'' if tier == 1 else ' and 35'}, {len(inside)} emulators: " + ", ".join(dict.fromkeys(Path(row[0]).name for row in scripts)))
    if ":app" in chosen and len(scripts) < len(repo.app_phone):
        what.append(f"not run: {len(repo.app_phone) - len(scripts)} scripts of tests inside the app that no file here touches (they run in --all)")
    if tier == 1:
        if narrow:
            narrow = whole(narrow)
            runs.append(ui_run(["phone:37.2"], narrow))
            what.append(f"{len(narrow)} UI test ids on phone 37.2")
        if touched_wide and want_wide:
            runs.append(ui_run(["fold:37.2"], touched_wide, posture="open"))
            what.append(f"{len(touched_wide)} Wide ids on fold 37.2, open")
        elif touched_wide:
            what.append(f"not run: {len(touched_wide)} Wide ids (add --wide, or they run in --merge)")
        if on_15 and is_head:
            inside += [{"profile": "phone:35", "scripts": [{"script": row[0], "words": row[1]} for row in repo.app_phone if row[0] == ANDROID_15_SCRIPT]}]
            runs.append(ui_run(["phone:35"], repo.android_15))
            what.append(f"the Android 15 set on phone 35: {ANDROID_15_SCRIPT} and {len(repo.android_15)} UI test ids")
        elif on_15:
            what.append("not run: the Android 15 set, which this change needs once, with its head (add --head)")
    elif tier == 2:
        # The same case in a plan and in a suite runs once on each emulator.
        runs.append(ui_run(["phone:37.2", "phone:35"], whole(set(repo.plan("Check")) | set(on))))
        runs.append(ui_run(["fold:37.2"], repo.plan("Check"), posture="closed"))
        what += ["the Check plan and the suites on phone 37.2 and 35", "the Check plan on fold 37.2, closed"]
        if touched_wide:
            runs.append(ui_run(["fold:37.2"], touched_wide, posture="open"))
            what.append(f"{len(touched_wide)} Wide ids the change touches on fold 37.2, open")
    else:
        everything = sorted(name for name in repo.classes if name not in wide_only)
        runs.append(ui_run(["phone:37.2", "phone:35"], everything, slow=True))
        runs.append(ui_run(["fold:37.2"], everything, posture="closed", slow=True))
        runs.append(ui_run(["fold:37.2"], wide, posture="open", slow=True))
        runs.append(ui_run(["tablet:37.2"], wide, slow=True))
        runs.append(ui_run(["phone:37.2"], repo.plan("Check"), dropActivities=True, slow=True))
        what += ["every UI test on phone 37.2 and 35 and on fold, closed", "the Wide plan on fold, open, and on tablet", "the Check plan with \"Don't keep activities\""]
    # The tests of the measured build have a run of their own: another app is on the emulator.
    apart = sorted({i for run in runs for i in run["only"] if i.split("/")[0] in repo.measured})
    for run in runs:
        run["only"] = [i for i in run["only"] if i not in apart]
    if apart or tier >= 2 and repo.measured:
        runs.append(ui_run(["phone:37.2"], apart or sorted(repo.measured), measured=True))
        what.append("the tests of the measured build on phone 37.2")
    # No page of Plain opens on phone:35 (docs/development.md, "Emulators"), so there each class that opens one is left out.
    pages = {i for run in runs if "phone:35" in run["profiles"] for i in run["only"] if i.split("/")[0] in repo.opens_pages}
    if pages:
        runs = [part for run in runs for part in ([
            {**run, "profiles": [p for p in run["profiles"] if p != "phone:35"]},
            {**run, "profiles": ["phone:35"], "only": [i for i in run["only"] if i not in pages]}] if "phone:35" in run["profiles"] else [run])]
        what.append(f"not on phone 35, where no page opens: {', '.join(sorted(pages))}")
    runs = [run for run in runs if run["only"]]
    if waits:
        what.append(f"{len(waits)} cases of the suites wait for their step")
    return {"tier": tier, "files": files, "reasons": reasons, "jvm": jvm, "phone": phone, "inside": inside, "ui": runs, "quarantined": skip, "waits": waits, "what": what}


def lint(repo):
    faults = []

    def known(where, entry):
        name, _, test = entry.partition("/")
        if entry == "@Check":
            return
        if name not in repo.classes:
            faults.append(f"{where}: no UI test class {name}")
        elif test and test not in repo.classes[name][1]:
            faults.append(f"{where}: no test {test} in {name}")

    tracked = repo.git("ls-files", "--cached", "--others", "--exclude-standard").splitlines()
    for name, feature in repo.features.items():
        for pattern in feature["paths"]:
            if not any(glob_re(pattern).match(file) for file in tracked):
                faults.append(f"features.json, {name}: {pattern} matches no file")
        faults += [f"features.json, {name}: {script} is no script of app-phone.tsv" for script in feature.get("inside", ()) if script not in {row[0] for row in repo.app_phone}]
        for entry in feature["classes"]:
            known(f"features.json, {name}", entry)
    for plan in PLANS:
        if not (repo.root / UI / "plans" / f"{plan}.txt").is_file():
            faults.append(f"plans/{plan}.txt is not there")
        for entry in repo.plan(plan):
            known(f"plans/{plan}.txt", entry)
    for raw in repo.text(f"{UI}/quarantine.txt").splitlines():
        if raw.strip() and not raw.startswith("#"):
            entry, _, why = raw.partition("#")
            known("quarantine.txt", entry.strip())
            if not re.match(r"\s*\d{4}-\d\d-\d\d \S+.*; \S+", why):
                faults.append(f"quarantine.txt: {entry.strip()} needs \"# <date> <reason>; <who fixes it>\"")
    for entry in repo.android_15:
        known("android-15.txt", entry)
    if "35" not in next((row[2] for row in repo.app_phone if row[0] == ANDROID_15_SCRIPT), "35"):
        faults.append(f"app-phone.tsv: {ANDROID_15_SCRIPT} is of the Android 15 set and has to run on 35")
    faults += suite_faults(repo) + inside_faults(repo)
    return faults


def inside_faults(repo):
    """app-phone.tsv: every row whole, and every test inside the app is one that a tier runs."""
    faults = []
    for row in repo.app_phone:
        if len(row) != 5 or not isinstance(row[3], int) or not set(row[2]) <= {"37.2", "35", "fold:37.2"}:
            faults.append("app-phone.tsv: script, words, phones, seconds and a reason expected in: " + " | ".join(map(str, row)))
            return faults
        if not (repo.root / row[0]).is_file():
            faults.append(f"app-phone.tsv: {row[0]} is not there")
        if row[3] > EMULATOR_LIMIT_S - EMULATOR_START_S:
            faults.append(f"app-phone.tsv: {row[0]} takes {row[3]} s, too long for one emulator: split it")
        if not any(row[0] in feature.get("inside", ()) for feature in repo.features.values()):
            faults.append(f"features.json: no feature has {row[0]}, so no lane would run it")
        if len(row[2]) < 2 and len(row[4]) < 10:
            faults.append(f"app-phone.tsv: {row[0]} runs on one phone, so it says why")
    for name, (path, tests) in repo.app_classes.items():
        faults += [f"{path}: no tier runs {test}: a script of uitests/plans/app-phone.tsv has to name it" for test in tests if not is_run_inside(repo, name, test)]
        # A round looks for its cases by the file's name.
        parts = re.split(r"^(?:\w+ )*class (\w+)", repo.text(path), flags=re.M)
        faults += [f"{path}: {other} has tests and needs a file of its own name" for other, body in zip(parts[1::2], parts[2::2]) if other != name and re.search(r"^\s*@Test\b", body, re.M)]
        for script in sorted({row[0] for row in repo.app_phone}):
            rows = {tuple(row[1]) for row in repo.app_phone if row[0] == script}
            twice = [test for test in tests if sum(repo.runs_in(script, name, test, words) for words in rows) > 1]
            if twice:
                faults.append(f"app-phone.tsv: {script} has {name}/{twice[0]} in the rows of two words, and a round expects it of both: a script for each")
    return faults


def is_run_inside(repo, name, test):
    return any(repo.runs_in(script, name, test, words) for script, words, *_ in repo.app_phone)


def suite_faults(repo):
    """suites.tsv: every row whole, its step in the plan, no case twice; a case that is on exists, and one whose step is done does not wait.
    What is asked of the plan is left out where the papers are not."""
    faults, seen = [], set()
    plans = repo.papers and "".join(file.read_text(encoding="utf-8") for file in sorted((repo.papers / "docs/plan").glob("0*.md")))
    done = done_steps((repo.papers / "docs/plan/06-delivery-roadmap.md").read_text(encoding="utf-8")) if repo.papers else set()
    for row in repo.suites:
        if len(row) != 4 or row[3] not in ("on", "waits"):
            faults.append("suites.tsv: suite, test, step and on or waits expected in: " + " | ".join(row))
            continue
        suite, test, step, state = row
        if (suite, test) in seen:
            faults.append(f"suites.tsv: {suite} has {test} twice")
        seen.add((suite, test))
        if repo.papers and not re.search(r"^\|\s*\*{0,2}" + re.escape(step) + r"\b", plans, re.M):
            faults.append(f"suites.tsv: {test} waits for {step}, which is no step of the plan")
        if state == "waits" and step in done:
            faults.append(f"suites.tsv: {test} waits, though {step} is done")
        name, _, case = test.partition("/")
        if state == "on" and name in repo.classes and case not in repo.classes[name][1]:
            faults.append(f"suites.tsv: {test} is on, and there is no such test")
        elif state == "on" and name not in repo.classes and not is_module_test(repo, name, case):
            faults.append(f"suites.tsv: {test} is on, and there is no such test")
        elif state == "on" and not is_run(repo, name, case):
            faults.append(f"suites.tsv: {test} is on, and no tier runs it")
    return faults


def is_module_test(repo, name, case):
    """Whether a module's own tests have this one, on the JVM or on a phone: `Class/a name in words`, or its plain name."""
    return bool(homes(repo, name, case))


def homes(repo, name, case):
    """The files that have this test, by their paths."""
    return [file.relative_to(repo.root).as_posix() for file in repo.test_files.get(name, [])
            if re.search(rf"\bfun (`{re.escape(case)}`|{re.escape(case)})\(", file.read_text(encoding="utf-8"))]


def is_run(repo, name, case):
    """Whether a tier runs this case of a suite: with the UI tests, by a task of its module, or by a script inside the app (tier 3 all, the others what is touched)."""
    if name in repo.classes:
        return True             # tier 2 adds each one that is on
    for path in homes(repo, name, case):
        module = repo.modules.get(module_of(repo.modules, path), {})
        if "/src/androidTest" not in path and module.get("jvm") or "/src/androidTest" in path and module.get("phone") or path.startswith("app/src/androidTest") and is_run_inside(repo, name, case):
            return True
    return False


def done_steps(roadmap):
    """The steps on 06's line "**Steps done:** F4.1, F4.2"."""
    return {step.strip() for line in re.findall(r"^\*\*Steps done:\*\* (.*)$", roadmap, re.M) for step in line.rstrip(".").split(",")}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--tier", type=int, choices=(1, 2, 3), default=1)
    parser.add_argument("--base")
    parser.add_argument("--wide", action="store_true")
    parser.add_argument("--head", action="store_true")
    parser.add_argument("--files", nargs="*")
    parser.add_argument("--phone", action="store_true")
    parser.add_argument("--lint", action="store_true")
    given = parser.parse_args()
    repo = Repo()
    if given.lint:
        faults = lint(repo)
        if repo.papers is None:
            print(f"check lint: the steps of uitests/plans/suites.tsv: {WITHOUT_PAPERS}")
        for fault in faults:
            print(f"check lint: {fault}", file=sys.stderr)
        sys.exit(1 if faults else 0)
    if given.phone:
        return print(json.dumps(phone_tickets(repo)))
    files = sorted(set(given.files)) if given.files is not None else repo.changed(given.base or repo.default_base())
    print(json.dumps(select(repo, given.tier, files, given.wide, given.head), indent=1))


if __name__ == "__main__":
    main()
