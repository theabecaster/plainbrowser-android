"""The blocker's fixtures (docs/plan/02, 2.4 and SP-17; step 7.0b): what gets through on an ordinary load, a redirect hop,
a posted form, a WebSocket and a service worker, each once with blocking on and once with nothing blocked anywhere.

  blocker.py [--build debug|measure] [--out <folder>] [--case <part of a name>]... [--times]

ANDROID_SERIAL names the device. Whether a request got through is this server's own list, never the app's word. Silence proves nothing by itself:
the run without blocking must see every request, and in the run with blocking a request counts as stopped only when the app was asked about it and
said no, or when it hangs on another one that was stopped. "Known" are the gaps that the plan names; anything else that is not as wanted fails.
What the plan calls unverified is printed as found. All sites are names below localhost, which the engine takes to this computer over
`adb reverse`; nothing here reaches the network.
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

RULES = "||tracker.localhost^\n||bad.localhost^$document\n||pings.localhost^$ping\n||fetches.localhost^$xmlhttprequest\n||scripts.localhost^$script\n"
GIF = base64.b64decode("R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7")
SITES = ("good.localhost", "bad.localhost", "one.localhost", "two.localhost", "tracker.localhost", "pings.localhost", "fetches.localhost", "scripts.localhost")
WAIT = 12       # s for a case whose page never says that it is through

STOPPED, PASSES, OPEN = "stopped", "passes", "open question"


class Case:
    """[wanted]: request -> what the plan wants. [after]: request -> the one it comes from, so it is
    stopped with that one. [backstop]: WebView stops the page only after its commit, and Go Back must then lead to this page. [first]: a page that is
    in the tab before. [tap]: a finger goes down in the middle of the page once it is there."""

    def __init__(self, name, opens, wanted, off=(), anyway=(), after=(), backstop=None, private=False, first=None, tap=False):
        self.name, self.opens, self.wanted, self.off, self.anyway = name, opens, wanted, off, anyway
        self.after, self.backstop, self.private, self.first, self.tap = dict(after), backstop, private, first, tap

    def of(self, request):
        return PASSES if self.wanted[request] == GAP else self.wanted[request]

    def path(self, request):
        """The part of the address after the case's name."""
        return self.opens[0].split("/")[1] if request == "page" else "hit/" + request


GAP = "known gap"               # passes though a rule should stop it; plan 02, 2.4: WebView shows no hop of a subresource, no hop of a POST and no socket
SCRIPT = {"script": "target"}
WORKER = {"one-cors": PASSES, "two-cors": STOPPED, "one-plain": PASSES, "two-plain": STOPPED, "one-bare": STOPPED, "two-bare": STOPPED,
          "one-passed-on": PASSES, "two-passed-on": STOPPED}
CASES = [
    Case("loads", ["good.localhost/loads"], dict.fromkeys(["image", "script", "style", "frame", "fetch", "ping"], STOPPED) | {"own": PASSES, "socket": GAP}),
    # Rules for one kind alone. WebView sends Sec-Fetch-Dest to the site and does not show it to the app, so there a script is known by its ending
    # alone, and a fetch and a beacon by nothing.
    Case("kinds", ["good.localhost/kinds"], {"script.js": STOPPED, "script-as-script": GAP, "fetch-as-fetch": GAP, "beacon-as-ping": GAP,
                                              "fetch-as-ping": PASSES, "beacon-as-fetch": PASSES, "link-as-ping": OPEN}),
    Case("hops", ["good.localhost/hops"], dict.fromkeys(["image", "script", "frame"], GAP)),
    Case("page", ["bad.localhost/page"], {"page": STOPPED}),
    Case("page-anyway", ["bad.localhost/framed"], {"page": PASSES, "frame": STOPPED}, anyway=["bad.localhost"]),
    Case("page-frame", ["good.localhost/framed"], {"page": PASSES, "frame": STOPPED}),
    Case("get-302", ["good.localhost/move"], {"target": STOPPED, "script": STOPPED}, after=SCRIPT),
    # What the plan left open was seen on 2026-12-28: WebView calls shouldOverrideUrlLoading for the GET that these two turn into.
    Case("post-302", ["good.localhost/form"], {"target": STOPPED, "script": STOPPED}, after=SCRIPT),
    Case("post-303", ["good.localhost/form"], {"target": STOPPED, "script": STOPPED}, after=SCRIPT),
    # Chromium's Back passes by a page that went on without a touch (NavigationControllerImpl::GetIndexWithSkipping), so that no page can hold a
    # person: from the form that sends itself it leads to the page before, from the one that a person sent to the form.
    *(Case(name + tapped, ["good.localhost/form"], {"target": GAP, "script": OPEN}, after=SCRIPT, first="good.localhost/start",
           backstop="form" if tapped else "start", tap=bool(tapped)) for name in ("post-307", "post-308") for tapped in ("", "-tapped")),
    # Two tabs of two sites at once; blocking is off for the first.
    Case("worker", ["one.localhost/worker", "two.localhost/worker"], WORKER, off=["one.localhost"]),
    Case("worker-private", ["one.localhost/worker", "two.localhost/worker"], WORKER, off=["one.localhost"], private=True),
    # The worker loads after its page has gone and the tab shows another site. "none-left" is its own word that no page of its is there.
    Case("worker-alone", ["two.localhost/leaves"], {"alone": STOPPED, "none-left": PASSES}),
]


