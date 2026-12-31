"""A tab's state after the app's process died: the cases S1 to S10 of docs/research/engine-frames-2026-12-28.md (docs/plan/02, 2.7).

  state.py [--build debug|measure] [--out <folder>] many|kills|list

ANDROID_SERIAL names the device. `many`: S1, S10. `kills`: S3 to S6. `list`: S2, S7, S8, S9. No engine bytes: Plain's own file alone.
Two kinds of end, and each line names its own: SIGKILL, which the app sends to itself, is a process that dies as under low memory; `am force-stop`
also takes the app's alarms and its task. A control does one thing wrong and goes through the same judge, which must then find the faults that are
named for it, and no others. All pages come from this server over `adb reverse`.
"""
import argparse
import base64
import json
import os
import sys
import threading
import time
import urllib.parse
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

import judge

SIGKILL, FORCE_STOP = "SIGKILL", "am force-stop"

PAGE = """<!doctype html><meta charset=utf-8><meta name=viewport content="width=device-width"><title>%(name)s</title><script>
fetch('/said', { method: 'POST', body: JSON.stringify({ path: location.pathname, word: sessionStorage.getItem('word') }) });</script>
<body style="margin:0"><p>The page %(name)s.</p>
<button id=push onclick="history.pushState(1, '', '/pushed/%(name)s')">push</button><button id=clear onclick="sessionStorage.clear()">clear</button>
<a id=next href="/p/next">next</a><form method=post action=/form><input name=a value=b><button id=form>send</button></form>
<div id=tall style="height:%(height)s"></div>%(more)s"""
GROWS = "<script>addEventListener('load', () => setTimeout(() => { document.getElementById('tall').style.height = '4000px'; }, 1000))</script>"


class Server:
    def __init__(self):
        self.lock = threading.Lock()
        self.clear()
        outer = self

        class Handler(BaseHTTPRequestHandler):
            def do_GET(self):
                body = self.rfile.read(int(self.headers.get("Content-Length") or 0))
                path = urllib.parse.urlsplit(self.path).path
                with outer.lock:
                    launch = outer.launch
                    outer.seen.append(dict(path=self.path, method=self.command, launch=launch))
                    if path == "/said":
                        outer.said.append(dict(json.loads(body), launch=launch))
                if path.startswith("/held") and launch == 0:
                    outer.released.wait(20)
                    return
                kind, text, more = outer.answer(path)
                self.send_response(200 if kind else 404)
                for key, value in {"Content-Type": kind or "text/plain", "Content-Length": str(len(text)), "Cache-Control": "no-store", **more}.items():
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

    def answer(self, path):
        if path == "/file":
            return "application/octet-stream", b"a file", {"Content-Disposition": "attachment; filename=file.bin"}
        name = path.rsplit("/", 1)[-1]
        if path.split("/")[1] in ("p", "pushed", "held", "form"):
            return "text/html", (PAGE % dict(name=name, height="4000px", more="")).encode(), {}
        if path.startswith("/late/"):
            return "text/html", (PAGE % dict(name=name, height="10px", more=GROWS)).encode(), {}
        return ("text/plain", b"", {}) if path == "/said" else (None, b"", {})

    def clear(self):
        self.seen, self.said, self.launch, self.released = [], [], 0, threading.Event()

    def close(self):
        self.released.set()
        self.http.shutdown()
        self.http.server_close()


class Case:
    """[launches]: the steps of each launch, addresses without their origin. [wrong]: what the tab does wrong. [breaks]: for a control, the faults
    that the judge must find. [judge]: (facts) -> faults, a dict of a name and what was found."""

    def __init__(self, name, launches, judge, wrong="", breaks=None, end=SIGKILL, tells=None):
        self.name, self.launches, self.judge, self.wrong, self.breaks, self.end, self.tells = name, launches, judge, wrong, breaks, end, tells


