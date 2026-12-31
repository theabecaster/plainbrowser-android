"""The judge and the server of state.py without a phone: a tab that does as wanted passes, and each single fault is found."""
import copy
import json
import threading
import unittest
import urllib.request

import state
from state import FIVE, KILLS, PARTS, Facts, differs, pages

ORIGIN = "http://t:1"


def case(name):
    return next(c for part in PARTS.values() for c in part if c.name == name)


def tab(what, url, entries, current, word=None, y=0, shows="page"):
    full = [one.replace(" ", " " + ORIGIN, 1) for one in entries]
    return dict(kind="tab", what=what, shows=shows, current=current, list=full, page=dict(url=ORIGIN + url, y=y, storage={"word": word} if word else {}) if shows == "page" else {})


def seen(*requests):
    return [dict(path=path, launch=launch, method=method) for path, launch, method in requests]


def facts(*launches, seen=(), said=()):
    return Facts([[dict(kind="created")] + events for events in launches], list(seen), list(said), ORIGIN)


def walked():
    steps = [("page", "/p/5"), ("page", "/p/4"), ("form", ""), ("page", "/p/2"), ("form", ""), ("page", "/p/4"), ("page", "/p/5"), ("page", "/p/4"), ("page", "/p/2")]
    second = [tab("step %d" % n, url, FIVE, state.WALK[n][1], shows=shows) for n, (shows, url) in enumerate(steps)]
    after = pages("1", "2", "next")
    third = [tab("middle", "/p/2", FIVE, 1), tab("link", "/p/next", after, 2), tab("inside", "/p/2", after, 1), tab("past", "/p/1", after, 0)]
    return facts([], second, third, seen=seen(("/form", 0, "POST")))


def right(one):
    """What a phone leaves that does as wanted."""
    if one.name.startswith("a navigation"):
        return facts([], [tab("t", "/p/b", pages("a", "b"), 1, "kept", 300)], seen=seen(("/held/1", 0, "GET")))
    if one.name.startswith("it became"):
        return facts([], [tab("t", "/p/b", pages("a", "b"), 1, "kept", 300)], seen=seen(("/file", 0, "GET")))
    if one.name.startswith("the second"):
        return facts([], [tab("t", "/p/b", pages("a", "b"), 1, "kept", 300)], seen=seen(("/held/1", 0, "GET"), ("/held/2", 0, "GET")))
    if one.name.startswith("a move"):
        return facts([], [tab("t", "/pushed/b", pages("a", "b", "/pushed/b"), 2, "kept", 300)], seen=seen(("/held/1", 0, "GET")))
    if one.name.startswith("late"):
        return facts([], [tab("t", "/late/x", pages("/late/x"), 0, "kept", 1400.6)])
    if one.name.startswith("the merged"):
        return walked()
    if one.name.startswith("storage"):
        return facts([], [tab("t", "/p/b", pages("b"), 0, "kept")], said=[dict(path="/p/b", word="kept", launch=1), dict(path="/p/next", word=None, launch=1)])
    if one.name.startswith("a link"):
        return facts([tab("after", "/p/next", pages("2", "next"), 1)])
    if one.name.startswith("files"):
        return facts([dict(kind="file", name=name, text=text) for name, before in state.BROKEN.items() for text in (before, "x %2Fp%2Fa")])
    count = int(one.name.split()[0])
    told = [dict(kind="search", word="hidden-one", found=[]), dict(kind="search", word="1-b", found=["t1"])]
    for n in range(1, count + 1):
        entries = pages("%d-a" % n, "%d-b" % n)
        told += [tab("t%d" % n, "/p/%d-b" % n, entries, 1, "word-%d" % n, state.place_of(n)), tab("t%d back" % n, "/p/%d-a" % n, entries, 0)]
    return facts([], told)