def page(body, script=""):
    return "<!doctype html><meta charset=utf-8><title>blocker</title><body>%s<script>\n%s\n</script>" % (body, script)


def answer(case, site, path, port, method):
    """status, type, body, headers. Every address below a case's name; `hit/<request>` is what a rule should stop."""
    at = lambda host, rest: "http://%s:%d/%s/%s" % (host, port, case, rest)
    tracker = lambda name: at("tracker.localhost", "hit/" + name)
    ended = "fetch('/%s/ended').catch(() => {});" % case
    kind, _, name = path.partition("/")
    if kind == "hit":
        if name in ("target", "page"):
            return 200, "text/html", page("the blocked page", "fetch('/%s/hit/script')%s" % (case, ".then(() => { %s });" % ended if name == "target" else "")), {}
        body = {"image": ("image/gif", GIF), "script": ("text/javascript", b""), "style": ("text/css", b"")}
        return (200, *body.get(name.split("-")[-1], ("text/html", b"<p>there")), {"Access-Control-Allow-Origin": "*"})
    if path == "loads":
        return 200, "text/html", page(
            "<link rel=stylesheet href='%s'><img src='%s'><img src='%s'><script src='%s'></script><iframe src='%s'></iframe>" % (
                tracker("style"), tracker("image"), at("good.localhost", "hit/own"), tracker("script"), tracker("frame")),
            "fetch('%s', { mode: 'no-cors' }).catch(() => {}); navigator.sendBeacon('%s', 'x'); new WebSocket('%s'); setTimeout(() => { %s }, 1500);" % (
                tracker("fetch"), tracker("ping"), tracker("socket").replace("http", "ws", 1), ended)), {}
    if path == "kinds":
        pings, fetches, scripts = (lambda name, site=site: at(site + ".localhost", "hit/" + name) for site in ("pings", "fetches", "scripts"))
        return 200, "text/html", page(
            "<a href='#there' ping='%s'>a link</a><script src='%s'></script><script src='%s'></script>" % (pings("link-as-ping"), scripts("script.js"), scripts("script-as-script")),
            "for (const to of ['%s', '%s']) fetch(to, { mode: 'no-cors' }).catch(() => {}); for (const to of ['%s', '%s']) navigator.sendBeacon(to, 'x'); document.querySelector('a').click(); setTimeout(() => { %s }, 1500);" % (
                fetches("fetch-as-fetch"), pings("fetch-as-ping"), pings("beacon-as-ping"), fetches("beacon-as-fetch"), ended)), {}
    if path == "hops":
        go = lambda name: at("good.localhost", "go/302/" + name)
        return 200, "text/html", page("<img src='%s'><script src='%s'></script><iframe src='%s'></iframe>" % (go("image"), go("script"), go("frame")), "setTimeout(() => { %s }, 1500);" % ended), {}
    if kind == "go":
        code, _, name = name.partition("/")
        return int(code), "text/plain", b"", {"Location": tracker(name)}
    if path == "page":
        return 200, "text/html", page("a page that a rule stops"), {}
    if path == "framed":
        return 200, "text/html", page("<iframe src='%s'></iframe>" % at("bad.localhost", "hit/frame"), "setTimeout(() => { %s }, 1500);" % ended), {}
    if path == "move":
        return 302, "text/plain", b"", {"Location": at("bad.localhost", "hit/target")}
    if path == "start":
        return 200, "text/html", page("the page before"), {}
    if path == "form" and case.endswith("-tapped"):
        return 200, "text/html", page("<form method=post action='/%s/send'><input type=hidden name=a value=b><button style='position:fixed;inset:0;width:100%%;height:100%%'>send</button></form>" % case), {}
    if path == "form":
        return 200, "text/html", page("<form method=post action='/%s/send'><input name=a value=b></form>" % case, # Not again when Go Back leads here.
                                      "if (performance.getEntriesByType('navigation')[0].type !== 'back_forward') setTimeout(() => document.forms[0].submit(), 300);"), {}
    if path == "send" and method == "POST":
        return int(case.split("-")[1]), "text/plain", b"", {"Location": at("bad.localhost", "hit/target")}
    own = site.split(".")[0]
    if path == "worker":
        return 200, "text/html", page("", """
            const passedOn = () => { const image = new Image(); image.onload = image.onerror = () => { %s }; image.src = '%s'; document.body.append(image); };
            navigator.serviceWorker.addEventListener('message', passedOn);
            navigator.serviceWorker.register('/%s/worker.js').then(() => navigator.serviceWorker.ready).then(r => r.active.postMessage('go'));
            """ % (ended.replace("ended", "ended-" + own), tracker(own + "-passed-on"), case)), {}
    if path == "leaves":
        return 200, "text/html", page("", """
            navigator.serviceWorker.register('/%s/alone.js').then(() => navigator.serviceWorker.ready).then(r => { r.active.postMessage('go'); setTimeout(() => { location.href = '%s' }, 200); });
            """ % (case, at("good.localhost", "elsewhere"))), {}
    if path == "elsewhere":
        return 200, "text/html", page("a page of another site"), {}
    if path == "alone.js":
        return 200, "text/javascript", """
            addEventListener('install', e => skipWaiting());
            addEventListener('activate', e => e.waitUntil(clients.claim()));
            addEventListener('message', e => e.waitUntil(new Promise(r => setTimeout(r, 1500)).then(() => clients.matchAll({ includeUncontrolled: true }))
              .then(left => left.length ? 0 : fetch('/%s/hit/none-left')).then(() => fetch('%s', { mode: 'no-cors', referrerPolicy: 'no-referrer' }))));
            """ % (case, tracker("alone")), {}
    if path == "worker.js":
        return 200, "text/javascript", """
            addEventListener('install', e => skipWaiting());
            addEventListener('activate', e => e.waitUntil(clients.claim()));
            addEventListener('fetch', e => { if (e.request.url.includes('passed-on')) e.respondWith(fetch(e.request)); });
            addEventListener('message', e => e.waitUntil(clients.claim().then(() => Promise.allSettled([
              fetch('%s'), fetch('%s', { mode: 'no-cors' }), fetch('%s', { mode: 'no-cors', referrerPolicy: 'no-referrer' })
            ])).then(() => e.source.postMessage('done'))));
            """ % (tracker(own + "-cors"), tracker(own + "-plain"), tracker(own + "-bare")), {}
    if path.startswith("ended"):
        return 200, "text/plain", b"", {}
    return 404, "text/plain", b"", {}


