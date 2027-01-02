#!/usr/bin/env python3
"""The session half of nativeTrafficCheck (docs/plan/01, 2.4): plays each part that is `on` in gradle/native-traffic.tsv on a `traffic` build and judges it.

  scripts/traffic-session.py <apk> --edition browser|full [--mlkit] [--cast] [--spike] [--record <file>]
  scripts/traffic-session.py <apk> --fixture      proves the session itself, on a build made with -Pplain.trafficFixture=true
  scripts/traffic-session.py --double             proves the stand-in for Plain's server alone, without a phone

ANDROID_SERIAL names the phone or emulator. The app is installed at the start and removed at the end; an app of that name that is there already stops
the session. It talks to this computer alone, over `adb reverse`, but for two names that the phone's DNS is asked for (`mistype`). A part of Plain's own server needs the pinned server in .ios-ref/
(scripts/contract-sync.sh), Go and Postgres. Exit 0: every part passed. 1: a part failed, or is not proved. 2: the session could not run.
"""
import argparse
import base64
import hashlib
import http.client
import json
import os
import re
import select
import shlex
import shutil
import signal
import socket
import subprocess
import sys
import tempfile
import time
from collections import namedtuple
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "scripts/lib"))
from phone_windows import input_line  # noqa: E402
from traffic_front import BUCKET, DOWNLOADS, FILE, Servers  # noqa: E402
import web_floor  # noqa: E402
from traffic_judge import FAIL, NOT_PROVED, OWN_SERVER, PASS, TABLE, Exact, Piece, judge, read_table, told, words  # noqa: E402

ENTRY, EXTRA = "com.plainbrowser.app.TestEntry", "plain.args"
APP, FIXTURE_APP = "com.plainbrowser.app.dev", "com.plainbrowser.app.dev.traffic"
END, TAB = "com.plainbrowser.app.NET_LOG_END", "com.plainbrowser.app.NET_LOG_TAB"
WAIT_S, END_S, AGAIN_S = 30, 5, 15


class Stopped(Exception):
    """The session cannot run; nothing is proved either way."""


# The piece of each part that is on: what it asks beside its own server, and what makes it happen on the phone, a function of (phone, servers).
# The step that turns a part on in gradle/native-traffic.tsv writes its piece here.

def open_page(phone, servers):
    """Types the page's address and presses Return, as somebody with a keyboard does."""
    phone.tap_field()
    phone.input("text", servers.address("sites") + "/page")
    phone.input("keyevent", "KEYCODE_ENTER")
    end = time.monotonic() + WAIT_S
    while time.monotonic() < end and not any(seen.path == "/page" for seen in servers.counts.taken()[1]):
        time.sleep(0.2)
    time.sleep(2)    # what the page brings along, and what nobody may ask because of it


PAGE = Piece(asks=(("engine", "sites", "/page"),), needs=(("engine", "sites", "GET", "/page"),))

# Names that nobody has: the engine finds no such site, and Plain asks for the one that was meant. Those two questions go to the phone's own DNS, which
# no session can stand in for, and nothing else leaves this computer.
TYPED, MEANT = "plain-traffic-session-heron-curlew.co", "plain-traffic-session-heron-curlew.com"


def mistype(phone, servers):
    """Types an address that is not there, and waits until Plain has asked for the one that was meant."""
    phone.tap_field()
    phone.input("text", TYPED)
    phone.input("keyevent", "KEYCODE_ENTER")
    end = time.monotonic() + WAIT_S
    while time.monotonic() < end and not any(" client=lookup " in line for line in phone.log("PlainNet")):
        time.sleep(0.5)
    time.sleep(2)    # what Plain may do with the answer


LOOKUP = Piece(hosts=(MEANT,), needs=(("lookup", "dns", "ASK", MEANT),))


# What a page calls a file, the engine is given first and hands back; then Plain asks for it. Nothing brings the rest of a file that was cut: a person who wants it
# asks again. The last one leads Plain to another name inside this computer, where nobody may connect.
WANTS = {"/moved.bin": ("/moved-to.bin",), "/again.bin": ("/again.bin", "/again-to.bin")}


