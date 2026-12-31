"""Judges probe 3, the live view scaled, moved, cut round and put into another pane (docs/research/engine-bars-2026-12-28.md, section 24). Numbers in, numbers out.

Lengths are pixels of the eye's mirror. A column is what `clean` gives: [(name, first row, row after the last)] of the pane's rows alone.
"""
from math import hypot, sqrt

import bars_judge as judge

COLORS = {**{name: code for name, code in judge.COLORS.items() if name.startswith("ruler")}, "frame": 0xE8C8FF, "behind": 0xFF00FF, "black": 0, "white": 0xFFFFFF}
MIXED = 3               # rows: an edge that falls between two rows gives up to so many of a mixed colour
OFF = 40                # of 255: so far a mixed colour may be from the straight way between its neighbours'
ROUND = 5               # the same at a round corner
NEAR = 10               # of 255: so far a row may be from a mixture of two before a third colour is looked for; the eye itself rounds by 8
ROOM = 1                # a pixel: how far the page may be from its place


def is_page(name):
    return name.startswith("ruler")


def read(line):
    """`L <made ns> <read ns> <corner> <column>;<column>`: the time in ms, and each column as [(first row, colour)]."""
    _, made, _, _, columns = line.split()
    return int(made) / 1e6, [[(int(y), int(code, 16)) for y, code in (run.split("=") for run in column.split(","))] for column in columns.split(";")]


def rgb(code):
    return [code >> by & 255 for by in (16, 8, 0)]


def share(code, before, after):
    """(how much of a mixed row is the colour before it, 0 to 1; how far the row is from any mixture of the two, of 255)."""
    a, b, c = rgb(before), rgb(after), rgb(code)
    way = [x - y for x, y in zip(a, b)]
    length = sum(w * w for w in way)
    part = min(1, max(0, sum((z - y) * w for z, y, w in zip(c, b, way)) / length)) if length else 0
    return part, max(abs(y + part * w - z) for z, y, w in zip(c, b, way))


def shares(code, before, between, after):
    """The same for three colours: (part of the first, part of the one between, how far off)."""
    a, m, b, c = rgb(before), rgb(between), rgb(after), rgb(code)
    u, v, w = ([x - y for x, y in zip(color, b)] for color in (a, m, c))
    uu, uv, vv, uw, vw = (sum(x * y for x, y in zip(p, q)) for p, q in ((u, u), (u, v), (v, v), (u, w), (v, w)))
    whole = uu * vv - uv * uv
    first, second = ((uw * vv - vw * uv) / whole, (vw * uu - uw * uv) / whole) if whole else (-1, -1)
    if first < 0 or second < 0 or first + second > 1:
        # Beside the triangle of the three: the nearest place on one of its sides.
        one, two, three = share(code, before, between), share(code, before, after), share(code, between, after)
        return min(((one[0], 1 - one[0], one[1]), (two[0], 0, two[1]), (0, three[0], three[1])), key=lambda f: f[2])
    return first, second, max(abs(x * first + y * second - z) for x, y, z in zip(u, v, w))


def is_pure(code):
    """One of our colours as the eye gives it, with nothing of another in it. `color_name` takes more for the same colour: enough to name a row, too much to say where an edge lies."""
    return any(max(abs(x - y) for x, y in zip(rgb(code), rgb(color))) <= NEAR for color in COLORS.values())


def hidden(before, after):
    """The ruler's colour that may lie, a row or two of it, between the page's edge and the next colour of the page. None where no page begins or ends."""
    names = [judge.color_name(code, COLORS) for code in (before, after)]
    if is_page(names[0]) == is_page(names[1]):
        return None
    number = int(names[0][5:]) + 1 if is_page(names[0]) else int(names[1][5:]) - 1
    return "ruler%d" % (number % 6)


