"""Probe 3 of docs/plan/02, 6.1: the engine's live view scaled, moved, cut round and put into another pane (docs/research/engine-bars-2026-12-28.md, section 24).

  moves.py [--short] <part>...

--short: every part with one motion of each kind, to see that the apps, the record and the videos hold. It judges no number.
Parts: plain (our own view, no engine), still, moving (the four kinds over a page), shared (between two panes, in one parent), parents (the same with a parent for each), controls, show, show-parents (videos for a person).
Installs and removes the spike's apps. ANDROID_SERIAL names the phone.
"""
import argparse
import contextlib
import io
import signal
import subprocess
import sys
import time
from statistics import median

import bars as bars_
import bars_judge as judge
import judge as spike_judge
import moves_judge
import run
import tied

ACROSS = 135, 3, 30, 240        # columns: the card's middle; near the pane's edge, where a corner's way is longest; two that cross the corners at rest
OTHER = 8                       # of 255: the colours here are flat, so a row that differs by this is a mixed one, and says where between two rows an edge lies
THICK = 8                       # dp of our frame beyond the page
KINDS = [("out", dict(kind="zoom")), ("in", dict(kind="zoom", back=True)), ("move", dict(kind="move")), ("move back", dict(kind="move", back=True)),
         ("corners", dict(kind="corners")), ("corners back", dict(kind="corners", back=True))]
TIMES = dict(ms=600, coast=500)  # for the driver's patience alone


def plan(rounds=6, **more):
    """[rounds] times: out and in twice, move and corners there and back once."""
    one = [KINDS[0], KINDS[1], KINDS[2], KINDS[3], KINDS[0], KINDS[1], KINDS[4], KINDS[5]]
    return [dict(TIMES, name=name, **how, **more) for _ in range(rounds) for name, how in one]


def cut(record):
    """The record as its motions."""
    from_ = spike_judge.of(record["events"], "created")[0]["from"]
    page = spike_judge.of(record["events"], "first frame")[0]["page"]
    scale, height = record["scale"], record["height"]
    pane = round(page[1] * scale), round((page[1] + page[3]) * scale)
    pictures = []
    for line in record["lines"]:
        if line.startswith("L "):
            at, columns = moves_judge.read(line)
            pictures.append(dict(at=at, columns=[moves_judge.clean(column, height, pane) for column in columns]))
    found, now = [], None
    parts = "whole", "deadline", "gpu", "views", "sync", "commands", "swap"
    for event in record["events"]:
        kind = event["kind"]
        if kind == "motion":
            now = dict(name=event["name"], kind=record["job"]["bars"]["motions"][len(found)]["kind"], start=event["ms"] + from_, moves=[], times={part: [] for part in parts}, pane=pane, scale=scale)
        elif now is None:
            continue
        elif kind == "moves":
            now["moves"] += [[at + from_, *(n * scale / 10 for n in rest)] for at, *rest in event["at"]]
        elif kind == "times":
            for part in parts:
                now["times"][part] += event[part]
        elif kind == "changed":
            now["changed"], now["to"] = event["at"] + from_, event["to"]
        elif kind == "motion over":
            now["end"] = event["ms"] + from_
            now["pictures"] = [p for p in pictures if now["start"] <= p["at"] <= now["end"]]
            found.append(now)
            now = None
    return found


