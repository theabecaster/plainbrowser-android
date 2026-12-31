"""SP-21 and SP-9 on the phone that ANDROID_SERIAL names (docs/research/feel-2026-12-29.md).
  feel.py <apk> <out folder> touch <set> | motor <set>
  feel.py again <kept record> <motor set>
Installs the small app, runs one set, takes the app away. No setting is touched."""
import json
import subprocess
import sys
import time
from pathlib import Path

import feel_judge as judge

APP = "com.plainbrowser.spike.feel"
KINDS = dict(selection=26, tap=1, threshold=23, back_out=24, drop=4, close=6, success=16, failed=17)      # HapticFeedbackConstants of plan 03's C path


def shell(words, check=True):
    return subprocess.run(["adb", "shell", words], capture_output=True, text=True, check=check, timeout=140).stdout


def lines(name):
    return [json.loads(line) for line in shell("run-as %s cat files/%s" % (APP, name)).splitlines()]


# ---- SP-21: (name, from x, from y, to x, to y, ms, wanted). x from the left, negative from the right; y up from the bottom edge. All in dp.

class Places:
    """The cases for what the window says of itself: `low` is the mandatory inset at the bottom, `edge` Back's area at a side, `tap` where the system keeps taps too."""

    def __init__(self, low, edge, tap):
        self.low, self.edge, self.tap = low, edge, tap

    def up(self, at, ms=200):
        return ("up from %g, %d ms" % (at, ms), 224, at, 224, at + 320, ms, "ours" if at > self.low else "system")

    def side(self, x, y):
        far = 180 if x >= 0 else -180
        return ("in from %s %g, at %g" % ("left" if x >= 0 else "right", abs(x), y), x, y, x + far, y, 200, "ours" if y > self.low and (abs(x) > self.edge or self.edge == 0) else "system")

    def level(self, y):
        return ("along at %g" % y, 100, y, 340, y, 200, "ours" if y > self.low else "system")

    def press(self, x, y):
        return ("tap at %g, %g" % (x, y), x, y, x, y, 60, "ours" if y > self.tap else "system")

    def down(self, y, ms):
        return ("push down from %g, %d ms" % (y, ms), 224, y, 224, 0, ms, "ours")

    def cases(self, which):
        middle, low = ("mid screen, the control", 224, 400, 224, 700, 200, "ours"), self.low
        both = [(sign, x) for sign in (1, -1) for x in (1, 12, 24, 28, 31, 34, 44)]
        return {
            "bottom": [middle] + [self.up(at) for at in (2, 10, 20, low - 4, low - 2)] + [self.up(low - 1), self.up(low + 1)] * 4
                      + [self.up(at) for at in (low + 4, low + 8, 56, 72)] * 2 + [self.up(at, ms) for at in (low - 4, low + 4) for ms in (80, 600)],
            "pill": [middle, self.up(2)] + [self.press(x, y) for y in (1, 6, 12, 20, 30, 44) for x in (224, 60)] + [self.level(y) for y in (10, 24, low - 2, low + 2, 40, 56)] * 2
                    + [self.down(y, ms) for y in (low + 2, 44, 53, 72) for ms in (120, 400)],
            "sides": [middle] + [self.side(sign * x, y) for y in (56, 400) for sign, x in both] + [self.side(sign * x, 20) for sign in (1, -1) for x in (3, 40)]
                     + [("up at the side %g" % x, x, 40, x, 340, 200, "ours") for x in (4, 20, -4, -20)],
            # Few enough for two kinds of navigation in one turn of an emulator.
            "short": [middle] + [self.up(low - 1), self.up(low + 1)] * 3 + [self.press(x, y) for y in (6, 20, 44, 52) for x in (224, 60)] + [self.level(low - 4), self.level(low + 2)]
                     + [self.down(low + y, 200) for y in (2, 12)] + [self.side(sign * x, low + 24) for sign in (1, -1) for x in (1, 12, 40)],
        }[which]


def inset(size, name):
    return [side / size["density"] for side in json.loads(size[name])]