def clean(column, height, pane):
    """The pane's rows. Where a scaled edge falls between two rows, the mirror mixes the colours of both sides in a row or two: the edge is where their shares say.
    In run 1 each such row was halved for itself, which put an edge up to a row away from its place (section 26).
    At the page's edge there may be three: a row or two of one of the ruler's colours, and then the next (run 2, call 4). Which it is follows from the ruler's order."""
    rows = [[first, column[i + 1][0] if i + 1 < len(column) else height, code] for i, (first, code) in enumerate(column)]
    rows = [[max(first, pane[0]), min(end, pane[1]), code] for first, end, code in rows if min(end, pane[1]) > max(first, pane[0])]
    out, i = [], 0

    def put(name, first, end):
        if out and out[-1][0] == name:
            out[-1][2] = end
        elif end > first:
            out.append([name, first, end])

    def solved(run, before, after, room=None):
        """[(part of `before`, part of a colour between)] of each row, and that colour's name. None when the rows are no such mixture."""
        two = [share(r[2], before, after) for r in run]
        parts, off, name = [(part, 0) for part, _ in two], max(off for _, off in two), hidden(before, after)
        # Or nothing at all lies there for part of a row: an engine's own surface can leave that between our frame and the page (run 2, call 5).
        for between in (name, "black") if name else ():
            if off > NEAR:
                three = [shares(r[2], before, COLORS[between], after) for r in run]
                if max(f[2] for f in three) < off:
                    parts, off, name = [f[:2] for f in three], max(f[2] for f in three), between
        return (parts, name) if off <= (OFF if room is None else room) else None

    while i < len(rows):
        first, end, code = rows[i]
        last = i
        while last < len(rows) and rows[last][1] - first <= MIXED:
            last += 1
        # An edge lies between two pure colours. First all the thin rows together; if a mixed one would follow, or that is no mixture, the run ends at the first of them that is pure.
        ends = [is_pure(r[2]) for r in rows[i:last + 1]]
        pure = i + ends.index(True) if True in ends else i
        if ends[0] or i and not is_pure(rows[i - 1][2]):
            last = pure = i             # a pure row is an end, not a mixture; and beside an unread one nothing can be solved
        for j in (last, pure):
            found = solved(rows[i:j], rows[i - 1][2], rows[j][2]) if 0 < i < j < len(rows) and ends[j - i] else None
            if found:
                break
        if not found and 0 < i and not ends[0] and is_pure(rows[i - 1][2]):
            # A round edge crosses more rows than a straight one. Then the colours have to fit as well as the eye can tell.
            j = next((k for k in range(last, len(rows)) if is_pure(rows[k][2])), None)
            if j and rows[j][0] - first <= ROUND:
                found = solved(rows[i:j], rows[i - 1][2], rows[j][2], NEAR)
        if found:
            parts, name = found
            edge = first + sum((r[1] - r[0]) * part[0] for r, part in zip(rows[i:j], parts))
            next_ = edge + sum((r[1] - r[0]) * part[1] for r, part in zip(rows[i:j], parts))
            out[-1][2] = edge
            if next_ - edge > 0.05:
                put(name, edge, next_)
            rows[j][0] = next_
            i = j
            continue
        name = judge.color_name(code, COLORS)
        after = judge.color_name(rows[i + 1][2], COLORS) if i + 1 < len(rows) and is_pure(rows[i + 1][2]) else "?"
        if name == "?" and is_page(after) and share(code, COLORS["ruler%d" % ((int(after[5:]) - 1) % 6)], rows[i + 1][2])[1] <= NEAR:
            name = after                # two of the ruler's colours meet here: that is the page, also where the row above cannot be read (the pane's own upper edge)
        put(name, first, end)
        i += 1
    return [tuple(r) for r in out]


def look(rows):
    """Where the page begins and ends in one column, and the rows between that are not the page's. None when there is no page."""
    page = [r for r in rows if is_page(r[0])]
    if not page:
        return None
    first, end = page[0][1], page[-1][2]
    return dict(top=first, bottom=end, foreign=sum(b - a for name, a, b in rows if not is_page(name) and a >= first and b <= end and b - a >= 2))


def apart(rows, pane, thick):
    """How far the page is from its place in our frame, the worse of its upper and lower edge. An edge at the pane's own, or a frame that is cut there, says nothing.
    Beside the page lies nothing but our frame: anything else there is as far as it is high. None: an edge could not be read, or there is no frame. That is no number (run 2)."""
    seen = look(rows)
    if seen is None:
        return None
    worst = 0
    for edge, outer, step in ((seen["top"], pane[0], -1), (seen["bottom"], pane[1], 1)):
        if abs(edge - outer) <= thick + 2:
            continue
        beyond = [r for r in rows if (r[2] <= edge if step < 0 else r[1] >= edge)]
        frame = [r for r in beyond if r[0] == "frame"]
        if not frame:
            return None
        near = frame[-1] if step < 0 else frame[0]
        if any(name == "?" and (near[2] <= a if step < 0 else b <= near[1]) for name, a, b in beyond):
            return None
        worst = max(worst, abs(near[2] - near[1] - thick), edge - near[2] if step < 0 else near[1] - edge)
    return worst