def judged(motion, thick):
    """What the eye saw in one motion that goes by transform."""
    pane, pictures, moves = motion["pane"], motion["pictures"], motion["moves"]
    out = dict(name=motion["name"], kind=motion["kind"], why="", dropped=[], foreign=0, apart=0, unread=0, line=[], round=[], stood=0, still=0)
    if judge.rate([p["at"] for p in pictures]) < judge.RATE:
        return dict(out, why="%.0f pictures a second" % judge.rate([p["at"] for p in pictures]))
    looks = [moves_judge.look(p["columns"][0]) for p in pictures]
    out["foreign"] = max(pane[1] - pane[0] if seen is None else seen["foreign"] for seen in looks)
    away = [moves_judge.apart(p["columns"][0], pane, thick) for p in pictures]
    out["apart"], out["unread"] = max((a for a in away if a is not None), default=0), away.count(None)
    out["line"] = [moves_judge.line(p["columns"][0]) for p in pictures]
    if motion["kind"] == "corners":
        side = [moves_judge.look(p["columns"][1]) for p in pictures]
        seen = [(p["at"], s["top"]) for p, s in zip(pictures, side) if s]
        put = [(m[0], pane[0] + m[2] + moves_judge.arc(ACROSS[1] + 0.5, m[1], m[1] + m[3], m[5])) for m in moves]
    else:
        seen = [(p["at"], s["top"]) for p, s in zip(pictures, looks) if s]
        put = [(m[0], pane[0] + m[2]) for m in moves]
    if len(seen) < 10:
        return dict(out, why="the page was seen in %d pictures" % len(seen))
    out["dropped"] = moves_judge.steps(put, seen)
    _, left, top, width, _, radius = moves[-1]
    for i, x in enumerate(ACROSS[2:], 2):
        # Only the columns that a round corner crosses, in the last pictures, at rest.
        if radius and (left < x < left + radius or left + width - radius < x < left + width):
            ends = [moves_judge.look(p["columns"][i]) for p in pictures[-5:]]
            out["round"] += [moves_judge.off_circle(x + 0.5, s["top"], left, pane[0] + top, left + width, radius) if s else 99 for s in ends]
    last = [p["columns"][0] for p in pictures[-8:]]
    out["still"], out["stood"] = len(last) - 1, sum(moves_judge.stood(a, b) for a, b in zip(last, last[1:]))
    return out