class Facts:
    """What a case has left: the record of each launch, and the server's list."""

    def __init__(self, launches, seen, said, origin):
        self.launches, self.seen, self.said, self.origin = launches, seen, said, origin

    def tab(self, launch, what):
        """The tab as it told of itself, with addresses without their origin."""
        found = next((e for e in self.launches[launch] if e["kind"] == "tab" and e["what"] == what), None)
        if found is None:
            return None
        page = found.get("page") or {}
        return dict(shows=found["shows"], current=found["current"], list=[one.replace(self.origin, "") for one in found["list"]], word=page.get("storage", {}).get("word"),
                    y=page.get("y"), url=(page.get("url") or "").replace(self.origin, ""))

    def asked(self, path, since=1, method=None):
        return sum(r["path"] == path and r["launch"] >= since and method in (None, r["method"]) for r in self.seen)

    def first_word(self, path, launch):
        """What the page's own first script saw in its storage: a list, one for each load."""
        return [s["word"] for s in self.said if s["path"] == path and s["launch"] == launch]


def pages(*names):
    return ["PAGE /p/%s" % n if "/" not in n else n if " " in n else "PAGE %s" % n for n in names]


def differs(tab, url, entries, current, word=None, y=None):
    if tab is None:
        return {"nothing": "the tab never told of itself"}
    faults = {}
    if tab["url"] != url or tab["shows"] != "page":
        faults["address"] = "%s, %s" % (tab["shows"], tab["url"])
    if (tab["list"], tab["current"]) != (entries, current):
        faults["list"] = "%s at %d" % (tab["list"], tab["current"])
    if word is not None and tab["word"] != word:
        faults["word"] = tab["word"]
    if y is not None and (tab["y"] is None or abs(tab["y"] - y) > 2):
        faults["scroll"] = "%s, not %s" % (tab["y"], y)
    return faults


# S1, S10
def place_of(n):
    return 200 + 37 * n


def many(count, wrong="", breaks=None):
    first, second = [], [["search", "hidden-one"], ["search", "1-b"]]
    for n in range(1, count + 1):
        first += [["open", "t%d" % n, wrong], ["load", "/p/%d-a" % n], ["load", "/p/%d-b" % n], ["store", "word-%d" % n], ["scroll", place_of(n)], ["wait", 60], ["close"]]
        second += [["open", "t%d" % n, wrong], ["wait", 250], ["tell", "t%d" % n], ["go", -1], ["tell", "t%d back" % n], ["close"]]
    first += [["open", "private", wrong, True], ["load", "/p/hidden-one"], ["wait", 1300], ["close"], ["kill"]]

    def judge_many(facts):
        faults = {}
        for n in range(1, count + 1):
            entries = pages("%d-a" % n, "%d-b" % n)
            found = differs(facts.tab(1, "t%d" % n), "/p/%d-b" % n, entries, 1, "word-%d" % n, place_of(n))
            back = differs(facts.tab(1, "t%d back" % n), "/p/%d-a" % n, entries, 0)
            for name, value in {**found, **({"back": back} if back else {})}.items():
                faults.setdefault(name, []).append("t%d: %s" % (n, value))
        found = {e["word"]: e["found"] for e in judge.of(facts.launches[1], "search")}
        if found.get("hidden-one") != []:
            faults["private"] = found.get("hidden-one")
        if not found.get("1-b"):
            faults["search"] = "the search does not find a regular tab either"
        return faults
    return Case("%d tabs%s" % (count, ", without storage and place" if wrong else ""), [first, second], judge_many, wrong, breaks)


