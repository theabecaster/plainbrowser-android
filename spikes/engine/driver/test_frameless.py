"""python3 spikes/engine/driver/test_frameless.py: the judge of frameless against pictures made of numbers."""
import contextlib
import io
import json
import tempfile
import unittest
from pathlib import Path

import bars_judge
import frameless
import frameless_judge as judge

STEP, HEIGHT, BAR, KEYS, SCALE = 60, 1496, 1380, 940, 2 / 3
FRAME = 1000 / 120


def ruler(shift, first, end):
    """The ruler's column from row `first` to `end`, scrolled by `shift` rows."""
    found, y = [], first
    while y < end:
        place = y + shift
        found.append((y, "ruler%d" % (place // STEP % 6)))
        y += STEP - place % STEP
    return found


def picture(at, bar=0, shift=20, top=0, empty=0, field=None, keys=None):
    """bar: how far it is gone. empty: rows of nothing above it."""
    foot = min(HEIGHT, BAR + bar)
    page = ([(0, "band")] if top else []) + ruler(shift, top, foot - empty) + ([(foot - empty, "behind")] if empty else [])
    other = [(0, "?")] + ([(field, "foot"), (field + 90, "?")] if field else [])
    under = [(foot, "bar")] if foot < HEIGHT else []
    if keys:
        page, other, under = [p for p in page if p[0] < keys], [p for p in other if p[0] < keys], [(keys, "?")]
    return dict(at=at, height=HEIGHT, corner="0", bar=foot if foot < HEIGHT else None, columns=[other + under, page + under])


def way_in(shift=lambda at: 20, empty=lambda at: 0, change=300, resizes=(320,), stuck=()):
    """300 ms of rest, the change, 40 frames in which the bar leaves, 500 ms of rest."""
    moves = [(308 + i * FRAME, min(174, i * 5)) for i in range(40)]
    pictures = []
    for i in range(140):
        at = i * FRAME
        bar = 0 if at < 330 else round(min(174, (at - 330) // FRAME * 5) * SCALE)
        if i in stuck:
            bar = pictures[-1]["gone"]
        pictures.append(dict(picture(at, bar, shift(at), empty=empty(at)), gone=bar))
    return dict(pictures=pictures, resizes=list(resizes), bar=BAR, scale=SCALE, top=100, events=[dict(kind="change", at=change), dict(kind="moves", at=308, moves=moves), dict(kind="rests", at=moves[-1][0])])


class Line(unittest.TestCase):
    def found(self, **ways):
        return judge.judged(way_in(**ways), STEP)

    def test_a_page_that_stands_is_good(self):
        found = self.found()
        self.assertTrue(judge.is_good(found), found)
        self.assertEqual((found["off"], found["dropped"], found["strict"]), (0, 0, True))

    def test_one_picture_with_the_jump_of_the_clock_is_seen(self):
        found = self.found(shift=lambda at: 119 if 340 < at < 347 else 20)
        self.assertEqual((found["off"], found["strays"]), (99, 1))
        self.assertFalse(judge.is_good(found))

    def test_a_line_that_goes_and_stays_away_is_seen(self):
        self.assertGreater(self.found(shift=lambda at: 20 if at < 700 else 22)["strays"], 20)

    def test_one_row_is_allowed(self):
        self.assertTrue(judge.is_good(self.found(shift=lambda at: 20 if at < 700 else 21)))

    def test_the_way_around_the_ruler_is_the_shorter_one(self):
        self.assertEqual(judge.off(359, 1, STEP), -2)
        self.assertEqual(judge.off(1, 359, STEP), 2)

    def test_a_page_without_its_ruler_is_a_fault_and_no_zero(self):
        motion = way_in()
        motion["pictures"][60]["columns"][1] = [(0, "?")]
        found = judge.judged(motion, STEP)
        self.assertEqual(found["unread"], 1)
        self.assertFalse(judge.is_good(found))

    def test_the_clocks_icons_are_not_the_page(self):
        motion = way_in()
        for p in motion["pictures"][60:]:
            p["columns"][1] = [(0, "?"), (47, "ruler4")] + [(y, name) for y, name in p["columns"][1] if y >= 100 or y > 47]
        self.assertTrue(judge.is_good(judge.judged(motion, STEP)))

    def test_nothing_under_the_bar_is_seen(self):
        found = self.found(empty=lambda at: 30 if 400 < at < 420 else 0)
        self.assertEqual((found["empty"], found["empties"]), (30, 2))
        self.assertFalse(judge.is_good(found))

    def test_a_picture_in_which_the_bar_stood_is_counted(self):
        self.assertEqual(self.found(stuck=(50,))["dropped"], 1)

    def test_a_bar_that_was_not_seen_is_not_a_bar_without_a_fault(self):
        motion = way_in()
        for p in motion["pictures"]:
            p["bar"] = None
        self.assertIsNone(judge.judged(motion, STEP)["dropped"])

    def test_a_white_page_is_not_the_bar(self):
        line = "L 1 2 0 0=101010;0=101010,99=c82828,1380=%s"
        self.assertEqual(judge.bar(line % "f0f0f0"), 1380)
        self.assertIsNone(judge.bar(line % "ffffff"))
        self.assertIsNone(judge.bar("L 1 2 0 0=f0f0f0,45=ffffff;0=101010,99=c82828"))

    def test_too_few_pictures_are_no_answer(self):
        motion = way_in()
        motion["pictures"] = motion["pictures"][::2]
        self.assertIn("pictures a second", judge.judged(motion, STEP)["why"])


class Changes(unittest.TestCase):
    def found(self, **ways):
        return judge.changes(way_in(**ways))

    def test_told_before_the_motion_and_heard_in_it(self):
        self.assertEqual(self.found(), dict(count=1, told=False, strict=True))

    def test_after_the_rest(self):
        self.assertEqual(self.found(change=640, resizes=(660,)), dict(count=1, told=False, strict=False))

    def test_told_within_the_motion(self):
        self.assertTrue(self.found(change=430, resizes=(450,))["told"])

    def test_two_are_two(self):
        self.assertFalse(judge.is_good(judge.judged(way_in(resizes=(320, 430)), STEP)))


class Field(unittest.TestCase):
    def motion(self, shift=lambda at: 20, field=lambda at: 800):
        def made(at):
            has_keys = 400 < at < 2700
            return picture(at, 0 if 400 < at < 3200 else 116, shift(at), field=field(at), keys=KEYS if has_keys else None)
        events = [dict(kind="tap", at=300), dict(kind="keys", at=400), dict(kind="rests", at=800), dict(kind="keys leave", at=2400), dict(kind="keys", at=2500), dict(kind="rests", at=3300)]
        return dict(pictures=[made(i * FRAME) for i in range(540)], events=events, resizes=[], top=100)

    def test_a_field_above_the_keyboard_on_a_still_page(self):
        self.assertEqual(judge.field(self.motion(), STEP, KEYS), {})

    def test_the_way_to_the_first_rest_is_the_engines_own(self):
        self.assertEqual(judge.field(self.motion(shift=lambda at: 20 if at < 1000 else 200), STEP, KEYS), {})

    def test_a_second_movement_is_seen(self):
        self.assertEqual(judge.field(self.motion(shift=lambda at: 20 if at < 1800 else 50), STEP, KEYS), {"moves with the keys": 30})

    def test_a_field_under_the_keyboard_is_seen(self):
        self.assertIn("under the keyboard", judge.field(self.motion(field=lambda at: 900), STEP, KEYS - 5))

    def test_no_field_is_no_pass(self):
        self.assertIn("no field", judge.field(self.motion(field=lambda at: None), STEP, KEYS))

    def test_a_motion_that_never_got_its_keys_is_no_pass(self):
        motion = self.motion()
        motion["events"] = motion["events"][:1]
        self.assertEqual(judge.field(motion, STEP, KEYS), dict(events=0))

    def test_bars_that_never_went_again_are_no_pass(self):
        motion = self.motion()
        del motion["events"][-1]
        self.assertEqual(judge.field(motion, STEP, KEYS), dict(events=1))


class Picture(unittest.TestCase):
    COLORS = "C82828 C87828 C8C828 28A028 28A0C8 283CC8".split()

    def column(self, order):
        return ",".join("%d=%s" % (i * 30, self.COLORS[c]) for i, c in enumerate(order))

    def test_the_ruler_is_the_page(self):
        self.assertTrue(judge.is_ruler(self.column([4, 5, 0, 1, 2, 3]), 180))

    def test_a_white_one_is_not(self):
        self.assertFalse(judge.is_ruler("0=FFFFFF", 180))
        self.assertFalse(judge.is_ruler("", 180))

    def test_a_piece_of_white_is_not(self):
        self.assertFalse(judge.is_ruler(self.column([4, 5, 0, 1, 2]) + ",150=FFFFFF", 180))

    def test_a_piece_of_another_place_is_not(self):
        self.assertFalse(judge.is_ruler(self.column([4, 5, 0, 2, 3, 4]), 180))

    def test_spread(self):
        self.assertEqual(judge.spread(range(1, 21)), (10.5, 20, 20))


CODES = {**{name: "%06x" % code for name, code in bars_judge.COLORS.items()}, "?": "101010"}


class Phone:
    """What the driver has in hand after a run, made of numbers: every motion as a right one, but for its control."""
    density, scale, is_short, last = 2.25, SCALE, False, None

    def __init__(self, jump=0):
        self.jump = jump

    def run(self, engine, page, job, limit, other):
        events = [dict(kind="created", ms=0, ran_before=True, **{"from": 0}), dict(kind="committed", ms=10), dict(kind="finished", ms=20),
                  dict(kind="room", ms=30, whole=2244, bar=174, clock=149)]
        lines, notes, begun = [], [dict(kind="load", at=(10 if job.get("loading") else 20) + 50_000)], 1000.0
        for m in job["motions"]:
            if "tap" in m:
                made, shown = Field().motion(), 0
                made["events"][1:1] = []
                made["events"] += [dict(kind="change", at=810, place=2000), dict(kind="change", at=2950, place=2000)]
                for e in made["events"]:
                    e["height"] = 0 if e["kind"] == "keys" and e["at"] > 2000 else 2244 - round(KEYS / SCALE)
            else:
                control = m.get("control", "")
                made = way_in(**dict(
                    unscrolled=dict(shift=lambda at: 20 if at < 320 else 119), twice=dict(resizes=(320, 430)), during=dict(change=430, resizes=(450,)),
                    late=dict(change=640, empty=lambda at: 60 if 400 < at < 640 else 0)).get(control, dict(shift=lambda at: 20 if at < 340 else 20 + self.jump)))
            events.append(dict(kind="motion", name=m["name"], ms=begun))
            for e in made["events"]:
                e = dict(dict(place=2000), **e)
                e["at"] = round(begun + e["at"]) if e["kind"] != "moves" else [(begun + t, y) for t, y in e.pop("moves")]
                events.append(e)
            for p in made["pictures"]:
                lines.append("L %d 0 0 %s" % ((begun + p["at"]) * 1e6, ";".join(",".join("%d=%s" % (y, CODES[name]) for y, name in c) for c in p["columns"])))
            notes += [dict(kind="resize", at=begun + at + 50_000) for at in made["resizes"]]
            begun += made["pictures"][-1]["at"] + 5
            events.append(dict(kind="motion over", name=m["name"], ms=begun, place=2000))
            begun += 50
        self.last = dict(job=dict(bars=job), events=events, lines=lines, notes=[dict(text=json.dumps(n)) for n in notes], scale=SCALE, height=HEIGHT)
        return self.last


def quiet(part, *more, **ways):
    out = io.StringIO()
    with contextlib.redirect_stdout(out):
        fault = part(*more, **ways)
    return fault, out.getvalue()


class Driver(unittest.TestCase):
    def test_the_rulers_step_is_the_pages_own(self):
        phone = Phone()
        phone.run("webview", "", dict(motions=frameless.ways(1)), 9, other=10)
        self.assertAlmostEqual(frameless.cut(phone.last)[0]["step"], 60)
        phone.last["notes"].append(dict(text=json.dumps(dict(kind="ruler", scale=60 / 27, at=0))))
        self.assertAlmostEqual(frameless.cut(phone.last)[0]["step"], 59.26, 2)

    def test_seven_pages_of_right_motions(self):
        fault, text = quiet(frameless.way_part, Phone(), "webview", "together", sum(frameless.PARTS.values(), []))
        self.assertEqual(fault, 0, text)
        self.assertEqual(text.count("line off 0.0 at most"), 14, text)
        self.assertIn("loading *", text)

    def test_a_page_that_jumps_fails_every_motion(self):
        fault, text = quiet(frameless.way_part, Phone(jump=30), "webview", "held", ["short"])
        self.assertEqual(fault, 12, text)
        self.assertIn("line off 30.0", text)

    def test_the_controls_are_seen(self):
        fault, text = quiet(frameless.controls_part, Phone(), "webview")
        self.assertEqual((fault, text.count("ok  ")), (0, 4), text)

    def test_a_field(self):
        fault, text = quiet(frameless.field_part, Phone(), "webview")
        self.assertEqual((fault, text.count(" ok;")), (0, 4), text)

    def test_the_pages_are_there_and_the_loading_one_keeps_its_end_back(self):
        with tempfile.TemporaryDirectory() as folder:
            frameless.lent(Path(__file__).resolve().parent / "../../../contract/test-pages", Path(folder))
            routes = {r["request"]: r["answers"][0] for r in json.loads((Path(folder) / "index.json").read_text())["routes"]}
            for name in sum(frameless.PARTS.values(), ["field"]):
                text = (Path(folder) / routes[frameless.address(name)]["body"]["file"]).read_text()
                self.assertIn("repeating-linear-gradient", text)
            # Both go to their middle, where an engine may need a word to tell of its first painting (run 1, g0).
            for name in ("loading", "field"):
                self.assertGreater((Path(folder) / ("frameless-%s.html" % name)).read_text().count(">Word</b>"), 20)
            head = routes["/frameless/loading"]["head"]
            text = (Path(folder) / "frameless-loading.html").read_bytes()
            self.assertEqual(text[head["bytes"]:], b"<p>Its end.</p></body></html>")
            self.assertNotIn(b"addEventListener('load'", text)


if __name__ == "__main__":
    unittest.main()