def summary(name, all_, motions, moving=False):
    """Prints one page's lines. Gives (sound motions, those with a missed picture, faults)."""
    sound = [m for m in all_ if not m["why"]]
    faults = 0
    if not sound:
        print("%s: FAIL no sound motion; %s" % (name, all_[0]["why"] if all_ else "none at all"))
        return 0, 0, 1
    groups = {kind: [m for m in all_ if m["name"].split()[0] == kind] for kind in ("out", "in", "move", "corners")}
    bad = {kind: sum(bool(m["dropped"]) for m in group if not m["why"]) for kind, group in groups.items()}
    void = {kind: sum(bool(m["why"]) for m in group) for kind, group in groups.items()}
    rounds = [r for m in sound for r in m["round"]]
    print("%s: %d motions, %d void" % (name, len(all_), len(all_) - len(sound)))
    print("  3.1 with a missed picture: %d of %d (%s); the page stood in %d pictures, left out a frame in %d and was elsewhere in %d, the longest %s px" % (sum(bad.values()), len(sound), ", ".join("%s %d of %d" % (k, bad[k], len(g) - void[k]) for k, g in groups.items()),
          *(sum(how == word for m in sound for _, how, _ in m["dropped"]) for word in ("stood", "jumped", "elsewhere")), max((round(far) for m in sound for _, _, far in m["dropped"]), default=0)))
    print("  3.2 rows of another colour in the page, at most: %d; motions with any: %d" % (max(m["foreign"] for m in sound), sum(m["foreign"] >= 2 for m in sound)))
    print("  3.3 page from its place in our frame, at most: %.1f px; motions over %d: %d; edges that could not be read: %d; round corners at rest from their circle: at most %.1f, middle %.1f" % (
        max(m["apart"] for m in sound), moves_judge.ROOM, sum(m["apart"] > moves_judge.ROOM for m in sound), sum(m["unread"] for m in sound), max(rounds, default=99), median(rounds) if rounds else 99))
    lines = [x for m in sound for x in m["line"]]
    print("  a dark line between our frame and the page: in %d of %d pictures, at rest in %d of %d; at most %.2f px" % (sum(x > 0.05 for x in lines), len(lines), sum(x > 0.05 for m in sound for x in m["line"][-5:]), 5 * len(sound), max(lines)))
    times = {part: [t / 1000 for m in motions for t in m["times"][part]] for part in motions[0]["times"]}
    if times["whole"]:
        late = sum(t > d for t, d in zip(times["whole"], times["deadline"]))
        print("  frames: %d, over 8.3 ms: %d, past the system's deadline: %d (deadline %.1f ms). Middle, 95%%, most: %s" % (len(times["whole"]), sum(t > 8.3 for t in times["whole"]), late, median(times["deadline"]),
              "; ".join("%s %.1f %.1f %.1f" % (part, median(all_), sorted(all_)[len(all_) * 95 // 100], max(all_)) for part, all_ in times.items() if part != "deadline")))
        print("  pictures of the display that are missing: %d of %d" % (sum(judge.gaps([p["at"] for p in m["pictures"]], 120) for m in motions), sum(len(m["pictures"]) for m in motions)))
    if moving:
        print("  the page's own scrolling at the ends: it stood in %d of %d pictures" % (sum(m["stood"] for m in sound), sum(m["still"] for m in sound)))
    if max(void.values()) > 2:
        print("  VOID as a whole: %s" % void)
        faults += 1
    if max(bad.values()) >= 3:
        print("  FAIL 3.1: one kind with 3 or more of its 12")
        faults += 1
    faults += sum((any(m["foreign"] >= 2 for m in sound), any(m["apart"] > moves_judge.ROOM or m["unread"] for m in sound), not rounds or max(rounds) > moves_judge.ROOM))
    return len(sound), sum(bad.values()), faults


def go(bars, engine, page, name, motions, seconds, probe="moves", **more):
    if bars.is_short:
        # One motion for each wrong and each pace; the kinds that go by transform are one and the same code, so all three only over the plain view.
        once = {(m["kind"] if name == "plain" else "", m.get("control"), m.get("seconds"), m.get("way")): dict(m, rest=min(100, m.get("rest", 200))) for m in reversed(motions)}
        motions, more = list(reversed(once.values())), dict(more, settle=200)
    job = dict(name=name, probe=probe, motions=motions, **more)
    found = cut(bars.run(engine, page, job, seconds, across=ACROSS, other=OTHER))
    if bars.is_short:
        whole(bars.last, found, motions)
    return found


def whole(record, found, motions):
    """Everything that a run's record must have, whatever the numbers say."""
    kinds = [e["kind"] for e in record["events"]]
    numbers = [e["n"] for e in record["events"] if "n" in e]
    missing = []
    if [m["name"] for m in found] != [m["name"] for m in motions]:
        missing.append("motions: %s for %s" % ([m["name"] for m in found], [m["name"] for m in motions]))
    if numbers != list(range(len(numbers))):
        missing.append("a line of the record")
    if not record["job"]["bars"].get("plain") and "painted" not in kinds:
        missing.append("painted")
    for motion in found:
        by_transform = motion["kind"] not in ("shared", "parents", "tabs")
        if by_transform and len(motion["moves"]) < 30 or not by_transform and "changed" not in motion:
            missing.append("the way of " + motion["name"])
        if not motion["times"]["whole"] or min(motion["times"]["deadline"]) <= 0:
            missing.append("the frame times of " + motion["name"])
        if len(motion["pictures"]) < 20:
            missing.append("the pictures of " + motion["name"])
    if missing:
        raise RuntimeError("not whole: " + "; ".join(missing))


def video(path):
    """The seconds of a video, from its own boxes. An ended file has `moov`; one that was cut off has none."""
    data = path.read_bytes()
    at, moov = 0, None
    while at + 8 <= len(data):
        size, kind = int.from_bytes(data[at:at + 4], "big"), data[at + 4:at + 8]
        if size == 1:
            size = int.from_bytes(data[at + 8:at + 16], "big")
        if kind == b"moov":
            moov = data[at:at + size]
        if size < 8:
            break
        at += size
    head = moov.find(b"mvhd") if moov else -1
    if head < 0 or b"mdat" not in data:
        raise RuntimeError("%s is no whole video: %d bytes" % (path.name, len(data)))
    wide = moov[head + 4] == 1
    scale = int.from_bytes(moov[head + (24 if wide else 16):][:4], "big")
    length = int.from_bytes(moov[head + (28 if wide else 20):][:8 if wide else 4], "big")
    if not scale or not length:
        raise RuntimeError("%s has no length" % path.name)
    return length / scale


def page_part(bars, engine, density, part):
    motions = go(bars, engine, "/spike/" + dict(plain="quick", still="placed").get(part, part), part, plan(), 80, plain=part == "plain")
    thick = THICK * density * bars.scale
    return summary("%s, %s" % (engine, part), [judged(m, thick) for m in motions], motions, part == "moving")


def parents_judged(motion):
    pane, pictures = motion["pane"], motion["pictures"]
    if judge.rate([p["at"] for p in pictures]) < judge.RATE:
        return dict(why="%.0f pictures a second" % judge.rate([p["at"] for p in pictures]))
    places = [moves_judge.where(p["columns"][0], pane) for p in pictures]
    came = next((i for i, place in enumerate(places) if place == motion["to"]), None)
    return dict(why="", neither=places.count("neither"), both=places.count("both"), came=came is not None, after=pictures[came]["at"] - motion["changed"] if came is not None else -1,
                shift=moves_judge.same_rows(pictures[0]["columns"][0], pictures[-1]["columns"][0], pane) if places[0] not in ("neither", "both") and came is not None else None)


def parents_part(bars, engine, density, kind="shared"):
    motions = go(bars, engine, "/spike/placed", kind, [dict(TIMES, name="%s %d" % (kind, i), kind=kind) for i in range(12)], 40)
    loads = len(spike_judge.of(bars.last["events"], "began"))
    all_ = [parents_judged(m) for m in motions]
    sound = [m for m in all_ if not m["why"]]
    shifts = [m["shift"] for m in sound]
    print("%s, %s: %d motions, %d void" % (engine, {"shared": "one parent for both panes", "parents": "a parent for each pane"}[kind], len(all_), len(all_) - len(sound)))
    print("  3.4 pictures with the page in neither pane: %s; in both: %s; came %s ms after the change; rows moved by %s px; loads told: %d" % (
        " ".join(str(m["neither"]) for m in sound), sum(m["both"] for m in sound), " ".join("%.0f" % m["after"] for m in sound), " ".join("?" if s is None else "%.1f" % s for s in shifts), loads))
    return int(len(sound) < 10 or any(m["neither"] or not m["came"] for m in sound) or any(s is None or s > moves_judge.ROOM for s in shifts) or loads != 1)


def controls_part(bars, engine, density):
    """Four times each wrong, beside the right thing."""
    thick, faults = THICK * density * bars.scale, 0
    names = [("skip", "zoom"), ("black", "zoom"), ("apart", "zoom"), ("square", "zoom"), ("skip", "corners"), ("square", "corners")]
    wrong = [dict(TIMES, name="%s %s" % (control, kind), kind=kind, control=control, back=back) for control, kind in names for back in (False, True)] * 3
    for what in (engine,) if bars.is_short else ("plain", engine):       # call 0 has seen the plain view by itself
        motions = go(bars, engine, "/spike/placed", "controls-" + what, wrong, 60, plain=what == "plain")
        found = [judged(m, thick) for m in motions]
        print("controls over %s" % ("a plain view" if what == "plain" else what))
        for control, kind in names:
            all_ = [m for m in found if m["name"] == "%s %s" % (control, kind) and not m["why"]]
            hits = {"skip": lambda m: bool(m["dropped"]), "black": lambda m: m["foreign"] >= 2, "apart": lambda m: m["apart"] > moves_judge.ROOM, "square": lambda m: max(m["round"], default=0) > moves_judge.ROOM}[control]
            # At the end of the way back there is no corner to see.
            if control == "square":
                all_ = [m for m in all_ if m["round"]]
            faults += bars_.told(control, len(all_) >= 2 and all(map(hits, all_)), "%s: %d of %d" % (kind, sum(map(hits, all_)), len(all_)))
    motions = go(bars, engine, "/spike/placed", "controls-blank", [dict(TIMES, name="blank %d" % i, kind="shared", control="blank") for i in range(6)], 30)
    found = [m for m in map(parents_judged, motions) if not m["why"]]
    return faults + bars_.told("blank", len(found) >= 4 and all(m["neither"] >= 2 for m in found), "neither pane in %s pictures" % " ".join(str(m["neither"]) for m in found))


def show_part(bars, engine, part):
    """A video for a person's eye: each way at its own pace, then four times slower. The still places last long enough for a picture."""
    kinds = [dict(TIMES, name="shared %d" % i, kind="shared", rest=900) for i in range(6)] if part == "show-parents" else [
        dict(TIMES, name=name, rest=700, **how, **more) for more in ({}, dict(seconds=1.2, ms=2000)) for name, how in KINDS]
    name, there = "%s-%s" % (engine, part), "/data/local/tmp/plain-moves.mp4"
    film = subprocess.Popen([run.ADB, "-s", bars.device.serial, "shell", "screenrecord", "--bit-rate", "24000000", "--time-limit", "3" if bars.is_short else "28", there], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    try:
        go(bars, engine, "/bars/show/pictures", name, kinds, 40, behind="#D8D8DE", frame="#D8D8DE")
        film.wait(35)
        bars.device.adb("pull", there, str(bars.out / (name + ".mp4")))
    finally:
        if film.poll() is None:
            film.wait(35)
        bars.device.adb("shell", "rm", "-f", there)
    print("  %s: %.1f s of video, %d KB" % (name, video(bars.out / (name + ".mp4")), (bars.out / (name + ".mp4")).stat().st_size // 1000), flush=True)
    return 0


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--short", action="store_true")
    parser.add_argument("--pages", default=str(bars_.HERE / "../../contract/test-pages"))
    parser.add_argument("--out", required=True)
    parser.add_argument("part", nargs="+", choices=["plain", "still", "moving", "shared", "parents", "controls", "show", "show-parents"])
    options = parser.parse_args()
    for number in (signal.SIGTERM, signal.SIGALRM, signal.SIGHUP):
        signal.signal(number, lambda number, _: sys.exit(128 + number))
    tied.tie()
    bars, faults = bars_.Bars(options), 0
    bars.is_short = options.short
    try:
        density = int(bars.device.adb("shell", "wm", "density").decode().split()[-1]) / 160
        for part in options.part:
            for engine in bars.engines:
                try:
                    if options.short:
                        faults += short(bars, engine, density, part)
                    else:
                        faults += do(bars, engine, density, part)
                except (RuntimeError, subprocess.SubprocessError, IndexError, ValueError) as error:
                    faults += 1
                    # Not the command of a failed adb: the serial is in it.
                    print("FAIL %s, %s: %s" % (part, engine, type(error).__name__ if isinstance(error, subprocess.SubprocessError) else error))
                sys.stdout.flush()
    finally:
        bars.close()
    print("moves: %s, %.0f s" % ("%d faults" % faults if faults else "no fault", time.time() - bars.begun))
    return 1 if faults else 0


def short(bars, engine, density, part):
    """One part of call 0. What it says about numbers is not shown."""
    begun, out, name = time.time(), io.StringIO(), "%s, %s" % (engine, part)
    try:
        with contextlib.redirect_stdout(out):
            do(bars, engine, density, part)
        films = [line.strip() for line in out.getvalue().splitlines() if " of video" in line]
        print("whole  %s, %.0f s%s" % (name, time.time() - begun, "; " + films[0] if films else ""), flush=True)
        return 0
    except Exception as error:
        print("FAIL   %s: %s" % (name, type(error).__name__ if isinstance(error, subprocess.SubprocessError) else "%s: %s" % (type(error).__name__, error)), flush=True)
        return 1


def do(bars, engine, density, part):
    if part in ("plain", "still", "moving"):
        return page_part(bars, engine, density, part)[2]
    if part in ("shared", "parents"):
        return parents_part(bars, engine, density, part)
    if part == "controls":
        return controls_part(bars, engine, density)
    return show_part(bars, engine, part)


if __name__ == "__main__":
    sys.exit(main())
