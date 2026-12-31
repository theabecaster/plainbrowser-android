"""python3 spikes/engine/driver/test_moves.py: probe 3's judge and driver against a phone made of numbers."""
import contextlib
import io
import math
import tempfile
import unittest
from pathlib import Path

import moves
import moves_judge

DENSITY, SCALE, TOP, HEIGHT, WIDTH, ROWS = 2.25, 2 / 3, 149, 2042, 1008, 1496
PANE = round(TOP * SCALE), round((TOP + HEIGHT) * SCALE)
RULER = ["C82828", "C87828", "C8C828", "28A028", "28A0C8", "283CC8"]
BLACK, FRAME, BEHIND = "000000", "E8C8FF", "FF00FF"


def rows(x, box, radius):
    """The rows of the mirror whose middles lie in a round box, at this column."""
    left, top, width, height = box
    x = (x + 0.5) / SCALE
    if not left <= x < left + width:
        return 0, 0
    away = max(left + radius - x, x - (left + width - radius), 0)
    cut = radius - math.sqrt(radius * radius - away * away)
    return tuple(min(PANE[1], max(PANE[0], math.ceil((TOP + y) * SCALE - 0.5))) for y in (top + cut, top + height - cut))


class Phone:
    """Plays a job as MovesProbe.kt does, 120 times a second, and shows it 25 ms later. fault: something wrong with this engine."""
    scale, device, serial, is_short = SCALE, None, "none", False

    def __init__(self, fault="", hertz=120):
        self.fault, self.hertz, self.last, self.seconds = fault, hertz, None, 0

    def line(self, at, page, frame, radius, scroll=0, sheet=False):
        columns = []
        for x in moves.ACROSS:
            cells = {0: "101010", PANE[0]: BLACK if sheet else BEHIND, PANE[1]: "101010"}
            if frame and not sheet:
                first, end = rows(x, frame, radius + 18)
                if end > first:
                    cells.update({first: FRAME, end: BEHIND if end < PANE[1] else "101010"})
            if page and not sheet:
                first, end = rows(x, page, radius)
                if end > first:
                    after = [color for y, color in sorted(cells.items()) if y <= end][-1]
                    size = page[2] / WIDTH * 90
                    from_ = (TOP + page[1]) * SCALE - scroll / 90 * size * SCALE
                    index = lambda y: math.floor(((y + 0.5) - from_) / (size * SCALE))
                    edges = {first: index(first)}
                    for n in range(index(first) + 1, index(end - 1) + 1):
                        edges[math.ceil(from_ + n * size * SCALE - 0.5)] = n
                    cells = {y: color for y, color in cells.items() if not first <= y < end}
                    cells.update({y: RULER[n % 6] for y, n in edges.items()})
                    cells.setdefault(end, after)
            cells = [c for i, c in enumerate(sorted(cells.items())) if i == 0 or sorted(cells.items())[i - 1][1] != c[1]]
            columns.append(",".join("%d=%s" % c for c in cells))
        return "L %d %d 0 %s" % (at * 1e6, at * 1e6, ";".join(columns))

    def run(self, engine, page, job, limit, across, other):
        assert (across, other) == (moves.ACROSS, moves.OTHER)
        dp, events, lines, now = DENSITY, [dict(kind="created", ms=0, **{"from": 0}), dict(kind="began", ms=0), dict(kind="first frame", page=[0, TOP, WIDTH, HEIGHT])], [], 1000.0
        whole = (0, 0, WIDTH, HEIGHT, 0)
        ends = dict(zoom=(16 * dp, HEIGHT * .35, WIDTH * .33, WIDTH * .33 * 1.4, 10 * dp), move=(0, HEIGHT * .4, WIDTH, HEIGHT, 0), corners=(0, 0, WIDTH, HEIGHT, 32 * dp))
        second, step = False, 1000 / 120
        for m in job["motions"]:
            begun, taken, seen = now, [], 0
            events.append(dict(kind="motion", name=m["name"], ms=now))
            if m["kind"] in ("parents", "shared"):
                events.append(dict(kind="changed", of=m["name"], at=now + step, to="first" if second else "second"))
                empty = 3 if m.get("control") == "blank" else 2 if self.fault == "blank" else 0
                for f in range(60):
                    if f == 1:
                        second = not second
                    box = None if 1 <= f < 1 + empty else (0, HEIGHT / 2 if second else 0, WIDTH, HEIGHT / 2)
                    lines.append(self.line(now + 25, box, None, 0, 5000 * 2.25 + (30 if self.fault == "scroll" and second else 0)))
                    now += step
            else:
                a, b = (ends[m["kind"]], whole) if m.get("back") else (whole, ends[m["kind"]])
                w, z, last = 2 * math.pi / .3, .9, a
                shown_page = shown_frame = a
                for f in range(75):
                    t = f * step / 1000
                    s = math.sqrt(1 - z * z)
                    p = 1 if t > .49 else 1 - math.exp(-z * w * t) * (math.cos(w * s * t) + z / s * math.sin(w * s * t))
                    place = tuple(x + (y - x) * p for x, y in zip(a, b))
                    if t <= .5:
                        taken.append([now, *(round(n * 10) for n in place)])
                    if not (f == 8 and (m.get("control") == "skip" or self.fault == "stall" and m["kind"] == "zoom")):
                        shown_page = last if m.get("control") == "apart" or self.fault == "late page" else place
                        shown_frame = place
                    last = place
                    radius = 0 if m.get("control") == "square" or self.fault == "square" else max(0, shown_page[4])
                    if f % round(120 / self.hertz) == 0:
                        lines.append(self.line(now + 25, shown_page[:4], (shown_frame[0] - 18, shown_frame[1] - 18, shown_frame[2] + 36, shown_frame[3] + 36), radius,
                                               5000 * 2.25 + (now * 1.35 if page.endswith("moving") and self.fault != "frozen" else 0), m.get("control") == "black" and f in (8, 9)))
                    now += step
            events += [dict(kind="moves", of=m["name"], at=taken), dict(kind="times", **{part: [2000] * 60 for part in ("gpu", "views", "sync", "commands", "swap")}, whole=[6000] * 59 + [13000], deadline=[12000] * 60), dict(kind="motion over", name=m["name"], ms=now + 25)]
            now += 225
        self.seconds = now / 1000
        self.last = dict(job=dict(bars=job), events=events, lines=lines, scale=SCALE, height=ROWS)
        return self.last


