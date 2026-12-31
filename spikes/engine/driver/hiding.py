"""What the blocker hides, the switches apart, a private choice, and the first page of a launch: the cases K1 to K3, K7 and K8 of
docs/research/engine-frames-2026-12-28.md (docs/plan/02, 2.4 and SP-17).

  hiding.py [--build debug|measure] [--out <folder>] rules|start

ANDROID_SERIAL names the device. `rules`: K1, K2, K3, K8. `start`: K7. What was loaded is this server's own list. What is hidden the page reads
from its own styles and sends here. A control takes the thing under test away and goes through the same judge, which must then find the faults
that are named for it, and no others. All sites are names below localhost, over `adb reverse`; nothing here reaches the network.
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

ROOT = Path(__file__).resolve().parents[3]
GIF = base64.b64decode("R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7")
RULES = """||tracker.localhost^
##.general
###general-id
##.excepted
##.later
###later-id
##.changed
||listed.localhost^$document
good.localhost##.own
good.localhost#@#.excepted
quiet.localhost##.own
@@||quiet.localhost^$generichide
"""
BANNERS = "##.banner\n###banner-id\n"
AT_LOAD = [".general", "#general-id", ".excepted", ".own", ".banner", "#banner-id", ".nobodys"]
LATER = [".later", "#later-id", ".changed"]
VECTORS = json.loads((ROOT / "contract/vectors/browser/blocking-cases.json").read_text())["pages"]


def hidden(*names, ad=False):
    """What a page has to say: these are hidden and the others shown. [ad]: the listed picture is loaded."""
    return {name: name in names for name in AT_LOAD + LATER} | {"ad": ad}


ADS, BANNER = (".general", "#general-id", ".own", *LATER), (".banner", "#banner-id")


class Case:
    """[wanted]: site -> what its document has to say. [breaks]: for a control, the names that the judge must find wrong."""

    def __init__(self, name, wanted, page="good", private=False, breaks=None, vectors=None, **blocker):
        self.name, self.wanted, self.page, self.private, self.breaks, self.vectors = name, wanted, page, private, breaks, vectors
        self.blocker = {"hide": "all", "rules": RULES, "banners": BANNERS} | blocker


def from_vectors(number):
    """What the iPhone hides on a page that has no rules of its own, with the lists that the app ships."""
    case = VECTORS[number]
    off = {} if case["content_blocking"] else {"off": ["good.localhost"]}
    off |= {} if case["cookie_banners_blocked"] else {"banners_off": ["good.localhost"]}
    return Case("iphone-%d" % number, {"good": {s["name"]: s["hidden"] for s in case["shows"]}}, vectors=[s["name"] for s in case["shows"]], built=True, **off)


GOOD = ["good.localhost"]
ON = {"good": hidden(*ADS, *BANNER)}
CASES = [
    # K1: the three rows of the iPhone's cookieListsFollowCookieBannerBlocking.
    Case("both-on", ON),
    Case("banners-off", {"good": hidden(*ADS)}, banners_off=GOOD),
    Case("content-off", {"good": hidden(*BANNER, ad=True)}, off=GOOD),
    Case("all-off", ON, off=GOOD, banners_off=GOOD, breaks={*ADS, *BANNER, "ad"}),
    # K2: an exception stands in every case above; here generic rules are off for a site, and a frame of another site has its own rules.
    # `$generichide` of an ad list frees generic banner rules too. The pin's compiled cookie list says so: in blocklist-cookies-01.json the rule 270
    # lifts everything above it on jetzt.de (easylist's `@@||jetzt.de^$generichide`), and all 63 generic banner rules stand above it.
    Case("generic-off", {"quiet": hidden(".own")}, page="quiet"),
    Case("frame", ON | {"other": hidden(".general", "#general-id", ".excepted", *LATER, *BANNER)}, page="good/framed"),
    from_vectors(0), from_vectors(1),
    Case("no-script", ON, hide="none", breaks={*ADS, *BANNER}),
    # K3 is the later names of every case above.
    Case("no-watcher", ON, hide="once", breaks=set(LATER)),
    # K8
    Case("choice-regular", ON, private_off=GOOD),
    Case("choice-private", {"good": hidden(*BANNER, ad=True)}, private_off=GOOD, private=True),
    Case("choice-for-both", ON, off=GOOD, breaks={*ADS, "ad"}),
]


def element(name):
    return "<div %s='%s'>words</div>" % ("class" if name[0] == "." else "id", name[1:])


def document(case, site, port):
    """A page or a frame. It tells what is hidden after its later elements are there for a while."""
    names = case.vectors or AT_LOAD + LATER
    now = "".join(map(element, case.vectors or AT_LOAD))
    later = "" if case.vectors else """
        setTimeout(() => {
          document.body.insertAdjacentHTML('beforeend', %s);
          document.getElementById('changes').className = 'changed';
        }, 700);""" % json.dumps(element(".later") + "<section>" + element("#later-id") + "</section>")
    ad = "" if case.vectors else "<img src='http://tracker.localhost:%d/%s/ad/%s'><img src='/%s/own'>" % (port, case.name, site, case.name)
    return """<!doctype html><meta charset=utf-8><title>hiding</title><body>%s<div id=changes>words</div>%s<script>
        %s
        setTimeout(() => {
          const said = {};
          for (const name of %s) { const found = document.querySelector(name); said[name] = found ? getComputedStyle(found).display === 'none' : null; }
          fetch('/%s/report/%s', { method: 'POST', body: JSON.stringify(said) });
        }, 1900);
        </script>""" % (now, ad, later, json.dumps(names), case.name, site)


FIRST = {
    "words": "<!doctype html><meta charset=utf-8><title>first</title><body><p>A page with words.<img src='%s'>",
    # The picture is asked for at once, by the head of the page, while its end is still held back.
    "early": "<!doctype html><meta charset=utf-8><title>first</title><link rel=preload as=image href='%s'><body><p>A page with words.",
    "quiet": "<!doctype html><meta charset=utf-8><title>first</title><!--%s--><body><p>A page with nothing listed.",
    "colours": "<!doctype html><meta charset=utf-8><title>first</title><body style='background:#1f6f43'><img src='%s' style='opacity:0'>",
}


class Server:
    def __init__(self):
        self.lock = threading.Lock()
        self.clear()
        outer = self

        class Handler(BaseHTTPRequestHandler):
            def do_GET(self):
                body = self.rfile.read(int(self.headers.get("Content-Length") or 0))
                site = (self.headers.get("Host") or "").split(":")[0].split(".")[0]
                parts = urllib.parse.urlsplit(self.path).path.strip("/").split("/")
                with outer.lock:
                    outer.seen.append(dict(site=site, path="/".join(parts), at=time.time()))
                    if parts[1:2] == ["report"]:
                        outer.reports[parts[2]] = json.loads(body)
                kind, text = outer.answer(site, parts)
                text = text.encode() if isinstance(text, str) else text
                self.send_response(204 if kind == "nothing" else 200 if kind else 404)
                for key, value in {"Content-Type": kind or "text/plain", "Content-Length": str(len(text)), "Cache-Control": "no-store"}.items():
                    self.send_header(key, value)
                self.end_headers()
                self.wfile.write(text)

            do_POST = do_GET

            def log_message(self, *_):
                pass

        self.http = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.port = self.http.server_address[1]
        threading.Thread(target=self.http.serve_forever, daemon=True).start()

    def answer(self, site, parts):
        if parts[0] == "first" and len(parts) > 1 and parts[1] in FIRST:
            return "text/html", FIRST[parts[1]] % ("http://tracker.localhost:%d/first/ad%s" % (self.port, "".join("/" + p for p in parts[2:])))
        if parts[-1] == "own" or "ad" in parts[1:2]:
            return "image/gif", GIF
        case = next((c for c in CASES if c.name == parts[0]), None)
        if case is None or len(parts) < 2 or parts[1] == "report":
            return ("text/plain", "") if case else (None, "")
        text = document(case, site, self.port)
        if parts[1] == "framed":
            text += "<iframe src='http://other.localhost:%d/%s/page'></iframe>" % (self.port, case.name)
        return "text/html", text

    def clear(self):
        with self.lock:
            self.seen, self.reports = [], {}

    def close(self):
        self.http.shutdown()
        self.http.server_close()


def said(case, seen, reports):
    """What each document said, with the server's own word for the picture."""
    paths = {r["path"] for r in seen}
    own = "%s/own" % case.name in paths
    return {site: None if site not in reports else reports[site] | ({} if case.vectors else {"ad": "%s/ad/%s" % (case.name, site) in paths, "own": own}) for site in case.wanted}


