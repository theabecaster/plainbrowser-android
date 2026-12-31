"""Judges the motions of the bars from what the eye saw (docs/research/engine-bars-2026-12-28.md). No device here: numbers in, numbers out.

Lengths are pixels of the eye's mirror unless a name says `dp`. A picture is one line of the eye in its `columns` way of looking.
"""
from math import comb, floor
from statistics import median

COLORS = {"ruler0": 0xC82828, "ruler1": 0xC87828, "ruler2": 0xC8C828, "ruler3": 0x28A028, "ruler4": 0x28A0C8, "ruler5": 0x283CC8,
          "band": 0x202020, "bar": 0xF0F0F0, "behind": 0xFF00FF, "foot": 0x00FFC8}
NEAR = 30               # of 255 in each of the three: this is that colour
RULER = 40              # dp of one colour of the ruler
STILL = 2               # an edge that should have moved by this much and did not: a dropped frame
RATE = 115              # pictures a second: below it a record is void


def color_name(code, colors=COLORS):
    for name, wanted in colors.items():
        if all(abs((code >> by & 255) - (wanted >> by & 255)) <= NEAR for by in (0, 8, 16)):
            return name
    return "?"


def picture(line, colors=COLORS):
    """`L <made ns> <read ns> <corner> <column>;<column>`: each column as [(first row, colour's name)]."""
    _, made, read, corner, columns = line.split()
    return dict(at=int(made) / 1e6, read=int(read) / 1e6, corner=corner,
                columns=[[(int(y), color_name(int(c, 16), colors)) for y, c in (run.split("=") for run in column.split(","))] for column in columns.split(";")])


def spans(column, height):
    """[(name, first row, row after the last)]."""
    return [(name, y, column[i + 1][0] if i + 1 < len(column) else height) for i, (y, name) in enumerate(column)]


def places(column, height, step, floor=None):
    """What one column shows: where the band ends, where the bar begins, the foot, how much shows nothing of the page, and the ruler's phase.

    floor: where the pane ends, for the pictures in which the bar is gone. step: rows of one colour of the ruler. The phase is where the first colour of a round would begin, 0 to 6 steps, from all its edges in the picture."""
    all_ = spans(column, height)
    found = dict(band=None, bar=None, foot=None, empty=0, phase=None)
    for name, first, end in all_:
        if name == "band" and end - first > 2:
            found["band"] = end
        if name == "bar" and end - first > 2 and found["bar"] is None:
            found["bar"] = first
        if name == "foot":
            found["foot"] = (first, end)
    upper = found["band"] if found["band"] is not None else next((first for name, first, _ in all_ if name.startswith("ruler")), 0)
    lower = found["bar"] if found["bar"] is not None else floor
    for name, first, end in all_:
        if name == "behind" and first >= upper - 1 and lower is not None:
            found["empty"] += max(0, min(end, lower) - first)
    edges = []
    for (name, _, _), (after, first, _) in zip(all_, all_[1:]):
        # Where the ruler comes out from under a header is no edge of its own.
        is_under_head = found["foot"] and 0 <= first - found["foot"][1] <= 2
        if after.startswith("ruler") and name[:5] in ("ruler", "?") and first - upper > 2 and not is_under_head:
            edges.append((first - int(after[5]) * step) % (6 * step))
    if edges:
        # Around the circle: 0.2 and 6 steps - 0.2 are neighbours.
        base = edges[0]
        found["phase"] = (base + median((e - base + 3 * step) % (6 * step) - 3 * step for e in edges)) % (6 * step)
    return found


