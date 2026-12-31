"""The pages and the judge of hiding.py without a phone."""
import json
import unittest
import urllib.request

import hiding
from hiding import ADS, AT_LOAD, BANNER, CASES, LATER, LAUNCHES


def case(name):
    return next(c for c in CASES if c.name == name)


def right(one):
    """What a phone would say that does as wanted."""
    return {site: dict(wanted) | {"own": True} for site, wanted in one.wanted.items()}


def shown(one):
    return {site: {name: False for name in wanted} | {"ad": True, "own": True} for site, wanted in one.wanted.items()}


class Judge(unittest.TestCase):
    def test_a_phone_that_does_as_wanted_passes(self):
        for one in CASES:
            if one.breaks is None:
                self.assertEqual([], hiding.judged(one, "x", right(one))[1], one.name)

    def test_each_name_that_is_wrong_is_a_fault(self):
        for one in CASES:
            for site, wanted in one.wanted.items():
                for name in wanted:
                    told = right(one)
                    told[site][name] = not told[site][name]
                    self.assertTrue(hiding.judged(one, "x", told)[1], "%s %s" % (one.name, name))

    def test_a_control_that_passes_is_a_fault(self):
        controls = [c for c in CASES if c.breaks is not None]
        self.assertEqual(4, len(controls))
        for one in controls:
            self.assertTrue(hiding.judged(one, "x", right(one))[1], one.name)

    def test_a_control_fails_for_the_named_reason_alone(self):
        self.assertEqual([], hiding.judged(case("all-off"), "x", shown(case("all-off")))[1])
        self.assertTrue(hiding.judged(case("no-script"), "x", shown(case("no-script")))[1])        # its picture must still be stopped

    def test_silence_is_void(self):
        one = case("both-on")
        self.assertIn("said nothing", hiding.judged(one, "x", {"good": None})[1][0])
        told = right(one)
        told["good"]["own"] = False
        self.assertIn("own picture", hiding.judged(one, "x", told)[1][0])
        told = right(one)
        told["good"][".later"] = None
        self.assertIn("had no .later", hiding.judged(one, "x", told)[1][0])

    def test_the_iphones_three_rows(self):
        self.assertEqual((False, True, True), tuple(case("both-on").wanted["good"][n] for n in ("ad", ".general", ".banner")))
        self.assertEqual((False, True, False), tuple(case("banners-off").wanted["good"][n] for n in ("ad", ".general", ".banner")))
        self.assertEqual((True, False, True), tuple(case("content-off").wanted["good"][n] for n in ("ad", ".general", ".banner")))

    def test_the_vectors_have_both_answers(self):
        for number in (0, 1):
            self.assertEqual({True, False}, set(case("iphone-%d" % number).wanted["good"].values()))


class Pages(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.server = hiding.Server()

    @classmethod
    def tearDownClass(cls):
        cls.server.close()

    def ask(self, site, path, body=None):
        request = urllib.request.Request("http://127.0.0.1:%d/%s" % (self.server.port, path), data=body, headers={"Host": "%s.localhost:%d" % (site, self.server.port)})
        return urllib.request.urlopen(request, timeout=5).read().decode(errors="replace")

    def test_a_page_has_every_name_and_the_picture(self):
        for one in CASES:
            text = self.ask("good", one.name + "/page")
            for name in one.vectors or AT_LOAD + LATER:
                self.assertIn(name[1:], text)
            self.assertEqual(one.vectors is None, "tracker.localhost" in text)
        self.assertIn("other.localhost", self.ask("good", "frame/framed"))

    def test_the_pages_word_and_the_servers_come_together(self):
        self.server.clear()
        one = case("both-on")
        for path in ("own", "ad/good"):
            self.ask("good", "both-on/" + path)
        self.ask("good", "both-on/report/good", json.dumps({".general": True}).encode())
        self.assertEqual({"good": {".general": True, "ad": True, "own": True}}, hiding.said(one, self.server.seen, self.server.reports))

    def test_first_pages(self):
        for name in hiding.FIRST:
            self.assertIn("/first/ad", self.ask("good", "first/" + name))


class First(unittest.TestCase):
    def events(self, why="the blocker is ready", ready=True, answer="NETWORK"):
        kinds = [dict(kind="created", ms=0), dict(kind="guard asked", ms=100)] + ([dict(kind="guard ready", ms=300)] if ready else [])
        return kinds + [dict(kind="opens", ms=310, why=why), dict(kind="asked", ms=350, address="http://t:1/first/ad", answer=answer), dict(kind="painted", ms=400)]

    def seen(self, *paths):
        return [dict(path="first/" + p) for p in paths]

    def test_a_launch_that_waits(self):
        one = LAUNCHES[0]
        self.assertEqual([], hiding.judged_launch(one, "x", self.events(), self.seen("words"))[1])
        self.assertTrue(hiding.judged_launch(one, "x", self.events(), self.seen("words", "ad"))[1])
        self.assertTrue(hiding.judged_launch(one, "x", self.events("the blocker was not ready in time", ready=False), self.seen("words"))[1])
        self.assertTrue(hiding.judged_launch(one, "x", self.events(answer="LOAD"), self.seen("words"))[1])
        self.assertTrue(hiding.judged_launch(one, "x", self.events(), [])[1])

    def test_a_second_start_by_the_system_is_seen(self):
        self.assertTrue(hiding.judged_launch(LAUNCHES[0], "x", [dict(kind="created", ms=0)] + self.events(), self.seen("words"))[1])

    def test_the_control_has_to_load_the_picture(self):
        control = LAUNCHES[-1]
        self.assertIs(False, control.must)
        self.assertEqual([], hiding.judged_launch(control, "x", self.events(answer="LOAD"), self.seen("words", "ad"))[1])
        self.assertTrue(hiding.judged_launch(control, "x", self.events(), self.seen("words"))[1])


if __name__ == "__main__":
    unittest.main()