# S3 to S6
def killed(name, way, wrong="", breaks=None, end=SIGKILL, entries=("a", "b"), url="/p/b", never=(), once=(), comes=None):
    last = [["kill"]] if end == SIGKILL else [["stop me"]]
    first = [["open", "t", wrong], ["load", "/p/a"], ["load", "/p/b"], ["store", "kept"], ["scroll", 300], ["wait", 1600]] + way + [["wait", 700]] + last
    second = [["open", "t", wrong], ["wait", 400], ["tell", "t"]]

    def judge_killed(facts):
        tab = facts.tab(1, "t")
        faults = differs(tab, url, pages(*entries), len(entries) - 1, "kept", 300)
        for path in never:
            if not facts.asked(path, since=0):
                faults["void"] = "%s was never asked for" % path
            if facts.asked(path):
                faults["again"] = "%s was asked for again" % path
        for path in once:
            if facts.asked(path, since=0) != 1:
                faults["again"] = "%s was asked for %d times" % (path, facts.asked(path, since=0))
        # A control has to fail on the page that its mistake leads to.
        if comes and (tab or {}).get("url") != comes:
            faults["reason"] = "it is not on %s but on %s" % (comes, (tab or {}).get("url"))
        return faults
    return Case(name, [first, second], judge_killed, wrong, breaks, end)


ELSEWHERE = {"address", "list", "word", "scroll"}
KILLS = [
    killed("a navigation on its way", [["scroll", 500], ["start", "/held/1"]], never=["/held/1"]),
    killed("a navigation on its way, stopped by the system", [["scroll", 500], ["start", "/held/1"]], never=["/held/1"], end=FORCE_STOP),
    killed("a navigation on its way, no safeguard", [["scroll", 500], ["start", "/held/1"]], "began", ELSEWHERE | {"again"}, never=["/held/1"], comes="/held/1"),
    killed("it became a download", [["start", "/file"]], once=["/file"]),
    killed("it became a download, no safeguard", [["start", "/file"]], "began", {"nothing", "again"}, once=["/file"]),
    killed("the second of two", [["start", "/held/1"], ["start", "/held/2"]], never=["/held/1", "/held/2"]),
    killed("the second of two, no safeguard", [["start", "/held/1"], ["start", "/held/2"]], "began", ELSEWHERE | {"again"}, never=["/held/2"], comes="/held/2"),
    killed("a move in the page, then a navigation", [["click", "push"], ["start", "/held/1"]], entries=("a", "b", "/pushed/b"), url="/pushed/b", never=["/held/1"]),
    killed("a move in the page, read at commits alone", [["click", "push"], ["start", "/held/1"]], "commits", ELSEWHERE, entries=("a", "b", "/pushed/b"), url="/pushed/b",
           never=["/held/1"], comes="/p/b"),
]


# S2
def late(name, wrong="", breaks=None):
    first = [["open", "t", wrong], ["load", "/late/x"], ["wait", 1300], ["store", "kept"], ["scroll", 1400], ["wait", 1600], ["kill"]]
    second = [["open", "t", wrong], ["wait", 1800], ["tell", "t"]]
    return Case(name, [first, second], lambda facts: differs(facts.tab(1, "t"), "/late/x", pages("/late/x"), 0, "kept", 1400), wrong, breaks)


# S7
FIVE = pages("1", "2") + ["FORM /form"] + pages("4", "5")
WALK = [("relaunch", 4), (-1, 3), (-1, 2), (-1, 1), (1, 2), (1, 3), (1, 4), (-1, 3), (-2, 1)]


# Written down, not judged: Chromium's Back passes over a page that went on without a touch, and here none is before it.
def untouched():
    steps = [["open", "t"], ["load", "/p/2"], ["click", "next", "moves"], ["wait", 300], ["send back"], ["wait", 1500], ["tell", "after"]]

    def told(facts):
        step, tab = next((e for e in facts.launches[0] if e["kind"] == "step"), {}), facts.tab(0, "after") or {}
        return "Back after a link that nobody touched: the engine says it can: %s; the tab is on %s, entry %s of %d" % (step.get("engine can"), tab.get("url"), tab.get("current"), len(tab.get("list", [])))
    return Case("a link that nobody touched", [steps], lambda facts: {} if facts.tab(0, "after") else {"nothing": "the tab never told of itself"}, tells=told)


