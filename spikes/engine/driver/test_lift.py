"""python3 spikes/engine/driver/test_lift.py: the judge of the lift, on pictures made here."""
import unittest

import lift_judge as judge

HEIGHT = 1496


def picture(at, foot, bar=None):
    rows = [(0, "?"), (foot - 80, "foot"), (foot, "?")] if foot < (bar or HEIGHT) else [(0, "?"), (foot - 80, "foot")]
    if bar is not None:
        rows = [r for r in rows if r[0] < bar] + [(bar, "bar")]
    return dict(at=at, height=HEIGHT, columns=[rows])


def motion(pictures, change=100):
    return dict(pictures=pictures, events=[dict(kind="change", at=change)])


def run(places, bar=lambda i: None):
    return motion([picture(i * 8.33, y, bar(i)) for i, y in enumerate(places)])


class Lift(unittest.TestCase):
    def test_above_the_strip_from_the_first_picture(self):
        found = judge.entering(run([HEIGHT - 66] * 60), 0, 66)
        self.assertEqual((66, 0, ""), (found["gap"], found["under"], judge.verdict(found, 66)))

    def test_not_lifted_and_lifted_too_far(self):
        self.assertEqual("under the strip by 66", judge.verdict(judge.entering(run([HEIGHT] * 60), 0, 66), 66))
        self.assertEqual("too high by 66", judge.verdict(judge.entering(run([HEIGHT - 132] * 60), 0, 66), 66))

    def test_low_for_some_pictures_and_seen(self):
        found = judge.entering(run([HEIGHT] * 18 + [HEIGHT - 66] * 40), 0, 66)
        self.assertEqual((5, 66), (found["under"], found["by"]))

    def test_low_behind_our_bar_is_not_seen(self):
        found = judge.entering(run([HEIGHT] * 25 + [HEIGHT - 66] * 40, bar=lambda i: 1380 if i < 25 else None), 0, 66)
        self.assertEqual(0, found["under"])

    def test_back_on_the_bar_at_once_or_late(self):
        bar = lambda i: 1340
        self.assertEqual((0, 0), tuple(judge.leaving(run([1340] * 60, bar), 0, 1340)[k] for k in ("gap", "elsewhere")))
        self.assertEqual((0, 3), tuple(judge.leaving(run([1274] * 16 + [1340] * 40, bar), 0, 1340)[k] for k in ("gap", "elsewhere")))

    def test_too_few_pictures_say_nothing(self):
        self.assertEqual("void", judge.verdict(judge.entering(run([1430] * 20), 0, 66), 66))


if __name__ == "__main__":
    unittest.main()
