"""Frameless mode (docs/research/engine-bars-2026-12-28.md, section 30): the bars leave over a still page and come back.

  frameless.py [--short] --out <folder> <part>...

Parts, S and V on seven pages each: together-1 to -3, held-1 to -3; never (N, on two pages);
controls; field (g); units (the viewport units and the safe area, b); picture (probe 8: a tab's picture).
--short: one of each, no number judged.
"""
import argparse
import contextlib
import io
import json
import math
import re
import signal
import subprocess
import sys
import time

import bars as bars_
import frameless_judge as judge
import judge as spike_judge
import tied

# The ruler lies on the page, in the right one of the two columns that the eye reads. Then the page goes to its place, once its `load` has given it its length.
RULER = """<script>addEventListener('load', () => setTimeout(() => {
const it = document.createElement('div'), root = document.documentElement;
it.style = 'position:absolute;left:70%%;width:20%%;top:0;margin:0;z-index:2147483646;pointer-events:none;height:' + Math.max(root.scrollHeight, innerHeight + 400 * %(short)d) + 'px;' +
  'background:repeating-linear-gradient(#C82828 0 40px,#C87828 40px 80px,#C8C828 80px 120px,#28A028 120px 160px,#28A0C8 160px 200px,#283CC8 200px 240px)';
root.append(it);
fetch('/place-note?' + encodeURIComponent(JSON.stringify({ kind: 'ruler', scale: devicePixelRatio, at: performance.timeOrigin + performance.now() })));
scrollTo({ top: %(place)s, behavior: 'instant' });
}));</script>"""
MIDDLE = "Math.round((root.scrollHeight - innerHeight) / 2)"
PAGES = {
    "long, middle": ("long", MIDDLE), "article, middle": ("article", MIDDLE), "footer, middle": ("footer", MIDDLE),
    "long, start": ("long", "0"), "long, 27 px down": ("long", "27"),
}
PARTS = {"1": ["long, middle", "article, middle", "footer, middle"], "2": ["long, start", "long, 27 px down"], "3": ["short", "loading"]}
HEAD = '<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><style>html{background:#fff}body{margin:0}</style></head><body>'
# An engine may tell of a first painting only once a word or a picture is on the glass (`moving.html`). So a page that goes to its middle has words there too, clear of the ruler and the field.
WORDS = "".join('<b style="position:absolute;left:62%%;top:%dpx;font:12px sans-serif">Word</b>' % y for y in range(48, 6000, 240))
SEEN = """<script>field.style.top = '%dpx';
for (const kind of ['resize', 'scroll']) visualViewport.addEventListener(kind, () => fetch('/place-note?' + encodeURIComponent(JSON.stringify({ kind: 'seen ' + kind, height: visualViewport.height, inner: innerHeight, top: visualViewport.pageTop, at: performance.timeOrigin + performance.now() }))));
</script></body></html>"""
FIELD, TAP = 640, 670       # CSS px from the view's upper edge: the field's upper edge, and a point in it. The keyboard covers both, the bar neither
TIMES = dict(ms=2_000, coast=500)
OTHER = 10                  # of 255: our bar and a white page are only 15 apart


def address(name):
    return "/frameless/" + re.sub(r"\W+", "-", name)


def lent(exported, folder):
    """The pages of the bars' probe, each with a ruler and at its place, and three of our own. Nothing comes from the net."""
    bars_.lent(exported, folder)
    index = json.loads((folder / "index.json").read_text())
    lent_ = {r["request"]: r["answers"][0] for r in index["routes"]}
    headers = [dict(name="Content-Type", value="text/html; charset=utf-8"), dict(name="Cache-Control", value="no-store"), dict(name="Connection", value="close")]

    def put(name, text, **more):
        file = address(name)[1:].replace("/", "-") + ".html"
        (folder / file).write_text(text)
        index["routes"].append(dict(request=address(name), answers=[dict(when="first", status="200 OK", headers=headers, body=dict(file=file), **more)]))
    for name, (page, place) in PAGES.items():
        answer = lent_.get("/bars/" + page)
        if answer:
            text = (folder / answer["body"]["file"]).read_text()
            at = text.lower().rfind("</body>")
            more = RULER % dict(place=place, short=0)
            put(name, text + more if at < 0 else text[:at] + more + text[at:])
    tell = bars_.TELL.replace("room = 2800", "room = 0")
    put("short", HEAD + '<p style="margin:20px">A short page.</p>' + tell + RULER % dict(place="0", short=0) + "</body></html>")
    # All of it but its last word comes at once; the rest long after the motions. So it never says `load`, and its scripts do not wait for that.
    begun = HEAD + '<p style="margin:20px;height:6000px">A page that is still loading.</p>' + WORDS + (tell + RULER % dict(place=MIDDLE, short=0)).replace("addEventListener('load', () =>", "queueMicrotask(() =>")
    put("loading", begun + "<p>Its end.</p></body></html>", head=dict(bytes=len(begun.encode()), then_ms=40_000))
    put("field", HEAD + WORDS + '<div style="height:6000px"></div><input id="field" style="position:absolute;left:0;width:60%;height:60px;margin:0;padding:0;border:0;outline:0;border-radius:0;background:#00FFC8;color:#00FFC8;caret-color:#00FFC8">'
        + tell + RULER % dict(place="2000", short=0) + SEEN % (2000 + FIELD))
    (folder / "index.json").write_text(json.dumps(index))
    return folder