def quiet(what, *words):
    out = io.StringIO()
    with contextlib.redirect_stdout(out):
        result = what(*words)
    return result, out.getvalue()


class Parts(unittest.TestCase):
    def page(self, fault="", part="still", hertz=120):
        phone = Phone(fault, hertz)
        (sound, bad, faults), text = quiet(moves.page_part, phone, "webview", DENSITY, part)
        self.assertLess(phone.seconds, 60)
        return sound, bad, faults, text

    def test_a_page_that_goes_with_the_app_passes(self):
        for part in ("still", "moving"):
            sound, bad, faults, text = self.page(part=part)
            self.assertEqual((sound, bad, faults), (48, 0, 0), text)
        self.assertIn("it stood in 0 of 336", text)
        self.assertIn("over 8.3 ms: 48, past the system's deadline: 48", text)

    def test_a_stall_is_a_missed_picture(self):
        sound, bad, faults, text = self.page("stall")
        self.assertEqual((bad, faults), (24, 1), text)

    def test_a_page_behind_our_frame_fails_its_place(self):
        self.assertEqual(self.page("late page")[2], 1)

    def test_square_corners_fail(self):
        self.assertEqual(self.page("square")[2], 2)         # never round at rest, and no way that the corner goes

    def test_a_page_that_stopped_scrolling_is_told(self):
        self.assertIn("it stood in 336 of 336", self.page("frozen", "moving")[3])

    def test_too_few_pictures_are_void(self):
        self.assertEqual(self.page(hertz=60)[:3], (0, 0, 1))

    def test_parents(self):
        self.assertEqual(quiet(moves.parents_part, Phone(), "webview", DENSITY)[0], 0)
        for fault in ("blank", "scroll"):
            self.assertEqual(quiet(moves.parents_part, Phone(fault), "webview", DENSITY)[0], 1, fault)

    def test_every_control_is_seen_and_only_when_it_is_there(self):
        faults, text = quiet(moves.controls_part, Phone(), "webview", DENSITY)
        self.assertEqual(faults, 0, text)
        right = Phone()
        run = right.run
        right.run = lambda e, p, job, limit, across, other: run(e, p, dict(job, motions=[{k: v for k, v in m.items() if k != "control"} for m in job["motions"]]), limit, across, other)
        self.assertEqual(quiet(moves.controls_part, right, "webview", DENSITY)[0], 13)


