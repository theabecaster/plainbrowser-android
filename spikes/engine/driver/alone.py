"""The page alone on the glass, probe 14 d, e, f, i, j and k, on WebView and the device that ANDROID_SERIAL names (docs/research/engine-bars-2026-12-28.md, section 36).

  alone.py --out <folder> <part>...

  safe      what the page is told of the camera and of our strip, by which kind of inset (d)
  turn      the line being read over a turn of the window, held by the iPhone's script and not held (e)
  taps      a system's tap 4, 22 and 40 dp above the glass's edge, on a button of the page, and one above the strip; then a swipe up from the edge (f)
  full      an element fullscreen and back, and a small window in between (i)
  line      a load line over a scroll, and the tab's picture (j)
  other     a link, a redirect, Back, another tab, a renderer that dies (k)
"""
import argparse
import json
import signal
import subprocess
import sys
import time
from pathlib import Path

import alone_judge as judge
import bars as bars_
import frameless_judge
import judge as spike_judge
import lift
import tied

STRIP = 44
WHERE = dict(name="where", do="say", word=dict(where="now"), ms=250)
HEADERS = [dict(name="Content-Type", value="text/html; charset=utf-8"), dict(name="Cache-Control", value="no-store"), dict(name="Connection", value="close")]
TEXT = "".join('<p><b id="p%d">%d.</b> %s</p>' % (i, i, "Plain text of some length, so that a line of it ends elsewhere when the page is wider, and the page is shorter by a good part. " * (1 + i % 3)) for i in range(1, 161))
STYLE = "<style>html{background:#fff}body{margin:0;font:16px/1.5 sans-serif;color:#555}main{padding:0 24px}</style>"


def script():
    here = Path(__file__).resolve().parent
    place = (bars_.HERE / "../../contract/web-scripts/mode-place.js").read_text()
    return lift.text("lift.js", zoom=1, fault="") + "\n" + (here / "place.js").read_text().replace("PLACE\n", place + "\n", 1)


def lent(exported, folder):
    lift.lent(exported, folder)
    index = json.loads((folder / "index.json").read_text())
    pages = {
        "text": lift.VIEW + "|<main>%s</main><script>addEventListener('load', () => scrollTo(0, p60.getBoundingClientRect().top + scrollY - 5));</script>" % TEXT,
        "safe": '<meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover">|<main>%s</main><div id="foot" style="position:fixed;left:0;right:0;bottom:0;background:%s;padding-bottom:env(safe-area-inset-bottom)"><div style="height:56px"></div></div>' % (TEXT, lift.BLUE)
                + '<i id="env" style="position:absolute;top:0;left:0;visibility:hidden;padding:env(safe-area-inset-top) env(safe-area-inset-right) env(safe-area-inset-bottom) env(safe-area-inset-left)"></i>'
                "<script>addEventListener('load', () => scrollTo(0, 2000)); const tell = (kind) => { const s = getComputedStyle(env); fetch('/place-note?' + encodeURIComponent(JSON.stringify({ kind, safe: [s.paddingTop, s.paddingRight, s.paddingBottom, s.paddingLeft].map(parseFloat), inner: [innerWidth, innerHeight], at: performance.timeOrigin + performance.now() }))); };"
                "addEventListener('load', () => tell('load')); new ResizeObserver(() => tell('safe')).observe(env, { box: 'border-box' });</script>",
        "taps": lift.VIEW + "|<main>%s</main><button id=\"it\" style=\"position:fixed;left:0;right:0;bottom:0;height:120px;border:0;background:%s\"></button>" % (TEXT, lift.BLUE)
                + "<script>for (const kind of ['touchstart', 'click']) it.addEventListener(kind, () => fetch('/place-note?' + encodeURIComponent(JSON.stringify({ kind }))));</script>",
        "full": lift.VIEW + "|<div style=\"height:8000px;margin-left:50%%;background:repeating-linear-gradient(#C82828 0 40px,#C87828 40px 80px,#C8C828 80px 120px,#28A028 120px 160px,#28A0C8 160px 200px,#283CC8 200px 240px)\"></div>"
                "<button id=\"box\" style=\"position:absolute;left:20px;top:2300px;width:150px;height:100px;border:0;background:%s\"></button><script>addEventListener('load', () => scrollTo(0, 2000)); box.addEventListener('click', () => box.requestFullscreen());</script>" % lift.BLUE,
    }
    for name, text in pages.items():
        view, body = text.split("|", 1)
        (folder / (name + ".html")).write_text('<!doctype html><html><head><meta charset="utf-8">%s<title>%s</title>%s</head><body>%s</body></html>' % (view, name, STYLE, body.replace("%%", "%")))
        index["routes"].append(dict(request="/alone/" + name, answers=[dict(when="first", status="200 OK", headers=HEADERS, body=dict(file=name + ".html"))]))
    index["routes"].append(dict(request="/alone/moved", answers=[dict(when="first", status="302 Found", headers=[dict(name="Location", value="/lift/two"), dict(name="Connection", value="close")], body=dict(file="two.html"))]))
    (folder / "index.json").write_text(json.dumps(index))
    return folder