def cut(record):
    """The record as its motions, on the eye's clock."""
    from_ = spike_judge.of(record["events"], "created")[0]["from"]
    room = spike_judge.of(record["events"], "room")[0]
    notes = [json.loads(n["text"]) for n in record["notes"]]
    loads = [n["at"] for n in notes if n["kind"] == "load"]
    is_loading = record["job"]["bars"].get("loading")
    # A page that never ends its load tells of itself while it is read, some moments after its commit.
    told = spike_judge.of(record["events"], "committed" if is_loading else "finished")
    if not loads or not told:
        raise RuntimeError("the page told nothing of itself")
    clock = loads[0] - (told[0]["ms"] + from_)
    resizes = [n["at"] - clock for n in notes if n["kind"] == "resize"]
    pictures = [dict(bars_.judge.picture(line), height=record["height"], bar=judge.bar(line)) for line in record["lines"] if line.startswith("L ")]
    # An engine may round the size of its pixel: the page says how large one is. Records of before 22:40 on 2026-12-28 do not hold it; WebView's is the screen's own.
    step_ = judge.RULER * record["scale"] * next((n["scale"] for n in notes if n["kind"] == "ruler"), record.get("density", 2.25))
    found, now = [], None
    for event in record["events"]:
        kind = event["kind"]
        if kind == "motion":
            now = dict(step=step_, name=event["name"], start=event["ms"] + from_, events=[], scale=record["scale"], room=room, top=math.ceil(room["clock"] * record["scale"]), bar=(room["whole"] - room["bar"]) * record["scale"])
        elif now is None:
            continue
        elif kind == "moves":
            now["events"].append(dict(kind=kind, moves=[(at + from_, y) for at, y in event["at"]]))
        elif kind == "motion over":
            now["end"], now["place"] = event["ms"] + from_, event["place"]
            now["pictures"] = [p for p in pictures if now["start"] <= p["at"] <= now["end"]]
            now["resizes"] = [at for at in resizes if now["start"] <= at <= now["end"]]
            found.append(now)
            now = None
        elif "at" in event:
            now["events"].append(dict(event, at=event["at"] + from_))
    return found


def play(bars, engine, page, way, plan, seconds=40, **more):
    if bars.is_short:
        kept, seen = [], set()
        for m in plan:
            key = m.get("back"), m.get("control"), "tap" in m and m["name"]
            if key not in seen:
                kept.append(m)
            seen.add(key)
        plan = kept
    name = "frameless-%s-%s" % (way, address(page)[11:] if not page.startswith("/") else page[1:].replace("/", "-"))
    job = dict(name=name, probe="frameless", way=way, bottom=52, loading=page == "loading", motions=plan, **more)
    record = bars.run(engine, page if page.startswith("/") else address(page), job, seconds, other=OTHER)
    if [m["name"] for m in plan] != [e["name"] for e in spike_judge.of(record["events"], "motion over")]:
        raise RuntimeError("motions are missing")
    return cut(record) if not page.startswith("/") else record


def ways(count, **more):
    return [dict(TIMES, name="%s %d" % ("back" if back else "in", i), back=back, **more) for i in range(count) for back in (False, True)]


def row(name, motions, least):
    """Prints a page's line for each of the two ways. Gives how many motions fail a must, or 1 for too few sound ones."""
    faults = 0
    for title in ("in", "back"):
        all_ = [judge.judged(m, m["step"]) for m in motions if m["name"].split()[0] == title]
        sound = [f for f in all_ if not f["why"]]
        if not sound:
            print("  %-19s %-4s void: %s" % (name, title, all_[0]["why"] if all_ else "nothing played"), flush=True)
            faults += 1
            continue
        bad = [f for f in sound if not judge.is_good(f)]
        print("  %-19s %-4s %d, %d void; line off %.1f at most, in %s pictures; unread %d; empty rows %d; resize %s, inside the motion %d; dropped %s%s" % (
            name, title, len(all_), len(all_) - len(sound), max(f["off"] for f in sound), " ".join(str(f["strays"]) for f in sound), sum(f["unread"] for f in sound), max(f["empty"] for f in sound),
            " ".join(str(f["count"]) for f in sound), sum(f["strict"] for f in sound), " ".join("?" if f["dropped"] is None else str(f["dropped"]) for f in sound), "; FAILS %d" % len(bad) if bad else ""), flush=True)
        faults += len(bad) + (len(sound) < least)
    return faults


