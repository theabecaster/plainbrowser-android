"""Judges the ways into frameless and back from what the eye saw (docs/research/engine-bars-2026-12-28.md, section 30). No device here: numbers in, numbers out.

A motion holds `pictures` (bars_judge.picture), `events` (the app's own, on the eye's clock) and `resizes` (the page's). Lengths are pixels of the eye's mirror.
"""
from statistics import median

import bars_judge as judge

RULER = 40              # CSS px of one colour
LINE = 1                # a line may be off by this much
EMPTY = 2               # rows of magenta up to here are an edge between two rows


def off(phase, base, step):
    """How far the page is from where it was, by the shorter way around the ruler's six colours."""
    round_ = 6 * step
    return (phase - base + round_ / 2) % round_ - round_ / 2


def bar(line):
    """Where our bar begins in a line of the eye, or None: its colour in the lowest rows of the ruler's column. White is not our bar, though `picture` gives both one name."""
    column = [part.split("=") for part in line.split()[-1].split(";")[1].split(",")]
    first, code = column[-1]
    parts = [int(code, 16) >> by & 255 for by in (16, 8, 0)]
    return int(first) if len(column) > 1 and all(abs(part - 0xF0) <= 7 for part in parts) else None


def page(picture, step, top=0, until=None):
    """(the ruler's phase or None, rows that show nothing) of the ruler's column. top, until: the rows that count, without a clock over them or the keyboard."""
    column = picture["columns"][1]
    if until is not None:
        column = [(y, name) for y, name in column if y < until] + [(until, "keys")]
    if top:
        name = [name for y, name in column if y <= top][-1]
        column = [(top, name)] + [(y, name) for y, name in column if y > top]
    phase = judge.places(column, picture["height"], step)["phase"]
    # The whole glass, wherever the app has put the page.
    empty = sum(end - first for name, first, end in judge.spans(picture["columns"][1], picture["height"]) if name == "behind")
    return phase, empty


def line(motion, step, start):
    """(the largest distance, how many pictures are off, how many could not be read) from `start` on, against the page at rest before it."""
    looks = [(p["at"], page(p, step, motion["top"])[0]) for p in motion["pictures"]]
    before = [phase for at, phase in looks if at <= start and phase is not None]
    if len(before) < 5:
        return None
    base = before[len(before) // 2]
    offs = [None if phase is None else abs(off(phase, base, step)) for at, phase in looks]
    known = [o for o in offs if o is not None]
    return max(known), sum(o > LINE for o in known), offs.count(None)


def at(motion, kind):
    return next((e["at"] for e in motion["events"] if e["kind"] == kind), None)


def moving(motion):
    """The first and the last of the app's frames in which its bar was on its way."""
    moves = next(e["moves"] for e in motion["events"] if e["kind"] == "moves")
    ways = [t for (t, y), (_, before) in zip(moves[1:], moves) if y != before]
    return ways[0], ways[-1]


def changes(motion):
    """What b asks: how many times the page was laid out anew, whether the app told it within the motion, and whether the page's own event fell into it."""
    first, last = moving(motion)
    return dict(count=len(motion["resizes"]), told=first <= at(motion, "change") < last, strict=any(first <= t <= last for t in motion["resizes"]))


def judged(motion, step, hertz=120):
    rate = judge.rate([p["at"] for p in motion["pictures"]])
    if rate < judge.RATE:
        return dict(why="%.0f pictures a second" % rate)
    found = line(motion, step, min(at(motion, "change"), moving(motion)[0]))
    if not found:
        return dict(why="no ruler before the motion")
    empty = [page(p, step)[1] for p in motion["pictures"]]
    moves = next(e["moves"] for e in motion["events"] if e["kind"] == "moves")
    seen = [(p["at"], p["bar"]) for p in motion["pictures"]]
    seen = [(t, y) for t, y in seen if y is not None]
    dropped = len(judge.dropped([(t, motion["bar"] + y * motion["scale"]) for t, y in moves], seen)) if len(seen) > 20 else None
    return dict(why="", off=found[0], strays=found[1], unread=found[2], empty=max(empty), empties=sum(e > EMPTY for e in empty), dropped=dropped, **changes(motion))


def is_good(found):
    return not found["why"] and not found["strays"] and not found["unread"] and not found["empties"] and found["count"] <= 1 and not found["told"]


def field(motion, step, lowest):
    """A field that took the keys: {what is wrong: how much}, empty when all is right. lowest: the keyboard's upper edge.

    The bars' first rest begins when both they and the keyboard stand, 500 ms after the later of the two; the second, 500 ms after the bars left again."""
    rests = [e["at"] for e in motion["events"] if e["kind"] == "rests"]
    keys, leave = at(motion, "keys"), at(motion, "keys leave")
    if len(rests) != 2 or keys is None or leave is None:
        return dict(events=len(rests))
    wrong = {}
    for name, start, end, until in (("with the keys", max(rests[0], keys) + 500, leave, lowest), ("after them", rests[1] + 500, None, None)):
        looks = [p for p in motion["pictures"] if p["at"] >= start and (end is None or p["at"] <= end)]
        phases = [page(p, step, motion["top"], until)[0] for p in looks]
        if len(phases) < 10 or None in phases:
            wrong["unread, " + name] = phases.count(None) if len(phases) >= 10 else len(phases)
            continue
        base = phases[0]
        furthest = max(abs(off(p, base, step)) for p in phases)
        if furthest > LINE:
            wrong["moves " + name] = furthest
        if until is not None:
            ends = [judge.places(p["columns"][0], p["height"], step)["foot"] for p in looks]
            if None in ends:
                wrong["no field"] = ends.count(None)
            elif max(e[1] for e in ends) > until:
                wrong["under the keyboard"] = median(e[1] for e in ends) - until
    return wrong


def is_ruler(column, height):
    """Whether a picture's column, `<y>=<colour>,...`, is the page with the ruler: its colours in their order, over nine tenths of the rows."""
    if not column:
        return False
    rows = [(int(y), judge.color_name(int(c, 16))) for y, c in (part.split("=") for part in column.split(","))]
    colors = [(int(name[5]), end - first) for name, first, end in judge.spans(rows, height) if name.startswith("ruler")]
    order = [c for i, (c, _) in enumerate(colors) if i == 0 or colors[i - 1][0] != c]
    return len(order) > 2 and all((b - a) % 6 == 1 for a, b in zip(order, order[1:])) and sum(n for _, n in colors) >= 0.9 * height


def spread(numbers):
    """(middle, 95 %, most)."""
    all_ = sorted(numbers)
    return median(all_), all_[min(len(all_) - 1, int(0.95 * len(all_)))], all_[-1]
