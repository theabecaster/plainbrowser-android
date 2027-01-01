#!/usr/bin/env python3
"""Holds .github/workflows/ to its rules (docs/development.md, "Google Play"): who sees a secret, who may ask for a token, what starts a run.

    play_lint.py

play.yml is compared as a whole, by its sum: whoever changes it reads it again and sets the new sum. The few rules beside it say in words why
a line is wrong. They read no YAML, and somebody who wants to get around them can. This stops slips, not a person who may push to dev.
"""
import hashlib
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
# The play.yml that somebody has read.
SUM = "e42cbd2bc70f6233cc3513ff90bb32c5e4aa2b03d6bb0247c7ab1e0781eb3322"
PINNED = re.compile(r"uses: +[\w.-]+/[\w./-]+@[0-9a-f]{40}(?: |$)")
# A word, and where in play.yml it may stand: (job, step). No other workflow has one of them.
PLACES = ((r"secrets\b", ("upload", "Sign"), "only the step Sign of the job upload sees a secret"),
          (r"id-token", ("upload", ""), "only the job upload may ask for a word about itself"),
          (r"contents: +write|write-all", ("record", ""), "only the job record may write"))


def rules(text, is_play):
    wrong, job, step = [], "", ""
    for number, line in enumerate(text.splitlines(), 1):
        if not line.strip() or line.lstrip().startswith("#"):
            continue
        if re.match(r"  [\w-]+:", line):
            job, step = line.strip().split(":")[0], ""
        elif re.match(r"      - ", line):
            step = (re.match(r"      - name: (.*)", line) or [""] * 2)[1]
        elif re.match(r" {0,4}\S", line):
            step = ""
        if re.search(r"pull_request|workflow_run", line):
            wrong.append(f"line {number}: no pull request and no other workflow starts a run: its code would run with our rights")
        if re.search(r"\buses:", line) and not PINNED.search(line):
            wrong.append(f"line {number}: an action is pinned to its whole commit: a tag can be moved to other code")
        for word, place, why in PLACES:
            if re.search(word, line, re.I) and not (is_play and (job, step) == place):
                wrong.append(f"line {number}: {why}")
        if not is_play and re.search(r"environment:", line):
            wrong.append(f"line {number}: only play.yml names an environment: its branch may be one that the environment allows")
    return wrong


def check(folder, known=None):
    found = {path.name: path.read_bytes() for path in sorted(folder.iterdir()) if path.suffix in (".yml", ".yaml")}
    bad = [f"{name}, {one}" for name, data in found.items() for one in rules(data.decode(), name == "play.yml")]
    if "play.yml" not in found:
        return found, [*bad, "play.yml is gone: take its lint out with it"]
    now = hashlib.sha256(found["play.yml"]).hexdigest()
    if now != (known or SUM):
        bad.append("play.yml is not the one that was read last. Read the change against docs/development.md, \"The keys, and who may reach them\": who sees the key, "
                   f"who asks for the token, what the job upload runs, what switches uploads on. Then set SUM in scripts/lib/play_lint.py to {now}")
    return found, bad


def main():
    found, bad = check(ROOT / ".github/workflows")
    if bad:
        sys.exit("\n".join(bad))
    print(f"workflows: {len(found)}, every action pinned, every secret where it belongs, play.yml as it was read")


if __name__ == "__main__":
    main()