def is_at_its_place(motions, page):
    """Where the page was before each way in: a page that was to be in the middle had the clock's height above it."""
    if page in ("short", "long, start", "long, 27 px down"):
        return True
    return all(e["place"] > 300 for m in motions for e in m["events"] if e["kind"] == "change")


def way_part(bars, engine, way, pages, count=6, **more):
    print("%s, the upper edge `%s`" % (engine, way))
    faults = 0
    for page in pages:
        motions = play(bars, engine, page, way, ways(count), **more)
        if not is_at_its_place(motions, page):
            print("  %-19s void: the page was not in its middle" % page)
            faults += 1
            continue
        faults += row(page + (" *" if spike_judge.of(bars.last["events"], "created")[0]["ran_before"] else ""), motions, count - 1 if not bars.is_short else 1)
        waited = [e for m in motions for e in m["events"] if e["kind"] == "edge follows" and e["why"] != "told"]
        if waited:
            print("  %-19s the engine's word did not come %d times" % (page, len(waited)))
    print("  (*: a second launch, a new process with the app's data kept)")
    return faults


def controls_part(bars, engine):
    print("%s, controls, `/long` in its middle" % engine)
    faults, jump = 0, None
    for control in ("unscrolled", "twice", "during", "late"):
        plan = [m for i in range(4) for m in (dict(TIMES, name="in %d" % i, back=False, control=control), dict(TIMES, name="back %d" % i, back=True))]
        motions = play(bars, engine, "long, middle", "together", plan)
        jump = motions[0]["room"]["clock"] * bars.scale
        found = [judge.judged(m, m["step"]) for m in motions if m["name"].startswith("in")]
        # The way back of `unscrolled` scrolls all the same, so each way in begins from another place, and the page is long enough for that.
        seen = [not f["why"] and dict(unscrolled=lambda f: abs(f["off"] - jump) <= 2, twice=lambda f: f["count"] == 2, during=lambda f: f["told"] and f["strict"], late=lambda f: f["empties"] > 5)[control](f) for f in found]
        what = [f["why"] or dict(unscrolled="%.1f" % f["off"], twice=f["count"], during=f["told"], late=f["empty"])[control] for f in found]
        faults += bars_.told(control, all(seen), "%s%s" % (what, ", the clock is %.1f" % jump if control == "unscrolled" else ""))
    return faults


def field_part(bars, engine, way="together"):
    plan = [m for i in range(2 if bars.is_short else 4) for m in ([dict(TIMES, name="in %d" % i, back=False)] if i == 0 else []) + [dict(ms=9_000, coast=500, name="field %d" % i, tap=TAP)]]
    motions = play(bars, engine, "field", way, plan, 60)
    print("%s, a field while frameless, the upper edge `%s`" % (engine, way))
    faults = 0
    for m in motions:
        if not m["name"].startswith("field"):
            continue
        keys = max((e["height"] for e in m["events"] if e["kind"] == "keys"), default=0)
        lowest = round((m["room"]["whole"] - keys) * bars.scale)
        wrong = judge.field(m, m["step"], lowest)
        changes = sum(e["kind"] == "change" for e in m["events"])
        first = [e["at"] for e in m["events"] if e["kind"] in ("tap", "keys")]
        print("  %-8s %s; keyboard %d rows, its first sign %.0f ms after the tap; the app's changes %d, resize %d" % (
            m["name"], "ok" if not wrong else "FAILS: " + ", ".join("%s %.1f" % w for w in wrong.items()), round(keys * bars.scale), first[1] - first[0] if len(first) > 1 else -1, changes, len(m["resizes"])), flush=True)
        seen = [json.loads(n["text"]) for n in bars.last["notes"]]
        heights = sorted({round(n["height"]) for n in seen if n["kind"] == "seen resize"})
        print("           the page's visible part was told as %s CSS px high" % (" ".join(map(str, heights)) or "never anything"))
        faults += bool(wrong) or changes != 2
    return faults


