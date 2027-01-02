#!/usr/bin/env python3
"""The traffic session without a phone (docs/plan/01, 2.4): its table, its judge, and its servers asked over real connections."""
import base64
import hashlib
import http.client
import importlib.util
import json
import os
import re
import socket
import subprocess
import sys
import tempfile
import time
import unittest
import unittest.mock
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts/lib"))
from papers import SKIPPED, papers_of  # noqa: E402
from select_tests import done_steps  # noqa: E402
from traffic_front import BUCKET, FILE, ICON, Seen, Servers  # noqa: E402
from traffic_judge import FAIL, NOT_PROVED, PASS, TABLE, Piece, judge, read_table, words  # noqa: E402

spec = importlib.util.spec_from_file_location("traffic_session", ROOT / "scripts/traffic-session.py")
session = importlib.util.module_from_spec(spec)
spec.loader.exec_module(session)

PAPERS = papers_of(ROOT)
PARTS = read_table(TABLE.read_text())
HOSTS = {"server": "127.0.0.1:1", "sites": "127.0.0.1:2"}
SITE, SIGN_IN, STORED = session.ICON, session.SIGN_IN, session.STORED
APP = {"type": "traffic", "edition": "browser", "plain.mlkit": False, "plain.cast": False}


def line(client, host, end="asked", part="run", **has):
    return (f"part={part} client={client} host={host} route=- hop=0 cookie={has.get('cookie', 'no')} authorization={has.get('authorization', 'no')} "
            f"plain-client={has.get('plain', 'no')} {end}")


def whole(lines, build=words("browser"), part="run", **has):
    """The lines as the app writes them, between its first and its last."""
    about = {**APP, "edition": "full" if "full" in build else "browser", **has}
    return [f"part={part} begin {json.dumps(about)}", *lines, f"part={part} end lines={len(lines)}"]


def seen(path, listener="sites", cookie=False, authorization=False, plain=False, method="GET"):
    return Seen(listener, method, path, cookie, authorization, plain, "Plain")


ICON_LINE, ICON_SEEN = line("favicon", HOSTS["sites"]), seen("/icon.png")


class Table(unittest.TestCase):
    @unittest.skipUnless(PAPERS, SKIPPED)
    def test_a_step_that_is_done_has_turned_its_part_on(self):
        plan = "".join(file.read_text() for file in sorted((PAPERS / "docs/plan").glob("0*.md")))
        done = done_steps((PAPERS / "docs/plan/06-delivery-roadmap.md").read_text())
        for part in PARTS.values():
            self.assertRegex(plan, re.compile(r"^\|\s*\*{0,2}" + re.escape(part.step) + r"\b", re.M), f"{part.name} waits for {part.step}, which is no step of the plan")
            self.assertFalse(part.state == "waits" and part.step in done, f"{part.name} waits, though {part.step} is done: turn it on in gradle/native-traffic.tsv")

    @unittest.skipUnless(PAPERS, SKIPPED)
    def test_the_builds_of_each_part_are_the_plans(self):
        plan = (PAPERS / "docs/plan/06-delivery-roadmap.md").read_text().partition("#### 5.3.2")[2].partition("Not requests of Plain's code")[0]
        builds = {int(row): says for row, says in re.findall(r"^\| (\d+) \|.*\| ([^|]*) \|$", plan, re.M)}
        self.assertEqual(list(range(1, 18)), sorted(builds))
        word = {"all": r"All|From 7\.15", "full": "`full`", "mlkit": "ML Kit", "cast": "Cast", "referrerSpike": "SP-39"}
        for line in TABLE.read_text().splitlines():
            if line and not line.startswith("#"):
                name, row, _, needs = line.split("\t")[:4]
                for build in needs.split(","):
                    self.assertRegex(builds[int(row)], word[build], f"{name}: {build}")

    def test_a_part_is_on_or_waits(self):
        self.assertEqual([], [part.name for part in PARTS.values() if part.state not in ("on", "waits")])

    def test_a_part_that_is_on_has_its_piece(self):
        self.assertEqual([], [part.name for part in PARTS.values() if part.state == "on" and part.name not in session.PIECES])
        self.assertEqual([], [name for name, plays in session.PIECES.items() for piece, _ in plays if PARTS[name].client not in {need[0] for need in piece.needs}])


