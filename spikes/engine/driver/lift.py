"""Frameless mode, probe 14 c: what is fixed at the page's lower edge against the 44 dp strip that brings the bars back. WebView, on the device that ANDROID_SERIAL names (docs/research/engine-bars-2026-12-28.md, section 34).

  lift.py [--short] --out <folder> <part>...

  pages     a footer under a fixed header, a banner, a chat button, two at once, a sticky bar, one that comes while frameless is on
  zoom      footer, banner and chat button at Plain's zoom of 0.5, 1.5 and 3.0
  wide      a page 980 wide, and a pinch on two pages
  band      the plan's other way: the view stops above the strip
  show      a picture of both ways for a person's eye
  controls  no lift, a lift by twice the strip, a lift 700 ms late; each must be seen
--short: one motion each way, no number judged.
"""
import argparse
import json
import signal
import subprocess
import sys
import threading
import time
from pathlib import Path

import bars as bars_
import frameless
import judge as spike_judge
import lift_judge as judge
import tied

STRIP, BLUE, GREEN = 44, "#2973FF", "#1F6F43"
VIEW = '<meta name="viewport" content="width=device-width, initial-scale=1">'
BAR = '<div id="foot" style="position:fixed;left:0;right:0;bottom:0;height:56px;background:%s"></div>' % BLUE
HEADER = '<div id="head" style="position:fixed;left:0;right:0;top:0;height:56px;background:%s"></div>' % GREEN
CHAT = '<button id="chat" style="position:fixed;right:16px;bottom:%%dpx;width:56px;height:56px;border:0;border-radius:50%%%%;background:%s;transition:all .3s"></button>' % BLUE
CARD = '<div id="card" style="position:fixed;left:16px;right:16px;bottom:16px;height:140px;border-radius:12px;background:%s;transition:all .3s"></div>' % BLUE
# name: (what the head says of the viewport, the page's own part, CSS px between the thing and the page's lower edge, the column that meets it by CSS px from the right edge)
PAGES = {
    "footer": (VIEW, HEADER + BAR, 0, 44), "banner": (VIEW, CARD, 16, 44), "chat": (VIEW, CHAT % 16, 16, 44), "two": (VIEW, BAR + CHAT % 72, 0, 200),
    "sticky": (VIEW, "", 0, 44), "comes": (VIEW, "<script>addEventListener('load', () => setTimeout(() => document.body.insertAdjacentHTML('beforeend', %s), 4000));</script>" % json.dumps(BAR), 0, 44),
    "wide": ("", BAR, 0, 100),
}


def text(name, **how):
    """One of our scripts, with what it is to do."""
    here = Path(__file__).resolve().parent
    return (here / name).read_text().replace("  HIT;\n", (here / "hit.js").read_text(), 1).replace("HOW;", json.dumps(how) + ";", 1)


def lent(exported, folder):
    folder.mkdir(parents=True, exist_ok=True)
    headers = [dict(name="Content-Type", value="text/html; charset=utf-8"), dict(name="Cache-Control", value="no-store"), dict(name="Connection", value="close")]
    routes, tell = [], bars_.TELL.replace("room = 2800", "room = 0")
    text = "".join("<p>%d. Plain text that fills the page, so that there is something to read and to scroll.</p>" % i for i in range(1, 121))
    for name, (view, own, *_) in PAGES.items():
        body = '<main style="padding:60px 16px 0">%s</main>' % text
        if name == "sticky":
            body = '<div>%s<div id="foot" style="position:sticky;bottom:0;height:56px;background:%s"></div></div>' % (body, BLUE)
        (folder / (name + ".html")).write_text('<!doctype html><html><head><meta charset="utf-8">%s<title>%s</title><style>html{background:#fff}body{margin:0;font:16px/1.5 sans-serif;color:#555}</style></head><body>%s%s%s</body></html>' % (
            view, name, body, own, tell + "<script>addEventListener('load', () => scrollTo(0, 1500));</script>"))
        routes.append(dict(request="/lift/" + name, answers=[dict(when="first", status="200 OK", headers=headers, body=dict(file=name + ".html"))]))
    (folder / "index.json").write_text(json.dumps(dict(routes=routes)))
    return folder


