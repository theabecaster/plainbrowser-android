"""The fixtures of blocker.py without a phone: what the server gives, and what is judged from its list."""
import http.client
import re
import unittest

import blocker
from blocker import CASES, OPEN, PASSES, STOPPED


def case(name):
    return next(c for c in CASES if c.name == name)


def asked(one, *requests, answer="NETWORK", at=""):
    """The app's record: it was asked about these and said [answer]."""
    return [dict(kind="asked", address="http://x.localhost:1/%s/%s" % (one.name, one.path(r)), answer=answer, at=at) for r in requests]


def numbered(*events):
    return [dict(event, n=n) for n, event in enumerate(events)]


class Fixtures(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.server = blocker.Server()

    @classmethod
    def tearDownClass(cls):
        cls.server.close()

    def ask(self, site, path, method="GET"):
        connection = http.client.HTTPConnection("127.0.0.1", self.server.port, timeout=5)
        connection.request(method, path, headers={"Host": "%s:%d" % (site, self.server.port)}, body=b"a=b" if method == "POST" else None)
        answer = connection.getresponse()
        body = answer.read().decode(errors="replace")
        connection.close()
        return answer, body

    def test_every_page_names_every_request_that_its_case_waits_for(self):
        """Follows all addresses of the pages, as a browser with no blocker would."""
        for one in CASES:
            self.server.clear()
            todo, done = [(o.split("/")[0], "/%s/%s" % (one.name, o.split("/")[1]), "GET") for o in one.opens], set()
            while todo:
                site, path, method = todo.pop()
                if (site, path) in done:
                    continue
                done.add((site, path))
                answer, body = self.ask(site, path, method)
                self.assertNotEqual(answer.status, 404, path)
                for scheme, host, rest in re.findall(r"(http|ws)://([\w.]+):\d+(/[\w/.-]+)", body + " " + (answer.getheader("Location") or "")):
                    todo.append((host, rest, "GET"))
                todo += [(site, rest, "POST" if "send" in rest else "GET") for rest in re.findall(r"'(/[\w/.-]+)'", body)]
            self.assertEqual(blocker.arrived(one, self.server.of(one)), set(one.wanted), one.name)

    def test_a_form_is_answered_with_its_own_code(self):
        for code in (302, 303, 307, 308):
            answer, _ = self.ask("good.localhost", "/post-%d/send" % code, "POST")
            self.assertEqual((answer.status, answer.getheader("Location")), (code, "http://bad.localhost:%d/post-%d/hit/target" % (self.server.port, code)))

    def test_a_stranger_is_in_no_case(self):
        self.server.clear()
        self.assertEqual(self.ask("localhost", "/")[0].status, 404)
        self.assertEqual([r for c in CASES for r in self.server.of(c)], [])

    def test_the_form_goes_out_once(self):
        """Go Back leads to it again, and must not send it again. A page that sends itself, and one that waits for a finger."""
        by_itself, tapped = (self.ask("good.localhost", "/%s/form" % name)[1] for name in ("post-307", "post-307-tapped"))
        self.assertIn("'back_forward') setTimeout(() => document.forms[0].submit()", by_itself)
        self.assertNotIn("submit()", tapped)
        self.assertIn("<button", tapped)
        self.assertEqual(self.ask("good.localhost", "/post-307-tapped/send", method="POST")[0].status, 307)

    def test_the_judge(self):
        loads = case("loads")
        everything, stopped = set(loads.wanted), set(loads.wanted) - {"own", "socket"}
        no = asked(loads, *stopped)
        self.assertEqual(blocker.judged(loads, "webview", {"own", "socket"}, everything, no)[1], [])
        self.assertIn("image: passes, wanted: stopped", blocker.judged(loads, "webview", {"own", "socket", "image"}, everything, no)[1][0])
        self.assertIn("own: stopped, wanted: passes", blocker.judged(loads, "webview", {"socket"}, everything, no)[1][0])
        self.assertIn("proves nothing", blocker.judged(loads, "webview", {"own", "socket"}, everything - {"image"}, no)[1][0])

    def test_a_fixture_that_does_nothing_is_never_a_blocker_that_works(self):
        """The review's case: a browser that opens no page at all passed four of these."""
        for one in CASES:
            wanted = {r for r in one.wanted if one.of(r) != OPEN}
            for events in ([], asked(one, *one.wanted, answer="LOAD")):
                faults = blocker.judged(one, "webview", set(), set(one.wanted), events)[1]
                self.assertEqual({r for r in wanted if any(", %s: " % r in f for f in faults)}, wanted, one.name)

    def test_what_hangs_on_a_stopped_page_needs_no_question_of_its_own(self):
        move = case("get-302")
        self.assertEqual(blocker.judged(move, "webview", set(), {"target", "script"}, asked(move, "target", answer="PAGES"))[1], [])
        self.assertEqual(len(blocker.judged(move, "webview", {"target"}, {"target", "script"}, asked(move, "target", answer="PAGES"))[1]), 2)

    def test_the_backstop(self):
        form = case("post-307")
        asks, stop = asked(form, "target", answer="PAGES", at="commit")[0], dict(kind="failed", address="http://bad.localhost:1/post-307/hit/target", reason="blocked after its commit")
        there, back = (dict(kind="committed", address="http://x.localhost:1/post-307/" + path) for path in ("hit/target", "form"))
        faults = lambda *events: blocker.judged(form, "webview", {"target"}, {"target", "script"}, numbered(*events))[1]
        start = dict(back, address="http://x.localhost:1/post-307/start")
        # The form sent itself, so for Chromium nobody was there, and Back leads to the page before it.
        self.assertEqual(faults(start, back, there, asks, stop, start), [])
        for events, word in [((back, there, stop, start), "never asked"), ((back, there, dict(asks, at="redirect"), stop, start), "never asked"),
                             ((back, there, dict(asks, answer="LOAD"), stop, start), "never asked"), ((back, there, asks, start), "not stopped"),
                             ((back, there, asks, stop), "Go Back led to nothing"), ((back, there, asks, stop, there), "Go Back led to"),
                             ((start, back, there, asks, stop, back), "not to the start")]:
            found = faults(*events)
            self.assertEqual(len(found), 1, found)
            self.assertIn(word, found[0])
        # A person sent it, so Back leads to the form.
        form = case("post-307-tapped")
        for event in (asks, stop, there, back, start):
            event["address"] = event["address"].replace("post-307", "post-307-tapped")
        self.assertEqual(faults(start, back, there, asks, stop, back), [])
        self.assertIn("not to the form", faults(start, back, there, asks, stop, start)[0])

    def test_a_known_gap_that_closed_is_told(self):
        """Then the plan is wrong, and somebody must look."""
        hops = case("hops")
        self.assertEqual(len(blocker.judged(hops, "webview", set(), set(hops.wanted), asked(hops, *hops.wanted))[1]), 3)

    def test_what_is_open_is_told_and_not_judged(self):
        form = case("post-307")
        events = asked(form, "target", answer="PAGES", at="commit")
        for free, word in (({"target", "script"}, "open question in the plan)"), ({"target"}, "does not come without blocking")):
            lines, _ = blocker.judged(form, "webview", {"target"}, free, events)
            self.assertIn(word, next(line for line in lines if "script" in line))

    def test_the_wanted_words(self):
        for one in CASES:
            for request in one.wanted:
                self.assertIn(one.of(request), (PASSES, STOPPED, OPEN))
            self.assertLessEqual(set(one.after) | set(one.after.values()), set(one.wanted))


if __name__ == "__main__":
    unittest.main()
