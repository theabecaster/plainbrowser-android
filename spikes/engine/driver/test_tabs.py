"""python3 spikes/engine/driver/test_tabs.py: the tab switch's judge and driver against a phone made of numbers."""
import threading
import unittest

import moves
import tabs
from test_moves import BEHIND, HEIGHT, PANE, ROWS, RULER, SCALE, TOP, WIDTH, quiet

STEP = 1000 / 120
looks = []                      # what a timer of the driver is to do while the app runs


class Phone:
    scale, serial, last = SCALE, "none", None

    def __init__(self, empty=None, is_short=False, wrong=False):
        self.misses = ()
        self.empty, self.is_short, self.wrong, self.device, self.jobs, self.is_running = empty or {}, is_short, wrong, self, [], False

    def app(self, engine):
        return "com.example." + engine

    def adb(self, *words):
        if "ps" in words:
            # Two of the engine's processes are there only once the app runs; another app's was there before.
            mine = "" if not self.is_running else "  20 com.example.webview\n  21 com.google.android.webview:sandboxed_process0:org.x:1\n"
            return ("PID NAME\n   1 init\n   2 \udce6\n   9 com.google.android.webview:sandboxed_process0:org.x:0\n" + mine).encode(errors="surrogateescape")
        return b"  TOTAL PSS:   102400  TOTAL RSS: 5" if "meminfo" in words else b""

    def picture(self, at, tab):
        cells = [(0, "101010")]
        if tab is None:
            cells.append((PANE[0], BEHIND))
        else:
            for n, y in enumerate(range(PANE[0], PANE[1], 60)):
                cells.append((y, RULER[tab % 3 * 2 + n % 2]))
        column = ",".join("%d=%s" % c for c in [*cells, (PANE[1], "101010")])
        return "L %d %d 0 %s" % (at * 1e6, at * 1e6, ";".join([column] * 4))

    def run(self, engine, page, job, limit, across, other):
        self.jobs.append((page, job))
        self.is_running = True
        looks and looks.pop()()
        self.is_running = False
        events, lines, now, shown, way = [dict(kind="created", ms=0, **{"from": 0}), dict(kind="painted", ms=1), dict(kind="first frame", page=[0, TOP, WIDTH, HEIGHT])], [], 1000.0, 0, ""
        for m in job["motions"]:
            if way != m["way"]:
                way = m["way"]
                events.append(dict(kind="arranged", way=way))
            begun, old = now, shown
            shown = (shown + 1) % len(page)
            empty = 4 if m.get("control") else self.empty.get(way, 0)
            is_miss = m["name"] in self.misses or m.get("held")
            if m.get("watched"):
                events.append(dict(kind="word", of=m["name"], after=20))
            if is_miss:
                empty = 50
                events += [dict(kind="miss", of=m["name"], after=2000), dict(kind="brought", of=m["name"], by="attach")]
            events += [dict(kind="motion", name=m["name"], ms=now), dict(kind="changed", at=now + STEP, to=str(shown))]
            for f in range(50):
                lines.append(self.picture(begun + f * STEP, old if f < 4 else None if f < 4 + empty else shown + self.wrong))
            now = begun + 50 * STEP
            events += [dict(kind="times", **{part: [1000] * 9 for part in ("whole", "deadline", "gpu", "views", "sync", "commands", "swap")}), dict(kind="motion over", name=m["name"], ms=now)]
            now += 200
        self.last = dict(job=dict(bars=job), events=events, lines=lines, scale=SCALE, height=ROWS)
        return self.last


class Tabs(unittest.TestCase):
    def setUp(self):
        # Nothing to wait for here: the weighing begins with the run.
        self.timer = threading.Timer
        tabs.threading.Timer = lambda _, look: type("Now", (), dict(start=lambda self: looks.append(look), join=lambda self: None))()

    def tearDown(self):
        tabs.threading.Timer = self.timer

    def test_the_ways_without_an_empty_picture_are_named(self):
        phone = Phone(dict(attach=2, aside=1))
        fault, text = quiet(tabs.switch_part, phone, "webview")
        self.assertEqual(fault, 0, text)
        self.assertIn("ways without an empty picture: beneath, hidden, drawn", text)
        self.assertEqual(len(phone.jobs[0][1]["motions"]), 64)

    def test_a_control_that_is_not_worse_is_not_seen(self):
        self.assertEqual(quiet(tabs.switch_part, Phone(dict(attach=3)), "webview")[0], 1)

    def test_another_tabs_page_is_wrong(self):
        self.assertIn("ways without an empty picture: none", quiet(tabs.switch_part, Phone(wrong=True), "webview")[1])

    def test_kept_tabs_are_weighed_without_anothers(self):
        fault, text = quiet(tabs.kept_part, Phone(dict(hidden=1)), "webview")
        self.assertEqual(fault, 0, text)
        self.assertEqual(text.count("200 MB: app 100, sandboxed_process 100"), 5, text)
        self.assertIn("ways without an empty picture: attach, beneath, aside, drawn", text)

    def test_first_and_later_returns_are_counted_apart(self):
        phone = Phone()
        phone.misses = ("attach 3", "attach 40")
        fault, text = quiet(tabs.back_part, phone, "webview", ["attach"])
        self.assertEqual(fault, 0, text)
        self.assertIn("first returns  20, never came 1", text)
        self.assertIn("later returns  40, never came 1", text)
        self.assertIn("MISS attach 3: the engine's word after 20 ms; brought by attach", text)
        self.assertIn("3 of 3 called a miss", text)

    def test_a_miss_that_only_the_eye_sees_is_a_fault(self):
        phone = Phone(dict(aside=60))
        self.assertEqual(quiet(tabs.back_part, phone, "webview", ["aside"])[0], 1)

    def test_a_miss_in_the_way_that_is_proposed_fails_its_mark(self):
        phone = Phone()
        phone.misses = ("aside 7",)
        self.assertIn("FAILS the mark, no miss in 60: 1", quiet(tabs.back_part, phone, "webview", ["aside"])[1])

    def test_short(self):
        phone = Phone(is_short=True)
        quiet(tabs.switch_part, phone, "webview")
        self.assertEqual([m["way"] for m in phone.jobs[0][1]["motions"]], ["attach", "beneath", "hidden", "aside", "drawn", "attach"])
        quiet(tabs.kept_part, phone, "webview")


if __name__ == "__main__":
    unittest.main()
