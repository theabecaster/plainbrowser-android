#!/usr/bin/env python3
"""Layout never asks for the display's size, the device's model or an orientation (docs/plan/01, 2.16): a window can be any part of a screen.

    layout_bans.py    exit 1 and one line for each place outside :platform:android

The size is the one a View is laid out in; insets, cutouts and folds come from `WindowReader`. Tests lay nothing out and may ask for the display.
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
BANS = (
    ("the device's model", r"\bBuild\s*\.\s*(?:MODEL|BRAND|MANUFACTURER|DEVICE|PRODUCT)\b"),
    # A LinearLayout and a fold have an `orientation` of their own.
    ("an orientation", r"\b\w*[cC]onfig\w*\s*(?:\(\s*\))?\s*(?:\?|!!)?\s*(?:\.\s*current\s*)?\.\s*orientation\b|\bORIENTATION_(?:PORTRAIT|LANDSCAPE)\b"),
    ("the display's size", r"\b(?:width|height)Pixels\b|\bgetReal(?:Size|Metrics)\b|\b(?:d|getD)efaultDisplay\b|\b(?:m|getM|computeM)aximumWindowMetrics\b|\bsmallestScreenWidthDp\b|\bscreen(?:Width|Height)Dp\b"),
)
FOLDER = re.compile(r"/res/\w+(?:-\w+)*-(?:land|port|sw\d+dp)(?:-\w+)*/")
FREE = re.compile(r"/src/(?:test|androidTest)\w*/|^(?:testing|uitests|benchmark|baselineprofile|platform/android)/|/build/")
# A string first: an address in one holds two slashes.
COMMENT = re.compile(r'""".*?"""|"(?:\\.|[^"\\\n])*"|/\*.*?\*/|//[^\n]*', re.S)


def without_comments(text):
    return COMMENT.sub(lambda found: found[0] if found[0][0] == '"' else "\n" * found[0].count("\n"), text)


def faults(root):
    tops = [top for top in sorted(root.iterdir()) if top.is_dir() and not top.name.startswith((".", "build")) and top.name != "spikes"]
    found = []
    for file in sorted(file for top in tops for file in top.rglob("*") if file.suffix in (".kt", ".java", ".xml")):
        path = file.relative_to(root).as_posix()
        if FREE.search(path):
            continue
        if file.suffix == ".xml":
            if FOLDER.search(path):
                found.append(f"{path}: a folder for an orientation or for the size of the display")
            continue
        code = without_comments(file.read_text(encoding="utf-8"))
        for name, ban in BANS:
            found += [f"{path}:{code.count(chr(10), 0, hit.start()) + 1}: '{' '.join(hit[0].split())}' is {name}: lay out by the View's own size (docs/plan/01, 2.16)"
                      for hit in re.finditer(ban, code)]
    return found


def main():
    found = faults(ROOT)
    for fault in found:
        print(f"layout bans: {fault}", file=sys.stderr)
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main())