def files(page):
    cookie, paths = DOWNLOADS[page]
    wants = [want for path in paths for want in WANTS.get(path, (path,))]
    return Piece(asks=tuple(("webContent", "sites", path) for path in wants), private=cookie == "private", exact=Exact(page, (cookie,), paths.count("/away.bin"), ("/moved-to.bin",)),
                 needs=tuple(("engine", "sites", "GET", path) for path in paths) + tuple(("webContent", "sites", "GET", path) for path in wants))


def follow(page):
    """Opens a regular and a private tab, so that each could have the other's cookies, [page] as the last, and touches it once for each of its files."""
    def act(phone, servers):
        def came(path, engine, times=1):
            end = time.monotonic() + WAIT_S
            while time.monotonic() < end and sum((seen.path, seen.engine) == (path, engine) for seen in servers.counts.taken()[1]) < times:
                time.sleep(0.2)
            time.sleep(2)    # what Plain may do with what came
        site = servers.address("sites")
        phone.tap_field()
        phone.input("text", site + "/downloads")
        phone.input("keyevent", "KEYCODE_ENTER")
        came("/downloads", True)
        phone.open_tab(site + "/private", private=True)
        came("/private", True)
        if page == "/downloads":
            phone.open_tab(site + page, private=False)
            came(page, True, times=2)
        for path in DOWNLOADS[page][1]:
            phone.tap_page()
            came(WANTS.get(path, (path,))[-1], False)
        time.sleep(AGAIN_S)  # a file that was cut: nobody asks for it again
    return act


# The plays of each part, each in a start of its own.
PIECES = {"page": [(PAGE, open_page)], "lookup": [(LOOKUP, mistype)],
          "webContent": [(files(page), follow(page)) for page in DOWNLOADS]}
# Whose calls those plays are (docs/data-safety/native-calls.txt). Another caller of a part that is on needs a play of its own, and then stands here.
PLAYED = {"page": {"WebViewPage", "WebViewAuxiliary"}, "lookup": {"AppServicesKt"}, "webContent": {"WebDownloads"}}


