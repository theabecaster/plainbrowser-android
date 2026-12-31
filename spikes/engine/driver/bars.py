"""The bars over a page, on the device that ANDROID_SERIAL names (docs/research/engine-bars-2026-12-28.md).

  bars.py [--pages <folder>] [--out <folder>] <part>...

  exact     the eye against an edge put at known places, and shown for 1, 2 and 3 frames
  finger    the page's way under a slow finger and a short fling: view at rest, view going with the finger, and that with the touches put back
  flight    the page's own fling at three speeds, up and down: view at rest against view going along; the shell gives the lost speed back
  listen    the same on a page that has a say in every touch
  stop      a second finger that stops the fling, 17 and 250 ms after the first one left
  plain     bottom bar over a plain view without an engine: what the phone and the method cost
  controls  motions with one fault each; every one must be seen
  rest      the footer's last place after a bar that came back, away from the page's start; and with the engine told of the bars 12 frames late
  after     as flight, but the band goes only once the finger has left, without a cure; the page's header against the band
  again     a new finger while that band is on its way: it goes on, or it waits
  pages-1   the first five of the ten reference pages: 4 collapses and 4 expands each
  pages-2   the other five
  pages-3   their controls on /footer, and the rest at the bar's exact end beside the one within a pixel
  pages-columns   that page alone: in run 5 it had no white ground, so its empty strip could not be told
  moments-footer, moments-long   when the page of an expand gets its new size: as it was, and in three other ways
  arrive-1, arrive-2   the expands of the ten pages with the chosen moment, 2 frames before the bar arrives, and the old moment on the first as the control
  arrive-slow   the same on a page that is busy for 100 ms at every new size: recorded, not judged
  pill-footer, pill-long, pill-pictures   the six ways between shown, pill and gone: with both ways to grow
  pill-end  the end of a collapse at the pill: the page told at the bar's exact end, within a pixel of it, and 2 frames before the bar arrives
  turn      the snap of an expand turns round right after the page was told its new size
  show-footer, show-long, show-pictures   videos of the same for a person's eye, with a bar that looks like one and the page's own ground
  power     whether the phone's own power meter answers the shell

Every part prints short lines, and the records go to --out. It installs the spike's app and the eye's file, and takes them away again, also after TERM.
"""
import argparse
import base64
import json
import os
import re
import signal
import subprocess
import sys
import time
import uuid
from pathlib import Path
from statistics import median

import bars_judge as judge
import judge as spike_judge
import run
import tied

HERE = Path(__file__).resolve().parent.parent
WIDE = 672                      # the mirror: two pixels of a screen 1344 across are one
TRIES = 5
run.MIRROR = WIDE
FINGERS = [("still", dict(moves=False)), ("view", dict(touch="view")), ("screen", dict(touch="screen"))]
BOTTOM = dict(top_shown=0, top_gone=0, bottom_shown=102, bottom_gone=0)         # iOS: pill 48, gap 6, button bar 48
TOP = dict(top_shown=120, top_gone=56, bottom_shown=0, bottom_gone=0)
KINDS = [("slow drag", dict(way=150, ms=700, rest=60)), ("drag", dict(way=170, ms=300)), ("short fling", dict(way=60, ms=80)), ("long fling", dict(way=230, ms=110))]


TEN = ["/long", "/article", "/sticky-header", "/fixed-header", "/footer", "/place/images", "/place/columns", "/big", "/checkout", "/video"]
# What the ten pages get, alike for both engines: a strip at the bottom in a colour of its own (`/footer` has its own footer), room to scroll where a page is too short for the motions,
# and a script that tells of the viewport and of the page's place whenever a scroll or a change of size is over.
STRIP = '<div style="position:fixed;left:0;right:0;bottom:0;height:4px;margin:0;background:#00FFC8;z-index:2147483647;pointer-events:none"></div>'
TELL = """<script>{
const root = document.documentElement, room = 2800, units = ['vh', 'svh', 'lvh', 'dvh'].map((unit) => {
  const it = document.createElement('div'); it.style = `position:fixed;top:0;left:0;width:0;visibility:hidden;pointer-events:none;height:100${unit}`; root.append(it); return it; });
let tail = 0;
const tell = (kind) => fetch('/place-note?' + encodeURIComponent(JSON.stringify({ kind, tail, inner: innerHeight, units: units.map((it) => it.offsetHeight),
  y: Math.round(scrollY), most: root.scrollHeight - innerHeight, at: performance.timeOrigin + performance.now() })));
addEventListener('load', () => {
  tail = Math.max(0, room - (root.scrollHeight - innerHeight));
  if (tail) root.style.paddingBottom = tail + 'px';
  tell('load');
});
addEventListener('resize', () => tell('resize'));
document.addEventListener('scrollend', () => tell('scrollend'));
}</script>"""


SLOW = "<script>addEventListener('resize', () => { for (const end = performance.now() + 100; performance.now() < end;); });</script>"


# Pictures from edge to edge, one below the other: wherever the page stands, one lies at its lower edge.
PICTURES = """<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><style>body{margin:0;background:#fff}svg{display:block;width:100%%}</style></head><body>%s""" % "".join(
    '<svg viewBox="0 0 40 30"><rect width="40" height="30" fill="hsl(%d 45%% 32%%)"/><path d="M0 30L12 10 20 22 28 14 40 30z" fill="hsl(%d 45%% 22%%)"/><circle cx="31" cy="7" r="3" fill="hsl(%d 60%% 70%%)"/></svg>' % (h, h, h)
    for h in range(0, 24 * 47, 47))


def lent(exported, folder):
    """The ten pages again, under `/bars`, with what this probe needs in them. They come from the same files, and nothing comes from the net."""
    folder.mkdir(parents=True, exist_ok=True)
    routes = []
    if (exported / "index.json").exists():
        for route in json.loads((exported / "index.json").read_text())["routes"]:
            if route["request"] in TEN:
                answer = next(a for a in route["answers"] if a["when"] == "first")
                name = answer["body"]["file"]
                text = (exported / name).read_text()
                if not re.search(r"(?:^|[}>;,\s])(?:html|body)\s*(?:,[^{}<]*)?\{[^}<]*background", text):
                    text = re.sub(r"(<head[^>]*>|<!doctype html>)", lambda m: m[0] + "<style>html{background:#fff}</style>", text, count=1, flags=re.I)
                more = ("" if route["request"] == "/footer" else STRIP) + TELL
                at = text.lower().rfind("</body>")
                text = text + more if at < 0 else text[:at] + more + text[at:]
                (folder / name).write_text(text)
                routes.append(dict(request="/bars" + route["request"], answers=[dict(answer, body=dict(file=name))]))
                if route["request"] == "/long":
                    # The same page, but it is busy for 100 ms at every new size.
                    (folder / "slow.html").write_text(text.replace(TELL, SLOW + TELL))
                    routes.append(dict(request="/bars/slow", answers=[dict(answer, body=dict(file="slow.html"))]))
                if route["request"] in ("/long", "/footer"):
                    # For a person's eye: without our strip and our script.
                    show = "show-" + name
                    (folder / show).write_text(text.replace(STRIP, "").replace(TELL, ""))
                    routes.append(dict(request="/bars/show" + route["request"], answers=[dict(answer, body=dict(file=show))]))
                if route["request"] == "/long":
                    for request, file, more in (("/bars/pictures", "pictures.html", STRIP + TELL), ("/bars/show/pictures", "show-pictures.html", "")):
                        (folder / file).write_text(PICTURES + more)
                        routes.append(dict(request=request, answers=[dict(answer, body=dict(file=file))]))
    (folder / "index.json").write_text(json.dumps(dict(routes=routes)))
    return folder


