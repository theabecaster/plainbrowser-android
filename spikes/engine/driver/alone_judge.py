"""What the eye and the record say of the page alone on the glass (docs/research/engine-bars-2026-12-28.md, section 36). Numbers in, numbers out; lengths are pixels of the eye's mirror."""
from statistics import median

import bars_judge
import frameless_judge
import lift_judge


def form(pictures, column, strip, floor=2):
    """The form of the page in some pictures: rows of the container's colour at most, pictures in which its bar stands under the strip, and how far above the glass's edge that bar is in the end."""
    empty, under, last = 0, 0, []
    for p in pictures:
        rows = [sum(end - first for name, first, end in bars_judge.spans(c, p["height"]) if name == "behind") for c in p["columns"]]
        empty = max(empty, *rows)
        look = lift_judge.lowest(p, column)
        if look:
            last.append(p["height"] - look[0])
            under += strip - last[-1] > lift_judge.NEAR
    return dict(empty=0 if empty <= floor else empty, under=under, gap=median(last[-15:]) if len(last) >= 15 else None)


def nearest(before, after):
    """The mark that stood nearest to the page's upper edge, and how far it went: (its name, CSS px), or None when it is gone. Each: [(name, top)]."""
    shown = [(top, name) for name, top in before if top >= 0]
    if not shown:
        return None
    top, name = min(shown)
    now = dict(after).get(name)
    return None if now is None else (name, now - top)


def steps(events):
    """[(name, first ms, last ms, what the app said at its end)] of the probe's steps."""
    found, begun = [], None
    for event in events:
        if event["kind"] == "motion":
            begun = event["ms"]
        elif event["kind"] == "motion over":
            found.append((event["name"], begun, event["ms"], event))
    return found


def is_whole(column, height):
    """Whether a tab's picture is the page from its first to its last row: the ruler's colours in their order, and nothing else at either end."""
    if not frameless_judge.is_ruler(column, height):
        return False
    names = [bars_judge.color_name(int(part.split("=")[1], 16)) for part in column.split(",")]
    return names[0].startswith("ruler") and names[-1].startswith("ruler")


def late(times):
    """(frames past their deadline, all frames) of the system's words on the app's frames."""
    pairs = [pair for e in times for pair in zip(e["whole"], e["deadline"])]
    return sum(whole > deadline for whole, deadline in pairs), len(pairs)