def strip(column, height, pane):
    """The lower edge on any page: the bar's first row, the footer's rows and how much shows nothing of the page. pane: (first row, row after the last), as whole rows.
    Only the lowest piece in the footer's colour counts, and a bar only where it reaches down to the pane's end."""
    top, end = pane
    all_ = [(name, max(first, top), min(after, end)) for name, first, after in spans(column, height) if first < end and after > top]
    bars = [first for name, first, after in all_ if name == "bar" and after >= end - 1 and after - first > 2]
    feet = [(first, after) for name, first, after in all_ if name == "foot"]
    lower = bars[0] if bars else end
    return dict(bar=bars[0] if bars else None, foot=feet[-1] if feet else None, empty=sum(max(0, min(after, lower) - first) for name, first, after in all_ if name == "behind"))


def is_scrolled(notes, start, end, room=20):
    """Whether the page was clear of its start and its end in a motion, by its own word. notes: [(ms, how far down it is, how far it can go)] from the whole record, in order.
    None: the page never said. At an end the page is stretched there, and a fixed footer with it."""
    before = [n for n in notes if n[0] < start][-1:]
    all_ = before + [n for n in notes if start <= n[0] <= end]
    return all(room <= y <= most - room for _, y, most in all_) if all_ else None


def way(phases, step):
    """How far up the page has gone by each picture, from its phases. None stays None."""
    gone, last, all_ = 0.0, None, []
    for phase in phases:
        if phase is None:
            all_.append(None)
            continue
        if last is not None:
            gone += (last - phase + 3 * step) % (6 * step) - 3 * step
        last = phase
        all_.append(gone)
    return all_


def put_at(moves, at):
    """Where the app had put it at a time, between its frames in a straight line. moves: [(ms, place)]."""
    if at <= moves[0][0]:
        return moves[0][1]
    for (a, x), (b, y) in zip(moves, moves[1:]):
        if at <= b:
            return x + (y - x) * (at - a) / (b - a)
    return moves[-1][1]


def lag(moves, seen):
    """How much later than the app's frame the eye has it: the shift that fits best, in whole milliseconds. seen: [(ms, place)]."""
    return min(range(0, 80), key=lambda by: sum(abs(put_at(moves, at - by) - place) for at, place in seen))


def dropped(moves, seen):
    """[(ms, how far it should have gone)] for each picture in which the edge should have moved by STILL or more and stood where it was.
    A picture that is not there at all cannot be told here: `rate` and `gaps` do that."""
    by = lag(moves, seen)
    found = []
    for (a, x), (b, y) in zip(seen, seen[1:]):
        should = put_at(moves, b - by) - put_at(moves, a - by)
        if y == x and abs(should) >= STILL:
            found.append((b, should))
    return found


def rate(times):
    return 1000 * (len(times) - 1) / (times[-1] - times[0]) if len(times) > 1 else 0


def gaps(times, hertz):
    """How many pictures of the display are missing between these."""
    return sum(max(0, round((b - a) * hertz / 1000) - 1) for a, b in zip(times, times[1:]))


def until_final(seen, rest):
    """Pictures from the first at or after `rest` to the first from which on the edge stays at its last place. 0: it was there by then."""
    last = seen[-1][1]              # None is a picture in which the edge was not to be seen: not its last place
    off = [i for i, (_, place) in enumerate(seen) if place is None or abs(place - last) > 1]
    first = next(i for i, (at, _) in enumerate(seen) if at >= rest)
    return max(0, (off[-1] + 1 if off else 0) - first)


def strays(courses, own, until=450, shift=9):
    """How far a page is from where its own fling has it, at most, in the first `until` ms after the finger: a page that jumps and one that jumps and comes back are both seen, which the
    whole way of a fast fling would hide. courses, own: for each motion [(ms after the finger left, its way since the finger came)]. The middle of the motions is compared, and `shift` ms, one picture, are free."""
    def middle(all_, at):
        return median(put_at(c, at) for c in all_)
    return max(min(abs(middle(courses, at + by) - middle(own, at)) for by in range(-shift, shift + 1, 3)) for at in range(0, until + 1, 10))