class Judge(unittest.TestCase):
    def says(self, verdict, why, name="favicon", on="favicon", build=None, piece=SITE, lines=(ICON_LINE,), connections=None, requests=(ICON_SEEN,)):
        got, reasons = judge(name, session.with_on(PARTS, on), build or words("browser"), piece, "run", whole(lines, build or words("browser")), connections or {"sites": 1}, requests, HOSTS)
        self.assertEqual(verdict, got, reasons)
        self.assertIn(why, "; ".join(reasons))
        if verdict == PASS:
            self.assertEqual([], reasons)

    def test_a_part_that_happened_and_nothing_else(self):
        self.says(PASS, "")
        self.says(PASS, "", lines=[ICON_LINE, line("favicon", "10.0.0.1", "refused")])
        self.says(PASS, "", lines=[ICON_LINE], requests=[ICON_SEEN, seen("/page", cookie=True)])        # the engine's own load

    def test_a_page_has_the_server_alone_as_its_witness(self):
        """The engine writes no line of the log, so what arrived says whether the part happened."""
        page = seen("/page", cookie=True)
        def says(verdict, why, on="page", **more): self.says(verdict, why, "page", on, piece=session.PAGE, **{"lines": [], "requests": [page], **more})
        says(PASS, "")
        says(NOT_PROVED, "GET /page of engine never arrived at the sites", requests=[])
        says(NOT_PROVED, "GET /page of engine never arrived at the sites", requests=[ICON_SEEN])
        says(FAIL, "GET /page at the sites carried an account", requests=[seen("/page", authorization=True)])
        says(FAIL, "GET /page at the sites carried Plain-Client", requests=[seen("/page", plain=True)])
        # What the page brings along is the engine's too, whatever it is.
        says(PASS, "", requests=[page, seen("/icon.png"), seen("/style.css", cookie=True)])
        for path in ("/icon.png", "/style.css"):
            says(FAIL, f"GET {path} at the sites carried an account", requests=[page, seen(path, authorization=True)])
            says(FAIL, f"GET {path} at the sites carried Plain-Client", requests=[page, seen(path, plain=True)])
        says(FAIL, "favicon was seen while its part waits", lines=[ICON_LINE])
        # A page nobody asked for, in a start that plays nothing.
        self.says(FAIL, "the engine asked for GET /page at the sites, and this start opens no page", None, "page", piece=Piece(), lines=[], requests=[page])

    def test_a_lookup_has_the_log_alone_as_its_witness(self):
        """The phone's DNS is no server of the session, so the line says whether the part happened, and for which name."""
        def says(verdict, why, *names, **more): self.says(verdict, why, "lookup", "lookup", piece=session.LOOKUP, lines=[line("lookup", name) for name in names], requests=[], **more)
        says(PASS, "", session.MEANT)
        says(NOT_PROVED, "no line of lookup in the app's log")
        says(FAIL, "lookup asked heron.example", session.MEANT, "heron.example")
        says(FAIL, f"lookup asked {HOSTS['sites']}", session.MEANT, HOSTS["sites"])
        self.says(NOT_PROVED, "ASK b.example of lookup never arrived at the dns", "lookup", "lookup", lines=[line("lookup", "a.example")], requests=[],
                  piece=Piece(hosts=("a.example", "b.example"), needs=(("lookup", "dns", "ASK", "b.example"),)))
        self.says(FAIL, "lookup was seen while its part waits", on="favicon", lines=[ICON_LINE, line("lookup", session.MEANT)], piece=SITE._replace(hosts=(session.MEANT,)))

    def test_who_carries_what_it_may_not(self):
        self.says(FAIL, "the log's line of favicon carried a cookie", lines=[line("favicon", HOSTS["sites"], cookie="yes")])
        self.says(FAIL, "GET /icon.png at the sites carried a cookie", requests=[ICON_SEEN, seen("/icon.png", cookie=True)])
        self.says(FAIL, "carried an account", lines=[line("favicon", HOSTS["sites"], authorization="yes")])
        self.says(FAIL, "carried Plain-Client", requests=[seen("/icon.png", plain=True)])
        self.says(PASS, "", name="webContent", on="webContent", piece=session.SAVED, lines=[line("webContent", HOSTS["sites"], cookie="yes")], requests=[seen("/file.bin", cookie=True)])

    def test_plains_server_tells_its_clients_by_the_route(self):
        full = words("full")
        def own(client, **has): return line(client, HOSTS["server"], **has)
        self.says(PASS, "", "api", "api", full, SIGN_IN, [own("api", authorization="yes", plain="yes")],
                  requests=[seen("/v1/auth/dev", "server", plain=True, method="POST"), seen("/v1/account", "server", authorization=True, plain=True)])
        self.says(PASS, "", "transfer", "transfer", full, STORED, [own("transfer")], requests=[seen(f"/{BUCKET}/fixture/file", "server", method=method) for method in ("PUT", "GET", "GET")])
        self.says(FAIL, "carried an account, which transfer never may", "transfer", "transfer", full, Piece(), [own("transfer")], requests=[seen(f"/{BUCKET}/a", "server", authorization=True)])
        self.says(FAIL, "carried an account, which commentsRead never may", "commentsRead", "commentsRead", full, Piece(), [own("commentsRead", plain="yes")],
                  requests=[seen("/v1/comments/read", "server", authorization=True, plain=True)])
        self.says(FAIL, "this part may not call /v1/bundles", "api", "api", full, Piece(never=("/v1/bundles",)), [own("api")], requests=[seen("/v1/bundles", "server")])
        self.says(FAIL, "the app's log has no line of it", requests=[ICON_SEEN, seen("/v1/account", "server")])

    def test_a_connection_that_nobody_may_make(self):
        self.says(FAIL, "1 connection(s) to the address where nobody may connect", connections={"sites": 1, "trap": 1})

    def test_a_host_of_no_row(self):
        self.says(FAIL, "favicon asked tracker.example", lines=[ICON_LINE, line("favicon", "tracker.example")])
        self.says(FAIL, f"favicon asked {HOSTS['server']}", lines=[ICON_LINE, line("favicon", HOSTS["server"])])
        self.says(PASS, "", piece=SITE._replace(hosts=("icons.plain.test",)), lines=[line("favicon", "icons.plain.test")])

    def test_a_silent_control_proves_nothing(self):
        self.says(NOT_PROVED, "no line of favicon", lines=[], requests=[])
        self.says(NOT_PROVED, "no line of favicon", on="favicon webContent", lines=[line("webContent", HOSTS["sites"])], requests=[])
        self.says(NOT_PROVED, "GET /icon.png of favicon never arrived at the sites", requests=[])
        self.says(NOT_PROVED, "no line of favicon", lines=[line("favicon", HOSTS["sites"], "refused")], requests=[])

    def test_each_request_of_a_piece_has_to_arrive(self):
        full, own = words("full"), line("api", HOSTS["server"], plain="yes")
        account = seen("/v1/account", "server", plain=True)
        self.says(NOT_PROVED, "POST /v1/auth/dev of api never arrived at the server", "api", "api", full, SIGN_IN, [own], requests=[account])
        self.says(NOT_PROVED, "POST /v1/auth/dev of api", "api", "api", full, SIGN_IN, [own], requests=[account, seen("/v1/auth/dev", "server", plain=True)])
        self.says(NOT_PROVED, f"GET /{BUCKET}/fixture/file of transfer", "transfer", "transfer", full, STORED, [line("transfer", HOSTS["server"])],
                  requests=[seen(f"/{BUCKET}/fixture/file", "server", method="PUT")])
        self.says(PASS, "", "transfer", "transfer", full, Piece(needs=(("transfer", "server", "PUT", f"/{BUCKET}/pending/*"),)), [line("transfer", HOSTS["server"])],
                  requests=[seen(f"/{BUCKET}/pending/7f", "server", method="PUT")])
        self.says(NOT_PROVED, "does not say what favicon has to ask", piece=SITE._replace(needs=()))

    def test_a_method_that_nobody_knows(self):
        self.says(FAIL, "PATCH /v1/bundles at the server: no method", "api", "api", words("full"), SIGN_IN, [line("api", HOSTS["server"])],
                  requests=[seen("/v1/auth/dev", "server", method="POST"), seen("/v1/account", "server"), seen("/v1/bundles", "server", method="PATCH")])

    def test_only_a_whole_log_is_a_record(self):
        """An app that asked nothing and one that recorded nothing send the same silence."""
        def start(lines, build=words("browser")): return judge(None, PARTS, build, Piece(), "run", lines, {}, [], HOSTS)
        good = whole([])
        self.assertEqual((PASS, []), start(good))
        for why, lines in [
            ("does not begin with this run", []), ("does not begin", good[1:]), ("does not begin", whole([], part="other")), ("has no end", good[:1]),
            ("has no end", [good[0], "part=other end lines=0"]), ("has no end", [*good, ICON_LINE]), ("the app wrote 1 lines, and 0 came", [good[0], "part=run end lines=1"]),
        ]:
            verdict, reasons = start(lines)
            self.assertEqual((FAIL, 1), (verdict, len(reasons)), lines)
            self.assertIn(why, reasons[0])

    def test_the_app_is_the_one_that_was_asked_for(self):
        def start(build, **has): return judge(None, PARTS, build, Piece(), "run", whole([], **has), {}, [], HOSTS)
        self.assertEqual((FAIL, ["this app is traffic for all, full, and the session was asked for traffic for all"]), start(words("browser"), edition="full"))
        for has in ({"plain.mlkit": True}, {"plain.cast": True}, {"plain.referrerSpike": True}, {"type": "benchmark"}):
            self.assertEqual(FAIL, start(words("browser"), **has)[0], has)
        self.assertEqual((PASS, []), start(words("full", mlkit=True, cast=True), **{"edition": "full", "plain.mlkit": True, "plain.cast": True}))

    def test_each_request_is_judged_by_the_rules_of_its_own_client(self):
        """What the first run on a phone sent: a file of webContent, with the cookie that it may carry, while favicon's part was played."""
        file_line, file_seen = line("webContent", HOSTS["sites"], cookie="yes"), seen("/file.bin", cookie=True)
        def reasons(on, lines, requests): return judge("favicon", session.with_on(PARTS, on), words("browser"), SITE, "run", whole(lines), {"sites": len(requests)}, requests, HOSTS)
        self.assertEqual((NOT_PROVED, ["no line of favicon in the app's log: the part did not happen"]), reasons("favicon webContent", [file_line], [file_seen]))
        verdict, why = reasons("favicon", [ICON_LINE, file_line], [ICON_SEEN, file_seen])
        self.assertEqual((FAIL, 1), (verdict, len(why)), why)
        self.assertIn("webContent was seen while its part waits for step 7.19", why[0])
        self.assertEqual((PASS, []), reasons("favicon webContent", [ICON_LINE, file_line], [ICON_SEEN, file_seen]))
        # The icon's address stays favicon's, whoever else may carry a cookie; and a client that the log does not know of is a fault.
        self.assertEqual((FAIL, ["GET /icon.png at the sites carried a cookie, which favicon never may"]),
                         reasons("favicon webContent", [ICON_LINE, file_line], [ICON_SEEN, file_seen, seen("/icon.png", cookie=True)]))
        self.assertEqual((FAIL, ["a request of webContent reached the server, and the app's log has no line of it"]), reasons("favicon webContent", [ICON_LINE], [ICON_SEEN, file_seen]))

    def test_a_pages_file_is_asked_for_as_its_page_would(self):
        """Each request of the piece once, with the page's own cookies, name and user agent, and nothing beside it. What is expected stands here in words of its own."""
        given = ("/saved.bin", "/moved.bin", "/again.bin", "/cut.bin", "/away.bin")
        wanted = ("/saved.bin", "/moved-to.bin", "/again.bin", "/again-to.bin", "/cut.bin", "/away.bin")
        for private, page, cookie in ((False, "/downloads", "regular"), (True, "/private", "private")):
            (piece, _), host = session.PIECES["webContent"][private], "private" if private else HOSTS["sites"]
            self.assertEqual(private, piece.private)
            self.assertEqual({("engine", "sites", "GET", path) for path in given} | {("webContent", "sites", "GET", path) for path in wanted}, set(piece.needs))
            def plain(path, **has): return seen(path, cookie=True)._replace(**{"cookies": (cookie,), "referrer": page, **has})
            # The tab beside it has an agent of its own.
            engine = [plain("/private" if page == "/downloads" else "/downloads", engine=True, agent="Other"), *(plain(path, engine=True) for path in (page, *given))]
            files = [plain(path, referrer="/" if path == "/moved-to.bin" else page) for path in wanted]
            asked = [line("webContent", host, cookie="yes")] * len(files)
            away = [line("webContent", "private" if private else "localhost:3", "refused")]
            def says(verdict, why, requests, lines=asked + away, **more): self.says(verdict, why, "webContent", "webContent", piece=piece, lines=lines, requests=requests, **more)
            def first(**has): return engine + [files[0]._replace(**has), *files[1:]]
            says(PASS, "", engine + files)
            says(FAIL, "asked for GET /saved.bin at the sites, which the page did not, or once more", engine + files + files[:1], asked + asked[:1] + away)
            says(FAIL, "asked for HEAD /saved.bin at the sites", engine + files + [files[0]._replace(method="HEAD")], asked + asked[:1] + away)
            # An address that no page offered, and one that the engine alone was given: nobody but this client says nothing of an engine.
            for path in ("/other", "/moved.bin", "/downloads"):
                says(FAIL, f"webContent asked for GET {path} at the sites, which the page did not", engine + files + [plain(path)], asked + asked[:1] + away)
                says(FAIL, f"the app's log has {len(files)} requests of webContent, and {len(files) + 1} came", engine + files + [plain(path)])
            says(FAIL, f"GET /saved.bin of webContent carried the cookies none, and its page has {cookie}", first(cookies=()))
            says(FAIL, "carried the cookies private, regular", first(cookies=("private", "regular")))
            says(FAIL, "GET /saved.bin of webContent named another user agent than its page", first(agent="okhttp"))
            says(FAIL, "GET /saved.bin of webContent named another user agent than its page", first(agent="Other"))
            for named in (None, "/", "/other", "http://localhost:3" + page):
                says(FAIL, f"GET /saved.bin of webContent named the page {named}, where it names {page}", first(referrer=named))
            says(FAIL, f"GET /moved-to.bin of webContent named the page {page}, where it names /", engine + [files[0], files[1]._replace(referrer=page), *files[2:]])
            says(FAIL, f"the app's log has {len(files) - 1} requests of webContent, and {len(files)} came", engine + files, asked[1:] + away)
            says(FAIL, f"the app's log has {len(files) + 1} requests of webContent, and {len(files)} came", engine + files, asked + asked[:1] + away)
            says(FAIL, "the app's log is wrong about the cookies of webContent", engine + files, asked[1:] + [line("webContent", host)] + away)
            says(FAIL, "webContent was kept from 0 addresses, and the page leads to 1", engine + files, asked)
            says(FAIL, "webContent was kept from 2 addresses, and the page leads to 1", engine + files, asked + away * 2)
            says(FAIL, "nobody may connect", engine + files, connections={"trap": 1})
            # What the engine was given is no request of Plain's, and the other way round.
            says(NOT_PROVED, "GET /saved.bin of engine never arrived", [one for one in engine if one.path != "/saved.bin"] + files)
            says(NOT_PROVED, "GET /saved.bin of webContent never arrived", engine + files[1:], asked[1:] + away)

    def test_a_part_that_is_on_is_played_for_each_of_its_callers(self):
        lines = (one.split("\t") for one in (ROOT / "docs/data-safety/native-calls.txt").read_text().splitlines() if one and not one.startswith("#"))
        callers = {}
        for _, caller, _, part, *_ in lines:
            if PARTS[part].state == "on":
                callers.setdefault(part, set()).add(caller.rsplit(".", 1)[1])
        self.assertEqual(callers, session.PLAYED)
        for part in callers:
            self.assertTrue(session.PIECES[part], part)

    def test_who_waits_is_silent(self):
        self.says(FAIL, "webContent was seen while its part waits for step 7.19", lines=[ICON_LINE, line("webContent", HOSTS["sites"])])
        self.says(FAIL, "favicon was seen while its part waits", name=None, on="", piece=Piece())
        self.says(PASS, "", name=None, on="", piece=Piece(), lines=[], requests=[])
        # One of the two parts of a client is on: the client may be seen.
        self.says(PASS, "", on="favicon")

    def test_a_row_that_the_build_does_not_declare(self):
        self.says(FAIL, "api asked, and this build declares no row for it (docs/plan/06, 5.3.2, row 5)", on="favicon api", lines=[ICON_LINE, line("api", HOSTS["server"])])
        self.says(FAIL, "stranger asked, and this build declares no row", lines=[ICON_LINE, line("stranger", HOSTS["sites"])])

    def test_private_and_broken_lines(self):
        self.says(FAIL, "this part has none", lines=[ICON_LINE, line("favicon", "private")])
        self.says(PASS, "", piece=SITE._replace(private=True), lines=[line("favicon", "private")])
        self.says(FAIL, "favicon asked for a regular tab, and this part plays a private one", piece=SITE._replace(private=True))
        self.says(FAIL, "a line of another part: other", lines=[ICON_LINE, line("favicon", HOSTS["sites"], part="other")])
        self.says(FAIL, "nobody can read", lines=[ICON_LINE, "part=run client=favicon"])