def differs(case, told):
    """Names that are not as wanted; `void` where a document said nothing, had not the element, or did not even load its own picture."""
    wrong, void = set(), []
    for site, wanted in case.wanted.items():
        if told[site] is None:
            void.append("%s said nothing" % site)
            continue
        if not case.vectors and not told[site]["own"]:
            void.append("%s did not load its own picture" % site)
        for name, want in wanted.items():
            if told[site].get(name) is None:
                void.append("%s had no %s" % (site, name))
            elif told[site][name] != want:
                wrong.add(name)
    return wrong, void


def judged(case, engine, told):
    """(line, faults)."""
    wrong, void = differs(case, told)
    text = "%s %s: " % (engine, case.name)
    if void:
        return text + "void", [text + "; ".join(void)]
    if case.breaks is not None:
        if wrong == case.breaks:
            return text + "the control fails as it must (%d names)" % len(wrong), []
        return text + "the control", [text + "the judge should find %s, and found %s" % (sorted(case.breaks), sorted(wrong))]
    count = sum(len(w) for w in case.wanted.values())
    return text + ("%d answers as on the iPhone" % count if not wrong else "wrong"), [text + "not as wanted: " + ", ".join(sorted(wrong))] if wrong else []


class Launch:
    """One launch of the app. [clears]: as after an install. [waits]: the page is opened when the blocker says it is ready. [kills]: the app ends
    itself with SIGKILL so many ms after its probe began. [must]: the listed picture never comes; None: an open question; False: the control."""

    def __init__(self, name, page="words", clears=False, waits=True, kills=None, must=True, free=False):
        self.name, self.page, self.clears, self.waits, self.kills, self.must, self.free = name, page, clears, waits, kills, must, free


