#!/usr/bin/env python3
"""Fixed sleeps in tests may only go down, and a UI test clicks no place of its own (docs/testing.md, "Writing tests"). A port of the iPhone's scripts/lib/test_sleeps.py.

    test_sleeps.py            exit 1 when a test file has more or fewer sleeps than its line in test-sleeps.txt
    test_sleeps.py --update   writes test-sleeps.txt from the tree as it is

A sleep before a check guesses how long something takes, and a loaded test Mac takes longer. Wait for the event. The interval of a bounded
wait, or a pause for something that nothing reports, is counted in test-sleeps.txt ("<count> <path>"); its reason stands beside the sleep.
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
BASELINE = "scripts/lib/test-sleeps.txt"
SLEEP = re.compile(r"\b(?:Thread|SystemClock|TimeUnit\.\w+)\s*\.\s*sleep\s*\(|(?<![\w.])(?:sleep|delay)\s*\(")
# A place on the screen that a test made up. Click what was found: an object knows where it is.
PLACE = re.compile(r"\bdevice\s*\.\s*(?:click|longClick)\s*\(")
FOLDERS = ("uitests/src", "testing", "benchmark/src")


def counts(root):
    found = {}
    # Not into .git: git tidies it up by itself, and a folder that goes meanwhile ends the walk.
    tops = [top for top in sorted(root.iterdir()) if top.is_dir() and not top.name.startswith((".", "build")) and top.name != "spikes"]
    for file in (file for top in tops for file in top.rglob("*.kt")):
        path = file.relative_to(root).as_posix()
        if "/build/" in path or not (path.startswith(FOLDERS) or re.search(r"/src/(test|androidTest)\w*/", path)):
            continue
        number = sum(len(SLEEP.findall(line.split("//")[0])) for line in file.read_text(encoding="utf-8").splitlines() if not line.lstrip().startswith(("*", "/*")))
        if number:
            found[path] = number
    return found


def places(root):
    return [f"{file.relative_to(root).as_posix()}:{number}: a click at a place: find the object and click it"
            for file in sorted((root / "uitests/src").rglob("*.kt")) for number, line in enumerate(file.read_text(encoding="utf-8").splitlines(), 1) if PLACE.search(line)]


def faults(root):
    file = root / BASELINE
    allowed = {path: int(count) for count, path in (line.split(" ", 1) for line in (file.read_text().splitlines() if file.is_file() else []))}
    now = counts(root)
    return places(root) + [f"{path} has {now.get(path, 0)} sleeps, {BASELINE} says {allowed.get(path, 0)}: " +
            ("wait for the event instead" if now.get(path, 0) > allowed.get(path, 0) else "run test_sleeps.py --update")
            for path in sorted(now.keys() | allowed.keys()) if now.get(path, 0) != allowed.get(path, 0)]


def main(root=ROOT):
    if sys.argv[1:] == ["--update"]:
        (root / BASELINE).write_text("".join(f"{count} {path}\n" for path, count in sorted(counts(root).items())))
        return 0
    found = faults(root)
    for fault in found:
        print(f"test sleeps: {fault}", file=sys.stderr)
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main())