def play(all_, page, zoom=1, fault="", plan=None, **more):
    _, _, gap, right = PAGES[page]
    width = 980 if page == "wide" else all_.size[0] / all_.density
    x = round((width - right * zoom) / width * bars_.WIDE)
    count = 1 if all_.is_short else 3
    job = dict(name="lift-%s-%s%s%s" % (page, zoom, "-" + fault if fault else "", "-band" if more.get("band") else ""), probe="frameless", way="together", bottom=52, colors=dict(foot=BLUE, ruler3=GREEN),
               lift_script=text("lift.js", zoom=zoom, fault=fault), motions=plan or frameless.ways(count), **more)
    record = all_.run("webview", "/lift/" + page, job, 40, across=(x, bars_.WIDE // 2), other=frameless.OTHER)
    motions, mirror = frameless.cut(record), record["scale"]
    colors = dict(bars_.judge.COLORS, foot=int(BLUE[1:], 16), ruler3=int(GREEN[1:], 16))
    pictures = [dict(bars_.judge.picture(line, colors), height=record["height"]) for line in record["lines"] if line.startswith("L ")]
    for motion in motions:
        motion["pictures"] = [p for p in pictures if motion["start"] <= p["at"] <= motion["end"]]
    css = all_.size[0] / width * mirror                     # mirror pixels of one CSS px of an unzoomed page
    return record, motions, STRIP * all_.density * mirror, gap * zoom * css


def case(all_, title, page, zoom=1, fault="", plan=None, **more):
    """Prints a line for each way. Gives (faults, the ways in as they were judged)."""
    record, motions, strip, own = play(all_, page, zoom, fault, plan, **more)
    said = [json.loads(e["said"]) for e in spike_judge.of(record["events"], "lift")]
    puts = [s for s in said if "why" in s]
    want = max(strip, own + (strip if more.get("band") else 0))
    ins = [judge.entering(m, 0, strip) for m in motions if m["name"].startswith("in")]
    if page == "comes":
        ins = ins[1:]                                       # the first way in is over before it comes
    backs = [judge.leaving(m, 0, m["bar"]) for m in motions if m["name"].startswith("back")]
    wrong = [judge.verdict(f, want) for f in ins]
    faults = sum(map(bool, wrong)) + sum(bool(f) and f["under"] > 0 for f in ins) + sum(judge.verdict(f, own) != "" for f in backs) + (not ins)
    print("  %-16s stands %s above the glass's edge, wanted %.0f%s; seen lower on the way in %s pictures, by up to %s; back on the bar at %s, wanted %.0f, elsewhere in %s pictures, by up to %s" % (
        title, " ".join("?" if f is None else "%.0f" % f["gap"] for f in ins), want, " (%s)" % "; ".join(sorted(set(filter(None, wrong)))) if any(wrong) else "",
        " ".join("?" if f is None else str(f["under"]) for f in ins), " ".join("?" if f is None else "%.0f" % f["by"] for f in ins),
        " ".join("?" if f is None else "%.0f" % f["gap"] for f in backs), own, " ".join("?" if f is None else str(f["elsewhere"]) for f in backs), " ".join("?" if f is None else "%.0f" % f["by"] for f in backs)))
    if puts:
        first = [s for s in puts if s["why"] == "on"]
        print("  %-16s the script: %d times, %s ms at the way in, most %.1f; lifted %s" % ("", len(puts), " ".join("%.1f" % (s["cost"] / 1000) for s in first), max(s["cost"] for s in puts) / 1000, puts[-1]["lifted"]), flush=True)
    return faults, ins


def pages_part(all_):
    faults = 0
    for page in ("footer", "banner", "chat", "two", "sticky"):
        faults += case(all_, page, page)[0]
    plan = [dict(frameless.TIMES, name="in 0", back=False), dict(name="idle", idle=3500, ms=3500, coast=0), dict(frameless.TIMES, name="back 0", back=True)]
    record, motions, strip, _ = play(all_, "comes", plan=plan)
    pictures = [p for m in motions if m["name"] == "idle" for p in m["pictures"]]
    looks = [(p["at"], p["height"] - judge.lowest(p, 0)[0]) for p in pictures if judge.lowest(p, 0)]
    if not looks:
        print("  FAIL comes: it was never seen")
        return faults + 1
    low = [at for at, gap in looks if gap < strip - 1]
    print("  %-16s stands %.0f above the glass's edge, wanted %.0f; it lay under the strip for %.0f ms first" % ("comes", looks[-1][1], strip, (low[-1] - low[0]) if low else 0), flush=True)
    return faults + (abs(looks[-1][1] - strip) > 1)


def zoom_part(all_):
    return sum(case(all_, "%s at %s" % (page, zoom), page, zoom)[0] for page in ("footer", "banner", "chat") for zoom in (0.5, 1.5, 3.0))


def wide_part(all_):
    faults = case(all_, "980 wide", "wide")[0]
    # The button is beside the glass once the middle of the page is twice as large.
    for page in ("footer", "banner"):
        plan = [dict(frameless.TIMES, name="in 0", back=False), dict(name="pinch", pinch=2, ms=2500, coast=900), dict(frameless.TIMES, name="back 0", back=True)]
        record, motions, strip, own = play(all_, page, plan=plan)
        puts = [s for s in (json.loads(e["said"]) for e in spike_judge.of(record["events"], "lift")) if "why" in s]
        last = [judge.lowest(p, 1) for m in motions if m["name"] == "pinch" for p in m["pictures"][-20:]]
        gaps = sorted(record["height"] - look[0] for look in last if look)
        gap = gaps[len(gaps) // 2] if gaps else None
        want = max(strip, own * 2)
        is_right = gap is not None and abs(gap - want) <= 1
        faults += not is_right
        print("  %-16s stands %s above the glass's edge after a pinch to twice the size, wanted %.0f  %s; the script's words %s" % (page + ", pinched", gap, want, "ok" if is_right else "WRONG",
              [(s["why"], s["lifted"]) for s in puts]), flush=True)
    return faults


def band_part(all_):
    return sum(case(all_, page + ", band", page, fault="none", band=True)[0] for page in ("footer", "chat"))


def show_part(all_):
    plan = [dict(frameless.TIMES, name="in 0", back=False), dict(name="idle", idle=4500, ms=4500, coast=0)]
    for page in ("footer", "chat"):
        for band in (False, True):
            name = "show-%s-%s.png" % (page, "band" if band else "lift")
            shot = threading.Timer(6, lambda name=name: (all_.out / name).write_bytes(all_.device.adb("exec-out", "screencap", "-p")))
            shot.start()
            play(all_, page, fault="none" if band else "", plan=plan, band=band)
            shot.join()
            print("  %s: %d kB" % (name, (all_.out / name).stat().st_size // 1024))
    return 0


def controls_part(all_):
    none, double, late = (case(all_, fault, "footer", fault=fault)[1] for fault in ("none", "double", "late"))
    strip = STRIP * all_.density * all_.scale
    return sum([bars_.told("no lift", bool(none) and all(f and judge.verdict(f, strip).startswith("under") for f in none), "each stood under the strip"),
                bars_.told("twice the strip", bool(double) and all(f and judge.verdict(f, strip).startswith("too high") for f in double), "each stood too high"),
                bars_.told("late", bool(late) and all(f and f["under"] > 5 for f in late), "seen under the strip in %s pictures" % " ".join(str(f["under"]) if f else "?" for f in late))])


def main():
    run = dict(pages=pages_part, zoom=zoom_part, wide=wide_part, band=band_part, show=show_part, controls=controls_part)
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--short", action="store_true")
    parser.add_argument("--pages", default=str(bars_.HERE / "../../contract/test-pages"))
    parser.add_argument("--out", required=True)
    parser.add_argument("part", nargs="+", choices=list(run))
    options = parser.parse_args()
    for number in (signal.SIGTERM, signal.SIGALRM, signal.SIGHUP):
        signal.signal(number, lambda number, _: sys.exit(128 + number))
    tied.tie()
    all_, faults = bars_.Bars(options, lent), 0
    try:
        all_.is_short, all_.density = options.short, bars_.density(all_)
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
    print("lift: %s, %.0f s" % ("%d faults" % faults if faults else "no fault", time.time() - all_.begun))
    return 1 if faults else 0


if __name__ == "__main__":
    sys.exit(main())