class Judge(unittest.TestCase):
    def test_what_is_right_passes_and_never_as_a_control(self):
        for part in PARTS.values():
            for one in part:
                line, faults = state.judged(one, "x", right(one))
                self.assertEqual(one.breaks is not None, bool(faults), line + str(faults))

    def test_every_control_has_its_case(self):
        for part in PARTS.values():
            self.assertTrue(any(c.breaks for c in part) and any(c.breaks is None for c in part))

    def test_each_tab_that_was_not_told_of_is_a_fault(self):
        for part in PARTS.values():
            for one in part:
                if one.breaks is not None:
                    continue
                all_right = right(one)
                for launch, events in enumerate(all_right.launches):
                    for n, event in enumerate(events):
                        if event["kind"] not in ("tab", "file"):
                            continue
                        less = copy.deepcopy(all_right)
                        del less.launches[launch][n]
                        self.assertTrue(state.judged(one, "x", less)[1], "%s without %s" % (one.name, event))

    def test_single_faults(self):
        good = tab("t", "/p/b", pages("a", "b"), 1, "kept", 300)
        for name, change in dict(address=dict(shows="form"), list=dict(current=0)).items():
            self.assertEqual({name}, set(self.of({**good, **change})))
        self.assertEqual({"word"}, set(self.of(tab("t", "/p/b", pages("a", "b"), 1, "other", 300))))
        self.assertEqual({"scroll"}, set(self.of(tab("t", "/p/b", pages("a", "b"), 1, "kept", 303))))
        self.assertEqual({}, self.of(tab("t", "/p/b", pages("a", "b"), 1, "kept", 301.5)))

    def of(self, event):
        return differs(facts([event]).tab(0, "t"), "/p/b", pages("a", "b"), 1, "kept", 300)

    def test_a_held_page_that_is_asked_again(self):
        for one in KILLS:
            if one.breaks is None:
                more = right(one)
                more.seen.append(dict(path=more.seen[-1]["path"], launch=1, method="GET"))
                self.assertIn("asked for", str(state.judged(one, "x", more)[1]))

    def test_a_page_that_was_never_asked_proves_nothing(self):
        one = right(KILLS[0])
        one.seen.clear()
        self.assertIn("never asked", str(state.judged(KILLS[0], "x", one)[1]))

    def test_the_control_fails_for_its_own_reason(self):
        control = case("a navigation on its way, no safeguard")
        wrong = lambda url: facts([], [tab("t", url, pages("a", "/held/1"), 1)], seen=seen(("/held/1", 0, "GET"), ("/held/1", 1, "GET")))
        self.assertEqual([], state.judged(control, "x", wrong("/held/1"))[1])
        self.assertTrue(state.judged(control, "x", wrong("/p/other"))[1])
        self.assertTrue(state.judged(control, "x", facts([], [], seen=seen(("/held/1", 0, "GET"), ("/held/1", 1, "GET"))))[1])

    def test_the_form_asked_again(self):
        one = walked()
        one.seen += seen(("/form", 1, "GET"))
        self.assertIn("form asked", str(state.judged(case("the merged list"), "x", one)[1]))

    def test_a_second_start_by_the_system_and_a_step_without_an_answer(self):
        one = right(KILLS[0])
        one.launches[0].append(dict(kind="created"))
        self.assertIn("started 2 times", str(state.judged(KILLS[0], "x", one)[1]))
        one = right(KILLS[0])
        one.launches[1].append(dict(kind="late", step=["load", "x"]))
        self.assertTrue(state.judged(KILLS[0], "x", one)[1])

    def test_a_private_address_in_a_file(self):
        one = right(PARTS["many"][0])
        one.launches[1][1]["found"] = ["t9"]
        self.assertIn("private", str(state.judged(PARTS["many"][0], "x", one)[1]))


class Pages(unittest.TestCase):
    def setUp(self):
        self.server = state.Server()

    def tearDown(self):
        self.server.close()

    def ask(self, path, body=None):
        return urllib.request.urlopen(urllib.request.Request("http://127.0.0.1:%d%s" % (self.server.port, path), data=body), timeout=5)

    def test_every_address_of_the_steps_is_served(self):
        self.server.launch = 1
        for part in PARTS.values():
            for one in part:
                for steps in one.launches:
                    for step in steps:
                        if step[0] in ("load", "start"):
                            self.assertEqual(200, self.ask(step[1]).status)

    def test_a_page_has_what_the_steps_touch(self):
        text = self.ask("/p/b").read().decode()
        for name in ("push", "clear", "next", "form"):
            self.assertIn("id=%s" % name, text)
        self.assertIn("4000px", self.ask("/late/x").read().decode())

    def test_an_answer_is_held_in_the_first_launch_alone(self):
        held = threading.Thread(target=lambda: self.assertRaises(Exception, self.ask, "/held/1"))
        held.start()
        held.join(0.5)
        self.assertTrue(held.is_alive())
        self.server.released.set()
        held.join(5)
        self.server.launch = 1
        self.assertIn("The page 1", self.ask("/held/1").read().decode())
        self.assertEqual([0, 1], [r["launch"] for r in self.server.seen])

    def test_said_and_the_file(self):
        self.ask("/said", json.dumps(dict(path="/p/b", word=None)).encode())
        self.assertEqual([dict(path="/p/b", word=None, launch=0)], self.server.said)
        self.assertIn("attachment", self.ask("/file").headers["Content-Disposition"])


if __name__ == "__main__":
    unittest.main()