def play(all_, name, page, steps, hook=None, scripted=True, across=(606, 100), **more):
    steps = [dict(dict(coast=0), **s) for s in steps]
    job = dict(name="alone-" + name, probe="alone", page=page, motions=steps, **(dict(lift_script=script()) if scripted else {}), **more)
    all_.hook = hook
    try:
        record = all_.run("webview", page, job, 100, across=across)
    finally:
        all_.hook = None
    if len(judge.steps(record["events"])) != len(steps):
        raise RuntimeError("steps are missing")
    colors = dict(bars_.judge.COLORS, foot=int(lift.BLUE[1:], 16))
    record["pictures"] = [dict(bars_.judge.picture(line_, colors), height=record["height"]) for line_ in record["lines"] if line_.startswith("L ")]
    record["from"] = spike_judge.of(record["events"], "created")[0]["from"]
    return record


def during(record, first, last):
    return [p for p in record["pictures"] if first <= p["at"] - record["from"] <= last]


def said(record, key):
    return [w for w in (json.loads(e["said"]) for e in spike_judge.of(record["events"], "lift")) if key in w]


def on(is_on, ms=1200):
    return dict(name="on" if is_on else "off", do="frameless", on=is_on, ms=ms)


def safe_part(all_):
    faults = 0
    strip = STRIP * all_.density * all_.scale
    for kinds in ("cutout bars", "bars bars", "cutout cutout", "cutout none"):
        record = play(all_, "safe-" + kinds.replace(" ", "-"), "/alone/safe", [dict(name="begins", ms=300), on(False), on(True), on(False), on(True)], safe=kinds)
        notes = [json.loads(n["text"]) for n in record["notes"]]
        values = [n["safe"] for n in notes]
        changes = sum(a != b for a, b in zip(values, values[1:]))
        *_, (_, first, last, end) = judge.steps(record["events"])
        form = judge.form(during(record, first + 600, last), 0, strip)
        camera = [c / all_.density for c in end["camera"]]
        print("  upper edge as %s, lower as %s: the page was told %s; %d changes over 4 ways and the start; the camera reaches in %s dp; its footer ends %s above the glass's edge; the lift raised it by %s" % (
            *kinds.split(), " > ".join("/".join("%g" % round(v, 1) for v in s) for s in values), changes, "/".join("%.1f" % c for c in camera), form["gap"], [l for w in said(record, "lifted")[-1:] for l in w["lifted"]]), flush=True)
        clear, once = values[-1][0] >= camera[1] - 0.5, changes == 4
        faults += (not clear) + (not once)
        print("    %s clear of the camera; %s one change for each way" % ("ok  " if clear else "FAIL", "ok  " if once else "FAIL"))
    return faults


def turn_part(all_):
    faults = 0
    for title, held in (("held", True), ("not held", False)):
        one = [WHERE] + ([dict(name="hold", do="say", word=dict(hold=True), ms=200)] if held else []) + [dict(name="turns", do="turn", wide=True, ms=1800), WHERE] + (
            [dict(name="hold", do="say", word=dict(hold=True), ms=200)] if held else []) + [dict(name="turns back", do="turn", wide=False, ms=1800), WHERE]
        record = play(all_, "turn-" + title.replace(" ", "-"), "/alone/text", one * (3 if held else 2))
        places = [(w["seen"], w["inner"]) for w in said(record, "where")]
        ways = []
        for i in range(0, len(places), 3):
            for a, b in ((0, 1), (1, 2)):
                ways.append(judge.nearest(places[i + a][0], places[i + b][0]))
        widths = sorted({tuple(p[1]) for p in places})
        off = [None if w is None else abs(w[1]) for w in ways]
        is_right = all(o is not None and o <= 1 for o in off)
        print("  %-9s the line went %s dp (turn and back in turns); the page was %s; held says %s" % (title, " ".join("gone" if o is None else "%.1f" % o for o in off), " and ".join("%dx%d" % w for w in widths), [w["held"] for w in said(record, "held")]), flush=True)
        if held:
            faults += not is_right or len(widths) < 2
        else:
            faults += bars_.told("line not held", not is_right, "it went away")
    return faults


