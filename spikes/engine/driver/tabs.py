"""The tab switch (docs/research/engine-bars-2026-12-28.md, section 27): the page of one tab leaves the screen and another tab's comes.

  tabs.py [--short] <part>...

Parts: back (60 returns of tabs, each watched for 2 s; first returns apart; --way attach, later, aside, drawn), switch (each way 12 times, quickly, and the control), kept (6 tabs, 20 s at rest, then to each of them; and their memory). --short: one of each, no number judged.
"""
import argparse
import contextlib
import io
import re
import signal
import subprocess
import sys
import threading
import time
from statistics import median

import bars as bars_
import bars_judge as judge
import moves
import moves_judge
import tied

WAYS = ["attach", "beneath", "hidden", "aside", "drawn"]
REST = 20                       # seconds that the kept tabs lie still
WEIGHED = 12                    # seconds after the start: by then all 6 are loaded, and none has been shown again
TIMES = dict(kind="tabs", ms=400, coast=100)


def pages(count):
    return ["/spike/tab-%d" % (i % 3) for i in range(count)]


def whose(rows, pane):
    """Whose page fills the pane: 0 to 2, by its two colours, or None. Nine tenths of the rows must be of one page."""
    shares = [0, 0, 0]
    for name, first, end in rows:
        if moves_judge.is_page(name):
            shares[int(name[5:]) // 2] += end - first
    best = max(range(3), key=shares.__getitem__)
    return best if shares[best] >= 0.9 * (pane[1] - pane[0]) else None


def judged(motion):
    pictures, new = motion["pictures"], int(motion["to"]) % 3
    rate = judge.rate([p["at"] for p in pictures])
    if rate < judge.RATE:
        return dict(why="%.0f pictures a second" % rate)
    seen = [whose(p["columns"][0], motion["pane"]) for p in pictures]
    if new not in seen:
        return dict(why="", empty=seen.count(None), wrong=0, came=None)
    first = seen.index(new)
    return dict(why="", empty=seen.count(None), wrong=sum(s not in (None, new) for s in seen[first:]), came=pictures[first]["at"] - motion["changed"])


def line(name, found, least):
    """Prints one way's line. Gives 1 when it shows an empty picture, the wrong page, or never the right one."""
    sound = [f for f in found if not f["why"]]
    bad = [f for f in sound if f["empty"] or f["wrong"] or f["came"] is None]
    came = [f["came"] for f in sound if f["came"] is not None]
    print("  %-8s %2d switches, %d void; empty pictures: %s; the new page %s ms after the switch%s" % (name, len(found), len(found) - len(sound), " ".join(str(f["empty"]) for f in sound) or "-",
          "%.0f to %.0f, middle %.0f," % (min(came), max(came), median(came)) if came else "never came,", "; WRONG page %d" % sum(f["wrong"] for f in sound) if any(f["wrong"] for f in sound) else ""), flush=True)
    return int(bool(bad) or len(sound) < least)


def switch_part(bars, engine):
    plan = [dict(TIMES, name="%s %d" % (way, i), way=way) for way in WAYS for i in range(12)] + [dict(TIMES, name="blank %d" % i, way="attach", control="blank") for i in range(4)]
    motions = moves.go(bars, engine, pages(3), "tabs-switch", plan, 90, probe="tabs")
    print("%s, quick switches between 3 tabs" % engine)
    found = {way: [judged(m) for m in motions if m["name"].split()[0] == way] for way in [*WAYS, "blank"]}
    good = [way for way in WAYS if not line(way, found[way], 10)]
    print("  ways without an empty picture: %s" % (", ".join(good) or "none"))
    # The control must be worse than the way that it spoils.
    late = [f["empty"] for f in found["blank"] if not f["why"]]
    right = [f["empty"] for f in found["attach"] if not f["why"]]
    return bars_.told("blank", len(late) >= 3 and bool(right) and median(late) >= median(right) + 2, "empty pictures %s, right %s" % (late, right))


def processes(bars):
    return {int(pid): name for pid, name in re.findall(r"^\s*(\d+)\s+(\S+)$", bars.device.adb("shell", "ps", "-A", "-o", "PID,NAME").decode(errors="replace"), re.M)}


def weigh(bars, engine, before):
    """The memory of the app and of the processes that its engine started, in MB: {name: PSS}."""
    app, found = bars.device.app(engine), {}
    for pid, name in processes(bars).items():
        if name.startswith(app) or "webview" in name and "sandboxed" in name and pid not in before:
            text = bars.device.adb("shell", "dumpsys", "meminfo", "-s", str(pid)).decode()
            size = re.search(r"TOTAL PSS:\s+(\d+)", text)
            if size:
                key = "app" if name == app else name.split(":")[1].rstrip("0123456789")
                found[key] = found.get(key, 0) + int(size[1]) / 1024
    return found


def kept_part(bars, engine, only=()):
    bad, chosen = [], [w for w in (WAYS if not bars.is_short else ("attach", WAYS[-1])) if not only or w in only]
    print("%s, 6 tabs, 5 of them not on screen for %d s" % (engine, REST))
    for way in chosen:
        rest = 1 if bars.is_short else REST
        plan = [dict(TIMES, name="%s %d" % (way, i), way=way, rest=rest * 1000 if i == 0 else 200) for i in range(5)]
        before, weighed, begun, ended = processes(bars), {}, time.time(), []

        def look(weighed=weighed, before=before, ended=ended):
            with contextlib.suppress(subprocess.SubprocessError):
                weighed.update(weigh(bars, engine, before))
                ended.append(time.time())
        timer = threading.Timer(2 if bars.is_short else WEIGHED, look)
        timer.start()
        try:
            motions = moves.go(bars, engine, pages(3 if bars.is_short else 6), "tabs-kept-" + way, plan, 60, probe="tabs")
        finally:
            timer.join()
        # The engine draws its pages in processes of its own. With the app alone on the scales the kept pages are not weighed.
        if not ended or "app" not in weighed or len(weighed) < 2:
            raise RuntimeError("%s: weighed only %s" % (way, ", ".join(weighed) or "nothing"))
        # The first switch comes no earlier than the rest after the start. What is weighed later is another thing.
        if ended[0] - begun > REST and not bars.is_short:
            raise RuntimeError("%s: weighed too late, %.0f s after the start" % (way, ended[0] - begun))
        if line(way, [judged(m) for m in motions], 5):
            bad.append(way)
        print("           %.0f MB: %s" % (sum(weighed.values()), ", ".join("%s %.0f" % (name, size) for name, size in sorted(weighed.items()))), flush=True)
    print("  ways without an empty picture: %s" % (", ".join(w for w in chosen if w not in bad) or "none"))
    return 0


def back_part(bars, engine, only=()):
    """60 returns in each way. `later` is `attach` with the page told only after its view is attached that it is on the screen."""
    faults = 0
    for name in only or ("attach", "later", "aside", "drawn"):
        way, count = "attach" if name == "later" else name, 60 if not bars.is_short else 3
        tabs = (20 if way == "attach" else 8) if not bars.is_short else 3
        plan = [dict(TIMES, name="%s %d" % (name, i), way=way, rest=50, watched=True, resumed_last=name == "later") for i in range(count)]
        if name == "attach":
            plan += [dict(TIMES, name="blank %d" % i, way=way, rest=50, watched=True, control="blank", held=264) for i in range(3 if not bars.is_short else 1)]
        # `go` keeps one motion of each kind in a short run; these differ in nothing that it knows.
        motions = moves.go(bars, engine, pages(tabs), "tabs-back-" + name, plan, 90, probe="tabs")
        events = bars.last["events"]
        said = {kind: {e["of"]: e for e in events if e["kind"] == kind} for kind in ("word", "miss", "late", "brought")}
        rows = {"first returns": [], "later returns": []}
        early, unlike = [], []
        for i, motion in enumerate(m for m in motions if not m["name"].startswith("blank")):
            found = judged(motion)
            # Every tab was on the screen once, as it loaded. The first round brings each back for the first time.
            rows["first returns" if i < tabs else "later returns"].append((motion["name"], found))
            word = said["word"].get(motion["name"])
            # Both on one clock: how long after the word the page came, less the mirror's own way of some 27 ms.
            if word and found.get("came") is not None:
                early.append(found["came"] - word["after"])
            if not found["why"] and (found["came"] is None or found["came"] > 1900) != (motion["name"] in said["miss"]):
                unlike.append(motion["name"])
        print("%s, %s, %d tabs" % (engine, name, tabs))
        misses = [n for n in said["miss"] if not n.startswith("blank")]
        for title, all_ in rows.items():
            came = [f["came"] for _, f in all_ if f.get("came") is not None]
            print("  %-14s %2d, never came %d, late %d; empty pictures, most %d; the new page after %s ms" % (title, len(all_), sum(n in said["miss"] for n, _ in all_), sum(n in said["late"] for n, _ in all_),
                  max([f["empty"] for n, f in all_ if not f["why"] and n not in said["miss"]], default=0), "%.0f to %.0f" % (min(came), max(came)) if came else "-"))
        for n in misses:
            print("  MISS %s: the engine's word %s; brought by %s" % (n, "after %d ms" % said["word"][n]["after"] if n in said["word"] else "never came", said["brought"].get(n, dict(by="?"))["by"]))
        silent = [m["name"] for m in motions if m["name"] not in said["word"]]
        print("  the engine's word: missing %d times; the page is on the mirror %s ms after it" % (len(silent), "%.0f to %.0f" % (min(early), max(early)) if early else "-"))
        if unlike:
            faults += 1
            print("  FAIL the eye and the app do not agree about %s" % ", ".join(unlike))
        if name == "attach":
            held = [m["name"] for m in motions if m["name"].startswith("blank")]
            faults += bars_.told("blank", bool(held) and all(n in said["miss"] for n in held), "%d of %d called a miss" % (sum(n in said["miss"] for n in held), len(held)))
        elif way != "attach":
            print("  %s the mark, no miss in 60: %d" % ("ok  " if not misses else "FAILS", len(misses)))
    return faults


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--short", action="store_true")
    parser.add_argument("--way", choices=[*WAYS, "later"], action="append", help="of `kept` and `back`: these alone")
    parser.add_argument("--pages", default=str(bars_.HERE / "../../contract/test-pages"))
    parser.add_argument("--out", required=True)
    parser.add_argument("part", nargs="+", choices=["switch", "kept", "back"])
    options = parser.parse_args()
    for number in (signal.SIGTERM, signal.SIGALRM, signal.SIGHUP):
        signal.signal(number, lambda number, _: sys.exit(128 + number))
    tied.tie()
    bars, faults = bars_.Bars(options), 0
    bars.is_short = options.short
    try:
        for part in options.part:
            for engine in bars.engines:
                name, out, begun = "%s, %s" % (engine, part), io.StringIO(), time.time()
                try:
                    with contextlib.redirect_stdout(out) if options.short else contextlib.nullcontext():
                        fault = switch_part(bars, engine) if part == "switch" else (back_part if part == "back" else kept_part)(bars, engine, options.way or ())
                    if options.short:
                        print("whole  %s, %.0f s" % (name, time.time() - begun))
                    else:
                        faults += fault
                except Exception as error:
                    faults += 1
                    # Not the command of a failed adb: the serial is in it.
                    print("FAIL   %s: %s" % (name, type(error).__name__ if isinstance(error, subprocess.SubprocessError) else "%s: %s" % (type(error).__name__, error)))
                sys.stdout.flush()
    finally:
        bars.close()
    print("tabs: %s, %.0f s" % ("%d faults" % faults if faults else "no fault", time.time() - bars.begun))
    return 1 if faults else 0


if __name__ == "__main__":
    sys.exit(main())