class Server:
    def __init__(self):
        self.seen, self.lock = [], threading.Lock()
        outer = self

        class Handler(BaseHTTPRequestHandler):
            def do_GET(self):
                self.rfile.read(int(self.headers.get("Content-Length") or 0))
                site = (self.headers.get("Host") or "").split(":")[0]
                case, _, path = urllib.parse.urlsplit(self.path).path.strip("/").partition("/")
                with outer.lock:
                    outer.seen.append(dict(case=case, site=site, path=path, method=self.command, at=time.time(),
                                           said={k: self.headers[k] for k in ("Sec-Fetch-Dest", "Origin", "Referer", "Ping-To") if self.headers[k]}))
                known = any(case == c.name for c in CASES) and site in SITES
                status, kind, body, more = answer(case, site, path, outer.port, self.command) if known else (404, "text/plain", b"", {})
                body = body.encode() if isinstance(body, str) else body
                self.send_response(status)
                for key, value in {"Content-Type": kind, "Content-Length": str(len(body)), "Cache-Control": "no-store", **more}.items():
                    self.send_header(key, value)
                self.end_headers()
                self.wfile.write(body)

            do_POST = do_GET

            def log_message(self, *_):
                pass

        self.http = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.port = self.http.server_address[1]
        threading.Thread(target=self.http.serve_forever, daemon=True).start()

    def clear(self):
        with self.lock:
            self.seen = []

    def of(self, case):
        with self.lock:
            return [r for r in self.seen if r["case"] == case.name]

    def close(self):
        self.http.shutdown()
        self.http.server_close()


