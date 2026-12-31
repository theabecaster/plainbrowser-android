#!/usr/bin/env python3
"""Checks the raw filter lists in tools/blocklists/raw against their record and the pinned iOS lists: docs/plan/02, 2.4, "CI check", 1 to 6.

    python3 tools/blocklists/snapshot.py check [root]
"""
import hashlib
import json
import re
import sys
from pathlib import Path

# Swift's Character.isNewline. "\r\n" is one Character there; here it gives an empty piece more, which counts for nothing.
NEWLINES = re.compile("[\n\r\x0b\x0c\x85\u2028\u2029]")
# Swift's CharacterSet.whitespaces: the tab and Unicode's space separators.
SPACES = "\t \xa0\u1680\u2000\u2001\u2002\u2003\u2004\u2005\u2006\u2007\u2008\u2009\u200a\u202f\u205f\u3000"


def rule_lines(text):
    """The filter lines without comments, headers and !#if blocks: `ruleLines(of:)` of the iOS generator."""
    depth, lines = 0, []
    for raw in NEWLINES.split(text):
        line = raw.strip(SPACES)
        if line.startswith("!#if"):
            depth += 1
        elif line.startswith("!#endif"):
            depth = max(0, depth - 1)
        elif depth == 0 and line and line[0] not in "![":
            lines.append(line)
    return lines


def header(key, text):
    """The value of `! key:` in the first 40 lines that are not empty. "\\r\\n" ends no line here: for Swift it is not "\\n"."""
    for line in [part for part in re.split(r"(?<!\r)\n", text) if part][:40]:
        if line.startswith(f"! {key}:"):
            return line[len(key) + 3:].strip()
    return None


def problems(root):
    raw, contract = root / "tools/blocklists/raw", root / "contract/blocklists"
    record = json.loads((raw / "inputs.json").read_text())
    pinned, sources = json.loads((contract / "manifest.json").read_text())["sources"], json.loads((contract / "sources.json").read_text())
    commit = re.search(r"^ios (\S+)$", (root / "contract.lock").read_text(), re.M)
    found = []
    if not commit or record["iosCommit"] != commit[1]:
        found.append("2: iosCommit is not the commit of contract.lock")

    def names(some):
        return [(one["name"], one["url"]) for one in some]

    ours = record["sources"]
    if names(ours) != names(sources) or [one["file"] for one in ours] != [one["url"].rsplit("/", 1)[-1] for one in sources]:
        found.append("3: the lists are not those of sources.json, in its order")
    if names(pinned) != names(sources):
        found.append("3: the pinned manifest names other lists than sources.json")
    held = {path.name for path in raw.iterdir()} - {"inputs.json", "NOTICE.txt"}
    if held != {one["file"] for one in ours}:
        found.append("3: the folder holds other files than the record")
    if found:
        return found
    for one, pin in zip(ours, pinned):
        name, data = one["file"], (raw / one["file"]).read_bytes()
        if hashlib.sha256(data).hexdigest() != one["sha256"]:
            found.append(f"1: {name} has another sha256 than its record")
        text = data.decode("utf-8")
        title = header("Title", text)
        if not title or title.lower() != one["name"].lower():
            found.append(f"4: {name} has the title {title}")
        # Where the snapshot is not the one iOS compiled, its own record stands in for the pinned manifest.
        wanted = pin if record["sameAsIOS"] else one
        version = header("Version", text) or header("Last modified", text) or "unknown"
        if version != wanted["version"]:
            found.append(f"5: {name} has the version {version}, not {wanted['version']}")
        count = len(rule_lines(text))
        if count != wanted["ruleLines"]:
            found.append(f"6: {name} has {count} rule lines, not {wanted['ruleLines']}")
        if (one["iosVersion"], one["iosRuleLines"]) != (pin["version"], pin["ruleLines"]):
            found.append(f"5: the record names another iOS version of {name} than the pinned manifest")
    return found


def main(arguments):
    if not arguments or arguments[0] != "check":
        sys.exit(__doc__)
    root = Path(arguments[1]) if len(arguments) > 1 else Path(__file__).resolve().parents[2]
    found = problems(root)
    for line in found:
        print(f"blocklists: {line}", file=sys.stderr)
    if found:
        sys.exit(1)
    print("blocklists: the raw snapshot is the recorded one")


if __name__ == "__main__":
    main(sys.argv[1:])
