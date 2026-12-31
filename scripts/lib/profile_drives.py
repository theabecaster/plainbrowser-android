#!/usr/bin/env python3
"""What the Baseline Profile must hold (docs/plan/01, 2.13): the lines of baselineprofile/drives.tsv, the tests of Drives.kt and the "Steps done" of plan 06.

  scripts/lib/profile_drives.py <repo>     prints kind and drive of every line whose step is done. Exit 1: a finished step has no drive, or a drive no line, and which
"""
import re
import sys
from pathlib import Path

from papers import WITHOUT_PAPERS, papers_of


def judge(table, tests, steps):
    """The drives to run, [(kind, drive)], and what is wrong. [table]: the text of drives.tsv, [tests]: of Drives.kt, [steps]: of plan 06, or None where it is not:
    then no step counts as done, and what Drives.kt has is run."""
    rows = [line.split("\t") for line in table.splitlines() if line and not line.startswith("#")]
    done = set() if steps is None else set(re.findall(r"[\w.-]+\w", re.search(r"^\*\*Steps done:\*\*(.*)$", steps, re.M)[1]))
    there = set(re.findall(r"^\s*@Test fun (\w+)\(", tests, re.M))
    run = [(kind, drive) for kind, drive, step in rows if step in done or drive in there]
    wrong = [f"{step} is done, and Drives.kt has no `{drive}`" for _, drive, step in rows if step in done and drive not in there]
    wrong += [f"Drives.kt has `{drive}`, and drives.tsv does not" for drive in sorted(there - {drive for _, drive, _ in rows})]
    return run, wrong


def main():
    root = Path(sys.argv[1])
    drives, papers = root / "baselineprofile", papers_of(root)
    if papers is None:
        print(f"profile: whether a finished step has its drive: {WITHOUT_PAPERS}", file=sys.stderr)
    run, wrong = judge((drives / "drives.tsv").read_text(), (drives / "src/main/kotlin/com/plainbrowser/baselineprofile/Drives.kt").read_text(),
                       papers and (papers / "docs/plan/06-delivery-roadmap.md").read_text())
    for what in wrong:
        print(f"profile: {what}", file=sys.stderr)
    print("\n".join(f"{kind} {drive}" for kind, drive in run))
    return 1 if wrong else 0


if __name__ == "__main__":
    sys.exit(main())
