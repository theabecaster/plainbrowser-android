"""Breaks rules of one module, :core:browser-core if none is named, one by one, in a copy, and checks that its tests notice each (scripts/*-mutants.py).

A break is noticed when an assertion of a test of that file's rules fails. A run stops at its first failed test; when that one does not count, all of
them run. A test whose wait ended for nothing counts too, and the list says so: a slow machine looks the same. Another exception, a failure of another
test and a run that does not end are printed and do not count. Tests of a time limit (`@Tag("timing")`) do not run here."""
import pathlib
import re
import shutil
import subprocess
import sys
import time
import xml.etree.ElementTree as ElementTree

ROOT = pathlib.Path(__file__).resolve().parent.parent.parent
# One Gradle stays for all the runs, which makes each several times as fast, and ends by itself a minute after the last. It must look at
# the files each time: told by the system, it hears of a change too late and tests the rule that was broken before.
DAEMON = ["-Dorg.gradle.daemon.idletimeout=60000", "--no-watch-fs"]


# What a wait says that ended for nothing: the waits of our tests, and JUnit's own limit by its type.
LATE = ("it never happened", "the signal never came")
# As the failed test says it, and as Gradle does when the process of the tests has ended with it.
MEMORY = ("java.lang.OutOfMemoryError", "Java heap space")


def run(copy, module, limit, task, *options):
    out, count, failed = run_once(copy, module, limit, task, *options)
    # Another job's `gradlew --stop` ends the builds of every lane on that Mac.
    if not count and "stop command received" in out.stdout + out.stderr:
        out, count, failed = run_once(copy, module, limit, task, *options)
    return out, count, failed


def run_once(copy, module, limit, task, *options):
    """What Gradle said, how many tests ran, and the failed ones as (class, test, "assertion", "late" or "threw")."""
    results = copy / module / "build/test-results" / task
    shutil.rmtree(results, ignore_errors=True)
    out = subprocess.run(
        ["./gradlew", "--console=plain", *DAEMON, "--no-build-cache", "-q", "-Pplain.withoutTiming=true", "-Pkotlin.compiler.execution.strategy=in-process",
         f":{module.replace('/', ':')}:{task}", *options, "--continue"], cwd=copy, capture_output=True, text=True, timeout=limit)
    count, failed = read(path.read_text() for path in sorted(results.glob("*.xml")))
    return out, count, failed


# Seconds since the last break: of all, and of the tests alone.
took = [0.0, 0.0]


def read(reports):
    """The number of tests in JUnit's reports, and the failed ones as (class, test, "assertion", "late" or "threw")."""
    count, failed = 0, []
    for report in reports:
        for case in ElementTree.fromstring(report).iter("testcase"):
            count += 1
            took[1] += float(case.get("time", 0))
            for failure in case.findall("failure"):
                kind = failure.get("type", "")
                if kind.endswith(".TimeoutException") or any(words in failure.get("message", "") for words in LATE):
                    how = "late"
                elif kind.startswith(("org.opentest4j.", "java.lang.AssertionError", "org.junit.ComparisonFailure")):
                    how = "assertion"
                else:
                    how = "threw"
                failed.append((case.get("classname").split(".")[-1], case.get("name").removesuffix("()"), how))
    return count, failed


def split(failed, classes):
    """The names of the failures that count, those of an assertion or a wait in [classes], and of the others."""
    marks = {"assertion": "", "late": " (only a wait ended)", "threw": " threw"}
    counts = [f"{c}.{test}{marks[how]}" for c, test, how in failed if how != "threw" and c in classes]
    others = [f"{c}.{test}{marks[how]}" for c, test, how in failed if how == "threw" or c not in classes]
    return counts, others


def keep(folder, name, out):
    """All that Gradle said of a break with which no test ran, in a file of its own: its last lines do not tell a line that does not compile from a Gradle
    that broke off. Returns the file."""
    folder.mkdir(parents=True, exist_ok=True)
    path = folder / (re.sub(r"\W+", "-", name).strip("-") + ".txt")
    path.write_text(f"{name}\nexit {out.returncode}\n\n{out.stdout}\n{out.stderr}")
    return path