def head(seen):
    """How far a header that belongs right under the band is away from there at most, in rows; plus: too low, minus: under the band. None: the page has none."""
    if not seen or not seen[0]["foot"] or seen[0]["band"] is None:
        return None
    height = seen[0]["foot"][1] - seen[0]["band"]
    off = [s["foot"][1] - s["band"] - height if s["foot"] and s["band"] is not None else -height for s in seen]
    return max(off, key=abs)


def again(motion, step, lag):
    """What a second finger does that comes down on the page's fling and goes its own way. drag: the page's way on the screen under it. fling: the page's own way after it.
    band: how far the band went while it was down. Pixels of the mirror; drag and fling are positive in the motion's direction."""
    if not motion.get("second") or not motion.get("second_over"):
        return None
    seen = [(p["at"], places(p["columns"][0], p["height"], step)) for p in motion["pictures"]]
    gone = way([s["phase"] for _, s in seen], step)
    down, left = motion["second"] + lag, motion["second_over"] + lag
    if len(seen) < 2 or any(g is None or s["band"] is None for g, (_, s) in zip(gone, seen)) or not seen[0][0] <= down < left <= seen[-1][0]:
        return None
    sign = 1 if motion["up"] else -1
    screen = [(at, g) for (at, _), g in zip(seen, gone)]
    own = [(at, g - (seen[0][1]["band"] - s["band"])) for (at, s), g in zip(seen, gone)]
    stands = [s["band"] for at, s in seen if down + 10 <= at <= left - 2]           # the picture after the one with the finger's coming
    return dict(drag=sign * (put_at(screen, left) - put_at(screen, down)), fling=sign * (own[-1][1] - put_at(own, left)), band=max(stands, default=0) - min(stands, default=0))


def after_bar(seen):
    """Pictures from the one in which the bar is first at its last place, to be seen, to the one from which on the whole footer is at its own. A spring creeps for a while over a way that no
    picture shows, so an app's rest comes later than this. The footer's upper edge counts too: one that comes out from under the bar has its lower edge at the bar all along."""
    bar, foot = seen[-1]["bar"], seen[-1]["foot"]
    if bar is None or not foot:
        return None
    stands = max((i + 1 for i, s in enumerate(seen) if s["bar"] is None or abs(s["bar"] - bar) > 1), default=0)
    fits = max((i + 1 for i, s in enumerate(seen) if not s["foot"] or max(abs(a - b) for a, b in zip(s["foot"], foot)) > 1), default=0)
    return max(0, fits - stands)


def ride(seen):
    """Whether a footer rides on the bar's edge: (its largest distance from there in rows, pictures with the bar on the screen and no footer). seen: `places` of each picture."""
    with_bar = [s for s in seen if s["bar"] is not None]
    return max((abs(s["foot"][1] - s["bar"]) for s in with_bar if s["foot"]), default=0), sum(1 for s in with_bar if not s["foot"])


def is_clear_of_start(ways, room):
    """For each motion of a record, whether the page still had `room` above it when it was over. ways: how far down the page each motion brought it, from the page's start on.
    A page that comes to its start is stretched there, and its footer with it. This rule voids such a motion, and nobody's eye."""
    place, found = 0.0, []
    for gone in ways:
        place += gone
        found.append(place >= room)
    return found


def fisher(bad, of, plain_bad, plain_of):
    """One-sided: how likely so many bad ones or more fall to the first group if the groups are alike."""
    all_bad, all_ = bad + plain_bad, of + plain_of
    return sum(comb(of, k) * comb(plain_of, all_bad - k) for k in range(bad, min(of, all_bad) + 1) if all_bad - k <= plain_of) / comb(all_, all_bad)


def most_allowed(of, plain_bad, plain_of, p=0.05):
    """The largest number of bad motions that is still `not more than over the plain view`."""
    return max(k for k in range(of + 1) if fisher(k, of, plain_bad, plain_of) >= p)