def merged(name, wrong="", breaks=None):
    first = [["open", "t", wrong], ["load", "/p/1"], ["load", "/p/2"], ["tap", "form"], ["load", "/p/4"], ["load", "/p/5"], ["wait", 1600], ["kill"]]
    walk = WALK if not wrong else WALK[:3]
    second = [["open", "t", wrong]]
    for n, (step, _) in enumerate(walk):
        second += ([["go", step]] if n else []) + [["wait", 150], ["tell", "step %d" % n]]
    third = [["open", "t", wrong], ["wait", 150], ["tell", "middle"], ["tap", "next"], ["wait", 150], ["tell", "link"],
             ["go", -1], ["wait", 150], ["tell", "inside"], ["go", -1], ["wait", 150], ["tell", "past"]]

    def judge_merged(facts):
        faults = {}

        def check(launch, what, entries, current):
            tab, entry = facts.tab(launch, what), entries[current]
            if tab is None:
                faults[what] = "never told"
                return
            shows = ("form", "") if entry.startswith("FORM") else ("page", entry.split(" ")[1])
            if (tab["shows"], tab["url"]) != shows or (tab["list"], tab["current"]) != (entries, current):
                faults[what] = tab
        for n, (_, current) in enumerate(walk):
            check(1, "step %d" % n, FIVE, current)
        if not wrong:
            check(2, "middle", FIVE, 1)
            after = pages("1", "2", "next")
            for what, current in (("link", 2), ("inside", 1), ("past", 0)):
                check(2, what, after, current)
        if facts.asked("/form", since=0, method="POST") != 1:
            faults["void"] = "the form was sent %d times" % facts.asked("/form", since=0, method="POST")
        if facts.asked("/form"):
            faults["form asked"] = "%d times after the relaunch" % facts.asked("/form")
        return faults
    return Case(name, [first, second + [["wait", 1600], ["kill"]], third] if not wrong else [first, second], judge_merged, wrong, breaks)


# S8
def emptied(name, wrong="", breaks=None):
    first = [["open", "t", wrong], ["load", "/p/b"], ["store", "kept"], ["wait", 1600], ["kill"]]
    second = [["open", "t", wrong], ["wait", 200], ["tell", "t"], ["click", "clear"], ["click", "next", "moves"], ["wait", 200], ["tell", "next"]]

    def judge_emptied(facts):
        faults = differs(facts.tab(1, "t"), "/p/b", pages("b"), 0, "kept")
        if facts.first_word("/p/b", 1) != ["kept"]:
            faults["first script"] = facts.first_word("/p/b", 1)
        if facts.first_word("/p/next", 1) != [None]:
            faults["word again"] = facts.first_word("/p/next", 1)
        return faults
    return Case(name, [first, second], judge_emptied, wrong, breaks)


# S9
BROKEN = {"broken": "{\"version\":1,\"list\":", "unknown": "{\"version\":2,\"list\":\"new\"}"}


def unreadable():
    steps = []
    for name, text in BROKEN.items():
        steps += [["write", name, text], ["open", name], ["wait", 1300], ["save"], ["file", name], ["load", "/p/a"], ["wait", 1600], ["file", name], ["close"]]

    def judge_unreadable(facts):
        faults = {}
        for name, text in BROKEN.items():
            before, after = ([e["text"] for e in judge.of(facts.launches[0], "file") if e["name"] == name] + [None, None])[:2]
            if before != text:
                faults[name] = "written over before the person went on: %s" % before
            if not after or "/p%2Fa" not in after and "%2Fp%2Fa" not in after:
                faults[name + " after"] = "a new page was not saved: %s" % after
        return faults
    return Case("files that cannot be read", [steps], judge_unreadable)


PARTS = {
    "many": [many(50), many(3, "bare", {"word", "scroll"})],
    "kills": KILLS,
    "list": [late("late content"), late("late content, the place set once", "once", {"scroll"}), merged("the merged list"),
             merged("the merged list, a form taken for a page", "page", {"step 0", "step 1", "step 2", "form asked"}),
             emptied("storage is put back once"), emptied("storage, the script stays", "stays", {"word again"}), unreadable(), untouched()],
}