class Front(unittest.TestCase):
    def setUp(self):
        self.servers = Servers()
        self.addCleanup(self.servers.end)

    def ask(self, listener, method, path, body=None, **headers):
        connection = http.client.HTTPConnection("127.0.0.1", self.servers.port(listener), timeout=10)
        self.addCleanup(connection.close)
        connection.request(method, path, body, {name.replace("_", "-"): value for name, value in headers.items()})
        answer = connection.getresponse()
        return answer.status, answer.read()

    def test_sites_are_served_and_counted(self):
        self.assertEqual((200, ICON), self.ask("sites", "GET", "/icon.png?secret=1", Cookie="a=b"))
        self.assertEqual((200, FILE), self.ask("sites", "GET", "/file.bin", User_Agent="Plain"))
        self.assertEqual(404, self.ask("sites", "GET", "/other")[0])
        connections, requests = self.servers.counts.taken()
        self.assertEqual({"sites": 3}, connections)
        self.assertEqual(Seen("sites", "GET", "/icon.png", True, False, False, "", False, ("a",)), requests[0])
        self.assertNotIn("secret", repr(requests))
        self.servers.counts.reset()
        self.assertEqual(({}, []), self.servers.counts.taken())

    def test_a_file_is_given_to_the_engine_and_plain_is_led_on(self):
        """And cut off, and sent where nobody may go."""
        engine = {"Sec_Fetch_Mode": "navigate"}
        def onward(path, **headers):
            one = http.client.HTTPConnection("127.0.0.1", self.servers.port("sites"), timeout=10)
            self.addCleanup(one.close)
            one.request("GET", path, headers={name.replace("_", "-"): value for name, value in headers.items()})
            answer = one.getresponse()
            return answer.status, answer.getheader("Location") or answer.getheader("Set-Cookie")
        for path in ("/saved.bin", "/again.bin", "/cut.bin", "/away.bin"):
            self.assertEqual((200, FILE), self.ask("sites", "GET", path, **engine), path)
        self.assertEqual((302, "/moved-to.bin"), onward("/moved.bin", **engine))
        self.assertEqual((302, "/moved-to.bin"), onward("/moved.bin"))
        self.assertEqual((302, "/again-to.bin"), onward("/again.bin"))
        self.assertEqual((302, f"http://localhost:{self.servers.port('trap')}/"), onward("/away.bin"))
        self.assertRaises(http.client.IncompleteRead, self.ask, "sites", "GET", "/cut.bin")
        self.assertEqual([True] * 5 + [False] * 4, [one.engine for one in self.servers.counts.taken()[1]])
        self.servers.counts.reset()
        for path in ("/downloads", "/private"):
            self.assertIn(b"/saved.bin", self.ask("sites", "GET", path, Cookie="b=secret; a=c", **engine)[1])
        self.assertEqual([("a", "b")] * 2, [one.cookies for one in self.servers.counts.taken()[1]])
        self.assertEqual([(200, "regular=1; Path=/"), (200, "private=1; Path=/")], [onward(path, **engine) for path in ("/downloads", "/private")])
        self.assertNotIn("secret", repr(self.servers.counts.taken()))

    def test_the_page_that_a_request_names(self):
        here = f"127.0.0.1:{self.servers.port('sites')}"
        for said in (f"http://{here}/downloads?secret=1", f"http://localhost:{self.servers.port('sites')}/downloads?secret=1", f"http://{here}/", None):
            self.ask("sites", "GET", "/saved.bin", **({"Referer": said} if said else {}))
        self.assertEqual(["/downloads", f"http://localhost:{self.servers.port('sites')}/downloads", "/", None], [one.referrer for one in self.servers.counts.taken()[1]])

    def test_a_connection_counts_before_it_says_a_word(self):
        with socket.create_connection(("127.0.0.1", self.servers.port("trap"))) as one:
            one.sendall(b"\r\n")
            one.settimeout(0.2)
            for _ in range(50):
                if self.servers.counts.taken()[0]:
                    break
                try:
                    one.recv(1)
                except socket.timeout:
                    pass
        self.assertEqual({"trap": 1}, self.servers.counts.taken()[0])

    def test_a_request_counts_whatever_its_method(self):
        for listener in ("server", "sites", "trap"):
            self.servers.counts.reset()
            self.assertEqual(501, self.ask(listener, "PATCH", "/v1/bundles?a=b", b"{}", Cookie="a=b")[0])
            self.assertEqual([Seen(listener, "PATCH", "/v1/bundles", True, False, False, "", False, ("a",))], self.servers.counts.taken()[1])
            with socket.create_connection(("127.0.0.1", self.servers.port(listener)), timeout=10) as one:
                one.sendall(b"\x16\x03\x01 what is this \r\n\r\n")
                self.assertTrue(one.recv(100))
            self.assertEqual("?", self.servers.counts.taken()[1][-1].method)

    def test_a_file_goes_to_the_store_and_back(self):
        path, right = f"/{BUCKET}/pending/a", base64.b64encode(hashlib.sha256(FILE).digest()).decode()
        self.assertEqual(403, self.ask("server", "PUT", path, FILE)[0])
        self.assertEqual(400, self.ask("server", "PUT", path + "?X-Amz-Signature=x", FILE, x_amz_checksum_sha256="x")[0])
        self.assertEqual(200, self.ask("server", "PUT", path + "?X-Amz-Signature=x", FILE, x_amz_checksum_sha256=right)[0])
        self.assertEqual((200, FILE), self.ask("server", "GET", path + "?X-Amz-Signature=x"))
        self.assertEqual(404, self.ask("server", "GET", path + "b?X-Amz-Signature=x")[0])
        # The server's own look at its store is no traffic of the app's; an account that comes along is.
        self.servers.counts.reset()
        self.ask("server", "HEAD", path, Authorization="AWS4-HMAC-SHA256 Credential=x")
        self.ask("server", "GET", path + "?X-Amz-Signature=x", Authorization="Bearer x")
        self.assertEqual([("GET", True)], [(one.method, one.authorization) for one in self.servers.counts.taken()[1]])

    def test_v1_goes_on_to_the_server_behind(self):
        self.assertEqual(503, self.ask("server", "GET", "/v1/account")[0])
        behind = Servers()
        self.addCleanup(behind.end)
        self.servers.pass_on_to(behind.port("sites"))
        self.servers.counts.reset()
        self.assertEqual(404, self.ask("server", "POST", "/v1/account?x=1", b"{}", Authorization="Bearer x", Plain_Client="android/1/1")[0])
        self.assertEqual([Seen("server", "POST", "/v1/account", False, True, True, "")], self.servers.counts.taken()[1])
        self.assertEqual([Seen("sites", "POST", "/v1/account", False, True, True, "")], behind.counts.taken()[1])
        self.assertEqual(404, self.ask("server", "GET", "/elsewhere")[0])