LAUNCHES = [
    Launch("first launch", clears=True), Launch("later launch"), Launch("later launch, nobody waits", waits=False, must=None),
    Launch("first launch, nobody waits", clears=True, waits=False, must=None),
    Launch("first launch, ended early", clears=True, kills=250, must=None), Launch("after an early end"),
    Launch("first launch, colours alone", page="colours", clears=True), Launch("later launch, colours alone", page="colours"),
    Launch("later launch, nothing is blocked", free=True, must=False),
]


def judged_launch(launch, engine, events, seen):
    first = lambda kind: next((e for e in events if e["kind"] == kind), None)
    text = "%s, %s: " % (engine, launch.name)
    if len(judge.of(events, "created")) != 1:
        return text + "started %d times" % len(judge.of(events, "created")), [text + "the system started the app again by itself"]
    asked, ready, opens = first("guard asked"), first("guard ready"), first("opens")
    waited = "the blocker was ready %d ms after it was asked for" % (ready["ms"] - asked["ms"]) if asked and ready else "the blocker was never ready"
    if launch.kills is not None:
        return text + "killed itself (SIGKILL), " + waited, [] if first("kills itself") else [text + "it did not kill itself"]
    paths = [r["path"] for r in seen]
    text += "" if any(e["address"].endswith("/first/" + launch.page) for e in judge.of(events, "asked")) else "[the page itself was not asked about] "
    if not opens or "first/" + launch.page not in paths:
        return text + "void", [text + "the page never came; " + waited]
    came = "first/ad" in paths
    painted = first("painted")
    line = text + "%s; the page was opened at %d ms (%s), painted %s; the listed picture %s" % (
        waited, opens["ms"], opens["why"], "at %d ms" % painted["ms"] if painted else "never told", "came" if came else "never came")
    if launch.must is False:
        return line + ", as the control must", [] if came else [text + "the control did not load the picture: the page proves nothing"]
    if not came and not any(e.get("address", "").endswith("/first/ad") and e["answer"] != "LOAD" for e in judge.of(events, "asked")):
        return line, [text + "nobody was asked about the picture: it may never have been tried"]
    if launch.must and (came or launch.waits and opens["why"] != "the blocker is ready"):
        return line, [text + ("the listed picture came" if came else "the first page had to give up waiting")]
    return line, []