def taps_part(all_):
    faults, density, high = 0, all_.density, all_.size[1]
    heights = [4, 22, 40, 60]
    steps = [s for h in heights * 3 for s in (dict(name="tap %d" % h, do="wait", ms=1300), on(True, 900))] + [dict(name="swipe", do="wait", ms=3000)]
    done = set()

    def hook(events):
        for e in events:
            if e["kind"] == "awaits" and e["n"] not in done:
                done.add(e["n"])
                if e["name"] == "swipe":
                    x = str(all_.size[0] // 2)
                    all_.device.adb("shell", "input", "swipe", x, str(high - 2), x, str(high // 2), "120")
                    time.sleep(1)
                    all_.device.adb("shell", "am", "start", "-n", all_.device.app("webview") + "/com.plainbrowser.spike.engine.SpikeActivity")
                else:
                    all_.device.adb("shell", "input", "tap", str(all_.size[0] // 2), str(round(high - int(e["name"].split()[1]) * density)))
    record = play(all_, "taps", "/alone/taps", steps, hook, scripted=False)
    notes, clicks = [json.loads(n["text"])["kind"] for n in record["notes"]], {}
    for name, first, last, end in judge.steps(record["events"]):
        if name.startswith(("tap", "swipe")):
            strips = sum(e["kind"] == "strip" and e["tap"] and first <= e["ms"] <= last for e in record["events"])
            clicks.setdefault(name, []).append((strips, end["frameless"]))
    for name, all_taps in clicks.items():
        if name == "tap 60" or name == "swipe":
            right = all(t == (0, True) for t in all_taps)
        else:
            right = all(t == (1, False) for t in all_taps)
        faults += not right
        print("  %s %-7s taps that our strip took: %s; frameless afterwards: %s" % ("ok  " if right else "FAIL", name, " ".join(str(t[0]) for t in all_taps), " ".join("yes" if t[1] else "no" for t in all_taps)))
    page = notes.count("touchstart"), notes.count("click")
    faults += page != (3, 3)
    print("  %s the page's button was touched %d times and clicked %d times; the 3 taps above the strip are its own" % ("ok  " if page == (3, 3) else "FAIL", *page), flush=True)
    return faults


def full_part(all_):
    """Without help first, as it comes from the engine; then with the app putting the page back."""
    full_round(all_, False, 1)
    return full_round(all_, True, 3)


def full_round(all_, keeps, count):
    step = bars_.judge.RULER * all_.density * all_.scale
    tap = dict(name="opens", do="tap", x=95, y=350, ms=1200)
    steps = [dict(name="rest", ms=400)] + [s for _ in range(count) for s in (tap, dict(name="leaves", do="leave", ms=1200))]
    if keeps:
        steps += [tap, dict(name="small", do="pip", ms=2000), dict(name="large", do="wait", ms=2500), dict(name="leaves after small", do="leave", ms=1200)]
    done = set()

    def hook(events):
        for e in events:
            if e["kind"] == "awaits" and e["n"] not in done:
                done.add(e["n"])
                all_.device.adb("shell", "am", "start", "-n", all_.device.app("webview") + "/com.plainbrowser.spike.engine.SpikeActivity")
    record = play(all_, "full" + ("" if keeps else "-raw"), "/alone/full", steps, hook, across=(100, 606), scripted=False, keeps=keeps)
    print("  %s" % ("the app puts the page back" if keeps else "as the engine leaves it"))
    faults, base, size = 0, None, None
    opened = [e["is"] for e in spike_judge.of(record["events"], "full")]
    for name, first, last, end in judge.steps(record["events"]):
        if name not in ("rest", "leaves", "leaves after small"):
            continue
        now = end["top"], *end["size"], end["place"]
        looks = [frameless_judge.page(p, step)[0] for p in during(record, last - 300, last)]
        phase = next((l for l in reversed(looks) if l is not None), None)
        if name == "rest":
            base, size = phase, now
            continue
        off = None if phase is None or base is None else abs(frameless_judge.off(phase, base, step))
        # How many pictures show the page, but at another place, once the element has left.
        shown = [frameless_judge.page(p, step)[0] for p in during(record, first, last)]
        strays = sum(p is not None and abs(frameless_judge.off(p, base, step)) > 1 for p in shown)
        right = off is not None and off <= 1 and now == size
        faults += not right
        words = [(e["why"], e["is"], e["at"] - first) for e in spike_judge.of(record["events"], "place") if first <= e["ms"] <= last]
        print("  %s %-19s the line is off by %s at rest, and in %d pictures on the way; top, size, scroll place %s, before %s; the engine's words %s" % (
            "ok  " if right else "OFF ", name, "?" if off is None else "%.1f" % off, strays, now, size, words))
    whole = opened == [True, False] * (count + keeps)
    print("  %s fullscreen was told %s" % ("ok  " if whole else "FAIL", "".join("in " if o else "out " for o in opened)), flush=True)
    return faults + (not whole)


def line_part(all_):
    steps = [dict(name="fling", do="fling", line=False, back=False, ms=1200)]
    for i in range(6):
        steps += [dict(name="%s %d" % ("line" if is_line else "none", i), do="fling", line=is_line, back=is_back, ms=1300) for is_back in (False, True) for is_line in ((True, False) if i % 2 else (False, True))]
    steps += [dict(name="picture %d" % i, do="pictures", ms=0) for i in range(3)]
    record = play(all_, "line", "/spike/ruler", steps, scripted=False)
    sums = {}
    for kind in ("none", "line"):
        found = [judge.late([e for e in spike_judge.of(record["events"], "times") if e["of"] == name]) for name, *_ in judge.steps(record["events"]) if name.startswith(kind)]
        sums[kind] = sum(bool(late) for late, _ in found), len(found), sum(late for late, _ in found), sum(count for _, count in found)
        print("  %-5s %d of %d scrolls with a late frame of the app; %d of %d frames late" % (kind, *sums[kind]))
    fine = sums["line"][0] <= bars_.judge.most_allowed(sums["line"][1], *sums["none"][:2])
    faults = not fine
    print("  %s the line costs no more frames than chance allows" % ("ok  " if fine else "FAIL"))
    for e in spike_judge.of(record["events"], "picture"):
        right = judge.is_whole(e["column"], e["height"])
        faults += not right
        print("  %s %s %dx%d is the page from edge to edge" % ("ok  " if right else "FAIL", e["of"], e["width"], e["height"]))
    return faults


def other_part(all_):
    strip = STRIP * all_.density * all_.scale
    steps = [dict(name="begins", ms=500), dict(name="link", do="load", path="/lift/two", ms=1500), dict(name="redirect", do="load", path="/alone/moved", ms=1500), dict(name="back", do="back", ms=1500),
             dict(name="opens a tab", do="open", path="/lift/sticky", ms=1500), dict(name="switch", do="switch", ms=1000), dict(name="switch back", do="switch", ms=1000), dict(name="renderer dies", do="crash", ms=2500), dict(name="link after it", do="load", path="/lift/two", ms=1500)]
    faults = 0
    for turn in range(3):
        # The column of the footer alone: the button of `/lift/two` stands above it in the other one.
        record = play(all_, "other", "/lift/footer", steps, across=(300, 100))
        for name, first, last, end in judge.steps(record["events"]):
            form = judge.form(during(record, first, last), 0, strip)
            right = end["frameless"] and end["top"] == 0 and not form["empty"] and form["gap"] is not None and abs(form["gap"] - strip) <= 1
            is_first = not form["under"]
            faults += not (right and is_first)
            print("  %s %-14s ends %s above the glass's edge; in %d pictures under the strip; empty rows %d" % ("ok  " if right and is_first else "FAIL", name, form["gap"], form["under"], form["empty"]))
        print("  the renderer: %s" % [e["reason"] for e in spike_judge.of(record["events"], "gone")], flush=True)
    return faults


def main():
    run = dict(safe=safe_part, turn=turn_part, taps=taps_part, full=full_part, line=line_part, other=other_part)
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--pages", default=str(bars_.HERE / "../../contract/test-pages"))
    parser.add_argument("--out", required=True)
    parser.add_argument("part", nargs="+", choices=list(run))
    options = parser.parse_args()
    for number in (signal.SIGTERM, signal.SIGALRM, signal.SIGHUP):
        signal.signal(number, lambda number, _: sys.exit(128 + number))
    tied.tie()
    all_, faults = bars_.Bars(options, lent), 0
    try:
        all_.density = bars_.density(all_)
        for part in options.part:
            print("%s:" % part, flush=True)
            try:
                faults += run[part](all_)
            except (RuntimeError, subprocess.SubprocessError, IndexError, ValueError, TypeError) as error:
                faults += 1
                # Not the command of a failed adb: the serial is in it.
                print("FAIL %s: %s" % (part, type(error).__name__ if isinstance(error, subprocess.SubprocessError) else error))
    finally:
        all_.close()
    print("alone: %s, %.0f s" % ("%d faults" % faults if faults else "no fault", time.time() - all_.begun))
    return 1 if faults else 0


if __name__ == "__main__":
    sys.exit(main())
