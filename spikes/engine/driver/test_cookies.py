"""The judge and the server of cookies.py without a phone: what was kept is told, and a control that goes wrong is found."""
import http.client
import unittest

import cookies
from cookies import ALL, FORCE_STOP, FRAME, LASTING, OTHER, PARTS, PLACES, SHOP, WWW, Case, judged, kept, said_of

TAG = "abc"


def requests(sessions, launch, drop=lambda session, name: False, value=None):
    """What a jar sends that holds every cookie but those that [drop] names."""
    seen = []
    for session in sessions:
        for place, (site, path) in {"www": (WWW, "/read"), "frame": (FRAME, "/read"), "shop": (WWW, SHOP), "sub": (OTHER, "/read")}.items():
            seen.append(dict(site=site, path=path, launch=launch, cookies={n: value or "%s-%s" % (session, TAG) for n in PLACES[place] if not drop(session, n)}))
    return seen


def launches(ends="kills itself", count=2, more=(), after=80):
    first = [dict(kind="created", ms=0), dict(kind="ready", ms=100), dict(kind="committed", ms=900), dict(kind=ends, ms=1000)]
    if ends == "stop me":
        first.append(dict(kind="force-stopped", after=after))
    return [first] + [[dict(kind="created", ms=0), dict(kind="ready", ms=100), *more]] * (count - 1)


class Behind(unittest.TestCase):
    """The cookies that no page load brings."""
    def seen(self, names, given=cookies.BEHIND):
        return [dict(site=WWW, path="/given/" + n, launch=0, cookies={}) for n in given] * 2 + [
            dict(site=WWW, path="/behind", launch=1, cookies={n: "%s-%s" % (s, TAG) for n in names}) for s in ("regular", "work")]

    def test_kept_missing_and_the_control(self):
        case = cookies.Behind("x")
        line, faults = judged(case, "e", TAG, launches(), self.seen(cookies.BEHIND), [])
        self.assertIn("regular: all 5 kept; work: all 5 kept", line)
        self.assertEqual(faults, [])
        self.assertIn("4 of 5 kept, not: b_socket", judged(case, "e", TAG, launches(), self.seen(set(cookies.BEHIND) - {"b_socket"}), [])[0])
        control = cookies.Behind("x", missing={"regular": cookies.BEHIND, "work": cookies.BEHIND})
        self.assertEqual(judged(control, "e", TAG, launches(), self.seen([]), [])[1], [])
        self.assertEqual(len(judged(control, "e", TAG, launches(), self.seen(["b_hop"]), [])[1]), 2)

    def test_a_request_that_never_came_is_a_fault(self):
        given = [n for n in cookies.BEHIND if n != "b_worker"]
        self.assertIn("b_worker was asked for 0 times", judged(cookies.Behind("x"), "e", TAG, launches(), self.seen([], given), [])[1][0])

    def test_the_server_gives_each_and_holds_the_page_until_then(self):
        server = cookies.Server()
        self.addCleanup(server.close)
        def get(path, **headers):
            link = http.client.HTTPConnection("127.0.0.1", server.port, timeout=10)
            link.request("GET", path, headers={"Host": WWW, **headers})
            answer = link.getresponse()
            return answer.status, answer.getheader("Set-Cookie")
        self.assertIn("text/javascript", server.answer(WWW, "/worker.js")[0])
        self.assertEqual(get("/given/b_hop/v-1"), (302, "b_hop=v-1; Path=/; HttpOnly"))
        self.assertEqual(get("/given/b_socket/v-1", **{"Sec-WebSocket-Key": "dGhlIHNhbXBsZSBub25jZQ=="}), (101, "b_socket=v-1; Path=/; HttpOnly"))
        for name in ("b_fetch", "b_beacon", "b_worker"):
            self.assertEqual(get("/given/%s/v-1" % name), (200, "%s=v-1; Path=/; HttpOnly" % name))
        self.assertTrue(server.all_given("v-1", 0))
        self.assertFalse(server.all_given("v-2", 0))