class Bars:
    def __init__(self, options, lend=lent):
        self.device = run.Device(os.environ.get("ANDROID_SERIAL") or sys.exit("set ANDROID_SERIAL"), "measure")
        self.engines, self.out = ["webview"], Path(options.out)
        self.out.mkdir(parents=True, exist_ok=True)
        self.reversed, self.eye, self.number, self.begun = set(), None, 0, time.time()
        self.pages = lend(Path(options.pages), self.out / "pages")
        folders = [run.OWN, self.pages] + ([Path(options.pages)] if (Path(options.pages) / "index.json").exists() else [])
        self.server = tied.detached([HERE / "server/build/install/server/bin/server", *folders])
        try:
            self.control = "http://localhost:" + self.server.stdout.readline().split()[1]
            self.versions = self.device.versions()
            self.size = [int(n) for n in self.device.adb("shell", "wm", "size").decode().split()[-1].split("x")]
            self.scale, self.height = WIDE / self.size[0], self.size[1] * WIDE // self.size[0] // 2 * 2
            self.eye = run.Eye(self.device)
            for engine in self.engines:
                self.device.install(engine)
        except BaseException:
            self.close()
            raise
        print("screen %dx%d, engines %s" % (*self.size, {e: self.versions[e] for e in self.engines}), flush=True)

    hook = None         # hears the app's events while a run goes on: for what has to be done from outside the app
    ask, unreverse = run.Spike.ask, run.Spike.unreverse

    def close(self):
        """Every step is tried, whatever became of the others."""
        steps = [self.eye.close] if self.eye else []
        steps += [lambda e=e: self.device.uninstall(e) for e in self.engines] + [lambda p=p: self.unreverse(p) for p in list(self.reversed)]
        for step in steps + [lambda: tied.let_end(self.server)]:
            try:
                step()
            except Exception as error:
                print("NOT CLEANED UP: %s" % type(error).__name__)

    def look(self, across=(WIDE // 5, WIDE * 4 // 5), other=24):
        """Some columns of the screen, and the corner that changes with every frame."""
        eye = self.eye
        eye.other.clear()
        eye.reader.process.stdin.write("columns %s 2,%d %d\n" % (",".join(map(str, across)), self.height - 3, other))
        eye.reader.process.stdin.flush()
        end = time.time() + 10
        while eye.other[:1] != ["columns %d" % len(across)]:
            if time.time() > end:
                raise RuntimeError("the eye did not take its columns: %s" % eye.other[:5])
            time.sleep(0.01)
        eye.lines[:] = []

    def wait(self, log, app, seconds, bars):
        """Until the app's end, and no longer than its motions can take. Says what it waited for: an app that died is not waited for."""
        end, asked, heard = time.time() + seconds, time.time() + 3, (0, time.time())
        # Every motion tells of itself as it begins, lifts and ends. So no silence is longer than the longest of them, but for the start.
        silence = 8 + max((m["ms"] + m.get("rest", 0) + m["coast"] for m in bars.get("motions", [])), default=0) / 1000
        while time.time() < end:
            time.sleep(0.1)
            log.read()
            if self.hook:
                self.hook(log.events)
            if log.crashed:
                raise RuntimeError("the app crashed: " + log.crashed)
            kinds = [e["kind"] for e in log.events]
            if "end" in kinds:
                return
            stuck = spike_judge.of(log.events, "stuck")
            if stuck:
                raise RuntimeError("the page never said `%s`, %d ms after its load; the app's events: %s" % (stuck[0]["for"], stuck[0]["after"], kinds))
            died = spike_judge.of(log.events, "died")
            if died:
                raise RuntimeError("the app died of %s, in %s" % (died[0]["of"], died[0]["in"]))
            if time.time() > asked:
                asked = time.time() + 3
                if not self.device.adb("shell", "pidof %s || true" % app).strip():
                    raise RuntimeError("the app's process is gone; its last events: %s" % kinds[-3:])
            if len(log.events) != heard[0]:
                heard = len(log.events), time.time()
            elif time.time() - heard[1] > silence:
                break
        over = [e["name"] for e in spike_judge.of(log.events, "motion over")]
        raise RuntimeError("no end after %d s, silent for the last %d; %d of %d motions over%s; its last events: %s" % (
            time.time() - end + seconds, time.time() - heard[1], len(over), len(bars.get("motions", [])), ", the last one " + over[-1] if over else "", kinds[-3:]))

    def run(self, engine, page, bars, seconds, **looks):
        """One start of the app with its motions. Gives the record: the app's events on the eye's clock, and the eye's pictures."""
        name, app = uuid.uuid4().hex[:8], self.device.app(engine)
        self.device.adb("shell", "am", "force-stop", app)
        served = self.ask("/begin")
        port = served["port"]
        self.device.adb("reverse", "tcp:%d" % port, "tcp:%d" % port)
        self.reversed.add(port)
        job = dict(run=name, probe=bars.get("probe", "bars"), base="http://localhost:%d" % port, requests=[page] if isinstance(page, str) else page, bars=bars)
        self.look(**looks)
        log = run.Log(self.device, name)
        try:
            self.device.adb("shell", "am", "start", "-W", "-n", app + "/com.plainbrowser.spike.engine.SpikeActivity", "--es", "job",
                            base64.b64encode(json.dumps(job).encode()).decode())
            self.wait(log, app, seconds, bars)
        finally:
            log.close()
            (self.out / ("%03d-%s-%s-events.json" % (self.number + 1, engine, bars.get("name", "motions")))).write_text(json.dumps(log.events))
        time.sleep(0.2)
        lines, self.eye.lines[:] = list(self.eye.lines), []
        self.device.adb("shell", "am", "force-stop", app)
        served = self.ask("/end?%d" % served["run"])
        self.unreverse(port)
        self.number += 1
        self.last = record = dict(engine=engine, job=job, events=log.events, lines=lines, notes=served["notes"], scale=self.scale, height=self.height)
        (self.out / ("%03d-%s-%s.json" % (self.number, engine, bars.get("name", "motions")))).write_text(json.dumps(record))
        version = [e["version"] for e in spike_judge.of(log.events, "ready")]
        if len(version) != 1 or not self.versions[engine] or not spike_judge.same_version(version[0], self.versions[engine]):
            raise RuntimeError("another engine than asked for: %s" % version)
        return record


def motions(record):
    """The record cut into its motions."""
    from_ = spike_judge.of(record["events"], "created")[0]["from"]
    room = spike_judge.of(record["events"], "room")[0]
    page = spike_judge.of(record["events"], "first frame")[0]["page"]
    pane = page[1] * record["scale"], (page[1] + page[3]) * record["scale"]
    colors = dict(judge.COLORS, **{name: int(code[1:], 16) for name, code in record["job"]["bars"].get("colors", {}).items()})
    pictures = [dict(judge.picture(line, colors), height=record["height"]) for line in record["lines"] if line.startswith("L ")]      # a last one of the eye's other kind can still be on its way
    found, now = [], None
    for event in record["events"]:
        if event["kind"] == "motion":
            now = dict(name=event["name"], start=event["ms"] + from_, moves=[])
        elif event["kind"] == "moves" and now:
            now["moves"] += [[at + from_, *rest] for at, *rest in event["at"]]
        elif event["kind"] == "lifted" and now:
            now["lifted"], now["told"], now["was"] = event["at"] + from_, event.get("told", 0), event.get("was", 0)
        elif event["kind"] == "second" and now:
            now["second"] = event["at"] + from_
        elif event["kind"] == "second over" and now:
            now["second_over"] = event["at"] + from_
        elif event["kind"] == "motion over" and now:
            now["end"] = event["ms"] + from_
            now["pictures"] = [p for p in pictures if now["start"] <= p["at"] <= now["end"]]
            now["room"], now["scale"], now["pane"] = room, record["scale"], pane
            now["up"] = not record["job"]["bars"]["motions"][len(found)].get("back", False)
            found.append(now)
            now = None
    return found


def edge(motion, which, step):
    """[(ms, place)] of the bar's or the band's edge in the pictures, and where the app put it, in the mirror's pixels from the pane's top."""
    seen = [(p["at"], judge.places(p["columns"][0], p["height"], step)[which]) for p in motion["pictures"]]
    seen = [(at, y) for at, y in seen if y is not None]
    room, scale = motion["room"], motion["scale"]
    put = [(m[0], (m[2] if which == "band" else room["height"] - m[3]) * scale) for m in motion["moves"]]
    if not seen:
        return [], put
    return seen, [(at, y + motion["pane"][0]) for at, y in put]


def rested(motion):
    """When the app called the rest: the first of its frames with that word. The bar may go on for its last pixel."""
    return next((m[0] for m in motion["moves"] if m[5]), motion["moves"][-1][0])


def pace(motion):
    times = [p["at"] for p in motion["pictures"]]
    return judge.rate(times)


def finger_part(bars, engine, density):
    plan = []
    for turn in range(12):
        for name, how in FINGERS[::-1 if turn % 2 else 1]:
            plan.append(dict(name="fling " + name, way=60, ms=80, coast=1100, **how))
        if turn % 4 == 0:
            for name, how in FINGERS:
                plan.append(dict(name="slow " + name, way=150, ms=700, rest=60, coast=500, **how))
    step = judge.RULER * density * bars.scale
    record = bars.run(engine, "/spike/ruler", dict(TOP, name="finger", motions=plan), 90)
    ways, void = {}, 0
    for motion in motions(record):
        found = judge.finger(motion, step)
        if found is None or pace(motion) < judge.RATE or found["lost"]:
            void += 1
            continue
        ways.setdefault(motion["name"], []).append([found[k] / bars.scale / density for k in ("drag", "fling")])
    print("%s: the page's way on the screen in dp; finger 60 in 80 ms (fling) or 150 in 700 (slow), the view goes 64 up; %d motions void" % (engine, void))
    middle = {}
    for name in sorted(ways):
        drag, fling = zip(*ways[name])
        middle[name] = median(fling)
        print("  %-13s %2d: under the finger %5.1f (%.1f to %.1f), after it %6.1f (%.1f to %.1f)" % (
            name, len(drag), median(drag), min(drag), max(drag), median(fling), min(fling), max(fling)))
    # The view itself goes on to its rest after the finger: that part of the way is the shell's, and taken off below.
    if "fling still" in middle:
        for name in ("fling view", "fling screen"):
            if name in middle:
                rest = 64 - max(0, 60 - (spike_judge.of(record["events"], "room")[0]["slop"] / density))
                print("  %s: the page's own fling %.1f dp, %.0f %% of the one under a view at rest (90 to 110 passes)" % (
                    name, middle[name] - rest, 100 * (middle[name] - rest) / max(1, middle["fling still"])))
    return record


SPEEDS = [("slow", dict(way=60, ms=80, coast=650)), ("middle", dict(way=110, ms=80, coast=900)), ("fast", dict(way=170, ms=80, coast=1200))]
STOPS = 17, 250                 # ms after the first finger left


def flights(bars, engine, density, page, name, plan, seconds):
    """{motion's name: [flight]}, lengths in dp."""
    step = judge.RULER * density * bars.scale
    record = bars.run(engine, page, dict(TOP, name=name, motions=plan), seconds)
    all_, found, void, told = motions(record), {}, 0, []
    lags = [judge.lag(put, seen) for seen, put in (edge(m, "band", step) for m in all_) if seen and len({y for _, y in put}) > 5]
    if not lags:
        raise RuntimeError("no motion of the band was seen, so the eye's lag is not known")
    for motion in all_:
        flight = judge.flight(motion, step, median(lags)) if pace(motion) >= judge.RATE else None
        if flight and motion.get("second_over"):
            again = judge.again(motion, step, median(lags))
            flight = again and dict(flight, again=dict(again, drag=again["drag"] / bars.scale / density, fling=again["fling"] / bars.scale / density))
        if motion["told"]:
            told.append(100 * motion["told"] / motion["was"])
        if flight is None:
            void += 1
            continue
        for key in ("fling", "under", "after_second"):
            flight[key] = None if flight[key] is None else flight[key] / bars.scale / density
        found.setdefault(motion["name"], []).append(flight)
    print("%s, %s: %d motions, %d void; the eye is %d ms behind (%d to %d)%s" % (engine, page, len(all_), void, median(lags), min(lags), max(lags),
          "; speed told to the engine: %.0f to %.0f %% of the finger's" % (min(told), max(told)) if told else ""))
    return found


def compare(name, found, right):
    """One line: a fling against the page's own one. Says whether way and time are within 10 %."""
    if not found or not right:
        return print("  %-20s no motion to judge" % name)
    way, time_, own_way, own_time = (median(f[k] for f in all_) for all_ in (found, right) for k in ("fling", "time"))
    a, b = 100 * way / own_way, 100 * time_ / own_time
    print("  %-20s %d: way %6.1f dp (%.1f to %.1f) = %4.0f %% of %.1f; time %4.0f ms (%.0f to %.0f) = %4.0f %% of %.0f; under the finger %.1f, own %.1f; stood %d of 12 pictures, own %d  %s" % (
        name, len(found), way, min(f["fling"] for f in found), max(f["fling"] for f in found), a, own_way,
        time_, min(f["time"] for f in found), max(f["time"] for f in found), b, own_time,
        median(f["under"] for f in found), median(f["under"] for f in right), median(f["stood"] for f in found), median(f["stood"] for f in right),
        "within 10 %" if 90 <= a <= 110 and 90 <= b <= 110 else "OUTSIDE"))


def flight_part(bars, engine, density):
    along = dict(touch="view", **(dict(cure="up") if engine == "webview" else {}))
    # First away from the page's start, so that a fling down has somewhere to go.
    plan = [dict(SPEEDS[2][1], name="away", moves=False)] * 2
    for turn in range(5):
        for speed, how in SPEEDS:
            for back in (False, True):
                pair = [dict(how, name="%s %s own" % (speed, "down" if back else "up"), back=back, moves=False),
                        dict(how, name="%s %s along" % (speed, "down" if back else "up"), back=back, **along)]
                plan += pair[::-1] if turn % 2 else pair
    found = flights(bars, engine, density, "/spike/ruler", "flight", plan, 100)
    for speed, _ in SPEEDS:
        for way in ("up", "down"):
            compare("%s %s" % (speed, way), found.get("%s %s along" % (speed, way)), found.get("%s %s own" % (speed, way)))


def after_part(bars, engine, density):
    """The band goes only once the finger has left with a fling; the engine gets no cure."""
    plan = [AWAY] * 2
    for turn in range(5):
        for speed, how in SPEEDS:
            for back in (False, True):
                pair = [dict(how, name="%s %s own" % (speed, "down" if back else "up"), back=back, moves=False),
                        dict(how, name="%s %s after" % (speed, "down" if back else "up"), back=back, after=True)]
                plan += pair[::-1] if turn % 2 else pair
    middle = SPEEDS[1][1]
    plan += [dict(middle, name="late-band", after=True, control="late-band"), dict(SPEEDS[0][1], name="with", touch="view")] * 2
    found = flights(bars, engine, density, "/spike/ruler-head", "after", plan, 110)
    for speed, _ in SPEEDS:
        for way in ("up", "down"):
            after, own = (found.get("%s %s %s" % (speed, way, kind), []) for kind in ("after", "own"))
            compare("%s %s" % (speed, way), after, own)
            if after and own:
                heads, strays = [f["head"] for f in after], judge.strays([f["course"] for f in after], [f["course"] for f in own]) / bars.scale / density
                free = max(5, 0.05 * median(f["fling"] for f in own))
                print("  %20s header off the band by %s rows  %s; from its own fling's course by at most %.1f dp (%.1f are free)  %s" % (
                    "", " ".join("%+d" % h if h is not None else "?" for h in heads), "ok" if all(h is not None and abs(h) <= 1 for h in heads) else "OUTSIDE",
                    strays, free, "ok" if strays <= free else "OUTSIDE"))
    heads = [f["head"] for f in found.get("late-band", [])]
    faults = told("late-band", bool(heads) and all(h is not None and abs(h) > 1 for h in heads), "header off the band by %s rows" % heads)
    flings, own = [f["fling"] for f in found.get("with", [])], [f["fling"] for f in found.get("slow up own", [])]
    return faults + told("with the finger, no cure", bool(flings and own) and all(not 90 <= 100 * f / median(own) <= 110 for f in flings), "fling %s dp" % " ".join("%.1f" % f for f in flings))


def again_part(bars, engine, density):
    """A new finger, 100 ms after the first one left with a fling: the band is on its way. It goes on, or it waits for the finger to leave."""
    how = dict(way=110, ms=80, coast=1300, stop=100, second_way=90, second_ms=200)
    kinds = [("own", dict(moves=False)), ("goes on", dict(after=True)), ("waits", dict(after=True, waits=True))]
    plan = [AWAY] * 2
    for turn in range(6):
        for back in (False, True):
            plan += [dict(how, name="%s %s" % (name, "down" if back else "up"), back=back, **kind) for name, kind in kinds[::-1 if turn % 2 else 1]]
    found = flights(bars, engine, density, "/spike/ruler-head", "again", plan, 90)
    for way in ("up", "down"):
        own = [f["again"] for f in found.get("own " + way, [])]
        if len(own) < 4:
            print("  %s: only %d own motions" % (way, len(own)))
            return 1
        drag, fling = (median(f[k] for f in own) for k in ("drag", "fling"))
        print("  %-13s %d: the page under the new finger %.1f dp, after it %.1f dp" % ("own " + way, len(own), drag, fling))
        for name in ("goes on", "waits"):
            all_ = found.get("%s %s" % (name, way), [])
            if len(all_) < 4:
                print("  %-13s only %d motions" % (name + " " + way, len(all_)))
                continue
            d, f = (median(x["again"][k] for x in all_) for k in ("drag", "fling"))
            part = 100 * f / max(1, fling)
            fine = abs(d - drag) <= 2 and 90 <= part <= 110
            print("  %-13s %d: under it %.1f dp (%+.1f), after it %.1f dp = %.0f %%; the band goes at most %d rows meanwhile; header off by at most %s rows  %s" % (
                name + " " + way, len(all_), d, d - drag, f, part, max(x["again"]["band"] for x in all_), max((abs(x["head"]) for x in all_ if x["head"] is not None), default="?"), "ok" if fine else "OUTSIDE"))
    return 0


def listen_part(bars, engine, density):
    if engine != "webview":
        return
    middle, cures = SPEEDS[1][1], [("own", dict(moves=False)), ("up", dict(cure="up")), ("cancel", dict(cure="cancel"))]
    plan = [dict(middle, name=name, **how) for turn in range(5) for name, how in cures[::-1 if turn % 2 else 1]]
    found = flights(bars, engine, density, "/spike/ruler-touch", "listen", plan, 40)
    for name in ("up", "cancel"):
        compare("finger's end: " + name, found.get(name), found.get("own"))


def stop_part(bars, engine, density):
    kinds = [("own", dict(moves=False)), ("along", dict(cure="up") if engine == "webview" else {})]
    plan = []
    for turn in range(12):
        for stop in STOPS:
            for name, how in kinds[::-1 if turn % 2 else 1]:
                back = turn % 4 > 1
                plan.append(dict(way=170, ms=80, coast=600, name="%s %d" % (name, stop), stop=stop, back=back, **how))
    found = flights(bars, engine, density, "/spike/ruler", "stop", [dict(SPEEDS[2][1], name="away", moves=False)] * 2 + plan, 75)
    for stop in STOPS:
        own, along = ([f for f in found.get("%s %d" % (name, stop), []) if f["stopped"] is not None] for name in ("own", "along"))
        if len(own) < 10 or len(along) < 10:
            print("  second finger after %3d ms: too few to judge, %d and %d" % (stop, len(own), len(along)))
            continue
        for name, all_ in (("own", own), ("along", along)):
            print("  second finger after %3d ms, %-5s %d: stands after %s pictures; the page goes on for %.1f dp (most %.1f)" % (
                stop, name, len(all_), " ".join(str(f["stopped"]) for f in all_), median(f["after_second"] for f in all_), max(f["after_second"] for f in all_)))
        most, own_most = (max(f["stopped"] for f in all_) for all_ in (along, own))
        print("  %s after %d ms: the slowest stop %d pictures, own %d (one more passes, and own at most 5)" % ("ok     " if most <= own_most + 1 and own_most <= 5 else "OUTSIDE", stop, most, own_most))


def bottom_plan(rounds):
    plan = []
    for turn in range(rounds):
        for name, how in KINDS:
            for back in (False, True):
                plan.append(dict(how, name="%s %s" % ("expand" if back else "collapse", name), back=back, coast=450))
    return plan


def plain_part(bars, engine, density):
    record = bars.run(engine, "/spike/quick", dict(BOTTOM, name="plain", plain=True, motions=bottom_plan(5)), 90)
    step = judge.RULER * density * bars.scale
    bad = of = drops = moved = void = 0
    rates = []
    for motion in motions(record):
        seen, put = edge(motion, "bar", step)
        rates.append(pace(motion))
        if rates[-1] < judge.RATE or len(seen) < 10:
            void += 1
            continue
        found = judge.dropped(put, seen)
        of, bad, drops, moved = of + 1, bad + bool(found), drops + len(found), moved + len(seen)
    print("%s's app, plain view: %d motions, %d of them with a dropped frame, %d such frames of %d pictures; %d void; %.0f pictures a second (least %.0f)" % (
        engine, of, bad, drops, moved, void, median(rates), min(rates)))
    return bad, of


def told(name, seen, what):
    """One control's line. Gives the faults: 1 when it was not seen."""
    print("  %s control %-10s %s: %s" % ("ok  " if seen else "FAIL", name, "seen" if seen else "NOT SEEN", what), flush=True)
    return int(not seen)


def footer(motion, step):
    all_ = [(p["at"], judge.places(p["columns"][0], p["height"], step, floor=motion["pane"][1])) for p in motion["pictures"]]
    return all_, [(at, s["foot"][1] if s["foot"] else None) for at, s in all_]


DRAG = dict(way=170, ms=300, coast=700)
AWAY = dict(way=170, ms=80, coast=1200, name="away", moves=False)
START = 20                      # dp of page that must be left above: an expand that ends nearer to the page's start is void


def rest_part(bars, engine, density):
    """The page's last place after a bar that came back, away from the page's start: a finger that pulls the page down there stretches it (Android's
    overscroll), and the footer comes back with the stretch, whatever the page does. The record decides which motion that is, not a look at its result."""
    step, dp, faults = judge.RULER * density * bars.scale, bars.scale * density, 0

    def rests(page, name, plan):
        record = bars.run(engine, page, dict(BOTTOM, name=name, motions=plan), 50)
        all_, found, void = motions(record), {}, []
        ways = []
        for motion in all_:
            gone = [g for g in judge.way([s["phase"] for _, s in footer(motion, step)[0]], step) if g is not None]
            ways.append(gone[-1] / dp if gone else 0)
        for motion, is_clear, gone in zip(all_, judge.is_clear_of_start(ways, START), ways):
            if motion["name"] == "away":
                continue
            seen, put = edge(motion, "bar", step)
            places, foot = footer(motion, step)
            why = "at the page's start" if not is_clear else "%.0f pictures a second" % pace(motion) if pace(motion) < judge.RATE else "no bar" if not seen else "no footer at its end" if foot[-1][1] is None else ""
            if why:
                void.append("%s, page %.0f dp: %s" % (motion["name"], gone, why))
                continue
            apart, lost = judge.ride([s for _, s in places])
            rest = rested(motion) + judge.lag(put, seen)
            found.setdefault(motion["name"], []).append(dict(late=judge.until_final(foot, rest), stands=judge.after_bar([s for _, s in places]) if motion["name"] == "expand" else None, apart=apart, lost=lost, empty=max(s["empty"] for _, s in places) / dp))
        print("  %s: flung away %.0f dp; void by the rule: %s" % (name, sum(w for w, m in zip(ways, all_) if m["name"] == "away"), "; ".join(void) or "none"))
        return found

    def line(all_, key, form="%d"):
        return " ".join(form % f[key] for f in all_)

    print(engine + ", the rest:")
    expand, collapse = dict(DRAG, name="expand", back=True), dict(DRAG, name="collapse")
    right = rests("/spike/foot", "rest", [AWAY] * 4 + ([expand] * 3 + [collapse]) * 4)
    late = rests("/spike/foot", "told-late", [AWAY] * 2 + [dict(expand, control="late-told"), dict(collapse, control="late-told")] * 4)
    slow = rests("/spike/foot-slow", "slow-page", [AWAY] * 2 + [expand] * 4)
    own, own_up = right.get("expand", []), right.get("collapse", [])
    if len(own) < 12:
        print("  FAIL only %d sound expands, 12 are needed" % len(own))
        return 1
    fine = sum(f["late"] <= 2 for f in own)
    print("  %s rest: the footer's last place after %s pictures; %d of %d within 2" % ("ok  " if fine == len(own) else "OUTSIDE", line(own, "late"), fine, len(own)))
    print("       footer to bar on the way, rows at most: expand %s, collapse %s; pictures without a footer: %s, %s" % (line(own, "apart"), line(own_up, "apart"), line(own, "lost"), line(own_up, "lost")))
    print("       empty strip in a collapse, dp at most: %s" % line(own_up, "empty", "%.1f"))
    print("       the whole footer after the bar visibly stands: %s pictures" % line(own, "stands"))
    worst = max(f["late"] for f in own)
    told_back, told_up = late.get("expand", []), late.get("collapse", [])
    if engine == "webview":
        faults += told("told late, rest", len(told_back) >= 3 and all(f["late"] > max(2, worst) for f in told_back), "last place after %s pictures" % line(told_back, "late"))
    else:
        # Section 15: from the bar that visibly stands, and the whole footer. From the app's rest nothing can be seen here.
        stands = max(f["stands"] for f in own)
        print("  %s rest, by section 15: at most %d pictures after the bar visibly stands" % ("ok  " if stands <= 2 else "OUTSIDE", stands))
        faults += told("told late, rest", len(told_back) >= 3 and min(f["stands"] for f in told_back) >= stands + 6, "whole footer after %s pictures" % line(told_back, "stands"))
    if engine == "webview":
        most = max((f["empty"] for f in own_up), default=0)
        faults += told("told late, way", len(told_up) >= 3 and all(f["empty"] > most + 2 for f in told_up), "empty strip in a collapse %s dp" % line(told_up, "empty", "%.1f"))
    else:
        most = max((f["apart"] for f in own_up), default=0)
        faults += told("told late, way", len(told_up) >= 3 and all(f["apart"] > most + 3 for f in told_up), "footer to bar in a collapse %s rows; without a footer in an expand %s pictures" % (line(told_up, "apart"), line(told_back, "lost")))
    slowed = slow.get("expand", [])
    what = "last place after %s pictures" % line(slowed, "late")
    if engine == "webview":
        # The page blocks for 100 ms, 12 pictures.
        faults += told("slow-page", len(slowed) >= 3 and min(f["late"] for f in slowed) >= worst + 6, what)
    else:
        print("       slow-page, no control here (the page has long laid out when the bar rests): %s" % what)
    return faults


def controls_part(bars, engine, density):
    step, faults = judge.RULER * density * bars.scale, 0
    plan = [dict(DRAG, name="right"), dict(DRAG, name="relayout", control="relayout"), dict(DRAG, name="late-bar", control="late-bar"),
            dict(DRAG, name="late-page", control="late-page"), dict(DRAG, name="right back", back=True)]
    record = bars.run(engine, "/spike/foot", dict(BOTTOM, name="controls", motions=plan), 40)
    print(engine + ", bottom bar:")
    offset = clock(record)
    for motion in motions(record):
        seen, put = edge(motion, "bar", step)
        drops = judge.dropped(put, seen) if seen else []
        all_, foot = footer(motion, step)
        empty = max((s["empty"] for _, s in all_), default=0) / bars.scale / density
        stands = len({y for _, y in foot if y is not None})
        # 50 ms less: the next motion's rest tells the page of a new size right after this one's end.
        resizes = sum(1 for n in record["notes"] if json.loads(n["text"])["kind"] == "resize" and motion["start"] <= json.loads(n["text"])["at"] - offset <= motion["end"] - 50)
        what = "%d dropped, empty strip at most %.1f dp, the footer at %d places, %d resize events" % (len(drops), empty, stands, resizes)
        if motion["name"] == "relayout":
            faults += told("relayout", resizes > 1 or stands > 3, what)
        elif motion["name"] == "late-bar":
            faults += told("late-bar", len(drops) >= 1, what)
        elif motion["name"] == "late-page":
            faults += told("late-page", empty > 2, what)
        else:
            print("       %-18s %s" % (motion["name"], what))
    plan = [dict(name="right", way=170, ms=300, coast=500), dict(name="late-band", way=170, ms=300, coast=500, control="late-band")]
    record = bars.run(engine, "/spike/ruler", dict(TOP, name="band", motions=plan), 30)
    print(engine + ", top band:")
    for motion in motions(record):
        gap = []
        for p in motion["pictures"]:
            column = judge.spans(p["columns"][0], p["height"])
            band = next((end for name, first, end in column if name == "band"), None)
            gap.append(sum(end - first for name, first, end in column if name == "behind" and band is not None and abs(first - band) <= 2))
        worst = max(gap, default=0)
        what = "at most %d rows between band and page, in %d pictures" % (worst, sum(g > 1 for g in gap))
        if motion["name"] == "late-band":
            faults += told("late-band", worst > 1, what)
        else:
            print("       %-18s %s" % (motion["name"], what))
    return faults


PAGE_KINDS = [("slow drag", dict(way=150, ms=700, rest=60)), ("drag", dict(way=170, ms=300)), ("short fling", dict(way=60, ms=80)), ("long fling", dict(way=230, ms=110))]
MARGIN = 4                      # of 80 motions with a dropped frame: `not more than over the plain view`, from run 2


def page_motions(bars, engine, page, plan, density, seconds=45):
    """One of the ten pages. Gives [dict(name, why it is void or "", dropped, late, stands, empty, resizes)] and the page's notes."""
    colors = dict(bar="#7020C0", **(dict(foot="#2973FF") if page == "/footer" else {}))        # F0F0F0 cannot be told from a white page
    record = bars.run(engine, "/bars" + page, dict(BOTTOM, name="page" + page.replace("/", "-"), bar_color="#7020C0", colors=colors, motions=plan), seconds, across=(6, WIDE - 7))
    offset, dp, found = clock(record), bars.scale * density, []
    notes = [json.loads(n["text"]) for n in record["notes"]]
    places = [(n["at"] - offset, n["y"], n["most"]) for n in notes if "y" in n]
    for motion in motions(record):
        if motion["name"] == "away":
            continue
        pane = round(motion["pane"][0]), round(motion["pane"][1])
        both = [[judge.strip(column, p["height"], pane) for column in p["columns"]] for p in motion["pictures"]]
        seen = [s[0] for s in both]
        bar = [(p["at"], s["bar"]) for p, s in zip(motion["pictures"], seen) if s["bar"] is not None]
        put = [(at, (motion["room"]["height"] - bottom) * motion["scale"] + motion["pane"][0]) for at, _, _, bottom, *_ in motion["moves"]]
        # Where the bar is gone it has no edge: only the pictures and the frames with one are compared.
        is_scrolled = judge.is_scrolled(places, motion["start"], motion["end"] - 50)
        why = "%.0f pictures a second" % pace(motion) if pace(motion) < judge.RATE else "no bar" if len(bar) < 10 else "the page never said where it is" if is_scrolled is None else "at an end of the page" if not is_scrolled else \
            "no footer at its end" if not seen[-1]["foot"] else ""
        one = dict(name=motion["name"], why=why)
        if not why:
            by = judge.lag(put, bar)
            rest = rested(motion) + by
            whole = [(p["at"], s["foot"] and s["foot"][0]) for p, s in zip(motion["pictures"], seen)]
            ends = [(p["at"], s["foot"] and s["foot"][1]) for p, s in zip(motion["pictures"], seen)]
            one.update(dropped=len(judge.dropped(put, bar)), late=max(judge.until_final(whole, rest), judge.until_final(ends, rest)),
                       stands=judge.after_bar(seen) if seen[-1]["bar"] is not None else None, empty=max(s["empty"] for pair in both for s in pair) / dp, gaps=sum(max(s["empty"] for s in pair) > 1 for pair in both),
                       ride=judge.ride(seen)[0] / dp, resizes=sum(1 for n in notes if n["kind"] == "resize" and motion["start"] <= n["at"] - offset <= motion["end"] - 50))
        found.append(one)
    return found, notes


def pages_part(bars, engine, density, pages):
    """The ten pages: 4 collapses and 4 expands each."""
    how = [dict(kind, name="%s %s" % ("expand" if back else "collapse", name), back=back, coast=650) for name, kind in PAGE_KINDS for back in (False, True)]
    away, faults, all_ = dict(SPEEDS[1][1], name="away", moves=False), 0, []
    print("%s, the pages:" % engine)
    for page in pages:
        found, notes = page_motions(bars, engine, page, [away] + how, density)
        sound = [f for f in found if not f["why"]]
        all_ += sound
        load = next((n for n in notes if n["kind"] == "load"), {})
        sizes = sorted({(n["inner"], *n["units"]) for n in notes if "units" in n})
        bad = sum(f["dropped"] > 0 for f in sound)
        print("  %-15s %d sound: rest %s | after the bar stands %s | %d with a dropped frame | empty %.1f dp | footer to bar %.1f dp | resize %s%s%s" % (
            page, len(sound), " ".join(str(f["late"]) for f in sound), " ".join(str(f["stands"]) for f in sound if f["stands"] is not None), bad, max((f["empty"] for f in sound), default=0),
            max((f["ride"] for f in sound), default=0), " ".join(str(f["resizes"]) for f in sound), "  OUTSIDE 1.1" if bad >= 3 else "", "  %d px of room added" % load["tail"] if load.get("tail") else ""))
        print("  %-15s inner, vh, svh, lvh, dvh: %s" % ("", "; ".join(" ".join(map(str, s)) for s in sizes)))
        for f in found:
            if f["why"]:
                print("  %-15s void: %s, %s" % ("", f["name"], f["why"]))
        faults += len(sound) < 6
    fine, bad = sum(f["late"] <= 2 for f in all_), sum(f["dropped"] > 0 for f in all_)
    twice = sum(f["resizes"] > 1 for f in all_)
    print("  in this call: rest within 2 pictures in %d of %d; %d motions with a dropped frame (over both calls %d of 80 are allowed); %d motions with more than one resize; %d with an empty strip" % (
        fine, len(all_), bad, MARGIN, twice, sum(f["empty"] > 1 for f in all_)))
    return faults


def arrive_part(bars, engine, density, pages):
    """The expands of the ten pages, with the new size told two frames before the bar arrives. The snap starts under the finger."""
    away, all_, faults = dict(SPEEDS[1][1], name="away", moves=False), [], 0
    plan = [away]
    for name, kind in PAGE_KINDS:
        plan += [dict(kind, name="away", moves=False, coast=700), dict(kind, name=name, back=True, reveal=True, moment="arrive", coast=700)]
    print("%s, the expands of the pages, the size told 2 frames before the bar arrives:" % engine)
    old = [dict(PAGE_KINDS[0][1], name="away", moves=False, coast=700), dict(PAGE_KINDS[0][1], name="as it was", back=True, reveal=True, moment="near", coast=700)] * 2
    for page in pages:
        found, _ = page_motions(bars, engine, page, plan + (old if page == pages[0] and page != "/slow" else []), density)
        before = [f["stands"] for f in found if f["name"] == "as it was" and not f["why"]]
        found = [f for f in found if f["name"] != "as it was"]
        sound = [f for f in found if not f["why"] and f["stands"] is not None]
        bad = sum(f["dropped"] > 0 for f in sound)
        is_fine = all(f["stands"] <= 2 and f["resizes"] == 1 and f["empty"] <= 3 and f["gaps"] <= 3 for f in sound)
        print("  %-15s %d sound: footer after the bar stands %s | after the size was told %s | %d with a dropped frame | strip %.1f dp in %d pictures | resize %s  %s" % (
            page, len(sound), " ".join(str(f["stands"]) for f in sound), " ".join(str(f["late"]) for f in sound), bad, max((f["empty"] for f in sound), default=0), max((f["gaps"] for f in sound), default=0),
            " ".join(str(f["resizes"]) for f in sound), "recorded only" if page == "/slow" else "ok" if is_fine else "OUTSIDE"))
        for f in found:
            if f["why"]:
                print("  %-15s void: %s, %s" % ("", f["name"], f["why"]))
        if page == pages[0] and page != "/slow":
            faults += told("as it was", len(before) == 2 and None not in before and min(before) > 2, "whole footer after the bar stands: %s pictures" % " ".join(map(str, before)))
        if page != "/slow":
            all_ += sound
            faults += len(sound) < 3
    if all_:
        print("  in this call: within 2 pictures after the bar stands in %d of %d, after the size was told in %d; %d with a dropped frame; %d without exactly one resize; %d with more strip than 3 dp or 3 pictures" % (
        sum(f["stands"] <= 2 for f in all_), len(all_), sum(f["late"] <= 2 for f in all_), sum(f["dropped"] > 0 for f in all_), sum(f["resizes"] != 1 for f in all_), sum(f["empty"] > 3 or f["gaps"] > 3 for f in all_)))
    return faults


PILL = 30                       # dp: 48 x 0.75 high, 18 above the screen's edge (`ChromeGeometry`), less the 24 that the system's own bar has below the pane
# Up the page and down it in turns, so that the page comes back to where it was.
WAYS = [("shown", "gone"), ("gone", "pill"), ("pill", "gone"), ("gone", "shown"), ("shown", "pill"), ("pill", "shown")]
RESTS = ["shown", "pill", "gone"]


def pill_way(from_, to, how, **more):
    back = RESTS.index(to) < RESTS.index(from_)
    return dict(how, **{"name": "%s to %s" % (from_, to), "from": from_, "to": to, "back": back, "reveal": from_ == "gone", "moment": "arrive", **more})


def pill_look(motion):
    """What became of the page's footer in one motion. after: pictures from the bar visibly standing, or from the finger leaving if that is later, to the whole footer at its place."""
    pane = round(motion["pane"][0]), round(motion["pane"][1])
    pictures = [(p["at"], [judge.strip(column, p["height"], pane) for column in p["columns"]]) for p in motion["pictures"]]
    seen = [s[0] for _, s in pictures]
    if pace(motion) < judge.RATE or not seen[-1]["foot"]:
        return None
    if seen[-1]["bar"] is None:
        after = None
    else:
        after = judge.after_bar([s[0] for at, s in pictures if at >= motion["lifted"]])
    feet = [s["foot"] for s in seen]
    seat = [f[1] for f in feet if f]
    bar = [(at, s[0]["bar"]) for at, s in pictures if s[0]["bar"] is not None]
    put = [(at, (motion["room"]["height"] - bottom) * motion["scale"] + motion["pane"][0]) for at, _, _, bottom, *_ in motion["moves"]]
    return dict(after=after, unseen=sum(f is None for f in feet), jumps=sum(abs(b - a) > 1 for a, b in zip(seat, seat[1:])), way=sum(abs(b - a) for a, b in zip(seat, seat[1:])),
                empty=max(s["empty"] for _, both in pictures for s in both), gaps=sum(max(s["empty"] for s in both) > 1 for _, both in pictures), dropped=len(judge.dropped(put, bar)) if len(bar) > 9 else 0)


def pill_run(bars, engine, page, growth, plan, density):
    colors = dict(bar="#7020C0", **(dict(foot="#2973FF") if page == "/footer" else {}))
    record = bars.run(engine, "/bars" + page, dict(BOTTOM, name="pill-%s%s" % (growth, page.replace("/", "-")), bottom_pill=PILL, growth=growth, bar_color="#7020C0", colors=colors, motions=plan), 90, across=(6, WIDE - 7))
    offset, dp = clock(record), bars.scale * density
    notes = [json.loads(n["text"]) for n in record["notes"]]
    found = {}
    for motion in motions(record):
        if motion["name"] != "away":
            told_ = [n for n in notes if motion["start"] <= n["at"] - offset <= motion["end"] - 50]
            found.setdefault(motion["name"], []).append((pill_look(motion), sum(n["kind"] == "resize" for n in told_), told_[-1] if told_ else None))
    return found, dp


def pill_lines(found, dp):
    faults = 0
    for name, all_ in found.items():
        sound = [(look, sizes, last) for look, sizes, last in all_ if look]
        if not sound:
            print("    %-14s nothing sound" % name)
            faults += 1
            continue
        looks = [look for look, *_ in sound]
        units = sorted({(n["inner"], *n["units"]) for *_, n in sound if n})
        print("    %-14s %d sound: resize %s | footer whole after %s | not to be seen in %s pictures | its edge moves in %s, %s dp in all | strip %.1f dp in %d | dropped %s | inner, vh, svh, lvh, dvh %s" % (
            name, len(sound), " ".join(str(n) for _, n, _ in sound), " ".join("-" if l["after"] is None else str(l["after"]) for l in looks), " ".join(str(l["unseen"]) for l in looks),
            " ".join(str(l["jumps"]) for l in looks), " ".join("%.0f" % (l["way"] / dp) for l in looks), max(l["empty"] for l in looks) / dp, max(l["gaps"] for l in looks), " ".join(str(l["dropped"]) for l in looks),
            "; ".join(" ".join(map(str, u)) for u in units)))
        faults += len(sound) < len(all_) - 1
    return faults


def pill_part(bars, engine, density, page):
    faults, kinds = 0, PAGE_KINDS if engine == "webview" else PAGE_KINDS[1:3]
    plan = [AWAY] + [pill_way(*way, dict(kind, coast=700)) for _, kind in kinds for way in WAYS]
    for growth, name in [("whole", "P1, grow to the whole pane"), ("next", "P2, grow to the next rest")] if engine == "webview" else [("whole", "the clip")]:
        print("%s, %s: %s" % (engine, page, name))
        faults += pill_lines(*pill_run(bars, engine, page, growth, plan, density))
    return faults


def pill_end_part(bars, engine, density):
    """Shown to the pill with the page grown to the whole pane, so that it has to become shorter at the end. A short fling: the spring takes the bar there."""
    kind, plan = dict(PAGE_KINDS[2][1], coast=800), [AWAY]
    names = dict(exact="at its end", near="within 1 px", arrive="2 frames early", late="told late")
    for turn in range(4):
        for moment in list(names)[turn:] + list(names)[:turn]:
            how = dict(moment="arrive", control="late-told") if moment == "late" else dict(moment=moment)
            plan += [pill_way("shown", "pill", kind, name=names[moment], **how), pill_way("pill", "shown", kind, name="away")]
    print("%s, /footer: the end of a collapse at the pill, the page grown to the whole pane before it" % engine)
    found, dp = pill_run(bars, engine, "/footer", "whole", plan, density)
    faults = pill_lines(found, dp)
    after = {name: [look["after"] for look, *_ in found.get(name, []) if look and look["after"] is not None] for name in names.values()}
    right, late = after["2 frames early"], after["told late"]
    return faults + told("told late", len(right) > 2 and len(late) > 2 and min(late) >= max(right) + 6, "footer whole after %s pictures, right %s" % (" ".join(map(str, late)), " ".join(map(str, right))))


def turn_part(bars, engine, density):
    """The snap of an expand turns round right after the page was told its new size, and the bar goes away again."""
    kind, plan = dict(PAGE_KINDS[2][1], back=True, reveal=True, moment="arrive", coast=900), [AWAY] * 2
    kinds = {"1 frame after": dict(turn=1), "3 frames after": dict(turn=3), "told late": dict(turn=1, control="late-told")}
    for _ in range(4):
        plan += [dict(kind, name=name, **how) for name, how in kinds.items()]
    faults = 0
    for page in ("/footer", "/long"):
        found, _ = page_motions(bars, engine, page, plan, density)
        print("%s, %s: a snap that turns round after the size was told" % (engine, page))
        strips = {}
        for name in kinds:
            sound = [f for f in found if f["name"] == name and not f["why"]]
            faults += len(sound) < 3
            strips[name] = [f["empty"] for f in sound]
            print("    %-14s %d sound: strip %s dp, in %s pictures | resize %s | dropped %s" % (name, len(sound), *(" ".join(form % f[key] for f in sound) for form, key in (("%.1f", "empty"), ("%d", "gaps"), ("%d", "resizes"), ("%d", "dropped")))))
        right = [s for name, all_ in strips.items() if name != "told late" for s in all_]
        faults += told("told late", bool(right) and len(strips["told late"]) > 2 and min(strips["told late"]) > max(right) + 3, "strip of %s dp, right at most %.1f" % (" ".join("%.0f" % s for s in strips["told late"]), max(right, default=0)))
        for f in found:
            if f["why"]:
                print("    void: %s, %s" % (f["name"], f["why"]))
    return faults


def pill_show_part(bars, engine, page):
    """A video of the page for each way to grow. The rests stand long enough for a still."""
    for growth in ("whole", "next") if engine == "webview" else ("whole",):
        name = "%s-%s-%s" % (engine, page[1:], growth)
        plan = [dict(AWAY, coast=900)] + [pill_way(*way, dict(PAGE_KINDS[1][1], coast=900)) for way in WAYS]
        there = "/data/local/tmp/plain-bars.mp4"
        film = subprocess.Popen([run.ADB, "-s", bars.device.serial, "shell", "screenrecord", "--bit-rate", "24000000", "--time-limit", "18", there], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        try:
            record = bars.run(engine, "/bars/show" + page, dict(BOTTOM, name="show-" + name, bottom_pill=PILL, growth=growth, floats=True, behind="#FFFFFF", motions=plan), 30)
            film.wait(25)
            bars.device.adb("pull", there, str(bars.out / (name + ".mp4")))
        finally:
            if film.poll() is None:
                film.wait(25)
            bars.device.adb("shell", "rm", "-f", there)
        print("  %s: %d motions, %d KB of video" % (name, len(spike_judge.of(record["events"], "motion over")), (bars.out / (name + ".mp4")).stat().st_size // 1000), flush=True)
    return 0


def pages_controls(bars, engine, density):
    """The controls of the ten pages, on `/footer`, and the old rest beside the new one."""
    # Twelve expands take some 2,760 dp back, four such flings bring 3,480: three slower ones brought 1,298, and all but five were void (run 5).
    back = dict(DRAG, name="right", back=True, moment="near")
    plan = [AWAY] * 4 + [back, dict(back, name="old", moment="exact"), dict(back, name="late", control="late-told")] * 4 + [dict(DRAG, name="late-bar", control="late-bar", coast=650)] * 2
    found, _ = page_motions(bars, engine, "/footer", plan, density)
    right, old, late, bar = ([f for f in found if f["name"] == name and not f["why"]] for name in ("right", "old", "late", "late-bar"))
    print("%s, /footer: %d void" % (engine, sum(bool(f["why"]) for f in found)))

    def stands(all_):
        return [f["stands"] for f in all_ if f["stands"] is not None]

    new, before, told_ = stands(right), stands(old), stands(late)
    if min(len(new), len(before), len(told_)) < 3:
        print("  FAIL too few sound motions: %d, %d, %d" % (len(new), len(before), len(told_)))
        return 1
    print("  the whole footer after the bar visibly stands: rest within a pixel %s, at the exact end %s: %+.1f pictures" % (" ".join(map(str, new)), " ".join(map(str, before)), median(new) - median(before)))
    print("  from the app's rest: %s, %s; empty strip at most %.1f, %.1f dp; resize %s, %s" % (*(" ".join(str(f["late"]) for f in all_) for all_ in (right, old)), *(max(f["empty"] for f in all_) for all_ in (right, old)),
          *(" ".join(str(f["resizes"]) for f in all_) for all_ in (right, old))))
    faults = told("told late", min(told_) >= max(new) + 6, "whole footer after the bar stands: %s pictures, right %s" % (" ".join(map(str, told_)), " ".join(map(str, new))))
    return faults + told("late-bar", len(bar) > 1 and all(f["dropped"] for f in bar), "%s dropped" % " ".join(str(f["dropped"]) for f in bar))


MOMENTS = [("near", "as it was"), ("start", "a"), ("kept", "b"), ("arrive", "c")]


def moments_part(bars, engine, density, page):
    """When the page of an expand gets its new size. The snap starts under the finger, as on the iPhone."""
    kinds = [("slow", dict(way=150, ms=700, rest=60, coast=650)), ("short", dict(way=60, ms=80, coast=650)), ("long", dict(way=230, ms=110, coast=900))]
    plan = [AWAY] * 3
    for turn in range(3):
        for moment, _ in MOMENTS[turn:] + MOMENTS[:turn]:
            for kind, how in kinds:
                # A long fling goes some 1,000 dp: the same one up the page first.
                plan += ([dict(how, name="away", moves=False)] if kind == "long" else []) + [dict(how, name="%s %s" % (moment, kind), back=True, reveal=True, moment=moment)]
        plan += [AWAY]
    found, _ = page_motions(bars, engine, page, plan, density, seconds=100)
    faults = 0
    print("%s, %s: the page's size in an expand; from the bar visibly standing to the whole footer" % (engine, page))
    for moment, letter in MOMENTS:
        all_ = [f for f in found if f["name"].startswith(moment + " ")]
        sound = [f for f in all_ if not f["why"] and f["stands"] is not None]
        if len(sound) < 7:
            print("  FAIL %-9s only %d sound" % (letter, len(sound)))
            faults += 1
            continue
        stands = {kind: [f["stands"] for f in sound if f["name"].endswith(kind)] for kind, _ in kinds}
        worst, empty, gaps = max(f["stands"] for f in sound), max(f["empty"] for f in sound), max(f["gaps"] for f in sound)
        print("  %-9s %d sound: %s pictures; empty strip at most %.1f dp, in at most %d pictures; resize %s; %d with a dropped frame%s" % (
            letter, len(sound), ", ".join("%s %s" % (k, " ".join(map(str, v))) for k, v in stands.items()), empty, gaps, " ".join(str(f["resizes"]) for f in sound),
            sum(f["dropped"] > 0 for f in sound), "" if moment == "near" else "  " + ("ok" if worst <= 2 and all(f["resizes"] == 1 for f in sound) else "OUTSIDE")))
        if moment == "near":
            faults += told("as it was", all(f["stands"] > 2 for f in sound), "late by %d to %d pictures" % (min(f["stands"] for f in sound), worst))
    for f in found:
        if f["why"]:
            print("  void: %s, %s" % (f["name"], f["why"]))
    kept = [e for e in bars.last["events"] if e["kind"] == "kept"]
    if kept:
        print("  b's copy: %d of %d came; asked for in %.2f ms of the main thread (most %.2f), shown in %.2f (most %.2f), there after %.1f ms (most %.1f)" % (
            sum(e["result"] == 0 for e in kept), len(kept), *(f(e[k] for e in kept) for k in ("asking", "showing", "waited") for f in (median, max))))
    return faults


def clock(record):
    """What to take off a page's time to be on the phone's uptime clock: the server heard the `load` note after the page's commit, both told in the
    same moment to some ms. Good enough to say in which motion a note falls: they lie 300 ms apart."""
    loads = [json.loads(n["text"])["at"] for n in record["notes"] if json.loads(n["text"])["kind"] == "load"]
    created = spike_judge.of(record["events"], "created")[0]["from"]
    # The ten pages tell at the window's `load`, which the app hears as `finished`: 200 to 300 ms later on /big and /video. With `committed` their resizes fell into the motion before (run 5).
    is_late = any("tail" in json.loads(n["text"]) for n in record["notes"])
    committed = spike_judge.of(record["events"], "finished" if is_late else "committed")
    return loads[0] - (committed[0]["ms"] + created) if loads and committed else 0


def exact_part(bars, engine):
    plan = []
    for pixels in range(1, 9):
        plan += [[pixels, 15], [0, 15]]
    for frames in (1, 2, 3) * 3:
        plan += [[120, frames], [0, 18]]
    record = bars.run(engine, "/spike/quick", dict(name="exact", steps=plan), 20)
    from_ = spike_judge.of(record["events"], "created")[0]["from"]
    events = [dict(e, at=e["at"] + from_) for e in spike_judge.of(record["events"], "step")]
    pictures = [dict(judge.picture(line), height=record["height"]) for line in record["lines"]]
    worst, shown = judge.steps(events, pictures, bars.scale)
    during = [p["at"] for p in pictures if events[0]["at"] <= p["at"] <= events[-1]["at"]]
    cost = [p["read"] - p["at"] for p in pictures]
    print("the eye (%s's app): a place is known to %.1f px of the screen (known steps of 1 to 8); frames asked and pictures seen: %s; %.0f pictures a second; read %.1f ms after (most %.1f)" % (
        engine, worst / bars.scale, " ".join("%d:%d" % s for s in shown), judge.rate(during), median(cost), max(cost)))
    wrong = [s for s in shown if s[0] != s[1]]
    fine = worst <= 1 and len(wrong) <= 1
    print("%s the eye is as exact as the document asks" % ("ok  " if fine else "FAIL"))
    return not fine


def power_part(bars):
    said = bars.device.adb("shell", "dumpsys powerstats 2>&1 | head -400").decode(errors="replace")
    meters = [line for line in said.splitlines() if "uWs" in line or "energy" in line.lower()]
    print("power: %s" % ("the meter answers: %d lines with energy" % len(meters) if meters else "the shell reads no meter: `not measured`"))


def density(bars):
    return int(bars.device.adb("shell", "wm", "density").decode().split()[-1]) / 160


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--pages", default=str(HERE / "../../contract/test-pages"))
    parser.add_argument("--out", default=str(HERE / "build/bars" / time.strftime("%Y%m%d-%H%M%S")))
    parser.add_argument("part", nargs="+", choices=["exact", "finger", "flight", "listen", "stop", "plain", "controls", "rest", "after", "again", "pages-1", "pages-2", "pages-3", "pages-columns", "moments-footer", "moments-long", "arrive-1", "arrive-2", "arrive-slow", "pill-footer", "pill-long", "pill-pictures", "pill-end", "turn", "show-footer", "show-long", "show-pictures", "power"])
    options = parser.parse_args()
    for number in (signal.SIGTERM, signal.SIGALRM, signal.SIGHUP):
        signal.signal(number, lambda number, _: sys.exit(128 + number))
    tied.tie()
    bars, faults, plain = Bars(options), 0, []
    try:
        across = density(bars)
        for part in options.part:
            for engine in bars.engines:
                try:
                    if part == "exact":
                        faults += exact_part(bars, engine)
                    elif part == "finger":
                        finger_part(bars, engine, across)
                    elif part == "flight":
                        flight_part(bars, engine, across)
                    elif part == "listen":
                        listen_part(bars, engine, across)
                    elif part == "stop":
                        stop_part(bars, engine, across)
                    elif part == "plain":
                        plain.append(plain_part(bars, engine, across))
                    elif part == "controls":
                        faults += controls_part(bars, engine, across)
                    elif part in ("pages-1", "pages-2"):
                        faults += pages_part(bars, engine, across, TEN[:5] if part == "pages-1" else TEN[5:])
                    elif part == "pages-columns":
                        faults += pages_part(bars, engine, across, ["/place/columns"])
                    elif part.startswith("arrive-"):
                        faults += arrive_part(bars, engine, across, {"arrive-1": TEN[:5], "arrive-2": TEN[5:], "arrive-slow": ["/slow"]}[part])
                    elif part == "pill-end":
                        faults += pill_end_part(bars, engine, across)
                    elif part == "turn":
                        faults += turn_part(bars, engine, across)
                    elif part.startswith("show-"):
                        faults += pill_show_part(bars, engine, "/" + part[5:])
                    elif part.startswith("pill-"):
                        faults += pill_part(bars, engine, across, part[4:].replace("-", "/"))
                    elif part.startswith("moments-"):
                        faults += moments_part(bars, engine, across, "/" + part.split("-")[1])
                    elif part == "pages-3":
                        faults += pages_controls(bars, engine, across)
                    elif part in ("rest", "after", "again"):
                        faults += dict(rest=rest_part, after=after_part, again=again_part)[part](bars, engine, across)
                    elif engine == bars.engines[0]:
                        power_part(bars)
                except (RuntimeError, subprocess.SubprocessError, IndexError, ValueError) as error:
                    faults += 1
                    # Not the command of a failed adb: the serial is in it.
                    print("FAIL %s, %s: %s" % (part, engine, type(error).__name__ if isinstance(error, subprocess.SubprocessError) else error))
                sys.stdout.flush()
        if plain:
            bad, of = map(sum, zip(*plain))
            if of >= 80:
                print("plain view in all: %d of %d motions with a dropped frame; so up to %d of 80 is `not more` for an engine" % (bad, of, judge.most_allowed(80, bad, of)))
            else:
                print("plain view in this call: %d of %d motions with a dropped frame; the margin is for all motions together" % (bad, of))
    finally:
        bars.close()
    print("bars: %s, %.0f s" % ("%d faults" % faults if faults else "no fault", time.time() - bars.begun))
    return 1 if faults else 0


if __name__ == "__main__":
    sys.exit(main())