def units_part(bars, engine, way="together"):
    """What the page is told of itself: recorded, no mark but b's."""
    record = play(bars, engine, "/spike/units", way, ways(1 if bars.is_short else 3))
    print("%s, what `/spike/units` was told" % engine)
    for note in record["notes"]:
        said = json.loads(note["text"])
        print("  %-6s inner %s, vh %s, svh %s, lvh %s, dvh %s; safe area %s %s %s %s" % tuple(said[k] for k in ("kind", "inner", "vh", "svh", "lvh", "dvh", "top", "right", "bottom", "left")))
    return 0


def picture_part(bars, engine):
    """Probe 8, recorded: what a tab's picture costs, and whether it is the page. A white page is the control: its picture must not pass for the ruler."""
    print("%s, a tab's picture at a third of its size" % engine)
    faults, count = 0, 3 if bars.is_short else 20
    for page, title, count_ in (("/spike/ruler", "at rest", count), ("/spike/moving", "scrolling", count), ("/spike/blank", "white", 4)):
        record = bars.run(engine, page, dict(name="picture-" + title.replace(" ", "-"), probe="picture", count=count_, motions=[]), 60)
        for way in [e["name"] for e in spike_judge.of(record["events"], "motion over")]:
            taken = [e for e in spike_judge.of(record["events"], "picture") if e["of"] == way]
            times = [t for e in spike_judge.of(record["events"], "times") if e["of"] == way for t in zip(e["whole"], e["deadline"])]
            late = "%d of %d frames late" % (sum(whole > deadline for whole, deadline in times), len(times))
            if way == "none":
                print("  %-9s none      %s" % (title, late))
                continue
            right = sum(judge.is_ruler(e["column"], e["height"]) for e in taken)
            if title == "white":
                faults += bars_.told("white, " + way, len(taken) == count_ and right == 0, "%d of %d told as wrong" % (len(taken) - right, len(taken)))
                continue
            cost = ["%.1f / %.1f / %.1f" % judge.spread([e[key] / 1000 for e in taken]) for key in ("main", "whole")]
            size = sorted({(e["width"], e["height"]) for e in taken})
            print("  %-9s %-9s %d of %d are the page; on the main thread %s ms, in all %s ms (middle, 95 %%, most); %s; %s" % (
                title, way, right, len(taken), *cost, late, " ".join("%dx%d" % s for s in size)), flush=True)
            faults += len(taken) != count_
    return faults


def play_part(bars, engine, part, options):
    if part[-1] in PARTS:
        return way_part(bars, engine, part[:-2], PARTS[part[-1]])
    if part == "never":
        return way_part(bars, engine, "never", ["long, middle", "footer, middle"])
    if part == "field":
        return field_part(bars, engine, options.field_way)
    return dict(controls=controls_part, units=units_part, picture=picture_part)[part](bars, engine)


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--short", action="store_true")
    parser.add_argument("--field-way", choices=["together", "held"], default="together")
    parser.add_argument("--pages", default=str(bars_.HERE / "../../contract/test-pages"))
    parser.add_argument("--out", required=True)
    parser.add_argument("part", nargs="+", choices=[*(way + "-" + number for way in ("together", "held") for number in PARTS), "never", "controls", "field", "units", "picture"])
    options = parser.parse_args()
    for number in (signal.SIGTERM, signal.SIGALRM, signal.SIGHUP):
        signal.signal(number, lambda number, _: sys.exit(128 + number))
    tied.tie()
    bars, faults = bars_.Bars(options, lent), 0
    try:
        bars.is_short, bars.density = options.short, bars_.density(bars)
        for part in options.part:
            for engine in bars.engines:
                out, begun = io.StringIO(), time.time()
                try:
                    # A short call judges no number: it only asks whether everything runs to its end.
                    with contextlib.redirect_stdout(out) if options.short else contextlib.nullcontext():
                        found = play_part(bars, engine, part, options)
                    if options.short:
                        print("whole  %s, %s, %.0f s" % (engine, part, time.time() - begun))
                        (bars.out / ("short-%s-%s.txt" % (engine, part))).write_text(out.getvalue())
                    else:
                        faults += found
                except Exception as error:
                    faults += 1
                    # Not the command of a failed adb: the serial is in it.
                    print("FAIL   %s, %s: %s" % (engine, part, type(error).__name__ if isinstance(error, subprocess.SubprocessError) else "%s: %s" % (type(error).__name__, error)))
                sys.stdout.flush()
    finally:
        bars.close()
    print("frameless: %s, %.0f s" % ("%d faults" % faults if faults else "no fault", time.time() - bars.begun))
    return 1 if faults else 0


if __name__ == "__main__":
    sys.exit(main())
