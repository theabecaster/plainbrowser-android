"""Where a thing that is fixed at the page's lower edge stands on the glass (docs/research/engine-bars-2026-12-28.md, section 34). Numbers in, numbers out; lengths are pixels of the eye's mirror."""
from statistics import median

import bars_judge as judge

NEAR = 1                # a place may be off by this much


def lowest(picture, column):
    """(its last row's end, whether our bar or its shadowless edge comes right below) of the thing's colour, or None when it is not to be seen."""
    spans = judge.spans(picture["columns"][column], picture["height"])
    feet = [i for i, (name, first, end) in enumerate(spans) if name == "foot" and end - first >= 3]
    if not feet:
        return None
    # One mixed row may lie between two colours.
    below = [name for name, first, end in spans[feet[-1] + 1:feet[-1] + 3]]
    return spans[feet[-1]][2], "bar" in below


def at(motion, kind):
    return next((e["at"] for e in motion["events"] if e["kind"] == kind), None)


def entering(motion, column, strip):
    """The way in: how far above the glass's lower edge it stands in the end, and in how many pictures on the way it could be seen lower than the strip's upper edge."""
    pictures = [p for p in motion["pictures"] if p["at"] >= at(motion, "change")]
    seen = [(p["at"], p["height"], lowest(p, column)) for p in pictures]
    last = [height - look[0] for _, height, look in seen[-20:] if look]
    if len(last) < 15 or judge.rate([p["at"] for p in motion["pictures"]]) < judge.RATE:
        return None
    under = [strip - (height - look[0]) for _, height, look in seen if look and not look[1] and strip - (height - look[0]) > NEAR]
    return dict(gap=median(last), under=len(under), by=max(under, default=0))


def leaving(motion, column, bar):
    """The way back: how far above our bar it stands in the end, and how many pictures after the page's change show it elsewhere. bar: where the bar begins at rest."""
    pictures = [p for p in motion["pictures"] if p["at"] >= at(motion, "change")]
    ends = [look[0] for look in (lowest(p, column) for p in pictures) if look]
    if len(ends) < 15 or judge.rate([p["at"] for p in motion["pictures"]]) < judge.RATE:
        return None
    final = median(ends[-15:])
    return dict(gap=bar - final, elsewhere=sum(abs(e - final) > NEAR for e in ends), by=max(abs(e - final) for e in ends))


def verdict(found, want):
    """What is wrong with a place at rest, or ''."""
    if found is None:
        return "void"
    away = found["gap"] - want
    return "" if abs(away) <= NEAR else "under the strip by %.0f" % -away if away < 0 else "too high by %.0f" % away