class Judge(unittest.TestCase):
    def test_each_cookie_belongs_to_a_place(self):
        self.assertEqual(set(ALL), {name for names in PLACES.values() for name in names})

    def test_all_kept_none_kept_and_some(self):
        case = Case("x", ["regular", "work"])
        self.assertIn("ended 100 ms after the last page came; regular: all 11 kept; work: all 11 kept", judged(case, "e", TAG, launches(), requests(case.sessions, 1), [])[0])
        line, faults = judged(case, "e", TAG, launches(), requests(case.sessions, 1, lambda s, n: s == "work" and n not in LASTING), [])
        self.assertIn("work: 2 of 11 kept, not: ", line)
        self.assertEqual(faults, [])
        self.assertIn("none of 11 kept", judged(case, "e", TAG, launches(), requests(case.sessions, 1, lambda s, n: True), [])[0])

    def test_a_control_that_is_there_is_a_fault(self):
        case = Case("x", ["regular", "private"], missing={"private": ALL})
        self.assertEqual(judged(case, "e", TAG, launches(), requests(case.sessions, 1, lambda s, n: s == "private"), [])[1], [])
        self.assertIn("must be missing in private", judged(case, "e", TAG, launches(), requests(case.sessions, 1), [])[1][0])

    def test_a_cookie_of_another_session_is_a_fault(self):
        seen = requests(["regular"], 1, value="work-" + TAG)
        line, faults = judged(Case("x", ["regular"]), "e", TAG, launches(), seen, [])
        self.assertTrue(faults)
        self.assertIn("s_plain wrong: work-abc", line)

    def test_a_cookie_where_it_does_not_belong(self):
        seen = requests(["regular"], 1)
        next(r for r in seen if r["site"] == OTHER)["cookies"]["s_http"] = "regular-" + TAG
        self.assertIn("does not belong", judged(Case("x", ["regular"]), "e", TAG, launches(), seen, [])[1][0])

    def test_missing_in_one_place_is_missing(self):
        seen = requests(["regular"], 1)
        del next(r for r in seen if r["path"] == SHOP)["cookies"]["s_http"]
        self.assertEqual(kept(Case("x", ["regular"]), TAG, seen)["regular"]["s_http"], "missing")

    def test_pages_that_did_not_come_and_ends_that_were_none(self):
        case = Case("x", ["regular"], end=FORCE_STOP)
        self.assertIn("no request at", judged(case, "e", TAG, launches("stop me"), [r for r in requests(["regular"], 1) if r["site"] != FRAME], [])[1][0])
        self.assertIn("not ended as written", judged(case, "e", TAG, launches("else"), requests(["regular"], 1), [])[1][0])
        twice = launches("stop me")
        twice[1] = twice[1] + [dict(kind="created", ms=1)]
        self.assertIn("started 2 times", judged(case, "e", TAG, twice, [], [])[1][0])

    def test_a_force_stop_that_came_late_is_not_judged(self):
        case = Case("x", ["regular"], end=FORCE_STOP)
        line, faults = judged(case, "e", TAG, launches("stop me"), requests(["regular"], 1), [])
        self.assertIn("am force-stop 80 ms after the app's word; its word 100 ms after the last page came; regular: all 11 kept", line)
        self.assertEqual(faults, [])
        self.assertEqual(judged(case, "e", TAG, launches("stop me", after=cookies.LATEST), requests(["regular"], 1), [])[1], [])
        for after in (cookies.LATEST + 1, None):
            line, faults = judged(case, "e", TAG, launches("stop me", after=after), requests(["regular"], 1), [])
            self.assertTrue(line.endswith("not judged"))
            self.assertEqual(len(faults), 1)

    def test_the_moment_of_a_force_stop(self):
        app = "com.x.spike"
        word = '  1798.500  1 2 I PlainSpike: r1 {"n":3,"kind":"stop me"}\n'
        kill = "  %s  9 9 I am_kill : [0,77,%s,0,stop com.x.spike due to from pid 5]\n"
        self.assertEqual(cookies.died_after(kill % ("1798.100", app) + word + kill % ("1798.590", app + ":tab3") + kill % ("1798.600", app), "r1", app), 100)
        self.assertIsNone(cookies.died_after(word + kill % ("1798.600", "com.x.other"), "r1", app))
        self.assertIsNone(cookies.died_after(kill % ("1798.600", app), "r1", app))

    def test_nothing_ended_and_a_cookie_is_missing(self):
        case = Case("x", ["regular"], end=None)
        self.assertEqual(judged(case, "e", TAG, launches(count=1), requests(["regular"], 0, lambda s, n: n == "p_frame"), [])[1], [])
        self.assertTrue(judged(case, "e", TAG, launches(count=1), requests(["regular"], 0, lambda s, n: n == "s_http"), [])[1])

    def test_what_the_line_adds(self):
        more = [dict(kind="flush", on="main", profile="", us=1200)]
        said = [dict(path="/read", launch=1, expiries=["l_http", "s_plain"])]
        line = judged(Case("x", ["regular"]), "e", TAG, launches(more=more), requests(["regular"], 1), said)[0]
        for part in ("a page can read an expiry of s_plain", "flush regular on main 1.2 ms"):
            self.assertIn(part, line)
        self.assertEqual(said_of({}), "none of 11 kept")


class Pages(unittest.TestCase):
    def test_the_server(self):
        server = cookies.Server()
        try:
            def get(site, path, cookie=""):
                line = http.client.HTTPConnection("127.0.0.1", server.port)
                line.request("GET", path, headers={"Host": "%s:%d" % (site, server.port), "Cookie": cookie})
                answer = line.getresponse()
                return answer.read().decode(), answer.headers.get_all("Set-Cookie") or []
            text, given = get(WWW, "/set/regular-abc")
            self.assertEqual([c.split("=")[0] for c in given], list(cookies.SERVER))
            self.assertIn("document.cookie='j_plain=regular-abc; path=/'", text)
            self.assertIn("http://%s:%d/set/regular-abc" % (FRAME, server.port), text)
            self.assertEqual(len(get(FRAME, "/set/regular-abc")[1]), 1)
            self.assertIn("iframe", get(WWW, "/read", "s_http=regular-abc; l_http=x=y")[0])
            self.assertNotIn("iframe", get(FRAME, "/read")[0])
            self.assertEqual(next(r for r in server.seen if r["path"] == "/read")["cookies"], {"s_http": "regular-abc", "l_http": "x=y"})
        finally:
            server.close()

    def test_the_parts_end_as_they_say(self):
        for cases in [c for c in PARTS.values() if c != "times"]:
            for case in cases:
                all = case.launches()
                self.assertEqual(len(all), 1 if case.end is None else 2, case.name)
                if case.end is not None:
                    self.assertEqual(all[0][-1][0], "stop me" if case.end == FORCE_STOP else "kill")


if __name__ == "__main__":
    unittest.main()