def touch(which, out):
    shell("am start -W -n %s/.TouchActivity" % APP)
    time.sleep(1)
    size = [e for e in lines("touch.jsonl") if e["kind"] == "insets"][-1]
    print("insets " + json.dumps(size))
    d, width, height = size["density"], size["width"], size["height"]
    cases = Places(inset(size, "mandatory")[3], inset(size, "gestures")[0], inset(size, "tappable")[3]).cases(which)
    script = []
    for n, (name, x, y, x2, y2, ms, _) in enumerate(cases):
        if name.startswith("along") or name.endswith("at 20"):         # the quick switch finds our own other task behind this one
            script += ["am start -n %s/.OtherActivity >/dev/null" % APP, "sleep 0.6"]
        place = lambda x, y: "%d %d" % (round(x * d) if x >= 0 else width - 1 + round(x * d), min(height - 1, height - round(y * d)))
        script += ["am start -n %s/.TouchActivity --es mark %d >/dev/null" % (APP, n), "sleep 0.9", "input swipe %s %s %d" % (place(x, y), place(x2, y2), ms), "sleep 0.8",
                   "am start -n %s/.TouchActivity --es mark after >/dev/null" % APP]         # what gets the next case ready belongs to none
    script += ["am start -n %s/.TouchActivity --es mark end >/dev/null" % APP, "sleep 0.5"]
    shell("; ".join(script))
    events, found = lines("touch.jsonl"), {}
    out.joinpath("touch-%s.jsonl" % which).write_text("\n".join(map(json.dumps, events)))
    now = None
    for e in events:
        if e["kind"] == "mark":
            now = found.setdefault(e["name"], [])
        elif now is not None:
            now.append(e)
    wrong = 0
    for n, case in enumerate(cases):
        said = judge.whose(found.get(str(n), []))
        # Where the system keeps taps too, its own button answers, or nothing does.
        good = said.startswith(case[6]) or (said == "nothing came" and case[6] == "system" and case[0].startswith("tap"))
        wrong += not good
        moves = sum(e.get("of", 0) for e in found.get(str(n), []) if e["kind"] == "move")
        print("%-28s %-14s %s%s" % (case[0], said, "%d moves seen" % moves, "" if good else "   NOT AS WANTED: " + case[6]))
    print("%d of %d as wanted" % (len(cases) - wrong, len(cases)))


# ---- SP-9

GRAINS = [(0, .17), (43, .22), (71, .15), (112, .27), (137, .20), (168, .31), (186, .24), (214, .35), (231, .28), (255, .39), (268, .33), (288, .42), (300, .45)]      # the pin's
PRESS = [(at, 0.55 + 0.25 * (v - 0.15) / 0.30) for at, v in GRAINS]


def played(name, taps, primitive, offsets=True, **more):
    asked = [at for at, _ in taps]
    return dict(name=name, ms=asked[-1] + 300, want=asked, asks=[dict(offsets=offsets, taps=[[primitive, v, at - (asked[i - 1] if i else 0)] for i, (at, v) in enumerate(taps)])], **more)


def even(primitive, gap, count=8, strength=0.7):
    return played("%s every %d" % (primitive, gap), [(i * gap, strength) for i in range(count)], primitive)


def two(name, second, at=250, ms=900):
    first = played("", [(i * 100, 1.0) for i in range(6)], "TICK")["asks"][0]
    return dict(name=name, ms=ms, want=None, asks=[first] + ([dict(second, at=at)] if second else []))


CONTROLS = [dict(name="nothing", ms=400, want=[], asks=[])] * 2 + [dict(name="60 ms without a break", ms=400, want=[0], asks=[dict(shot=60)])] * 3 + [even("TICK", 100)] * 3 \
    + [dict(played("one of eight left out", [(i * 100, 0.7) for i in range(8) if i != 4], "TICK"), want=[i * 100 for i in range(8)], fails=True)] * 2
