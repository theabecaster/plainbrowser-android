"""Cookies after the app's process ended: the cases C1 to C9 of docs/research/engine-frames-2026-12-28.md (docs/plan/02, WE-013).

  cookies.py [--build debug|measure] [--out <folder>] <part>

ANDROID_SERIAL names the device. The parts stand in PARTS. The judge is the Cookie header that this server gets after the new start.
Three sessions: a regular tab, a tab of the profile "work", a private tab. Each cookie's value names its case and its session, so that one that turns up
in the wrong place is seen. Two kinds of end, and each line names its own: SIGKILL, which the app sends to itself, and `am force-stop`.
A line says what was kept. It is a fault only if a case did not happen as written, or if a control went as it must not.
All sites are names below localhost, over `adb reverse`; nothing here reaches the network, and the cookies are this server's own.
"""
import argparse
import base64
import hashlib
import json
import os
import re
import subprocess
import sys
import threading
import time
import urllib.parse
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from statistics import median

import judge

SIGKILL, FORCE_STOP = "SIGKILL", "am force-stop"
LATEST = 500    # ms from the app's "stop me" to its death by am force-stop
WWW, SHOP, OTHER, FRAME = "www.one.localhost", "/shop/read", "sub.one.localhost", "two.localhost"
# What the server sets.
SERVER = {
    "s_plain": "Path=/", "s_http": "Path=/; HttpOnly", "s_lax": "Path=/; HttpOnly; SameSite=Lax", "s_strict": "Path=/; HttpOnly; SameSite=Strict",
    "s_none": "Path=/; HttpOnly; Secure; SameSite=None", "s_domain": "Path=/; HttpOnly; Domain=one.localhost", "s_shop": "Path=/shop; HttpOnly",
    "l_http": "Path=/; HttpOnly; Max-Age=864000",
}
SCRIPT = {"j_plain": "path=/", "j_lasting": "path=/; max-age=864000"}
IN_FRAME = {"p_frame": "Path=/; HttpOnly; Secure; SameSite=None; Partitioned"}
LASTING = {"l_http", "j_lasting"}
# Where each one has to be sent once it is there: the request's name, and the cookies that belong to it.
PLACES = {
    "www": sorted(set(SERVER) - {"s_shop"} | set(SCRIPT)), "shop": sorted([*SERVER, *SCRIPT]), "sub": ["s_domain"], "frame": ["p_frame"],
}
ALL = sorted({*SERVER, *SCRIPT, *IN_FRAME})
# Session cookies in answers that no page load brings: a fetch, the hop of a redirected one, a beacon, a service worker's own fetch, a WebSocket's handshake.
BEHIND = ["b_beacon", "b_fetch", "b_hop", "b_socket", "b_worker"]
ASKS = """<script>
const v = location.pathname.split('/').pop();
fetch('/given/b_fetch/' + v); fetch('/given/b_hop/' + v); navigator.sendBeacon('/given/b_beacon/' + v);
new WebSocket('ws://' + location.host + '/given/b_socket/' + v);
navigator.serviceWorker.register('/worker.js?' + v);
</script><img src="/held/%s">"""
WORKER = "self.addEventListener('install', (e) => e.waitUntil(fetch('/given/b_worker/' + location.search.slice(1))));"
SAYS = """<script>(async () => {
  const kept = window.cookieStore ? await cookieStore.getAll() : [];
  fetch('/said', { method: 'POST', body: JSON.stringify({ path: location.pathname, cookie: document.cookie, expiries: kept.filter((c) => c.expires).map((c) => c.name).sort() }) });
})();</script>"""


