#!/usr/bin/env python3
"""Breaks the rules of a launch one by one, in a copy, and checks that the tests notice each (docs/plan/01, 2.3 and A1.4).

scripts/launch-mutants.py [part of a name ...]

Runs in the job queue. It takes about half a minute for each rule. Exit 1: a broken rule that no test noticed, or a rule whose line is gone.
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402

TIMES, MEMORY, EARLY, SCREEN = "LaunchIntervals.kt", "LaunchMemory.kt", "EarlyResult.kt", "LaunchScreen.kt"

SECTIONS = [
    ("the first frame ends twice", TIMES, "if (hasFrame) return", ""),
    ("the launch ends twice", TIMES, "if (isReady) return", ""),
    ("a push is a launch", TIMES, "        hasFrame = true\n        isReady = true\n", ""),
    ("a window's launch is given up when nothing is left to do", TIMES, "if (isWindows) return", ""),
    ("the launch has no name", TIMES, "Signposter.end(Signposts.launch, launch, label)", "Signposter.end(Signposts.launch, launch)"),
]
RECORD = [
    ("another window's page is shown", MEMORY, "record is LaunchRecord.LastTab && window != null && record.hint.windowID != window", "false"),
    ("a window finds only its own", MEMORY, "        file(null).replaceText(text)\n", ""),
    ("a record without its end counts", MEMORY, " || lines.last() != END", ""),
    ("a record of another form counts", MEMORY, " || lines.first() != FORM", ""),
    ("a picture lies anywhere", MEMORY, "hint.picture.takeIf(::isPicture)?.let(folder::resolve)", "folder.resolve(hint.picture)"),
    ("a record may name any file", MEMORY, "said[3].takeIf { it.isEmpty() || isPicture(it) } ?: return null", "said[3]"),
    ("a record with a line too many counts", MEMORY, "said.size != 10", "said.size < 10"),
    ("a file that cannot be read is a private window", MEMORY, "catch (_: IOException) { return LaunchRecord.Search }", "catch (_: IOException) { return LaunchRecord.Private }"),
]
WAIT = [
    ("nobody waits", EARLY, "answer.get(limit.inWholeNanoseconds, TimeUnit.NANOSECONDS)", "answer.getNow(null)"),
    ("one that is late is never told", EARLY, "{ val _ = answer.thenAccept(act) }", "{ if (answer.isDone) act(answer.get()) }"),
]
SHOWN = [
    ("a private window is read", SCREEN, "        if (isPrivate) {\n", "        if (false) {\n"),
    ("a private window has the keys at once", SCREEN, "get() = opening != OpeningScreen.LastTab && !isCoal", "get() = opening != OpeningScreen.LastTab"),
    ("Coal is ready before its mode is known", SCREEN, "if (isCoal) isSettled && isTyping else", ""),
    ("search is ready without its keys", SCREEN, "!opensToSearch || isTyping", "true"),
    ("the last tab waits for keys", SCREEN, "!opensToSearch || isTyping", "isTyping"),
    ("ready before the first frame", SCREEN, "        if (!isDrawn) return\n", ""),
    ("a late picture never comes", SCREEN, "if (shown == null) decoded.whenThere {", "if (false) decoded.whenThere {"),
    ("a memory that fails ends the app", SCREEN, "catch (_: Exception)", "catch (_: IllegalMonitorStateException)"),
    ("a failure is waited for", SCREEN, "            decoded.give(found)\n        }", "            if (found != null) decoded.give(found)\n        }"),
    ("any tab counts as the picture's", SCREEN, "hint != null && hint.tabID == tab", "hint != null"),
]
SETS = [
    (SECTIONS, {TIMES: ["LaunchIntervalsTests"]}, "core/signposts", "test", None),
    (RECORD, {MEMORY: ["LaunchMemoryTests"]}, "core/storage", "test", None),
    (WAIT, {EARLY: ["EarlyResultTests"]}, "core/browser-core", "test", None),
    (SHOWN, {SCREEN: ["LaunchScreenTests"]}, "app", "testDevFullDebugUnitTest", None),
]
if __name__ == "__main__":
    chosen = [s for s in SETS if not sys.argv[1:] or any(word in rule[0] for rule in s[0] for word in sys.argv[1:])]
    sys.exit(max([mutants.main("launch-mutants", rules, tests, module=module, task=task, sources=sources) for rules, tests, module, task, sources in chosen], default=1))
