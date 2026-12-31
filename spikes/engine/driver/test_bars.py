"""python3 spikes/engine/driver/test_bars.py: what the bars' judge reads out of pictures made here."""
import json
import re
import unittest
from pathlib import Path

import bars_judge as judge

STEP, HEIGHT = 70.0, 1496
CODES = {name: "%06x" % code for name, code in judge.COLORS.items()}


def column(band=100, gone=0.0, bar=1300, foot=None, empty=None, page_top=None):
    """A screen: the band down to `band`, the ruler `gone` rows further up, the bar from `bar` on."""
    rows = []
    for y in range(HEIGHT):
        if y < band:
            name = "band"
        elif y >= bar:
            name = "bar"
        elif empty and empty[0] <= y < empty[1]:
            name = "behind"
        elif foot and foot <= y < foot + 20:
            name = "foot"
        else:
            name = "ruler%d" % (int((y + gone) // STEP) % 6)
        rows.append(name)
    return [(y, name) for y, name in enumerate(rows) if y == 0 or rows[y - 1] != name]


def line(at, runs, corner="444444"):
    return "L %d %d %s %s" % (at * 1e6, (at + 3) * 1e6, corner, ",".join("%d=%s" % (y, CODES[name]) for y, name in runs))


class Reading(unittest.TestCase):
    def test_a_line_of_the_eye(self):
        seen = judge.picture(line(1000, column()))
        self.assertEqual((1000.0, 1003.0, "444444"), (seen["at"], seen["read"], seen["corner"]))
        self.assertEqual(column(), seen["columns"][0])

    def test_a_colour_between_two_is_none(self):
        self.assertEqual("band", judge.color_name(0x2A1A20))
        self.assertEqual("?", judge.color_name(0x808080))

    def test_where_things_are(self):
        found = judge.places(column(band=90, bar=1200, foot=1180), HEIGHT, STEP)
        self.assertEqual((90, 1200, (1180, 1200), 0), (found["band"], found["bar"], found["foot"], found["empty"]))

    def test_an_empty_strip_is_measured_between_the_bars_alone(self):
        self.assertEqual(50, judge.places(column(empty=(1250, 1300)), HEIGHT, STEP)["empty"])
        self.assertEqual(30, judge.places(column(band=100, empty=(100, 130)), HEIGHT, STEP)["empty"])

    def test_with_the_bar_gone_the_strip_ends_at_the_pane(self):
        gone = column(bar=HEIGHT, empty=(1400, HEIGHT))
        self.assertEqual((0, 50), tuple(judge.places(gone, HEIGHT, STEP, floor=f)["empty"] for f in (None, 1450)))

    def test_the_way_is_read_through_many_rounds_to_a_row(self):
        gone = [0, 3.4, 60, 160, 340, 545, 700, 700.0]
        phases = [judge.places(column(gone=g), HEIGHT, STEP)["phase"] for g in gone]
        for wanted, seen in zip(gone, judge.way(phases, STEP)):
            self.assertAlmostEqual(wanted, seen, delta=1)

    def test_the_way_is_the_pages_and_not_the_bands(self):
        phases = [judge.places(column(band=b, bar=c), HEIGHT, STEP)["phase"] for b, c in ((100, 1300), (60, 1400), (30, 1450))]
        self.assertTrue(all(abs(w) <= 1 for w in judge.way(phases, STEP)))

    def test_a_picture_without_the_ruler_is_not_a_place(self):
        self.assertEqual([0.0, None, 5.0], judge.way([20, None, 15], STEP))


class Frames(unittest.TestCase):
    moves = [(i * 8.33, 5.0 * i) for i in range(20)]

    def seen(self, by=24.0, late=None):
        all_ = [(at + by, round(place)) for at, place in self.moves]
        if late:
            all_[late] = (all_[late][0], all_[late - 1][1])
        return all_

    def test_the_lag_is_found(self):
        self.assertAlmostEqual(24, judge.lag(self.moves, self.seen()), delta=1)

    def test_an_even_motion_drops_nothing(self):
        self.assertEqual([], judge.dropped(self.moves, self.seen()))

    def test_one_frame_late_is_one_dropped(self):
        self.assertEqual(1, len(judge.dropped(self.moves, self.seen(late=9))))

    def test_standing_at_rest_is_no_drop(self):
        moves = self.moves + [(self.moves[-1][0] + 8.33 * i, 95.0) for i in range(1, 9)]
        self.assertEqual([], judge.dropped(moves, [(at + 20, round(p)) for at, p in moves]))

    def test_an_app_that_was_late_itself_dropped_too(self):
        moves = self.moves[:8] + self.moves[9:]                         # it drew no eighth frame, and the display showed the seventh again
        seen = [(at + 20, round(p)) for at, p in self.moves]
        seen[8] = (seen[8][0], seen[7][1])
        self.assertEqual(1, len(judge.dropped(moves, seen)))

    def test_rate_and_gaps(self):
        times = [i * 1000 / 120 for i in range(121)]
        self.assertAlmostEqual(120, judge.rate(times), delta=0.1)
        self.assertEqual(0, judge.gaps(times, 120))
        self.assertEqual(2, judge.gaps(times[:50] + times[52:], 120))

    def test_pictures_until_the_last_form(self):
        seen = [(i * 8.33, 1300 if i < 13 else 1200) for i in range(30)]
        self.assertEqual(3, judge.until_final(seen, rest=10 * 8.33))
        self.assertEqual(0, judge.until_final(seen, rest=20 * 8.33))
        hidden = [(at, None if 5 <= i < 14 else place) for i, (at, place) in enumerate(seen)]
        self.assertEqual(4, judge.until_final(hidden, rest=10 * 8.33))


class Pages(unittest.TestCase):
    def test_every_page_of_the_bars_has_words(self):
        """The probe begins when a page has painted, and an engine may say so of text and pictures alone, never of colours: on 2026-12-28 three parts
        waited for it until their limit."""
        folder = Path(__file__).resolve().parent.parent / "pages"
        files = {r["request"]: r["answers"][0]["body"]["file"] for r in json.loads((folder / "index.json").read_text())["routes"] if "body" in r["answers"][0] and "file" in r["answers"][0]["body"]}
        asked = set(re.findall(r'"(/spike/[a-z-]+)"', (Path(__file__).resolve().parent / "bars.py").read_text()))
        self.assertGreaterEqual(len(asked), 5)
        for page in sorted(asked):
            with self.subTest(page):
                body = re.sub(r"(?s)<(script|style|title)\b.*?</\1>|<!--.*?-->", "", (folder / files[page]).read_text())
                self.assertRegex(re.sub(r"<[^>]*>", "", body), r"\w")


class Numbers(unittest.TestCase):
    def test_fisher(self):
        self.assertAlmostEqual(1.0, judge.fisher(0, 80, 3, 80))
        self.assertAlmostEqual(80 * 79 * 78 * 77 / (160 * 159 * 158 * 157), judge.fisher(4, 80, 0, 80))
        self.assertLess(judge.fisher(5, 80, 0, 80), 0.05)

    def test_the_most_that_is_not_more(self):
        self.assertEqual(4, judge.most_allowed(80, 0, 80))
        self.assertGreater(judge.most_allowed(80, 6, 80), 6)

    def test_the_finger(self):
        gone = [0] * 3 + [10 * i for i in range(1, 11)] + [100 + 5 * i for i in range(1, 9)] + [140] * 3
        pictures = [dict(judge.picture(line(i * 10, column(gone=g))), height=HEIGHT) for i, g in enumerate(gone)]
        found = judge.finger(dict(pictures=pictures, lifted=120, lag=0), STEP)
        self.assertAlmostEqual(100, found["drag"], delta=1)
        self.assertAlmostEqual(40, found["fling"], delta=2)

    def flown(self, own, view=(0,) * 40, up=True, **more):
        """A finger leaves at 100 ms (picture 10); the page's own way and the view's, both up, one number for each picture."""
        sign = 1 if up else -1
        pictures = [dict(judge.picture(line(i * 10, column(band=200 - sign * v, gone=sign * (g + v)))), height=HEIGHT) for i, (g, v) in enumerate(zip(own, view))]
        return judge.flight(dict(pictures=pictures, lifted=80, up=up, **more), STEP, lag=20)

    own = [6 * min(i, 10) + 5 * max(0, min(i - 10, 20)) for i in range(40)]              # 60 under the finger, 100 after it, in 200 ms

    def test_a_fling_is_the_pages_own_way(self):
        view = [min(4 * i, 64) for i in range(40)]
        for up in (True, False):
            still, moved = self.flown(self.own, up=up), self.flown(self.own, view, up=up)
            for found, under in ((still, 60), (moved, 100)):
                self.assertAlmostEqual(100, found["fling"], delta=2)
                self.assertAlmostEqual(190, found["time"], delta=10)
                self.assertAlmostEqual(under, found["under"], delta=2)
                self.assertEqual(0, found["stood"])

    def test_a_dead_fling_and_one_that_goes_back(self):
        dead = [6 * min(i, 10) for i in range(40)]
        self.assertAlmostEqual(0, self.flown(dead)["fling"], delta=1)
        self.assertGreater(self.flown(dead)["stood"], 8)
        back = [6 * min(i, 10) - 3 * max(0, min(i - 10, 5)) for i in range(40)]
        self.assertAlmostEqual(-15, self.flown(back)["fling"], delta=1)

    def test_the_same_way_in_half_the_time_is_told(self):
        fast = [6 * min(i, 10) + 10 * max(0, min(i - 10, 10)) for i in range(40)]
        found = self.flown(fast)
        self.assertAlmostEqual(100, found["fling"], delta=2)
        self.assertAlmostEqual(100, found["time"], delta=10)

    def test_a_second_finger(self):
        self.assertAlmostEqual(50, self.flown(self.own, second=180)["after_second"], delta=2)
        self.assertAlmostEqual(0, self.flown(self.own, second=300)["after_second"], delta=2)
        stops = [self.own[min(i, 22)] for i in range(40)]                                # it stands from picture 22 on
        self.assertEqual([0, 1, 4], [self.flown(stops, second=s)["stopped"] for s in (200, 190, 160)])
        again = stops[:30] + [stops[22] + 8] * 10
        self.assertEqual(10, self.flown(again, second=180)["stopped"])

    def test_a_page_that_is_not_to_be_read_is_void(self):
        self.assertIsNone(judge.flight(dict(pictures=[dict(judge.picture(line(0, [(0, "bar")])), height=HEIGHT)] * 3, lifted=0, up=True), STEP, 20))

    def test_a_page_that_jumps_is_told(self):
        own = [self.flown(self.own)["course"]] * 3
        self.assertEqual(0, judge.strays(own, own))
        late = [self.flown([self.own[0]] + self.own[:-1])["course"]] * 3
        self.assertLess(judge.strays(late, own), 2)                                      # one picture later is no jump
        for by in (20, -20):
            jumped = [g + (by if 15 <= i < 22 else 0) for i, g in enumerate(self.own)]    # and comes back: the whole way is the same
            self.assertGreater(judge.strays([self.flown(jumped)["course"]] * 3, own), 10)

    def test_a_second_finger_under_a_band_that_waits_or_goes_on(self):
        def motion(bands, ways):
            pictures = [dict(at=1000 * i / 120, columns=[column(band=b, gone=g)], height=HEIGHT) for i, (b, g) in enumerate(zip(bands, ways))]
            return dict(pictures=pictures, second=100, second_over=200, up=True)
        ways = [min(4 * i, 160) for i in range(60)]
        waits = judge.again(motion([200 - min(i, 12) for i in range(60)], ways), STEP, 0)
        self.assertAlmostEqual(48, waits["drag"], delta=1)
        self.assertAlmostEqual(160 - 96, waits["fling"], delta=1)
        self.assertEqual(0, waits["band"])
        goes_on = judge.again(motion([200 - min(i, 40) for i in range(60)], ways), STEP, 0)
        self.assertGreater(goes_on["band"], 8)
        self.assertAlmostEqual(160 - 96 - 16, goes_on["fling"], delta=1)                 # 16 rows of it were the view's
        self.assertIsNone(judge.again(dict(motion([200] * 60, ways), second=None), STEP, 0))

    def test_a_footer_that_comes_out_from_under_a_bar_at_rest_is_late(self):
        def seen(bar, top, end):
            return dict(bar=bar, foot=top and (top, end))
        with_it = [seen(690, 672, 690), seen(650, 632, 650), seen(600, 582, 600), seen(600, 582, 600)]
        self.assertEqual(0, judge.after_bar(with_it))
        # The lower edge is at the bar as soon as one row of the footer shows (run 4, 2026-12-28).
        creeps = [seen(650, None, None), seen(600, None, None), seen(600, None, None), seen(600, 594, 600), seen(600, 586, 600), seen(600, 582, 600), seen(600, 582, 600)]
        self.assertEqual(4, judge.after_bar(creeps))
        self.assertIsNone(judge.after_bar([seen(600, None, None)]))

    def test_the_lower_edge_on_any_page(self):
        colors = dict(judge.COLORS, bar=0x7020C0)
        line = "L 1 2 000000 0=ff00ff,99=ffffff,400=00ffc8,406=ffffff,600=00ffc8,606=7020c0,759=ff00ff"
        column = judge.picture(line, colors)["columns"][0]
        self.assertEqual(dict(bar=606, foot=(600, 606), empty=0), judge.strip(column, 800, (99, 760)))
        self.assertEqual("bar", judge.picture(line.replace("7020c0", "f0f0f0"))["columns"][0][5][1])     # white pages: that bar's colour is too near
        gap = judge.picture("L 1 2 000000 0=ff00ff,99=ffffff,500=00ffc8,506=ff00ff,600=7020c0,759=ff00ff", colors)["columns"][0]
        self.assertEqual(dict(bar=600, foot=(500, 506), empty=94), judge.strip(gap, 800, (99, 760)))
        gone = judge.picture("L 1 2 000000 0=ff00ff,99=ffffff,754=00ffc8,760=ff00ff", colors)["columns"][0]
        self.assertEqual(dict(bar=None, foot=(754, 760), empty=0), judge.strip(gone, 800, (99, 760)))

    def test_a_motion_at_an_end_of_the_page_is_void_by_the_pages_own_word(self):
        notes = [(0, 0, 3000), (100, 430, 3000), (300, 700, 3000), (500, 5, 3000), (900, 2990, 3000)]
        self.assertEqual([False, True, False, False, False], [judge.is_scrolled(notes, a, b) for a, b in ((0, 50), (150, 350), (400, 600), (600, 700), (800, 950))])
        self.assertIsNone(judge.is_scrolled([], 0, 100))

    def test_a_footer_rides_on_the_bar_or_is_lost_under_it(self):
        def seen(bar, foot):
            return dict(bar=bar, foot=foot and (foot - 18, foot))
        self.assertEqual((0, 0), judge.ride([seen(None, 700), seen(690, 690), seen(650, 650)]))
        self.assertEqual((9, 0), judge.ride([seen(690, 699), seen(650, 652)]))
        self.assertEqual((0, 2), judge.ride([seen(690, None), seen(650, None), seen(600, 600)]))

    def headed(self, off):
        """The header 20 rows high, right under a band that goes up, but `off` rows away in each picture."""
        seen = []
        for i, by in enumerate(off):
            band = 200 - 3 * i
            seen.append(judge.places(column(band=band, foot=band + by, gone=5 * i), HEIGHT, STEP))
        return judge.head(seen)

    def test_a_header_leaves_the_band(self):
        self.assertEqual(0, self.headed([0, 0, 0, 0]))
        self.assertEqual(4, self.headed([0, 1, 4, 0]))
        self.assertIsNone(judge.head([judge.places(column(), HEIGHT, STEP)]))
        under = [judge.places([(0, "band"), (200, "foot"), (220, "ruler0")], HEIGHT, STEP), judge.places([(0, "band"), (203, "foot"), (220, "ruler0")], HEIGHT, STEP)]
        self.assertEqual(-3, judge.head(under))

    def test_a_header_is_no_edge_of_the_ruler(self):
        bare, headed = (judge.places(column(band=100, foot=f, gone=25), HEIGHT, STEP)["phase"] for f in (None, 100))
        self.assertAlmostEqual(bare, headed, delta=0.5)

    def test_a_motion_that_came_to_the_pages_start_is_void_by_rule(self):
        run_3 = [871, 871, -230, -229, -234, -229, -229, -229, -234, -126, 0, 0, 0, 0]   # the twelve expands of run 3, 2026-12-28
        self.assertEqual([True] * 9 + [False] * 5, judge.is_clear_of_start(run_3, 20))

    def test_a_letter_of_the_status_bar_is_not_the_band(self):
        events = [dict(at=0, pixels=0, frames=30), dict(at=250, pixels=8, frames=30), dict(at=500, pixels=0, frames=30)]
        pictures = [dict(judge.picture(line(i * 8, [(0, "behind"), (20, "band"), (30, "behind"), (100, "band"), (300 + (4 if 250 <= i * 8 < 500 else 0), "behind")])), height=HEIGHT)
                    for i in range(80)]
        self.assertLessEqual(judge.steps(events, pictures, 0.5)[0], 1)

    def test_the_eyes_own_exactness(self):
        events = [dict(at=t, pixels=p, frames=f) for t, p, f in ((0, 0, 12), (100, 8, 12), (200, 0, 12), (300, 100, 2), (316, 0, 12), (420, 0, 12))]
        def edge(at):
            return 300 + next((e["pixels"] for e in reversed(events) if e["at"] + 20 <= at), 0) / 2
        pictures = [dict(judge.picture(line(i * 8.33, column(band=int(edge(i * 8.33))))), height=HEIGHT) for i in range(60)]
        worst, shown = judge.steps(events, pictures, 0.5)
        self.assertLessEqual(worst, 1)
        self.assertEqual([(2, 2)], shown)


if __name__ == "__main__":
    unittest.main()