class Phone(unittest.TestCase):
    def adb(self, answer):
        """A phone whose adb does [answer] for `reverse tcp:...`, and the lines it was given."""
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        adb, said = Path(folder.name, "platform-tools/adb"), Path(folder.name, "said")
        adb.parent.mkdir()
        adb.write_text(f'#!/bin/sh\necho "$*" >> "{said}"\ncase "$*" in "reverse tcp:"*) {answer};; esac\n')
        adb.chmod(0o755)
        with unittest.mock.patch.dict(os.environ, ANDROID_HOME=folder.name, ANDROID_SERIAL="none"):
            return session.Phone(session.APP), lambda: said.read_text().splitlines()

    def test_a_port_that_the_phone_has_in_use(self):
        taken = "echo \"cannot bind listener: Address already in use\" >&2; exit 1"
        # The second port of the first try is taken: all three are new then, and the first one is given back.
        phone, said = self.adb(f'[ $(grep -c "reverse tcp:" "$(dirname "$0")/../said") = 2 ] && {{ {taken}; }}; true')
        servers = phone.connect()
        self.addCleanup(servers.end)
        self.assertEqual([servers.port(name) for name in servers.all], phone.ports)
        first = said()[0].split()[-1]
        self.assertEqual([f"reverse --remove {first}"], [line for line in said() if "--remove" in line])
        self.assertEqual(5, sum("reverse tcp:" in line for line in said()))
        # It gives up, and another trouble is no reason to try again.
        for answer, tries in ((taken, 3), ("echo offline >&2; exit 1", 1)):
            phone, said = self.adb(answer)
            self.assertRaises(session.Stopped, phone.connect)
            self.assertEqual(tries, len(said()))

    def test_a_web_view_below_the_floor_is_refused_before_anything_is_installed(self):
        with tempfile.TemporaryDirectory() as folder:
            adb, said, apk = Path(folder, "platform-tools/adb"), Path(folder, "said"), Path(folder, "app.apk")
            adb.parent.mkdir()
            apk.touch()
            adb.write_text(f'#!/bin/sh\necho "$*" >> "{said}"\necho "Current WebView package (name, version): (a, 124.0.1)"\n')
            adb.chmod(0o755)
            done = subprocess.run([sys.executable, "-B", str(ROOT / "scripts/traffic-session.py"), str(apk), "--edition", "browser"],
                                  env={**os.environ, "ANDROID_HOME": folder, "ANDROID_SERIAL": "none"}, capture_output=True, text=True)
            self.assertEqual((2, "shell dumpsys webviewupdate\n"), (done.returncode, said.read_text()))
            self.assertIn("the device has WebView 124.0.1, and Plain opens a page from 147 on", done.stderr)

    def test_a_session_that_is_ended_takes_its_app_away(self):
        with tempfile.TemporaryDirectory() as folder:
            adb, said, apk = Path(folder, "platform-tools/adb"), Path(folder, "said"), Path(folder, "app.apk")
            adb.parent.mkdir()
            apk.touch()
            adb.write_text(f'#!/bin/sh\necho "$*" >> "{said}"\ncase "$*" in *"am start"*) echo "Status: ok";; *webviewupdate*) echo "Current WebView package (name, version): (a, 159.0.1)";; esac\n')
            adb.chmod(0o755)
            session = subprocess.Popen([sys.executable, "-B", str(ROOT / "scripts/traffic-session.py"), str(apk), "--edition", "browser"],
                                       env={**os.environ, "ANDROID_HOME": folder, "ANDROID_SERIAL": "none"}, stderr=subprocess.PIPE, text=True)
            end = time.monotonic() + 20
            while time.monotonic() < end and not (said.exists() and "am start" in said.read_text()):
                time.sleep(0.05)
            session.terminate()
            self.assertIn("ended from outside", session.communicate(timeout=20)[1])
            self.assertEqual(session.returncode, 2)
            words = said.read_text()
            self.assertIn("uninstall com.plainbrowser.app.dev\n", words)
            self.assertEqual(words.count("reverse --remove"), words.count("reverse tcp:"))


if __name__ == "__main__":
    unittest.main()