class Phone:
    def __init__(self, app):
        self.app = app
        home = os.environ.get("ANDROID_HOME")
        self.adb = f"{home}/platform-tools/adb" if home else shutil.which("adb")
        if not self.adb or not os.environ.get("ANDROID_SERIAL"):
            raise Stopped("set ANDROID_HOME and ANDROID_SERIAL")
        self.installed, self.ports = False, []

    def run(self, *arguments, limit=60):
        done = subprocess.run([self.adb, *arguments], capture_output=True, text=True, timeout=limit)
        if done.returncode:
            raise Stopped(f"adb {arguments[0]}: {(done.stderr or done.stdout).strip()[:300]}")
        return done.stdout

    def shell(self, *arguments):
        return self.run("shell", " ".join(shlex.quote(word) for word in arguments))

    def input(self, *words):
        """A touch, a text or a key, for the app and for nothing else (scripts/lib/phone-state.zsh)."""
        return self.run("shell", input_line(self.app, words))

    def connect(self):
        """The servers, on ports that are free here and on the phone: the same number on both sides, because the store's addresses name it."""
        for tries_left in (2, 1, 0):
            servers = Servers()
            try:
                for name in servers.all:
                    self.run("reverse", f"tcp:{servers.port(name)}", f"tcp:{servers.port(name)}")
                    self.ports.append(servers.port(name))
                return servers
            except BaseException as error:
                servers.end()
                if not tries_left or not isinstance(error, Stopped) or "Address already in use" not in str(error):
                    raise
                self.disconnect()

    def disconnect(self):
        while self.ports:
            self.undo("reverse", "--remove", f"tcp:{self.ports.pop()}")

    def undo(self, *arguments):
        try:
            self.run(*arguments)
        except (Stopped, subprocess.TimeoutExpired) as error:
            print(f"traffic-session: left behind: {error}", file=sys.stderr)

    def can_open_pages(self):
        why = web_floor.reason(self.shell("dumpsys", "webviewupdate"))
        if why:
            raise Stopped(why)

    def begin(self, apk):
        if f"package:{self.app}\n" in self.shell("pm", "list", "packages", self.app).replace("\r", ""):
            raise Stopped(f"{self.app} is on this phone already. The session installs and removes its own; take that one away first")
        self.installed = True
        self.run("install", str(apk), limit=180)

    def end(self):
        self.disconnect()
        if self.installed:
            self.undo("uninstall", self.app)

    def start(self, *arguments):
        """A fresh process through the tests' door. From here on [log] reads."""
        self.shell("am", "force-stop", self.app)
        self.since = self.shell("date", "+%s.%N").strip()[:14]
        said = self.shell("am", "start", "-W", "-n", f"{self.app}/{ENTRY}", "--es", EXTRA, json.dumps(["-PlainInMemoryStore", *arguments]))
        if "Error" in said or "Status: ok" not in said:
            raise Stopped(f"the app did not start: {said.strip()[:300]}")

    def screen(self):
        """What stands on the screen, for a screen reader. By way of a file: without a terminal some phones write nothing to /dev/tty."""
        file = "/data/local/tmp/plain-screen.xml"
        return self.run("shell", f"uiautomator dump {file} >/dev/null 2>&1; cat {file}; rm -f {file}")

    def tap_field(self):
        """The one field for an address that a window shows."""
        end = time.monotonic() + WAIT_S
        while time.monotonic() < end:
            for node in re.findall(r"<node [^>]*>", self.screen()):
                at = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
                if at and f'package="{self.app}"' in node and 'class="android.widget.EditText"' in node:
                    left, top, right, bottom = map(int, at.groups())
                    self.input("tap", str((left + right) // 2), str((top + bottom) // 2))
                    return
            time.sleep(0.5)
        raise Stopped(f"no field for an address on the screen in {WAIT_S} s")

    def open_tab(self, address, private):
        """By the traffic build's own word for it: the browser has no control for the first private tab yet."""
        self.shell("am", "broadcast", "-a", TAB, "-p", self.app, "--es", "address", address, "--ez", "private", "true" if private else "false")

    def tap_page(self):
        """The middle of the window, which is the page's."""
        width, height = map(int, re.findall(r"(\d+)x(\d+)", self.shell("wm", "size"))[-1])
        self.input("tap", str(width // 2), str(height // 2))

    def log(self, tag):
        return [line for line in self.run("logcat", "-d", "-v", "raw", "-T", self.since, "-s", f"{tag}:I").replace("\r", "").splitlines() if line and not line.startswith("--------- ")]

    def ended(self):
        """The whole of the app's network log: it writes its last line when it is asked to."""
        self.shell("am", "broadcast", "-a", END, "-p", self.app)
        end = time.monotonic() + END_S
        while True:
            lines = self.log("PlainNet")
            if any(" end lines=" in line for line in lines) or time.monotonic() > end:
                return lines
            time.sleep(0.2)


class Double:
    """The pinned Go server with a database of its own, behind the front (iOS's server/scripts/with-local-server.sh)."""

    @staticmethod
    def folder():
        pin = re.search(r"^ios ([0-9a-f]{40})$", (ROOT / "contract.lock").read_text(), re.M).group(1)
        server = ROOT / ".ios-ref" / pin / "server"
        if not server.is_dir():
            raise Stopped(f"the pinned server is not in .ios-ref/{pin[:9]}: run scripts/contract-sync.sh first")
        return server

    def __init__(self, servers):
        script = self.folder() / "scripts/with-local-server.sh"
        with socket.socket() as free:
            free.bind(("127.0.0.1", 0))
            port = free.getsockname()[1]
        # It lives as long as its input is open, so it ends with this process, however that ends.
        self.process = subprocess.Popen(
            ["sh", str(script), "sh", "-c", 'echo "READY $PLAIN_DEV_AUTH_SECRET"; exec cat >/dev/null'],
            env={**os.environ, **servers.bucket(), "APORT": str(port)}, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True,
        )
        ready = select.select([self.process.stdout], [], [], 180)[0]
        line = self.process.stdout.readline() if ready else ""
        if not line.startswith("READY "):
            self.end()
            raise Stopped("the pinned server did not start: " + self.process.stderr.read().strip()[-400:])
        self.secret = line.split()[1]
        servers.pass_on_to(port)

    def end(self):
        self.process.stdin.close()
        try:
            self.process.wait(30)
        except subprocess.TimeoutExpired:
            self.process.terminate()


def play(phone, servers, name, parts, build, piece, act, run, app=None, broken=""):
    """One start of the app for one part, so that its log and the servers' counts belong to it alone."""
    servers.counts.reset()
    phone.start(*([] if broken == "deaf" else ["-PlainNetLog", run]), "-PlainTestServer", servers.address("server"))
    act(phone, servers)
    if broken == "gone":
        phone.shell("am", "force-stop", phone.app)
    lines = phone.ended()
    connections, requests = servers.counts.taken()
    verdict, why = judge(name, parts, build, piece, run, lines, connections, requests, {"server": servers.host("server"), "sites": servers.host("sites")}, app)
    return {"part": run, "verdict": verdict, "why": why, "lines": len(lines), "requests": len(requests),
            "came": [f"{'engine' if seen.engine else 'other'} {seen.method} {seen.listener} {seen.path} [{' '.join(seen.cookies)}] from {seen.referrer} by {seen.agent[:160]}" for seen in requests], "app": (told(lines) or (run, None))[1]}


def session(phone, servers, parts, build):
    """Every part of [build] that is on, and one start that plays none: what waits must stay silent there too."""
    results = [play(phone, servers, None, parts, build, Piece(), lambda *_: time.sleep(5), "start")]
    for part in parts.values():
        if part.builds & build and part.state == "on":
            for number, (piece, act) in enumerate(PIECES[part.name], 1):
                results.append(play(phone, servers, part.name, parts, build, piece, act, part.name + (f".{number}" if number > 1 else "")))
    return results


# The proof of the session itself: one caller each, in app/src/trafficFixture.

class Fixture:
    def __init__(self, servers, secret):
        self.key = f"{servers.address('server')}/{BUCKET}/fixture/file"
        self.more = {"site": servers.address("sites"), "trap": str(servers.port("trap")), "secret": secret}

    def signed(self, method):
        """An address as the pinned server signs one. The front looks for a signature and does not check it; store_test.go plays real ones."""
        now = datetime.now(timezone.utc)
        return f"{self.key}?X-Amz-Date={now:%Y%m%dT%H%M%SZ}&X-Amz-Expires=300&X-Amz-SignedHeaders=host&X-Amz-Signature={hashlib.sha256(method.encode()).hexdigest()}"

    def deeds(self, text):
        def act(phone, _):
            extras = {"do": text, "put": self.signed("PUT"), "get": self.signed("GET"), "sum": base64.b64encode(hashlib.sha256(FILE).digest()).decode(), **self.more}
            command = ["am", "broadcast", "-n", f"{phone.app}/com.plainbrowser.app.TrafficFixture"]
            for name, value in extras.items():
                command += ["--es", name, value]
            phone.shell(*command)
            end = time.monotonic() + WAIT_S
            while time.monotonic() < end:
                said = [line for line in phone.log("PlainFixture") if line.startswith("fixture ")]
                if said:
                    if said[-1] != "fixture done":
                        raise Stopped(f"the fixture could not do \"{text}\": {said[-1]}")
                    return
                time.sleep(0.3)
            raise Stopped(f"the fixture did not answer to \"{text}\" in {WAIT_S} s")
        return act


SITE = Piece(asks=(("favicon", "sites", "/icon.png"), ("webContent", "sites", "/file.bin")))
ICON, SAVED = SITE._replace(needs=(("favicon", "sites", "GET", "/icon.png"),)), SITE._replace(needs=(("webContent", "sites", "GET", "/file.bin"),))
SIGN_IN = Piece(needs=(("api", "server", "POST", "/v1/auth/dev"), ("api", "server", "GET", "/v1/account")))
STORED = Piece(needs=tuple(("transfer", "server", method, f"/{BUCKET}/fixture/file") for method in ("PUT", "GET")))
READ = Piece(needs=(("commentsRead", "server", "POST", "/v1/comments/read"),))
# What it shows; the part; which parts are on; the edition; its piece; the fixture's deeds; the verdict; a word of the reason; which edition the app has to
# say it is; and what is broken: "deaf", an app without its log, or "gone", one that ends before its log does.
Case = namedtuple("Case", "what name on edition piece deeds wanted reason app broken", defaults=("browser", ""))
CASES = [Case(*case) for case in [
    ("a call by -PlainTestServer reaches the pinned server through the front", "api", "api", "full", SIGN_IN, "api", PASS, ""),
    ("a file goes to the store and comes back whole", "transfer", "transfer", "full", STORED, "transfer", PASS, ""),
    ("comments are read without an account", "commentsRead", "commentsRead", "full", READ, "comments", PASS, ""),
    ("an icon", "favicon", "favicon", "browser", ICON, "icon", PASS, ""),
    ("a page's file, with its cookies", "webContent", "webContent", "browser", SAVED, "file", PASS, ""),
    ("a private tab's file", "webContent", "webContent", "browser", SAVED._replace(private=True), "private", PASS, ""),
    ("a regular tab's file where a private one is played", "webContent", "webContent", "browser", SAVED._replace(private=True), "file", FAIL, "this part plays a private one"),
    ("a file that never comes back", "transfer", "transfer", "full", STORED, "upload", NOT_PROVED, f"GET /{BUCKET}/fixture/file of transfer never arrived"),
    ("a forbidden cookie", "favicon", "favicon", "browser", ICON, "icon cookie", FAIL, "carried a cookie"),
    ("a forbidden connection", "favicon", "favicon", "browser", ICON, "icon trap", FAIL, "nobody may connect"),
    ("a silent positive control", "favicon", "favicon", "browser", ICON, "nothing", NOT_PROVED, "no line of favicon"),
    ("a part whose client was never seen", "favicon", "favicon webContent", "browser", ICON, "file", NOT_PROVED, "no line of favicon"),
    ("a client seen while its part waits", "favicon", "favicon", "browser", ICON, "icon file", FAIL, "while its part waits for step 7.19"),
    ("a client of a row that this build does not declare", "favicon", "favicon", "browser", ICON, "icon comments", FAIL, "declares no row"),
    ("a private tab where the part has none", "webContent", "webContent", "browser", SAVED, "private", FAIL, "this part has none"),
    ("a start that asks nothing", None, "", "browser", Piece(), "nothing", PASS, ""),
    ("a start that nobody recorded", None, "", "browser", Piece(), "nothing", FAIL, "does not begin with this run", "browser", "deaf"),
    ("an app that ended too early", None, "", "browser", Piece(), "nothing", FAIL, "has no end", "browser", "gone"),
    ("an app of the other edition", None, "", "full", Piece(), "nothing", FAIL, "this app is traffic for all, and", "full"),
]]


def with_on(parts, names):
    return {name: part._replace(state="on" if name in names.split() else "waits") for name, part in parts.items()}


def prove(phone, servers, parts, secret):
    fixture, wrong = Fixture(servers, secret), 0
    for number, (what, name, on, edition, piece, deeds, wanted, reason, app, broken) in enumerate(CASES, 1):
        result = play(phone, servers, name, with_on(parts, on), words(edition), piece, fixture.deeds(deeds), f"fixture{number}", words(app), broken)
        said = "; ".join(result["why"])
        good = result["verdict"] == wanted and reason in said and len(result["why"]) == (wanted != PASS)    # for its own reason alone
        wrong += not good
        print(f"{'ok ' if good else 'BAD'} {what}: {result['verdict']}{' (' + said + ')' if said else ''}, {result['lines']} lines, {result['requests']} requests", flush=True)
    print(f"traffic-session: the fixture's {len(CASES)} cases, {wrong} wrong")
    return wrong


def prove_double(servers, double):
    """The store, asked by the pinned server's own client; and the front, asked as the app asks, the event stream too."""
    server, wrong = double.folder(), 0

    def say(what, good, why=""):
        nonlocal wrong
        wrong += not good
        print(f"{'ok ' if good else 'BAD'} {what}{'' if good else ': ' + why}", flush=True)

    with tempfile.TemporaryDirectory() as folder:
        overlay = Path(folder) / "overlay.json"
        overlay.write_text(json.dumps({"Replace": {str(server / "internal/bucket/plain_traffic_test.go"): str(ROOT / "tools/traffic/store_test.go")}}))
        done = subprocess.run(["go", "test", "-count=1", "-overlay", str(overlay), "-run", "TestPlainTrafficStore", "-v", "./internal/bucket"], cwd=server,
                              env={**os.environ, **servers.bucket()}, capture_output=True, text=True)
        say("the pinned server's own client finds a store", done.returncode == 0 and "--- PASS: TestPlainTrafficStore" in done.stdout, (done.stdout + done.stderr)[-600:])

    def ask(method, path, body=None, **headers):
        front = http.client.HTTPConnection("127.0.0.1", servers.port("server"), timeout=20)
        front.request(method, path, body and json.dumps(body), {"Plain-Client": "android/1/1", "Content-Type": "application/json", **headers})
        return front.getresponse()

    servers.counts.reset()
    signed_in = ask("POST", "/v1/auth/dev", {"secret": double.secret, "name": "traffic_double"})
    token = json.loads(signed_in.read()).get("session_token", "")
    say("a sign-in goes through the front", signed_in.status in (200, 201) and bool(token), str(signed_in.status))
    account = ask("GET", "/v1/account", Authorization=f"Bearer {token}")
    say("and its account is known", account.status == 200, str(account.status))
    _, requests = servers.counts.taken()
    say("both are counted, with who carried what", [(r.path, r.cookie, r.authorization, r.plain_client) for r in requests] == [("/v1/auth/dev", False, False, True), ("/v1/account", False, True, True)], str(requests))
    return wrong


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("apk", type=Path, nargs="?")
    parser.add_argument("--edition", choices=("browser", "full"))
    for name in ("mlkit", "cast", "spike", "fixture", "double"):
        parser.add_argument("--" + name, action="store_true")
    parser.add_argument("--record", type=Path)
    given = parser.parse_args()
    if not given.double and (not given.apk or not given.apk.is_file() or bool(given.edition) == given.fixture):
        parser.error("an APK, and --edition or --fixture")
    parts, build = read_table(TABLE.read_text()), words(given.edition or "full", given.mlkit, given.cast, given.spike)

    def ended(*_):
        raise Stopped("ended from outside")
    signal.signal(signal.SIGTERM, ended)    # so that the app and the ports leave the phone then too
    on = [part for part in parts.values() if part.state == "on" and part.builds & build]
    phone, servers, double = None, None, None
    try:
        missing = [part.name for part in on if part.name not in PIECES]
        if missing and given.edition:
            raise Stopped(f"on in gradle/native-traffic.tsv, and without a piece in this script: {', '.join(missing)}")
        if not given.double:
            phone = Phone(FIXTURE_APP if given.fixture else APP)
        if given.edition and any(part.client == "engine" for part in on):
            phone.can_open_pages()
        servers = phone.connect() if phone else Servers()
        if given.double or given.fixture or any(part.client in OWN_SERVER for part in on):
            double = Double(servers)
        if given.double:
            return 1 if prove_double(servers, double) else 0
        phone.begin(given.apk)
        if given.fixture:
            return 1 if prove(phone, servers, parts, double.secret) else 0
        results = session(phone, servers, parts, build)
        for result in results:
            print(f"{result['verdict']} {result['part']}" + "".join(f"\n  - {why}" for why in result["why"]))
        waits = [part.name for part in parts.values() if part.state == "waits" and part.builds & build]
        print(f"traffic-session: {len(results)} parts played; waiting, and silent: {', '.join(waits) or 'none'}")
        if given.record:
            app = results[0]["app"]
            record = {"apk_sha256": hashlib.sha256(given.apk.read_bytes()).hexdigest(), "app": app, "session": [{k: v for k, v in one.items() if k != "app"} for one in results], "waiting": waits}
            given.record.write_text(json.dumps(record, indent=2) + "\n")
        return 0 if all(result["verdict"] == PASS for result in results) else 1
    except (Stopped, subprocess.TimeoutExpired) as error:
        print(f"traffic-session: {error}", file=sys.stderr)
        return 2
    finally:
        if phone:
            phone.end()
        if double:
            double.end()
        if servers:
            servers.end()


if __name__ == "__main__":
    sys.exit(main())