MOTOR = {
    "grains": CONTROLS + [even(p, gap) for p in ("TICK", "LOW_TICK", "CLICK") for gap in (60, 45, 30, 20, 16, 12) for _ in range(4)],
    "press": CONTROLS + [played("the press, " + p, PRESS, p) for p in ("TICK", "LOW_TICK") for _ in range(8)] + [played("the press by pauses, " + p, PRESS, p, False) for p in ("TICK", "LOW_TICK") for _ in range(4)]
             + [played("five of the press, " + p, [PRESS[i] for i in (0, 2, 4, 7, 11)], p) for p in ("TICK", "CLICK") for _ in range(4)],
    "one": CONTROLS + [dict(name="one CLICK", ms=300, want=[0], asks=[dict(taps=[["CLICK", 1.0, 0]])])] * 20
           + [dict(name="a new one after %d" % gap, ms=400, want=[0, gap], asks=[dict(taps=[["CLICK", 0.85, 0]]), dict(at=gap, taps=[["TICK", 0.9, 0]])]) for gap in (33, 60, 90) for _ in range(4)]
           + [two("six alone", None)] * 3 + [two("six, a CLICK at 250", dict(taps=[["CLICK", 1.0, 0]]))] * 5 + [two("six, a system constant at 250", dict(constant=1))] * 3 + [two("six, cancel at 250", dict(cancel=True))] * 3,
    "kinds": CONTROLS + [dict(name="constant for " + k, ms=350, want=None, asks=[dict(constant=c)]) for k, c in KINDS.items() for _ in range(3)]
             + [dict(name="effect " + e, ms=350, want=None, asks=[dict(effect=e)]) for e in ("TICK", "CLICK", "HEAVY_CLICK", "DOUBLE_CLICK") for _ in range(3)]
             + [dict(name="%s %.2f" % (p, v), ms=350, want=None, asks=[dict(taps=[[p, v, 0]])]) for p in ("TICK", "LOW_TICK", "CLICK") for v in (0.35, 0.5, 0.7, 1.0) for _ in range(3)],
}


def motor(which, out):
    cases = MOTOR[which]
    subprocess.run(["adb", "shell", "run-as %s sh -c 'mkdir -p files; cat > files/job.json'" % APP], input=json.dumps(cases), text=True, check=True, timeout=30)
    shell("am start -W -n %s/.MotorActivity" % APP)
    until = time.time() + sum(c["ms"] + 400 for c in cases) / 1000 + 15
    while time.time() < until and '"over"' not in shell("run-as %s tail -c 60 files/motor.jsonl" % APP, False):
        time.sleep(1)
    told = lines("motor.jsonl")
    out.joinpath("motor-%s.jsonl" % which).write_text("\n".join(map(json.dumps, told)))
    out.joinpath("motor-%s-system.txt" % which).write_text(shell("dumpsys vibrator_manager | grep %s" % APP, False))
    words(which, told)


def words(which, told):
    """What a record says; also for one that was kept."""
    motor_, records = told[0], [e for e in told if e["kind"] == "case"]
    print("the motor says " + json.dumps({k: v for k, v in motor_.items() if k not in ("kind", "ms")}))
    assert len(records) == len(MOTOR[which]), "%d of %d cases" % (len(records), len(MOTOR[which]))
    frequency = float(motor_["resonance"])
    for case, record in zip(MOTOR[which], records):
        samples = record["samples"]
        rate = (len(samples) - 1) / ((samples[-1][0] - samples[0][0]) / 1e9)
        calls = [(c["ns"] - samples[0][0]) / 1e6 for c in record["calls"]]
        curve = judge.envelope(samples, frequency)
        found = judge.grains(curve, calls[0] if calls else 150)
        after = [t - calls[0] for t, _ in found] if calls else [t for t, _ in found]
        text = "%-30s %2d grains" % (case["name"], len(found))
        if case["want"] is not None:
            off = judge.paced(found, case["want"])
            text += " of %d" % len(case["want"]) + ("" if off is None or not off else ", gaps off by %.0f to %+.0f ms" % (min(off), max(off)))
        print(text + ", at " + " ".join("%.0f" % t for t in after) + ", strengths " + " ".join("%.2f" % v for _, v in found) + ", %.0f a second" % rate)


def main():
    if sys.argv[1] == "again":              # a kept record: again <file> <set>
        return words(sys.argv[3], [json.loads(line) for line in Path(sys.argv[2]).read_text().splitlines()])
    apk, out, part = sys.argv[1], Path(sys.argv[2]), sys.argv[3]
    out.mkdir(parents=True, exist_ok=True)
    subprocess.run(["adb", "install", "-r", "-t", apk], check=True, capture_output=True, timeout=90)
    try:
        dict(touch=touch, motor=motor)[part](sys.argv[4], out)
    finally:
        subprocess.run(["adb", "uninstall", APP], capture_output=True, timeout=30)


if __name__ == "__main__":
    main()
