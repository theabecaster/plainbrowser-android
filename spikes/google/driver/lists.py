#!/usr/bin/env python3
"""Holds the lists in build-logic/composition against the graphs that spikes/google resolved: neither may have a line that the other lacks.

    spikes/google/driver/lists.py       exit 1 when a list and its graph differ
"""
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
GRAPHS = ROOT / "spikes/google/build/graphs"
LISTS = {"browser-mlkit-on": "browserMlkit", "full-mlkit-on": "fullMlkit", "full-mlkit-off": "fullPlain", "cast": "cast", "referrer-spike": "referrer"}
OURS = {"native:libplainsqlite.so", "native:libandroidx.graphics.path.so"}  # SQLite and Compose, which the spike does not have


def lines(path):
    return {line for line in path.read_text().splitlines() if line and not line.startswith("#")} if path.exists() else set()


def compare(name, listed, found):
    for line in sorted(found - listed):
        print(f"{name}: missing {line}")
    for line in sorted(listed - found):
        print(f"{name}: not in the graph {line}")
    return listed != found


bad = 0
for name, flavor in LISTS.items():
    listed = {line for line in lines(ROOT / f"build-logic/composition/{name}.txt") if not line.startswith(":")} - OURS
    bad += compare(f"{name}.txt", listed, lines(GRAPHS / flavor / "list.txt"))
# With Cast some libraries stand in another version, which may name other hosts.
bad += compare("hosts.txt", lines(ROOT / "build-logic/composition/hosts.txt"), set().union(*(lines(one / "hosts.txt") for one in (GRAPHS / flavor for flavor in (*LISTS.values(), "everything")))))
print(f"{bad} of {len(LISTS) + 1} lists differ from their graphs")
sys.exit(bad > 0)