class Short(unittest.TestCase):
    """Call 0: each part with one motion of a kind, and whatever is missing is told."""
    def go(self, part="still", spoil=None):
        phone = Phone()
        phone.is_short, run = True, phone.run

        def spoiled(*words, **more):
            record = run(*words, **more)
            record["events"].insert(1, dict(kind="painted", ms=0))
            if spoil:
                spoil(record)
            return record
        phone.run = spoiled
        return quiet(moves.short, phone, "webview", DENSITY, part)

    def test_whole(self):
        for part in ("plain", "still", "moving", "shared", "parents", "controls"):
            faults, text = self.go(part)
            self.assertEqual(faults, 0, text)

    def test_what_is_missing_is_told(self):
        def drop(kind):
            def spoil(record):
                record["events"][:] = [e for e in record["events"] if e["kind"] != kind]
            return spoil
        for kind, word in (("painted", "painted"), ("moves", "the way of"), ("times", "the frame times"), ("motion over", "motions")):
            faults, text = self.go(spoil=drop(kind))
            self.assertEqual(faults, 1, kind)
            self.assertIn(word, text)
        self.assertIn("the pictures of", self.go(spoil=lambda record: record["lines"].clear())[1])

        def number(record):
            for i, event in enumerate(record["events"]):
                event["n"] = i + (i > 3)
        self.assertIn("a line of the record", self.go(spoil=number)[1])

    def test_a_video_is_read_to_its_end(self):
        def box(kind, body):
            return (len(body) + 8).to_bytes(4, "big") + kind + body
        head = box(b"mvhd", bytes(12) + (1000).to_bytes(4, "big") + (2500).to_bytes(4, "big") + bytes(8))
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "a.mp4"
            path.write_bytes(box(b"ftyp", b"isom") + box(b"mdat", bytes(100)) + box(b"moov", head))
            self.assertEqual(moves.video(path), 2.5)
            path.write_bytes(box(b"ftyp", b"isom") + box(b"mdat", bytes(100)))
            self.assertRaises(RuntimeError, moves.video, path)


