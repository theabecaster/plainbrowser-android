#!/usr/bin/env python3
"""Sums up the log of run.sh: openings by kind (median and worst), what lies between the finger and the first frame that moves, then the motions as they
are. Ends with 1 when a phase did not do what it is there for."""
import re
import statistics
import sys

ROUNDS = 3
# Whether the keyboard is up at the end of each phase in which the sheet stays.
PHASES = {"opening": False, "drag": False, "keyboard-up": True, "keyboard-drag": True, "keyboard-down": False, "half": False, "keyboard-rise": True,
          "keyboard-fall": False, "list": False, "back-cancel": False, "back": None}
STEPS = ("touch", "click", "made", "measured", "frame1", "shown1", "frame2", "shown2", "frame3", "shown3")

openings, steps, start, rest, wrong = {}, {}, None, [], []
phases, phase = {}, None
for line in open(sys.argv[1]):
    group, _, said = line.strip().partition(" ")
    word, _, tail = said.partition(" ")
    pairs = dict(re.findall(r"(\S+?)=(\S+)", tail))
    if word == "start":
        start = (group, pairs["kind"], "warm" if pairs["warm"] == "true" else "cold", "tall" if pairs["tall"] == "true" else "fitted")
        openings.setdefault(start, [])
    elif group.endswith("compiled"):
        if word == "open":
            openings[start].append(pairs)
        elif word == "steps":
            steps.setdefault(start, []).append(pairs)
    else:
        rest.append(line.strip())
        if word == "frames":
            phase = pairs["name"]
            phases[group, phase] = int(pairs["count"])
        elif word == "state" and phase and PHASES[phase] is not None:
            if pairs["open"] != "true":
                wrong.append(f"{group} {phase}: the sheet is gone")
            elif pairs["ime"] != str(PHASES[phase]).lower():
                wrong.append(f"{group} {phase}: the keyboard is {'not ' if PHASES[phase] else ''}up")

wrong += [f"{group} {name}: no frame" for group in ("ours", "material") for name in PHASES if not phases.get((group, name))]


def middle(all_, name):
    values = [float(one[name]) for one in all_ if one.get(name, "-1") != "-1"]
    return (statistics.median(values), max(values)) if values else None


print("ms after the finger left, median (worst). Seen: the content is drawn and the sheet has moved.")
print("%-34s %14s %14s %14s" % ("opening", "moves", "content seen", "at rest"))
for key, all_ in openings.items():
    if key[0] in ("ours", "material"):
        continue
    if len(all_) != ROUNDS:
        wrong.append(f"{' '.join(key)}: {len(all_)} openings of {ROUNDS}")
    for one in all_:
        one["seen"] = "-1" if "-1" in (one["moved"], one["content"]) else str(max(float(one["moved"]), float(one["content"])))
    cells = [middle(all_, name) for name in ("moved", "seen", "rest")]
    if None in cells:
        wrong.append(f"{' '.join(key)}: a time is missing")
    print("%-34s %s" % (" ".join(key), " ".join("%14s" % ("%.0f (%.0f)" % cell if cell else "none") for cell in cells)))
print("\nmain thread: touch, click, content made, measured, frameN about to be drawn; shownN on its way to the display")
for key, all_ in steps.items():
    if key[0] not in ("ours", "material"):
        print("%-34s %s" % (" ".join(key), " ".join("%s=%.0f" % (name, middle(all_, name)[0]) for name in STEPS if middle(all_, name))))
print()
print("\n".join(rest))
print("\n".join("FAILED " + one for one in wrong) or "every phase did what it is there for")
sys.exit(1 if wrong else 0)