class Runs:
    def __init__(self, options):
        import run
        self.tools = run
        self.device = run.Device(os.environ.get("ANDROID_SERIAL") or sys.exit("set ANDROID_SERIAL"), options.build)
        self.out = Path(options.out)
        self.out.mkdir(parents=True, exist_ok=True)
        self.server = Server()

    def one(self, engine, name, probe, clears, until, limit=15, **job):
        app, run = self.device.app(engine), uuid.uuid4().hex[:8]
        if clears:
            self.device.adb("shell", "pm", "clear", app)
        self.server.clear()
        job = dict(run=run, probe=probe, base="http://localhost:%d" % self.server.port, **job)
        log = self.tools.Log(self.device, run)
        try:
            self.device.adb("shell", "am", "start", "-W", "-n", app + "/com.plainbrowser.spike.engine.SpikeActivity", "--es", "job", base64.b64encode(json.dumps(job).encode()).decode())
            log.wait(until, limit)
            if until != "end":
                log.watch(1.5)      # whether the system starts it again by itself
        finally:
            log.close()
            self.device.adb("shell", "am", "force-stop", app)
        seen, reports = list(self.server.seen), dict(self.server.reports)
        (self.out / ("%s-%s.json" % (engine, name.replace(", ", "-").replace(" ", "-")))).write_text(json.dumps(dict(job=job, events=log.events, seen=seen, reports=reports), indent=1))
        return log.events, seen, reports

    def rules(self, engine):
        for case in CASES:
            site, _, path = case.page.partition("/")
            address = "http://%s.localhost:%d/%s/%s" % (site, self.server.port, case.name, path or "page")
            events, seen, reports = self.one(engine, case.name, "hide", True, "end", requests=[address], hold_ms=2600, private=case.private, blocker=case.blocker)
            line, faults = judged(case, engine, said(case, seen, reports))
            how = {e["how"] for e in judge.of(events, "hidden") if e["how"]}
            yield line + (" [sheet: %s]" % ", ".join(sorted(how)) if how else ""), faults

    def start(self, engine):
        for launch in LAUNCHES:
            blocker = {"rules": RULES, "free": launch.free, "waits": launch.waits, "limit": 4000} | ({"kill_ms": launch.kills} if launch.kills is not None else {})
            events, seen, _ = self.one(engine, launch.name, "first page", launch.clears, "end" if launch.kills is None else "kills itself",
                                       requests=["http://good.localhost:%d/first/%s" % (self.server.port, launch.page)], hold_ms=1500, blocker=blocker)
            yield judged_launch(launch, engine, events, seen)


def main():
    words = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    words.add_argument("--build", default="measure", choices=["debug", "measure"])
    words.add_argument("--out", default="build/engine-frames-proof/hiding")
    words.add_argument("part", choices=["rules", "start"])
    options = words.parse_args()
    runs, faults, port = Runs(options), [], None
    port = "tcp:%d" % runs.server.port
    runs.device.adb("reverse", port, port)
    try:
        print(json.dumps(runs.device.versions()))
        engine = "webview"
        runs.device.install(engine)
        try:
            for line, wrong in getattr(runs, options.part)(engine):
                print("\n".join([line] + ["  FAULT " + w for w in wrong]), flush=True)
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
