#!/usr/bin/env python3
"""Each break of scripts/*-mutants.py names a line that stands in its file exactly once: any other row tests nothing. No build.

    mutant_rows.py            exit 1 and a line for each row whose line is gone or there more than once

Each script runs as it is, with a runner that looks and breaks nothing."""
import runpy
import sys
from pathlib import Path
from unittest import mock

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts/lib"))
import mutants  # noqa: E402

# How a script is started so that it hands over all its rows, if not without a word.
STARTS = {"messages-store": [[], ["--walk"]], "perf": [["trace"]], "traffic": [["map"]], "blocker-rust": []}
# The lists that a script breaks in a loop of its own, and the folder of their files.
OWN = {"perf": ("PYTHON", ""), "traffic": ("SESSION_BREAKS", ""), "blocker-rust": ("BREAKS", "RUST")}
# Rows that still wait for a look of their own. A name goes from here with the change that puts them right.
WAITING = ("blocker", "blocker-rust", "engine-pool")


def rows(script):
    """(name, file, line) of each break of [script], the file from the top of the tree."""
    name, found = script.name.removesuffix("-mutants.py"), []

    def look(_, breaks, tests, module="core/browser-core", task="test", sources=None, only=()):
        sources = sources or mutants.package(module)
        found.extend((title, Path(sources, file), old) for title, file, old, _ in breaks)
        return 0

    def refuse(*words, **_):
        raise RuntimeError(f"{script.name} starts {words[0]} instead of handing its rows over: name its list in OWN")

    with mock.patch.object(mutants, "main", look), mock.patch("subprocess.run", refuse):
        for words in STARTS.get(name, [[]]):
            with mock.patch.object(sys, "argv", [str(script), *words]):
                try:
                    runpy.run_path(str(script), run_name="__main__")
                except SystemExit as end:
                    if end.code:
                        raise RuntimeError(f"{script.name} {' '.join(words)}: {end.code}") from end
        if name in OWN:
            its, (breaks, folder) = runpy.run_path(str(script)), OWN[name]
            found += [(title, Path(its.get(folder, folder)) / file, old) for title, file, old, _ in its[breaks]]
    return found


def faults(root=ROOT, waiting=WAITING):
    wrong = []
    for script in sorted((root / "scripts").glob("*-mutants.py")):
        if script.name.removesuffix("-mutants.py") in waiting:
            continue
        found = rows(script)
        if not found:
            wrong.append(f"{script.name} has no rows")
        for title, file, old in found:
            path = root / file
            count = path.read_text(encoding="utf-8").count(old) if path.is_file() else None
            if count != 1:
                wrong.append(f"{script.name}: {title}: " + (f"{file} is not there" if count is None else f"its line is in {file} {count} times"))
    return wrong


if __name__ == "__main__":
    found = faults()
    print(*(f"mutant rows: {fault}" for fault in found), sep="\n", end="\n" if found else "", file=sys.stderr)
    sys.exit(1 if found else 0)
