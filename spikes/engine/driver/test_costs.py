"""The judges of costs.py and bytes.py without a phone."""
import unittest
import urllib.request

import enginebytes as kept
import costs
import state
from state import Facts


class Costs(unittest.TestCase):
    def reports(self, **change):
        return {str(n): dict(there=True, frames=2, ms=16, at_end=False) | change for n in range(1, costs.FLASHES + 1)}

    def test_flash(self):
        self.assertEqual([], costs.judged_flash(self.reports(), False)[1])
        self.assertEqual([], costs.judged_flash(self.reports(at_end=True), True)[1])
        self.assertTrue(costs.judged_flash(self.reports(at_end=True), False)[1])
        self.assertTrue(costs.judged_flash(self.reports(), True)[1])
        self.assertTrue(costs.judged_flash(self.reports(there=False), False)[1])
        self.assertTrue(costs.judged_flash({}, False)[1])

    def main_events(self, us, count=costs.HOPS):
        return [dict(kind="asked", at="link", address="http://x/none/%d" % n, us=str(us)) for n in range(count)] + [dict(kind="frames", us=[1, 2, 3, 4])]

    def test_main(self):
        self.assertEqual([], costs.judged_main(self.main_events(10), False)[1])
        self.assertTrue(costs.judged_main(self.main_events(400), False)[1])
        self.assertTrue(costs.judged_main(self.main_events(10), True)[1])
        self.assertEqual([], costs.judged_main(self.main_events(2100), True)[1])
        self.assertTrue(costs.judged_main(self.main_events(10, 20), False)[1])

    def test_pages(self):
        server = costs.Server()
        try:
            for path in ["flash/%d" % n for n in range(1, 11)] + ["moves/page"]:
                request = urllib.request.Request("http://127.0.0.1:%d/%s" % (server.port, path), headers={"Host": "good.localhost:1"})
                self.assertIn("<!doctype", urllib.request.urlopen(request, timeout=5).read().decode())
        finally:
            server.close()


class Bytes(unittest.TestCase):
    def facts(self, *launches, seen=()):
        return Facts([[dict(kind="created")] + events + [dict(kind="end")] for events in launches], list(seen), [], "http://t:1")

    def test_what_the_control_must_not_find(self):
        with_bytes, control = kept.PARTS["hold"][:2]
        page = dict(url="http://t:1/pushed/2", y=700, field="second", state="1", storage={"word": "kept"})
        tab = dict(kind="tab", what="current", current=2, list=["a", "b", "c"], shows="page", page=page)
        self.assertEqual([], kept.judged(with_bytes, "x", self.facts([], [tab]))[1])
        self.assertTrue(kept.judged(control, "x", self.facts([], [tab]))[1])
        empty = dict(tab, list=["c"], current=0, page=dict(page, y=0, field="", state="null", storage={}))
        self.assertEqual([], kept.judged(control, "x", self.facts([], [empty]))[1])

    def test_a_launch_without_an_end_is_a_fault(self):
        for one in kept.PARTS["hold"]:
            facts = self.facts([], [])
            facts.launches[-1].pop()
            self.assertIn("never reached its end", str(kept.judged(one, "x", facts)[1]), one.name)

    def test_sizes(self):
        one = kept.PARTS["size"][0]
        events = [dict(kind="bytes", size=n, names="x") for n in range(1, kept.TABS + 1)]
        self.assertIn("largest 50", kept.judged(one, "x", self.facts(events))[0][0])
        self.assertTrue(kept.judged(one, "x", self.facts(events[1:]))[1])

    def test_the_pages_have_the_field(self):
        self.assertIn("id=field", state.PAGE)

    def test_a_step_leaves_the_page_standing(self):
        server = costs.Server()
        try:
            with urllib.request.urlopen("http://127.0.0.1:%d/none/0" % server.port) as answer:
                self.assertEqual(204, answer.status)
        finally:
            server.close()


if __name__ == "__main__":
    unittest.main()