def judged(case, engine, facts):
    """(line, faults)."""
    text = "%s, %s%s: " % (engine, case.name, " [%s]" % case.end if len(case.launches) > 1 else "")
    for n, events in enumerate(facts.launches):
        if len(judge.of(events, "created")) != 1:
            return text + "void", [text + "launch %d was started %d times" % (n + 1, len(judge.of(events, "created")))]
    faults = case.judge(facts)
    late = [json.dumps(e["step"]) for events in facts.launches for e in judge.of(events, "late")]
    if case.breaks is not None:
        if set(faults) == case.breaks:
            return text + "the control fails as it must (%s)" % ", ".join(sorted(faults)), []
        return text + "the control", [text + "the judge should find %s, and found %s" % (sorted(case.breaks), json.dumps(faults))]
    if not faults and not late:
        return text + "right" + (". " + case.tells(facts) if case.tells else ""), []
    return text + "wrong", [text + "%s: %s" % one for one in faults.items()] + ([text + "no answer to " + ", ".join(late)] if late else [])


class Runs:
    def __init__(self, options):
        import run
        self.tools = run
        self.device = run.Device(os.environ.get("ANDROID_SERIAL") or sys.exit("set ANDROID_SERIAL"), options.build)
        self.out = Path(options.out)
        self.out.mkdir(parents=True, exist_ok=True)
        self.server = Server()

    def one(self, engine, case):
        app = self.device.app(engine)
        self.device.adb("shell", "pm", "clear", app)
        self.server.clear()
        origin, launches = "http://tab.localhost:%d" % self.server.port, []
        for n, steps in enumerate(case.launches):
            self.server.launch = n
            steps = [[s[0], origin + s[1]] if s[0] in ("load", "start") else s for s in steps]
            until = {"kill": "kills itself", "stop me": "stop me"}.get(steps[-1][0], "end")
            run = uuid.uuid4().hex[:8]
            job = dict(run=run, probe="state", base=origin, requests=[], blocker=dict(steps=steps))
            log = self.tools.Log(self.device, run)
            try:
                self.device.adb("shell", "am", "start", "-W", "-n", app + "/com.plainbrowser.spike.engine.SpikeActivity", "--es", "job", base64.b64encode(json.dumps(job).encode()).decode())
                log.wait(until, 100)
                if until == "stop me":
                    self.device.adb("shell", "am", "force-stop", app)
                if until != "end":
                    log.watch(1)        # whether the system starts it again by itself
            finally:
                log.close()
                if until == "end":
                    self.device.adb("shell", "am", "force-stop", app)
            self.server.released.set()
            launches.append(log.events)
        facts = Facts(launches, list(self.server.seen), list(self.server.said), origin)
        (self.out / ("%s-%s.json" % (engine, case.name.replace(", ", "-").replace(" ", "-")))).write_text(json.dumps(dict(launches=launches, seen=facts.seen, said=facts.said), indent=1))
        return facts


def main():
    words = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    words.add_argument("--build", default="measure", choices=["debug", "measure"])
    words.add_argument("--out", default="build/engine-frames-proof/state")
    words.add_argument("part", choices=list(PARTS))
    options = words.parse_args()
    runs, faults = Runs(options), []
    port = "tcp:%d" % runs.server.port
    runs.device.adb("reverse", port, port)
    try:
        print(json.dumps(runs.device.versions()))
        engine = "webview"
        runs.device.install(engine)
        try:
            for case in PARTS[options.part]:
                start = time.monotonic()
                try:
                    line, wrong = judged(case, engine, runs.one(engine, case))
                except runs.tools.RanOut as fault:
                    line, wrong = "%s, %s: not judged" % (engine, case.name), [str(fault)]
                print("\n".join(["%s (%d s)" % (line, time.monotonic() - start)] + ["  FAULT " + w[:600] for w in wrong]), flush=True)
                faults += wrong
        finally:
            runs.device.uninstall(engine)
    finally:
        runs.device.adb("reverse", "--remove", port)
        runs.server.close()
    print("%d faults" % len(faults))
    sys.exit(1 if faults else 0)


if __name__ == "__main__":
    import run
    run.guarded(main)