def steps(events, pictures, scale):
    """The eye against known steps: (largest error in place, [(frames asked, pictures seen)] of the short ones).
    events: the app's `step` lines with `at` on the eye's clock; each step ends where the next begins."""
    # The longest dark piece: a letter of the status bar is one too.
    edges = [(p["at"], max(((end - first, end) for name, first, end in spans(p["columns"][0], p["height"]) if name == "band"), default=(0, None))[1]) for p in pictures]
    edges = [(at, y) for at, y in edges if y is not None]
    if not edges:
        return None, []
    zero = median(y for _, y in edges)
    worst, shown = 0.0, []
    # Long steps: the place in their middle. Short ones: how many pictures leave the base line there.
    for event, after in zip(events, events[1:]):
        inside = [y for at, y in edges if event["at"] + 40 <= at <= after["at"] + 20]
        if event["frames"] >= 10 and inside:
            worst = max(worst, abs(median(inside) - zero - event["pixels"] * scale))
        elif event["frames"] < 10:
            shown.append((event["frames"], sum(1 for at, y in edges if event["at"] - 5 <= at <= event["at"] + 90 and abs(y - zero) > 20)))
    return worst, shown


def finger(record, step):
    """One motion under a finger: how far the page went on the screen until the finger left, and after it. In pixels of the mirror."""
    pictures, lifted = record["pictures"], record["lifted"]
    seen = [places(p["columns"][0], p["height"], step) for p in pictures]
    gone = way([s["phase"] for s in seen], step)
    known = [(p["at"], g) for p, g in zip(pictures, gone) if g is not None]
    if len(known) < 2:
        return None
    at_lift = [g for at, g in known if at <= lifted + record.get("lag", 25)]
    if not at_lift:
        return None
    return dict(drag=at_lift[-1], fling=known[-1][1] - at_lift[-1], pictures=len(known), lost=len(gone) - len(known))


def flight(motion, step, lag):
    """What the page did after the finger left: its own way, without the way of the view that carries it. Pixels of the mirror and ms, up is positive.

    fling: the page's own way after the finger. time: until it has gone 95 % of it (its last pixels come too slowly to be timed). under: the way on the screen under
    the finger. stood: pictures from 20 ms before to 100 ms after the finger's end in which the page on the screen stood still or went back. after_second: its way after a second finger came; stopped: the pictures until it stood."""
    seen = [(p["at"], places(p["columns"][0], p["height"], step)) for p in motion["pictures"]]
    gone = way([s["phase"] for _, s in seen], step)
    if len(seen) < 2 or any(g is None or s["band"] is None for g, (_, s) in zip(gone, seen)):
        return None
    band = seen[0][1]["band"]
    screen = [(at, g) for (at, _), g in zip(seen, gone)]
    own = [(at, g - (band - s["band"])) for (at, s), g in zip(seen, gone)]
    left = motion["lifted"] + lag
    if not own[0][0] <= left <= own[-1][0]:
        return None
    start, end = put_at(own, left), own[-1][1]
    fling = end - start
    reached = next(at for at, g in own if at >= left and abs(g - start) >= 0.95 * abs(fling))
    sign = 1 if motion["up"] else -1
    near = [g for at, g in screen if left - 20 <= at <= left + 100]            # the lift itself too: the picture that stands there comes just before it
    found = dict(fling=sign * fling, time=reached - left, under=sign * put_at(screen, left), stood=sum(1 for a, b in zip(near, near[1:]) if sign * (b - a) < 0.5), after_second=None, stopped=None)
    found["course"] = [(at - left, sign * g) for at, g in own]
    found["head"] = head([s for _, s in seen])
    if motion.get("second"):
        found["after_second"] = sign * (end - put_at(own, motion["second"] + lag))
        # Pictures from the second finger's own one to the last that is not yet at the end: one picture of a fast fling is 10 dp, so a way alone says too little.
        later = [g for at, g in own if at >= motion["second"] + lag - 4]
        found["stopped"] = max((i + 1 for i, g in enumerate(later) if abs(g - end) > 3), default=0)
    return found