def line(rows):
    """How much of a row is black between our frame and the page, at the worse edge: a dark line that a person may see. 0 when they touch."""
    seen = look(rows)
    return max((b - a for name, a, b in rows if name == "black" and seen and (abs(b - seen["top"]) < 0.01 or abs(a - seen["bottom"]) < 0.01)), default=0)


def steps(put, seen, hertz=120):
    """[(ms, `stood`, `jumped` or `elsewhere`, how far)]: the pictures that do not show the frame that was due. put: [(ms, place)] of each frame of the app, also of one that never reached the view.
    seen: the same of the pictures.

    Each picture is given the frame whose place it shows. From one picture to the next that is one frame on. It `stood` if it is an earlier one than was due, and `jumped` if a later one: then a
    frame was never shown. A screen that runs a picture behind takes up a lost frame without standing, so only the jump tells of it (run 2, the control `skip`). Only `STILL` or more counts.
    `elsewhere` fits no frame of the app within 3 of its time: a page that hangs for longer, or never moves.
    A picture that the mirror itself has lost is no jump of the page: what is due goes by the pictures' own times."""
    frame, by, found, before = 1000 / hertz, judge.lag(put, seen), [], None
    # The view also rests before its first frame and after its last.
    rest = 12
    put = [(put[0][0] - n * frame, put[0][1]) for n in range(rest, 0, -1)] + put + [(put[-1][0] + n * frame, put[-1][1]) for n in range(1, rest + 1)]
    for at, place in seen:
        near = [i for i, (t, _) in enumerate(put) if abs(t - (at - by)) <= 3.5 * frame]
        if not near:
            before = None
            continue
        now = min(near, key=lambda i: (abs(put[i][1] - place), abs(put[i][0] - (at - by))))
        off = abs(put[now][1] - place)
        if off >= judge.STILL:
            found.append((at, "elsewhere", off))
            before = None
            continue
        if before:
            due = min(len(put) - 1, before[1] + max(1, round((at - before[0]) / frame)))
            far = abs(put[now][1] - put[due][1])
            if abs(put[due][1] - place) < judge.STILL / 2:
                now = due               # frames that lie so close together cannot be told apart
            elif now != due and far >= judge.STILL:
                found.append((at, "stood" if now < due else "jumped", far))
        before = at, now
    return found


def arc(x, left, right, radius):
    """How far below the page's upper edge a round corner lets the page begin at this column."""
    if radius <= 0:
        return 0
    away = max(left + radius - x, x - (right - radius), 0)
    return radius - sqrt(max(0, radius * radius - min(away, radius) ** 2))


def off_circle(x, y, left, top, right, radius):
    """How far a point of the page's edge is from the edge that belongs there, straight or round, measured across it."""
    center = left + radius if x < left + radius else right - radius if x > right - radius else x
    if center == x or y > top + radius:
        return abs(y - top) if center == x else abs(x - (left if x < center else right))
    return abs(hypot(x - center, y - (top + radius)) - radius)


def marks(rows):
    """The edges between the page's own colours."""
    return [(a[0], b[0], b[1]) for a, b in zip(rows, rows[1:]) if is_page(a[0]) and is_page(b[0])]


def stood(before, after):
    """Whether a page that scrolls by itself showed the same rows in two pictures, wherever it lies in both."""
    a, b = marks(before), marks(after)
    if not a or not b:
        return False
    from_, to = look(before)["top"], look(after)["top"]
    return a[0][:2] == b[0][:2] and abs((a[0][2] - from_) - (b[0][2] - to)) < 0.5


def where(rows, pane):
    """In which half of the pane the page is: `first`, `second`, `both` or `neither`. Nine tenths of the half must be page."""
    middle = (pane[0] + pane[1]) / 2
    shares = [sum(max(0, min(b, end) - max(a, begin)) for name, a, b in rows if is_page(name)) / (end - begin) for begin, end in ((pane[0], middle), (middle, pane[1]))]
    is_there = [share >= 0.9 for share in shares]
    return "both" if all(is_there) else "first" if is_there[0] else "second" if is_there[1] else "neither"


def same_rows(before, after, pane):
    """The largest difference between the page's edges in the first half before, and in the second after, or the other way round. None: not the same colours."""
    middle = (pane[0] + pane[1]) / 2

    def inside(rows):
        begin = middle if where(rows, pane) == "second" else pane[0]
        return [(a, b, y - begin) for a, b, y in marks(rows) if begin + 4 < y < begin + middle - pane[0] - 4]
    a, b = inside(before), inside(after)
    if not a or [m[:2] for m in a] != [m[:2] for m in b]:
        return None
    return max(abs(x[2] - y[2]) for x, y in zip(a, b))
