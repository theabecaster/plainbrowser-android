#!/usr/bin/env python3
"""Breaks the rules of Find on Page one by one, in a copy, and checks that the tests notice each: which answers count, what ends a search, which words come back and what the
pages leave to the keyboard.

scripts/find-mutants.py [part of a name ...]

Runs in the job queue, half a minute for each rule: ask for "engine:" or "shell:". Exit 1: a broken rule that no test noticed, or a rule whose line is gone.
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402

FIND, PARTS = "PageFind.kt", "FindParts.kt"

ENGINE = [
    ("engine: a count that is not over", FIND, "if (!isFinished || words.isEmpty()) return", "if (words.isEmpty()) return"),
    ("engine: a late count for no words", FIND, "if (!isFinished || words.isEmpty()) return", "if (!isFinished) return"),
    ("engine: the words outlive the bar", FIND, "        words = \"\"\n", ""),
    ("engine: counted from 0", FIND, "Found(at + 1, of)", "Found(at, of)"),
    ("engine: the same words are sought again", FIND, "if (isOver || words == this.words) return", "if (isOver) return"),
    ("engine: no words leave the marks", FIND, "            search.clear()\n            found?.invoke(null)", "            found?.invoke(null)"),
    ("engine: no words leave the count", FIND, "            search.clear()\n            found?.invoke(null)", "            search.clear()"),
    ("engine: a step without words", FIND, "if (!isOver && words.isNotEmpty()) search.step(isForward)", "if (!isOver) search.step(isForward)"),
    ("engine: the same count is told again", FIND, "        if (now == told) return\n", ""),
    ("engine: the marks outlive the bar", FIND, "        isOver = true\n        search.clear()\n", "        isOver = true\n"),
    ("engine: another document is not told", FIND, "        ended?.invoke()\n", ""),
    ("engine: other words have the number of before", FIND, "        told = null\n        if", "        if"),
    ("engine: later words are not doubted", FIND, "        hasAnswer = false\n", ""),
    ("engine: a first nothing is believed", FIND, "        if (isFirst && of == 0) return search.seek(words)\n", ""),
    ("engine: every nothing is doubted", FIND, "isFirst && of == 0", "of == 0"),
    ("engine: every first answer is doubted", FIND, "isFirst && of == 0", "isFirst"),
    ("engine: the first search goes on beside the second", FIND, "        now?.end()\n        return", "        return"),
]
SHELL = [
    ("shell: private keeps the words", PARTS, "address.takeIf { !isPrivate }", "address"),
    ("shell: the words come to any page", PARTS, "address != null && whole(address) == it.page", "address != null"),
    ("shell: a step inside is another page", PARTS, "address.substringBefore('#')", "address"),
    ("shell: the pages do not wait for the keyboard", PARTS, "if (isRising && keyboard > height) false else rests()", "rests()"),
    ("shell: the pages wait as it goes", PARTS, "if (isRising && keyboard > height) false", "if (isRising) false"),
    ("shell: the room is always another one", PARTS, "(next != height).also", "true.also"),
    ("shell: a closed Find keeps its room", PARTS, "        next = 0\n        height = 0", "        height = 0"),
    ("shell: the count takes the words' room", PARTS, "count > 0 && room - count - gap >= least", "count > 0"),
    ("shell: a count of nothing has a gap", PARTS, "count > 0 && room", "room"),
    ("shell: less than no room", PARTS, "maxOf(0, if (showsCount) room - count - gap else room)", "if (showsCount) room - count - gap else room"),
]
SETS = [
    (ENGINE, {FIND: ["PageFindTests"]}, "engine/web"),
    (SHELL, {PARTS: ["FindPartsTests"]}, "ui/shell"),
]
if __name__ == "__main__":
    # A set of which no name was asked for has nothing to do.
    chosen = [s for s in SETS if not sys.argv[1:] or any(word in rule[0] for rule in s[0] for word in sys.argv[1:])]
    sys.exit(max([mutants.main("find-mutants", rules, tests, module=module, task="testDebugUnitTest", only=sum(tests.values(), [])) for rules, tests, module in chosen], default=1))