class Judge(unittest.TestCase):
    @staticmethod
    def painted(edges, colors, size=300):
        """Rows of a mirror: each is the mean of what lies under it. edges: where each colour but the first begins."""
        column, last = [], None
        for y in range(size):
            cuts = [y] + [min(y + 1, max(y, e)) for e in edges] + [y + 1]
            code = sum(round(sum((b - a) * (color >> by & 255) for a, b, color in zip(cuts, cuts[1:], colors))) << by for by in (16, 8, 0))
            if last is None or any(abs((code >> by & 255) - (last >> by & 255)) > moves.OTHER for by in (16, 8, 0)):
                column.append((y, code))
                last = code
        return column

    def test_an_edge_between_two_rows_is_read_where_it_is(self):
        colors = [0xFF00FF, 0xE8C8FF, 0xC87828, 0xC8C828, 0xE8C8FF, 0xFF00FF]
        for tenth in range(0, 20):
            edges = [e + tenth / 10 for e in (88, 100, 160, 200, 212)]
            rows = moves_judge.clean(self.painted(edges, colors), 300, (0, 300))
            self.assertEqual([r[0] for r in rows], ["behind", "frame", "ruler1", "ruler2", "frame", "behind"])
            for row, edge in zip(rows[1:], edges):
                self.assertAlmostEqual(row[1], edge, delta=0.12)
            self.assertLess(moves_judge.apart(rows, (0, 300), 12), 0.12)
            # The same with a page that lies 1.25 px too low must be over the mark.
            low = [e + (1.25 if 1 <= i <= 3 else 0) for i, e in enumerate(edges)]
            self.assertGreater(moves_judge.apart(moves_judge.clean(self.painted(low, colors), 300, (0, 300)), (0, 300), 12), 1)

    def test_two_mixed_rows_are_one_edge(self):
        # Of one edge, 0.8 and 0.2 of the frame's colour in two rows: it lies 1 row below the first of them.
        def mix(part, a=0xE8C8FF, b=0xC82828):
            return sum(round(part * (a >> by & 255) + (1 - part) * (b >> by & 255)) << by for by in (16, 8, 0))
        rows = moves_judge.clean([(0, 0xE8C8FF), (100, mix(0.7)), (101, mix(0.3)), (102, 0xC82828)], 300, (0, 300))
        self.assertEqual([r[0] for r in rows], ["frame", "ruler0"])
        self.assertAlmostEqual(rows[1][1], 101, delta=0.02)

    def test_a_black_line_of_two_rows_is_no_mixture(self):
        rows = moves_judge.clean([(0, 0xC82828), (200, 0x000000), (202, 0xC87828)], 300, (0, 300))
        self.assertEqual(moves_judge.look(rows)["foreign"], 2)

    def test_a_wide_strange_colour_stays(self):
        rows = moves_judge.clean([(0, 0xC82828), (200, 0x808080), (206, 0xC87828)], 300, (0, 300))
        self.assertEqual(moves_judge.look(rows)["foreign"], 6)

    def test_a_black_edge_beside_the_page_is_not_its_place(self):
        pane = 0, 300
        right = [("behind", 0, 88), ("frame", 88, 100), ("ruler0", 100, 200), ("frame", 200, 212), ("behind", 212, 300)]
        self.assertEqual(moves_judge.apart(right, pane, 12), 0)
        black = [("behind", 0, 88), ("frame", 88, 100), ("black", 100, 104), ("ruler0", 104, 200), ("frame", 200, 212), ("behind", 212, 300)]
        self.assertEqual(moves_judge.apart(black, pane, 12), 4)

    def test_an_edge_that_cannot_be_read_is_no_number(self):
        pane = 0, 300
        strange = [("behind", 0, 88), ("frame", 88, 100), ("?", 100, 101), ("ruler0", 101, 200), ("frame", 200, 212), ("behind", 212, 300)]
        self.assertIsNone(moves_judge.apart(strange, pane, 12))
        self.assertIsNone(moves_judge.apart([("behind", 0, 100), ("ruler0", 100, 300)], pane, 12))
        self.assertIsNone(moves_judge.apart([("behind", 0, 300)], pane, 12))

    def test_the_circle(self):
        self.assertAlmostEqual(moves_judge.arc(10, 0, 200, 10), 0)
        self.assertAlmostEqual(moves_judge.arc(0, 0, 200, 10), 10)
        self.assertAlmostEqual(moves_judge.arc(196, 0, 200, 10), 2)
        self.assertAlmostEqual(moves_judge.off_circle(4, 2, 0, 0, 200, 10), 0)
        self.assertAlmostEqual(moves_judge.off_circle(196, 0, 0, 0, 200, 10), math.hypot(6, 10) - 10)
        self.assertEqual(moves_judge.off_circle(100, 3, 0, 0, 200, 10), 3)


class Steps(unittest.TestCase):
    """The frames of a motion, 30 px each, and what the pictures show of them."""
    PUT = [(n * 1000 / 120, 100 + 30 * n) for n in range(20)]

    def seen(self, frames, lost=()):
        rest = [0] * 5
        return [(1000 / 120 * (i - 5) + 25, 100 + 30 * n) for i, n in enumerate(rest + frames) if i not in lost]

    def found(self, frames, **more):
        return [how for _, how, _ in moves_judge.steps(self.PUT, self.seen(frames, **more))]

    def test_every_frame_in_turn(self):
        self.assertEqual(self.found(list(range(20)) + [19] * 5), [])

    def test_a_frame_that_never_came(self):
        self.assertEqual(self.found(list(range(8)) + [7] + list(range(9, 20))), ["stood", "jumped"])

    def test_a_lost_frame_that_a_late_screen_takes_up(self):
        # Run 2, call 2, the first `skip`: a picture behind until the frame is lost, right from then on. Nothing stands at the loss.
        self.assertEqual(self.found([0, *range(7), *range(8, 20)])[-1], "jumped")
        self.assertIn("jumped", self.found([0, *range(4), *range(5, 20)]))

    def test_a_picture_that_the_mirror_lost(self):
        self.assertEqual(self.found(list(range(20)), lost=(12,)), [])

    def test_a_page_that_hangs(self):
        self.assertIn("elsewhere", self.found(list(range(6)) + [5] * 14))