def arrived(case, requests):
    """The wanted requests that the server saw."""
    there = {r["path"].removeprefix("hit/") for r in requests if r["path"].startswith("hit/")}
    there |= {"page"} if any(r["path"] in ("page", "framed") and r["site"] == case.opens[0].split("/")[0] for r in requests) else set()
    return there & set(case.wanted)


def refused(case, events):
    """The wanted requests that the app was asked about and said no to."""
    paths = {"/%s/%s" % (case.name, case.path(request)): request for request in case.wanted}
    return {paths.get(urllib.parse.urlsplit(e["address"]).path) for e in judge.of(events, "asked") if e["answer"] != "LOAD"} - {None}


def backstop_faults(case, events):
    """The check after the commit said no, the page was stopped, and Go Back came to the page that it has to."""
    target = [e for e in events if urllib.parse.urlsplit(e.get("address", "")).path == "/%s/hit/target" % case.name]
    faults = []
    if not any(e["kind"] == "asked" and e["at"] == "commit" and e["answer"] == "PAGES" for e in target):
        faults.append("the commit was never asked about, or passed")
    stopped = [e for e in target if e["kind"] == "failed" and e["reason"] == "blocked after its commit"]
    if len(stopped) != 1:
        return faults + ["the page was not stopped after its commit"]
    later = [urllib.parse.urlsplit(e["address"]).path for e in judge.of(events, "committed") if e["n"] > stopped[0]["n"]]
    if later != ["/%s/%s" % (case.name, case.backstop)]:
        faults.append("Go Back led to %s, not to the %s" % (later or "nothing", case.backstop))
    return faults


def judged(case, engine, guarded, free, events):
    """guarded, free: what arrived with blocking on, and with nothing blocked; events: the app's record of the first. Gives (lines, faults)."""
    lines, faults, no = [], [], refused(case, events)
    for request in case.wanted:
        want, passed = case.of(request), request in guarded
        text = "%s %s, %s: %s" % (engine, case.name, request, PASSES if passed else STOPPED)
        source = case.after.get(request)
        is_proved = request in no or source in no and source not in guarded
        if want == OPEN:
            lines.append(text + " (%s in the plan%s)" % (OPEN, "" if request in free else "; it does not come without blocking either"))
        elif request not in free:
            faults.append(text + ", but it does not come without blocking either: the fixture proves nothing")
        elif want != (PASSES if passed else STOPPED):
            faults.append(text + ", wanted: " + want)
        elif not passed and not is_proved:
            faults.append(text + ", but nobody was asked about it: it may never have been tried")
        else:
            lines.append(text + (" (a known gap)" if case.wanted[request] == GAP else ""))
    if case.backstop:
        found = backstop_faults(case, events)
        faults += ["%s %s: %s" % (engine, case.name, fault) for fault in found]
        lines += [] if found else ["%s %s: stopped after its commit, and Go Back leads to the %s" % (engine, case.name, case.backstop)]
    return lines, faults


