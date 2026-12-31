"""What the records of SP-21 and SP-9 say. No device in here."""
import cmath
import math

DIP = 0.7           # two grains are two when the motion between them falls to this share of the weaker one
FLOOR = 0.25        # and a grain is one when it reaches this share of the strongest in its record
STILL = 5           # and this many times the rest before the call


def envelope(samples, frequency):
    """[(ms after the first sample, strength in m/s2)]: how strongly the phone shook at the motor's own frequency, whatever the axis."""
    start = samples[0][0]
    times = [(s[0] - start) / 1e6 for s in samples]
    width = 1000 / frequency            # one swing of the motor, on each side
    middles = [sum(s[axis] for s in samples) / len(samples) for axis in (1, 2, 3)]
    out, low = [], 0
    for now in range(int(times[-1]) + 1):       # each millisecond: between two samples too
        while times[low] < now - width:
            low += 1
        high, total, weight = low, [0j, 0j, 0j], 0.0
        while high < len(times) and times[high] <= now + width:
            share = 0.5 + 0.5 * math.cos(math.pi * (times[high] - now) / width)
            turn = cmath.exp(-2j * math.pi * frequency * times[high] / 1000) * share
            for axis in range(3):
                total[axis] += (samples[high][axis + 1] - middles[axis]) * turn
            weight += share
            high += 1
        if weight:
            out.append((now, 2 * math.sqrt(sum(abs(t) ** 2 for t in total)) / weight))
    return out


def grains(curve, begins):
    """The times of the grains after `begins` (ms), each with its strength. A grain is a top with a dip on both sides."""
    rest = sorted(v for t, v in curve if 10 < t < begins)
    still = rest[len(rest) // 2] if rest else 0
    after = [(t, v) for t, v in curve if t >= begins]
    if not after:
        return []
    least = max(max(v for _, v in after) * FLOOR, still * STILL)
    found, top, valley = [], None, 0.0
    for t, v in after:
        if top is None:
            if v >= least and v * DIP >= valley:
                top = (t, v)
            else:
                valley = min(valley, v)
        elif v > top[1]:
            top = (t, v)
        elif v <= top[1] * DIP:
            found.append(top)
            top, valley = None, v
    return found + ([top] if top else [])


def paced(found, asked):
    """How far each gap between two grains is from what was asked, in ms; None when their number is another."""
    if len(found) != len(asked):
        return None
    return [(b[0] - a[0]) - (y - x) for a, b, x, y in zip(found, found[1:], asked, asked[1:])]


def whose(events):
    """Whose a swipe was, by what the app wrote down between its start and its end."""
    first = next((i for i, e in enumerate(events) if e["kind"] == "touch"), len(events))
    # Before the finger comes, the window may lose the front and get it back: that is the start, not the swipe.
    ready = [i for i, e in enumerate(events[:first]) if e["kind"] == "focus" and e["has"]]
    if ready:
        events = events[ready[-1] + 1:]
    elif any(e["kind"] == "focus" for e in events[:first]) and first < len(events):
        return "unclear: the window was not in front"
    kinds = [e["kind"] for e in events]
    actions = [e["action"] for e in events if e["kind"] == "touch"]
    if "stop" in kinds or "other" in kinds or any(e["kind"] == "focus" and not e["has"] for e in events):
        return "system: left"
    if "back" in kinds:
        return "system: back"
    if "ACTION_CANCEL" in actions:
        return "system: taken"
    if actions == ["ACTION_DOWN", "ACTION_UP"]:
        return "ours"
    return "unclear: " + " ".join(actions) if actions else "nothing came"
