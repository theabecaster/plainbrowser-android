"""python3 spikes/engine/driver/test_alone.py: the judge of the page alone on the glass, on records made here."""
import unittest

import alone
import alone_judge as judge
import bars_judge

CODES = {name: "%06x" % code for name, code in bars_judge.COLORS.items()}


def picture(*rows):
    return dict(at=0, height=1496, columns=[list(rows), [(0, "?")]])


class Alone(unittest.TestCase):
    def test_the_form(self):
        right = picture((0, "?"), (1346, "foot"), (1430, "?"))
        self.assertEqual(dict(empty=0, under=0, gap=66), judge.form([right] * 20, 0, 66))
        low = picture((0, "?"), (1412, "foot"))
        self.assertEqual(3, judge.form([low] * 3 + [right] * 20, 0, 66)["under"])
        self.assertEqual(99, judge.form([picture((0, "behind"), (99, "?"), (1346, "foot"), (1430, "?"))] + [right] * 20, 0, 66)["empty"])
        self.assertIsNone(judge.form([picture((0, "?"))] * 20, 0, 66)["gap"])

    def test_the_mark_that_was_read(self):
        before = [("p4", -30), ("p5", 5.5), ("p6", 80)]
        self.assertEqual(("p5", 0.5), judge.nearest(before, [("p5", 6), ("p6", 50)]))
        self.assertIsNone(judge.nearest(before, [("p9", 6)]))

    def test_a_picture_with_a_band_is_not_whole(self):
        colors = [CODES["ruler%d" % (i % 6)] for i in range(10)]
        whole = ",".join("%d=%s" % (i * 40, c) for i, c in enumerate(colors))
        self.assertTrue(judge.is_whole(whole, 400))
        self.assertFalse(judge.is_whole(whole + ",390=ff00ff", 400))

    def test_late_frames(self):
        self.assertEqual((1, 3), judge.late([dict(whole=[5, 9], deadline=[8, 8]), dict(whole=[7], deadline=[8])]))

    def test_the_scripts_take_their_parts(self):
        text = alone.script()
        self.assertNotIn("PLACE\n", text)
        self.assertNotIn("HIT;", text)
        self.assertIn("plainLineHold", text)


if __name__ == "__main__":
    unittest.main()