class Runs:
    def __init__(self, options):
        import run
        self.tools = run
        self.device = run.Device(os.environ.get("ANDROID_SERIAL") or sys.exit("set ANDROID_SERIAL"), options.build)
        self.out = Path(options.out)
        self.out.mkdir(parents=True, exist_ok=True)
        self.server = Server()

    def one(self, engine, probe, case=None, free=False):
        run, app, port = uuid.uuid4().hex[:8], self.device.app(engine), self.server.port
        self.device.adb("shell", "pm", "clear", app)
        self.server.clear()
        blocker = dict(rules=RULES, free=free, off=list(case.off), anyway=list(case.anyway)) if case else {}
        whole = lambda o: "http://%s" % o.replace("/", ":%d/%s/" % (port, case.name), 1)
        opens = [whole(o) for o in case.opens] if case else []
        if case:
            blocker |= dict(first=whole(case.first) if case.first else "", tap=case.tap)
        job = dict(run=run, probe=probe, base="http://localhost:%d" % port, requests=opens, hold_ms=4000, blocker=blocker, private=bool(case and case.private))
        log = self.tools.Log(self.device, run)
        try:
            self.device.adb("shell", "am", "start", "-W", "-n", app + "/com.plainbrowser.spike.engine.SpikeActivity", "--es", "job",
                            base64.b64encode(json.dumps(job).encode()).decode())
            log.wait("end", WAIT + 5 * len(opens) if case else 120)
        finally:
            log.close()
            self.device.adb("shell", "am", "force-stop", app)
        requests = self.server.of(case) if case else []
        name = "-".join(filter(None, [engine, probe, case and case.name, "free" if free else ""]))
        (self.out / (name + ".json")).write_text(json.dumps(dict(job=job, events=log.events, requests=requests), indent=1))
        if not judge.of(log.events, "end"):
            raise RuntimeError("%s did not come to its end" % name)
        return log.events, requests

    def case(self, engine, case):
        _, free = self.one(engine, "blocker", case, free=True)
        events, seen = self.one(engine, "blocker", case)
        lines, faults = judged(case, engine, arrived(case, seen), arrived(case, free), events)
        for event in judge.of(events, "asked"):
            address = urllib.parse.urlsplit(event["address"])
            if "/hit/" in address.path or event["answer"] != "LOAD":
                lines.append("    asked: %s %s as %s from %s%s: %s [%s]" % (event["who"], address.path, event["load"],
                             urllib.parse.urlsplit(event["source"]).hostname or "nobody", " at " + event["at"] if event["at"] else "", event["answer"], event["said"]))
        return lines, faults


def main():
    words = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    words.add_argument("--build", default="measure", choices=["debug", "measure"])
    words.add_argument("--out", default="build/blocker-runs")
    words.add_argument("--case", action="append")
    words.add_argument("--times", action="store_true", help="also how long the built engines load and match on this device")
    options = words.parse_args()
    runs, faults = Runs(options), []
    port = "tcp:%d" % runs.server.port
    runs.device.adb("reverse", port, port)
    try:
        print(json.dumps(runs.device.versions()))
        engine = "webview"
        runs.device.install(engine)
        for case in [c for c in CASES if not options.case or any(o in c.name for o in options.case)]:
            try:
                lines, wrong = runs.case(engine, case)
            except RuntimeError as error:
                lines, wrong = [], [str(error)]
            faults += wrong
            print("\n".join(["== %s, %s" % (engine, case.name)] + lines + ["FAULT " + w for w in wrong]), flush=True)
        if options.times:
            events, _ = runs.one(engine, "blocker-times")
            print("== %s, times through Kotlin and JNI" % engine)
            for event in judge.of(events, "times"):
                print("%s: %s" % (event["of"], ", ".join("%s %s" % pair for pair in event["is"].items())), flush=True)
        runs.device.uninstall(engine)
    finally:
        runs.device.adb("reverse", "--remove", port)
        runs.server.close()
    print("%d faults" % len(faults))
    sys.exit(1 if faults else 0)


if __name__ == "__main__":
    import run
    run.guarded(main)