class Edges(unittest.TestCase):
    """Rows of run 2, call 4, as the eye gave them: the page's edge with a thin slice of the ruler's next colour. In each the page lay at its place, 12 rows inside our frame's outer edge."""
    ROWS = [
        [(535, 0xE8C8FF), (546, 0xCDC84B), (547, 0xC8C828), (549, 0x4FAA28), (550, 0x28A028)],
        [(514, 0xE8C8FF), (525, 0xD08C5E), (526, 0xC87828), (528, 0xC8A528), (529, 0xC8C828)],
        [(110, 0xE8C8FF), (121, 0xD0C85E), (122, 0xC8C828), (124, 0x9EBD28), (125, 0x28A028)],
        [(564, 0xE8C8FF), (575, 0x8A84E4), (576, 0x283CC8), (578, 0x5037A0), (579, 0xC82828)],
    ]

    def test_a_slice_of_the_next_colour_at_the_edge(self):
        for rows in self.ROWS:
            read = moves_judge.clean([(0, 0xFF00FF), *rows], 700, (99, 700))
            self.assertLess(abs(moves_judge.look(read)["top"] - rows[1][0]), 1, read)
            self.assertNotIn("?", [name for name, _, _ in read])

    def test_a_dark_line_is_told_and_is_no_distance(self):
        # Run 2, call 5: three quarters of the row are our frame's, a quarter is black.
        read = moves_judge.clean([(0, 0xFF00FF), (590, 0xF64CFF), (591, 0xE8C8FF), (602, 0xAE96BF), (603, 0x283CC8)], 700, (99, 700))
        self.assertAlmostEqual(moves_judge.line(read), 0.25, delta=0.03)
        self.assertLess(moves_judge.apart(read, (99, 700), 12), 1)

    def test_a_pure_slice_after_two_mixed_rows(self):
        # Run 2, call 6: read as a dark line of three rows before.
        read = moves_judge.clean([(0, 0xFF00FF), (561, 0xE8C8FF), (572, 0xBBA1CE), (573, 0x33A234), (574, 0x28A028), (576, 0x28A0C8)], 700, (99, 700))
        self.assertLess(moves_judge.line(read), 0.5)
        self.assertLess(moves_judge.look(read)["top"], 573.2)

    def test_the_ruler_changes_beside_the_panes_edge(self):
        # Run 2, call 4: row 99 is half the pane's, row 100 two of the ruler's colours.
        read = moves_judge.clean([(0, 0xFF00FF), (99, 0x5E2DD6), (100, 0x5037A0), (101, 0xC82828)], 700, (99, 700))
        self.assertEqual(moves_judge.look(read)["top"], 100)

    def test_a_round_edge_over_four_rows(self):
        for rows in ([(127, 0xD3C3E7), (128, 0x85B390), (129, 0x4AA74E), (130, 0x31A25A), (131, 0x28A0C8)], [(128, 0xE2C8D7), (129, 0xD5C87A), (130, 0xCDC847), (131, 0x51AA2C), (132, 0x28A028)]):
            read = moves_judge.clean([(0, 0xFF00FF), (110, 0xE8C8FF), *rows], 700, (99, 700))
            self.assertLess(abs(moves_judge.look(read)["top"] - 128.9), 0.6, read)

    def test_a_gap_is_still_seen(self):
        # Three rows of what lies behind, between our frame and the page: that is a page away from its place.
        read = moves_judge.clean([(0, 0xFF00FF), (535, 0xE8C8FF), (547, 0xFF00FF), (551, 0x28A028)], 700, (99, 700))
        self.assertGreater(moves_judge.apart(read, (99, 700), 12), 1)


if __name__ == "__main__":
    unittest.main()
