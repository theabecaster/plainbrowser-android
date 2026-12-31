import math
import unittest

import feel
import feel_judge as judge


def shaken(hits, ms=700, every=2.4, frequency=134, dies=6, noise=0.0):
    """An accelerometer's words for taps at these times (ms), each dying away."""
    out, n = [], 0
    while n * every < ms:
        t = n * every
        v = sum(strength * math.exp(-(t - at) / dies) * math.sin(2 * math.pi * frequency * (t - at) / 1000) for at, strength in hits if t >= at)
        out.append([int(t * 1e6), v + noise * math.sin(n * 2.1), 0.02 * math.sin(n), 9.81])
        n += 1
    return out


def count(hits, **how):
    return judge.grains(judge.envelope(shaken(hits, noise=0.01, **how), 134), 150)


class Grains(unittest.TestCase):
    def test_apart(self):
        asked = [160 + 45 * i for i in range(6)]
        found = count([(t, 2) for t in asked])
        self.assertEqual(len(found), 6)
        self.assertLess(max(map(abs, judge.paced(found, asked))), 3)

    def test_a_missing_one_is_missed(self):
        asked = [160 + 45 * i for i in range(6)]
        self.assertIsNone(judge.paced(count([(t, 2) for t in asked if t != asked[3]]), asked))

    def test_nothing_is_nothing(self):
        self.assertEqual(count([]), [])

    def test_a_long_ringing_makes_one(self):
        self.assertEqual(len(count([(160 + 15 * i, 2) for i in range(5)], dies=60)), 1)


class Whose(unittest.TestCase):
    def test_each(self):
        down, up, cancel = (dict(kind="touch", action="ACTION_" + a) for a in ("DOWN", "UP", "CANCEL"))
        self.assertEqual(judge.whose([down, up]), "ours")
        self.assertEqual(judge.whose([down, cancel]), "system: taken")
        self.assertEqual(judge.whose([down, cancel, dict(kind="back")]), "system: back")
        self.assertEqual(judge.whose([down, cancel, dict(kind="stop")]), "system: left")
        self.assertEqual(judge.whose([dict(kind="focus", has=False)]), "system: left")
        there, gone = dict(kind="focus", has=True), dict(kind="focus", has=False)
        self.assertEqual(judge.whose([there, gone, there, down, up]), "ours")
        self.assertEqual(judge.whose([there, down, up, gone]), "system: left")
        self.assertEqual(judge.whose([there, gone]), "system: left")
        self.assertTrue(judge.whose([gone, down, up]).startswith("unclear"))
        self.assertEqual(judge.whose([]), "nothing came")
        self.assertTrue(judge.whose([down]).startswith("unclear"))

    def test_what_is_wanted_comes_from_the_insets(self):
        for which in ("bottom", "pill", "sides", "short"):
            wanted = {c[0]: c[6] for c in feel.Places(32, 30, 0).cases(which)}
            self.assertEqual(wanted["mid screen, the control"], "ours")
            self.assertIn("system", wanted.values())
        wanted = {c[0]: c[6] for c in feel.Places(48, 0, 48).cases("short")}
        self.assertEqual([wanted[k] for k in ("tap at 224, 44", "tap at 224, 52", "in from left 1, at 72", "up from 47, 200 ms")], ["system", "ours", "ours", "system"])


if __name__ == "__main__":
    unittest.main()