class Server:
    def __init__(self):
        self.lock = threading.Lock()
        self.clear()
        outer = self

        class Handler(BaseHTTPRequestHandler):
            def do_GET(self):
                body = self.rfile.read(int(self.headers.get("Content-Length") or 0))
                path = urllib.parse.urlsplit(self.path).path
                site = (self.headers.get("Host") or "").split(":")[0]
                got = dict(one.split("=", 1) for one in (self.headers.get("Cookie") or "").split("; ") if "=" in one)
                with outer.lock:
                    outer.seen.append(dict(site=site, path=path, cookies=got, launch=outer.launch))
                    if path == "/said":
                        outer.said += [dict(json.loads(body), launch=outer.launch)] if body else []
                if path.startswith("/held/"):
                    outer.all_given(path.split("/")[2], 6)
                if path.startswith("/given/b_socket/"):
                    key = base64.b64encode(hashlib.sha1((self.headers["Sec-WebSocket-Key"] + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").encode()).digest()).decode()
                    self.wfile.write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: %s\r\nSet-Cookie: %s\r\n\r\n" % (key, outer.behind(path)[0])).encode())
                    time.sleep(0.3)
                    return
                if path.startswith("/given/b_hop/"):
                    self.send_response(302)
                    for key, value in (("Location", "/said"), ("Set-Cookie", outer.behind(path)[0]), ("Content-Length", "0")):
                        self.send_header(key, value)
                    self.end_headers()
                    return
                kind, text, given = outer.answer(site, path)
                self.send_response(200 if kind else 404)
                for key, value in [("Content-Type", kind or "text/plain"), ("Content-Length", str(len(text))), ("Cache-Control", "no-store")] + [("Set-Cookie", c) for c in given]:
                    self.send_header(key, value)
                self.end_headers()
                self.wfile.write(text)

            do_POST = do_GET

            def log_message(self, *_):
                pass

        self.http = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.http.daemon_threads = True
        self.port = self.http.server_address[1]
        threading.Thread(target=self.http.serve_forever, daemon=True).start()

    def behind(self, path):
        _, name, value = path.strip("/").split("/")
        return ["%s=%s; Path=/; HttpOnly" % (name, value)]

    def all_given(self, value, seconds):
        """Whether every cookie of BEHIND was asked for with this value; waits so long for it, and a little longer for the last answer to arrive."""
        end = time.monotonic() + seconds
        while True:
            with self.lock:
                paths = {r["path"] for r in self.seen}
            if all("/given/%s/%s" % (n, value) in paths for n in BEHIND):
                time.sleep(0.5 if seconds else 0)
                return True
            if time.monotonic() >= end:
                return False
            time.sleep(0.02)

    def answer(self, site, path):
        parts = path.strip("/").split("/")
        page = "<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width'><title>%s</title><p>%s</p>" % (path, path)
        if path == "/said":
            return "text/plain", b"", []
        if parts[0] == "set" and len(parts) == 2:
            value = parts[1]
            if site == FRAME:
                return "text/html", page.encode(), ["%s=%s; %s" % (n, value, more) for n, more in IN_FRAME.items()]
            script = "<script>%s</script>" % "".join("document.cookie='%s=%s; %s';" % (n, value, more) for n, more in SCRIPT.items())
            frame = "<iframe src='http://%s:%d/set/%s'></iframe>" % (FRAME, self.port, value)
            return "text/html", (page + script + frame).encode(), ["%s=%s; %s" % (n, value, more) for n, more in SERVER.items()]
        if parts[0] == "asks":
            return "text/html", (page + ASKS % parts[1]).encode(), []
        if path == "/worker.js":
            return "text/javascript", WORKER.encode(), []
        if parts[0] == "given":
            return "text/plain", b"", self.behind(path)
        if path == "/behind":
            return "text/html", page.encode(), []
        if parts[-1] == "read":
            frame = "<iframe src='http://%s:%d/read'></iframe>" % (FRAME, self.port) if site == WWW and path == "/read" else ""
            return "text/html", (page + (SAYS if site == WWW else "") + frame).encode(), []
        return None, b"", []

    def clear(self):
        self.seen, self.said, self.launch = [], [], 0

    def close(self):
        self.http.shutdown()
        self.http.server_close()


def page(session, site, path):
    return ["page", session, "http://%s:PORT%s" % (site, path)]


def reads(session):
    return [page(session, WWW, "/read"), page(session, WWW, SHOP), page(session, OTHER, "/read")]


class Case:
    """The cookies come in [sessions], one after the other; [first] are the steps after them, [end] how the app ends (None: it does not, and the same launch
    reads). [missing]: {session: names that have to be missing}, for a control."""

    def __init__(self, name, sessions, first=(), end=SIGKILL, missing=None):
        self.name, self.sessions, self.first, self.end, self.missing = name, sessions, list(first), end, missing or {}

    def launches(self):
        comes = [page(s, WWW, "/set/%s-%s" % (s, "CASE")) for s in self.sessions]
        after = [step for s in self.sessions for step in reads(s)]
        if self.end is None:
            return [comes + self.first + after]
        return [comes + self.first + [["kill" if self.end == SIGKILL else "stop me"]], after]


class Behind(Case):
    """Only the cookies of BEHIND, in a regular tab and in the profile. The page's load ends once each was asked for."""

    def __init__(self, name, **more):
        super().__init__(name, ["regular", "work"], **more)

    def launches(self):
        comes = [page(s, WWW, "/asks/%s-CASE" % s) for s in self.sessions]
        return [comes + self.first + [["kill"]], [page(s, WWW, "/behind") for s in self.sessions]]


def judged_behind(case, text, tag, seen):
    faults, words = [], []
    for name in BEHIND:
        count = sum(r["path"].startswith("/given/%s" % name) for r in seen)
        if count != len(case.sessions):
            faults.append(text + "%s was asked for %d times" % (name, count))
    asked = [r for r in seen if r["path"] == "/behind"]
    if len(asked) != len(case.sessions):
        return text + "void", faults + [text + "%d pages read" % len(asked)]
    for session, request in zip(case.sessions, asked):
        there = [n for n in BEHIND if request["cookies"].get(n) == "%s-%s" % (session, tag)]
        strange = [n for n in BEHIND if n in request["cookies"] and n not in there]
        words.append("%s: %s" % (session, "all %d kept" % len(BEHIND) if there == BEHIND else "%s of %d kept, not: %s" % (len(there) or "none", len(BEHIND), ", ".join(n for n in BEHIND if n not in there))))
        faults += [text + "%s: another session's %s" % (session, n) for n in strange]
        faults += [text + "the control: %s must be missing in %s" % (", ".join(w), session) for w in [[n for n in case.missing.get(session, []) if n in request["cookies"]]] if w]
    return text + "; ".join(words), faults


def kept(case, tag, seen):
    """{session: {name: "kept" | "missing" | "wrong: ..."}} from the last launch's requests. The pages of the sessions come one after the other."""
    last = max((r["launch"] for r in seen), default=0)
    asked = [r for r in seen if r["launch"] == last and r["path"] in ("/read", SHOP)]
    turns, found = {}, {}
    for request in asked:
        place = {WWW: "shop" if request["path"] == SHOP else "www", OTHER: "sub", FRAME: "frame"}[request["site"]]
        n = turns.get(place, 0)
        turns[place] = n + 1
        if n >= len(case.sessions):
            continue
        session = case.sessions[n]
        state = found.setdefault(session, {"places": set()})
        state["places"].add(place)
        value = "%s-%s" % (session, tag)
        for name in PLACES[place]:
            got = request["cookies"].get(name)
            word = "kept" if got == value else "missing" if got is None else "wrong: " + got
            # A cookie of several places is kept only if each place gets it.
            if state.get(name, "kept") == "kept":
                state[name] = word
        for name in set(request["cookies"]) & set(ALL) - set(PLACES[place]):
            state[name] = "sent to %s, where it does not belong" % place
    return found


def said_of(found):
    names = [n for n in ALL if found.get(n) == "kept"]
    if len(names) == len(ALL):
        return "all %d kept" % len(ALL)
    if not names:
        return "none of %d kept" % len(ALL) + "".join("; %s %s" % (n, found[n]) for n in ALL if found.get(n) not in ("missing", None))
    return "%d of %d kept, not: " % (len(names), len(ALL)) + ", ".join("%s%s" % (n, "" if found.get(n) == "missing" else " (%s)" % found.get(n)) for n in ALL if n not in names)


def judged(case, engine, tag, launches, seen, said):
    """(line, faults)."""
    text = "%s, %s%s: " % (engine, case.name, " [%s]" % case.end if case.end else "")
    faults = []
    for n, events in enumerate(launches):
        if len(judge.of(events, "created")) != 1:
            return text + "void", [text + "launch %d was started %d times" % (n + 1, len(judge.of(events, "created")))]
        faults += [text + "no answer to " + json.dumps(e["step"]) for e in judge.of(events, "late")]
    if case.end is not None:
        shown = [e["ms"] for e in launches[0] if e["kind"] == "committed"]
        ended = [e["ms"] for e in launches[0] if e["kind"] in ("kills itself", "stop me")]
        if not shown or not ended:
            return text + "void", faults + [text + "it was not ended as written"]
        if case.end == FORCE_STOP:
            # Set before any run: longer than this, "at once" would be another case.
            late = next((e["after"] for e in launches[0] if e["kind"] == "force-stopped"), None)
            if late is None or late > LATEST:
                return text + "not judged", faults + [text + ("the phone's log does not say when it was ended" if late is None else "am force-stop came %d ms after the app's word, more than %d" % (late, LATEST))]
            text += "am force-stop %d ms after the app's word; " % late
        text += "%s %%d ms after the last page came; " % ("its word" if case.end == FORCE_STOP else "ended") % (ended[-1] - shown[-1])
    if isinstance(case, Behind):
        line, more = judged_behind(case, text, tag, seen)
        return line, faults + more
    found = kept(case, tag, seen)
    for session in case.sessions:
        places = found.get(session, {}).get("places", set())
        if places != set(PLACES):
            faults.append(text + "%s: no request at %s" % (session, ", ".join(sorted(set(PLACES) - places))))
    line = text + "; ".join("%s: %s" % (s, said_of(found.get(s, {}))) for s in case.sessions)
    for session, names in case.missing.items():
        there = [n for n in names if found.get(session, {}).get(n) != "missing"]
        if there:
            faults.append(text + "the control: %s must be missing in %s" % (", ".join(there), session))
    # A cookie of one session in another is wrong.
    for session in case.sessions:
        strange = {n: w for n, w in found.get(session, {}).items() if n != "places" and w not in ("kept", "missing")}
        if strange:
            faults.append(text + "%s: %s" % (session, json.dumps(strange)))
    if case.end is None and any(found.get(s, {}).get(n) != "kept" for s in case.sessions for n in ALL if n != "p_frame"):
        faults.append(text + "a cookie is missing though nothing ended")
    expiries = sorted({n for s in said if s["launch"] == len(launches) - 1 and s["path"] == "/read" for n in s["expiries"]} - LASTING)
    if expiries:
        line += "; a page can read an expiry of " + ", ".join(expiries)
    flushes = [e for events in launches for e in judge.of(events, "flush")]
    if flushes:
        line += "; flush " + ", ".join("%s on %s %.1f ms" % (e["profile"] or "regular", e["on"], e["us"] / 1000) for e in flushes)
    return line, faults


BOTH, THREE = ["regular", "work"], ["regular", "work", "private"]


def wait(ms):
    return [["wait", ms]] if ms else []


def gone(sessions=("private",)):
    return {s: ALL for s in sessions}


def early(way, delays, sessions=("regular", "work")):
    return [Case("%s, %s" % (s, "at once" if not d else "after %g s" % (d / 1000)), [s], wait(d), way) for d in delays for s in sessions]


def flushes(where, *profiles):
    return [["flush", where, p] for p in profiles]


NOT_ENDED = Case("nothing ends, the control", THREE, end=None)
TRIAL = [Case("trial, nothing ends", ["regular"], end=None), Case("trial, at once", ["regular"]), Case("trial, at once", ["regular"], end=FORCE_STOP)]
PARTS = {
    "trial": TRIAL,
    "ends-1": [NOT_ENDED] + early(SIGKILL, [0, 1000]) + [Case("all, after 5 s", THREE, wait(5000), missing=gone())],
    "ends-2": early(FORCE_STOP, [0, 1000]) + [Case("all, after 5 s", THREE, wait(5000), FORCE_STOP, missing=gone())],
    "late": [Case("both, after %d s" % s, BOTH, wait(s * 1000)) for s in (15, 40)],
    "flush": [
        Case("both, flush on the main thread, then at once", BOTH, flushes("main", "", "work")),
        Case("both, flush beside it, then at once", BOTH, flushes("beside", "", "work")),
        Case("both, only the regular one is flushed", BOTH, flushes("beside", "")),
        Case("both, only the profile is flushed", BOTH, flushes("beside", "work")),
        Case("regular, flush beside it, then at once", ["regular"], flushes("beside", ""), FORCE_STOP),
    ],
    "times": "times",
    "behind": [
        Behind("behind the page, no flush, the control", missing={"regular": BEHIND, "work": BEHIND}),
        Behind("behind the page, flush of both", first=flushes("beside", "", "work")),
    ],
}


class Ending:
    """`am force-stop` by the phone itself, as soon as its own log has the app's "stop me": the way of the log to this Mac plays no part in it."""

    def __init__(self, device, app, run):
        self.device, self.app, self.run = device, app, run
        self.since = device.adb("shell", "date", "+%s.000").decode().strip()
        words = "logcat -T %s -v raw -m 1 -e '%s.*stop me' -s PlainSpike:I >/dev/null; am force-stop %s" % (self.since, run, app)
        self.shell = subprocess.Popen([*device.words(), "shell", words], stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL)

    def after(self):
        """Milliseconds from the app's word to the death of its process, both by the phone's clock. None: the phone's own log names no such end."""
        return died_after(self.device.adb("shell", "logcat -d -b main,events -T %s -v epoch -s PlainSpike:I am_kill:I" % self.since).decode(errors="replace"), self.run, self.app)

    def close(self):
        self.shell.terminate()
        self.shell.wait()


def died_after(text, run, app):
    asked = None
    for line in text.splitlines():
        at = re.match(r"\s*(\d+\.\d+)\s", line)
        if not at:
            continue
        if run in line and '"stop me"' in line:
            asked = float(at[1])
        # am_kill names the user, the pid, the process, its importance and the reason.
        elif asked is not None and "am_kill" in line and re.search(r",%s,[^,]*,[^,]*stop %s" % (re.escape(app), re.escape(app)), line):
            return round((float(at[1]) - asked) * 1000)
    return None


class Runs:
    def __init__(self, options):
        import run
        self.tools = run
        self.device = run.Device(os.environ.get("ANDROID_SERIAL") or sys.exit("set ANDROID_SERIAL"), options.build)
        self.out = Path(options.out)
        self.out.mkdir(parents=True, exist_ok=True)
        self.server = Server()

    def one(self, engine, name, launches, tag):
        app = self.device.app(engine)
        self.device.adb("shell", "pm", "clear", app)
        self.server.clear()
        told = []
        for n, steps in enumerate(launches):
            self.server.launch = n
            steps = json.loads(json.dumps(steps).replace("PORT", str(self.server.port)).replace("CASE", tag))
            until = {"kill": "kills itself", "stop me": "stop me"}.get(steps[-1][0], "end")
            run = uuid.uuid4().hex[:8]
            job = dict(run=run, probe="cookies", base="http://%s:%d" % (WWW, self.server.port), requests=[], blocker=dict(steps=steps))
            log, last = self.tools.Log(self.device, run), Ending(self.device, app, run) if until == "stop me" else None
            try:
                self.device.adb("shell", "am", "start", "-W", "-n", app + "/com.plainbrowser.spike.engine.SpikeActivity", "--es", "job", base64.b64encode(json.dumps(job).encode()).decode())
                log.wait(until, 60)
                if until != "end":
                    log.watch(1)        # whether the system starts it again by itself
                if last:
                    log.events.append(dict(kind="force-stopped", after=last.after()))
            finally:
                log.close()
                if last:
                    last.close()
                self.device.adb("shell", "am", "force-stop", app)
                told.append(log.events)
                self.write(engine, name, tag, told)
        return told, *self.write(engine, name, tag, told)

    def write(self, engine, name, tag, told):
        """Also what a launch left that did not come to its word."""
        seen, said = list(self.server.seen), list(self.server.said)
        file = "%s-%s.json" % (engine, "".join(c if c.isalnum() else "-" for c in name))
        (self.out / file).write_text(json.dumps(dict(tag=tag, launches=told, seen=seen, said=said), indent=1))
        return seen, said

    def case(self, engine, case):
        tag = uuid.uuid4().hex[:6]
        told, seen, said = self.one(engine, "%s-%s" % (case.name, case.end), case.launches(), tag)
        return judged(case, engine, tag, told, seen, said)

    def times(self, engine):
        address = "http://n#.localhost:PORT/"
        steps = [["flush times", on, count, rounds, address] for count, rounds in ((1, 20), (500, 10)) for on in ("main", "beside")]
        told, _, _ = self.one(engine, "times", [[page("regular", OTHER, "/read")] + steps], "times")
        found = judge.of(told[0], "flush times")
        lines = ["%s, flush with %d new cookies, on %s: median %.1f ms, most %.1f ms (%d times)" % (
            engine, e["cookies"], "the main thread" if e["on"] == "main" else "another thread", median(e["us"]) / 1000, max(e["us"]) / 1000, len(e["us"])) for e in found]
        return "\n".join(lines), [] if len(found) == len(steps) else ["%d of %d measurements came" % (len(found), len(steps))]


def main():
    words = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    words.add_argument("--build", default="measure", choices=["debug", "measure"])
    words.add_argument("--out", default="build/engine-frames-proof/cookies")
    words.add_argument("part", choices=list(PARTS))
    options = words.parse_args()
    cases, runs, faults = PARTS[options.part], Runs(options), []
    port = "tcp:%d" % runs.server.port
    runs.device.adb("reverse", port, port)
    try:
        print(json.dumps(runs.device.versions()))
        runs.device.install("webview")
        try:
            for case in [None] if cases == "times" else cases:
                start = time.monotonic()
                try:
                    line, wrong = runs.times("webview") if case is None else runs.case("webview", case)
                except runs.tools.RanOut as fault:
                    line, wrong = "%s, %s%s: not judged" % ("webview", "times" if case is None else case.name, " [%s]" % case.end if case and case.end else ""), [str(fault)]
                print("\n".join(["%s (%d s)" % (line, time.monotonic() - start)] + ["  FAULT " + w[:600] for w in wrong]), flush=True)
                faults += wrong
        finally:
            runs.device.uninstall("webview")
    finally:
        runs.device.adb("reverse", "--remove", port)
        runs.server.close()
    print("%d faults" % len(faults))
    sys.exit(1 if faults else 0)


if __name__ == "__main__":
    main()