def package(module):
    """Where the files of [module] are, if a script says nothing else."""
    return f"{module}/src/main/kotlin/com/plainbrowser/{module.replace('-', '')}/"


def pick(breaks, words=None):
    """The breaks whose names have one of [words], the command line's if none are given: all without a word. A word that chooses nothing, or an option,
    ends the script here, before anything is copied or built."""
    words = sys.argv[1:] if words is None else words
    found = [b for b in breaks if not words or any(word in b[0] for word in words)]
    if not found or any(word.startswith("-") for word in words):
        sys.exit(f"{' '.join(words)!r} is in no break's name. Arguments are words of those names, without any all of them run.")
    return found


def main(name, breaks, tests, module="core/browser-core", task="test", sources=None, only=()):
    """Each break: its name, the file, the line as it is, the line broken. [tests]: for each file the classes that test its rules.
    [module] is the module's folder, [task] its test task: testDebugUnitTest in an Android module.
    [sources] is where the files are, if not in the module's package. [only]: the test classes to run, else all of the module's."""
    sources = sources or package(module)
    copy = ROOT / "build" / name
    breaks = pick(breaks)
    # A file may hold several.
    there = {name for path in (ROOT / module).glob("src/test*/**/*.kt") for name in re.findall(r"^(?:\w+ )*class (\w+)", path.read_text(), re.M)}
    wrong = {f for _, f, _, _ in breaks if not tests.get(f)} | {c for classes in tests.values() for c in classes if c not in there}
    if wrong:
        print(f"FAILED: a file without tests or a test class that is not there: {sorted(wrong)}")
        return 1
    shutil.rmtree(copy, ignore_errors=True)
    skip = shutil.ignore_patterns("build", ".gradle", ".git", ".claude", ".kotlin", "spikes", "node_modules")
    shutil.copytree(ROOT, copy, ignore=skip, symlinks=True)
    bad = []
    try:
        def words(classes):
            return [word for name in sorted(classes) for word in ("--tests", name)]
        out, count, failed = run(copy, module, 600, task, *words(only))
        if out.returncode or not count:
            print(f"FAILED before anything was broken: {failed[:5]} {out.stderr[-800:]}")
            return 1
        print(f"as it is: {count} tests pass", flush=True)
        for name, file, old, new in breaks:
            path = copy / sources / file
            good = path.read_text()
            if good.count(old) != 1:
                print(f"GONE {name}: its line is there {good.count(old)} times", flush=True)
                bad.append(name)
                continue
            path.write_text(good.replace(old, new))
            # No other class counts for this file, so no other one runs.
            chosen = words(tests[file])
            took[:] = [time.monotonic(), 0.0]
            try:
                out, count, failed = run(copy, module, 180, task, *chosen, "--fail-fast")
                if failed and not split(failed, tests[file])[0]:
                    out, count, failed = run(copy, module, 180, task, *chosen)
            except subprocess.TimeoutExpired:
                print(f"SURVIVED {name}: the tests did not end", flush=True)
                bad.append(name)
                continue
            finally:
                path.write_text(good)
            counts, others = split(failed, tests[file])
            # A test of the memory's limit has no other way to fail, and may take the whole process with it.
            if not counts and out.returncode and any(words in out.stdout + out.stderr for words in MEMORY):
                counts = ["the memory ran out"]
            if counts:
                print(f"noticed  {name}: {', '.join(counts[:3])} ({time.monotonic() - took[0]:.0f} s, its tests {took[1]:.0f} s)", flush=True)
            else:
                # The job brings build/test back by itself.
                why = "no test noticed" if count else f"no test ran, {keep(ROOT / 'build/test/mutants', name, out).relative_to(ROOT)} says why: {out.stderr[-300:]}"
                if others:
                    why = f"only what does not count: {', '.join(others[:3])}"
                print(f"SURVIVED {name}: {why}", flush=True)
                bad.append(name)
        print(f"BUILD mutants: {len(breaks)} broken, {len(bad)} not noticed {bad}")
        return 1 if bad else 0
    finally:
        shutil.rmtree(copy, ignore_errors=True)
