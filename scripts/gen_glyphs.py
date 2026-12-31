#!/usr/bin/env python3
"""Makes Plain's glyphs (docs/plan/03, TD-041) from scripts/glyphs.tsv: vector drawables of 24 dp in :ui:design-system.

    python3 scripts/gen_glyphs.py

Google's Material Symbols Rounded (Apache-2.0) come from their repo at one commit, Plain's own marks from the pinned iPhone app. Weights:
an SF Symbol beside body text has lines of 1.44 dp (regular) and 1.93 dp (semibold) in a box of 24 dp, by the iPhone's own mark, which was
drawn to sit among them. Material's weights 300 and 400 have 1.5 and 2. The paper plane, the verified seal, the two chevrons, the three dots,
the reload arrow, the two squares and the two bubbles are drawn here, anew: Apple's symbols are never copied, traced or converted, their licence does not allow it. Those of the bar have the
size and the weight that the iPhone's show in a picture of its bar: Material's chevron is little more than half as high.
"""
import math
import os
import pathlib
import re
import subprocess
import urllib.request
from concurrent.futures import ThreadPoolExecutor

ROOT = pathlib.Path(__file__).resolve().parent.parent
IOS = pathlib.Path(os.environ.get("PLAIN_IOS_REPO", pathlib.Path.home() / "plainbrowser"))
OUT = ROOT / "ui/design-system/src/main/res/drawable"
LICENSE = ROOT / "ui/design-system/src/main/assets/licenses/material-symbols.txt"
MATERIAL = "10ecc14790612ca8fd164e3f4ffe9c16fc50d5b7"
WEIGHTS = {"": "_wght300", "_semibold": ""}               # Material leaves its 400 out of a file's name
OWN = {"": "Regular", "_semibold": "Semibold"}
# Plain's own marks have a drawing for each of the three scales of a symbol. The first letter is the template's; the number is the box beside the medium one's
# (GlyphSize in Glyph.kt), so each drawing fills its box as the medium one does.
SCALES = {"": ("M", 1), "_small": ("S", 1 / 1.264), "_large": ("L", 1.61 / 1.264)}
SIDE = 960
LINE = 60                                                 # of Material's weight 300
CHEVRON = {"": 74, "_semibold": 84}                       # a page button's is the iPhone's medium: its regular line is thinner than that
RELOAD = {"": 62, "_semibold": 75}
DOT = {"": 84, "_semibold": 90}
MARK, DRAWN, GOOGLE = "Plain's own mark, from the iPhone app.", "Plain's own drawing.", "Google's Material Symbols Rounded, Apache-2.0"


def material(name, weight):
    """The symbol's path; a + asks for the filled form."""
    fill = name.endswith("+")
    name, tail = name.rstrip("+"), weight + ("fill1" if fill and weight else "_fill1" if fill else "")
    url = f"https://raw.githubusercontent.com/google/material-design-icons/{MATERIAL}/symbols/android/{name}/materialsymbolsrounded/{name}{tail}_24px.xml"
    text = urllib.request.urlopen(url, timeout=30).read().decode()
    paths = re.findall(r'android:pathData="([^"]+)"', text)
    assert len(paths) == 1 and f'viewportWidth="{SIDE}"' in text, f"{name} has another form"
    return paths[0]


def moved(path, scale, dx, dy):
    """The path, scaled and then moved."""
    out = []
    for command, numbers in re.findall(r"([A-Za-z])([^A-Za-z]*)", path):
        values = [float(x) for x in re.findall(r"-?[\d.]+", numbers)]
        assert command in "MLQCHVZ", command
        steps = {"H": [dx], "V": [dy]}.get(command, [dx, dy])
        out.append(command + ",".join(f"{v * scale + steps[i % len(steps)]:.1f}".removesuffix(".0") for i, v in enumerate(values)))
    return "".join(out)


def within(path, scale):
    return moved(path, scale, SIDE * (1 - scale) / 2, SIDE * (1 - scale) / 2)


def own(symbol, weight, scale):
    """One drawing of the iPhone's template, in a box of 24/17 of the text size times its scale, as every other glyph."""
    letter, share = SCALES[scale]
    commit = re.search(r"^ios ([0-9a-f]{40})", (ROOT / "contract.lock").read_text(), re.M).group(1)
    file = f"{commit}:Packages/PlainKit/Sources/DesignSystem/Resources/Symbols.xcassets/{symbol}.symbolset/{symbol}.svg"
    svg = subprocess.run(["git", "-C", IOS, "show", file], capture_output=True, text=True, check=True).stdout
    path = re.search(rf'<g id="{weight}-{letter}" [^>]*>\s*<path d="([^"]+)"', svg).group(1)
    points = [[float(x) for x in pair] for pair in re.findall(r"(-?[\d.]+) (-?[\d.]+)", path)]
    xs, ys = zip(*points)
    scale = SIDE / (100 * 24 / 17 * share)
    return moved(path, scale, SIDE / 2 - scale * (min(xs) + max(xs)) / 2, SIDE / 2 - scale * (min(ys) + max(ys)) / 2)


def points(*pairs):
    return ",".join(f"{v:.1f}".removesuffix(".0") for pair in pairs for v in pair)


def plane():
    """A paper plane that climbs to the right: a dart with its notch below, and the fold from the notch towards the tip. Lines, not a filled outline."""
    tip, left, notch, tail = (846, 114), (122, 394), (428, 532), (566, 838)
    fold = (notch[0] + 0.42 * (tip[0] - notch[0]), notch[1] + 0.42 * (tip[1] - notch[1]))
    return f"M{points(tip)}L{points(left)}L{points(notch)}L{points(tail)}ZM{points(notch)}L{points(fold)}"


def chevron(tip):
    """An angle with round ends, as high as three quarters of the box. [tip]: -1 points to the left, 1 to the right."""
    wide, high = 180, 325
    return f"M{points((SIDE / 2 - tip * wide, SIDE / 2 - high))}L{points((SIDE / 2 + tip * wide, SIDE / 2))}L{points((SIDE / 2 - tip * wide, SIDE / 2 + high))}"


def dots(radius):
    path = ""
    for x in (170, 480, 790):
        path += f"M{x - radius},480A{radius},{radius} 0 1 1 {x + radius},480A{radius},{radius} 0 1 1 {x - radius},480Z"
    return path


def bubbles(isFilled):
    """Two rounded bubbles that talk: the one behind has its tail at the left, the one in front at the right. As wide as the box."""
    behind = "M540,165H185A150,150 0 0 0 35,315V460C35,535 75,585 135,603V725L268,610"
    front = "M540,330H785A140,140 0 0 1 925,470V560C925,628 888,675 832,692V796L702,700H540A140,140 0 0 1 400,560V470A140,140 0 0 1 540,330Z"
    if not isFilled:
        return [(behind + "H400M540,165A150,150 0 0 1 690,315V330", LINE, None), (front, LINE, None)]
    # Filled, the one behind keeps a gap to the one in front: the clip's hole runs the other way round.
    whole = behind + "H540A150,150 0 0 0 690,460V315A150,150 0 0 0 540,165Z"
    apart = f"M0,0H{SIDE}V{SIDE}H0ZM540,240A230,230 0 0 0 310,470V560A230,230 0 0 0 540,790H785A230,230 0 0 0 1015,560V470A230,230 0 0 0 785,240Z"
    return [(whole, None, apart), (whole, LINE, apart), (front, None, None), (front, LINE, None)]


def squares():
    """Two squares with round corners, the one in front lower and further on; the line of the one behind ends where that covers it."""
    near, far, wide, corner = 330, 115, 515, 95
    arc = f"A{corner},{corner} 0 0 1 "
    behind = f"M{near},{far + wide}H{far + corner}{arc}{far},{far + wide - corner}V{far + corner}{arc}{far + corner},{far}H{far + wide - corner}{arc}{far + wide},{far + corner}V{near}"
    end = near + wide
    front = (f"M{near + corner},{near}H{end - corner}{arc}{end},{near + corner}V{end - corner}{arc}{end - corner},{end}H{near + corner}"
             f"{arc}{near},{end - corner}V{near + corner}{arc}{near + corner},{near}Z")
    return behind + front


def reload():
    """A circle that is open from its arrow, at the top, to its right side; the arrow stands over it, so the circle lies a little low."""
    x, y, r, tip, arm = 480, 547, 262, 132, 132
    return f"M{x + r},{y}A{r},{r} 0 1 1 {x},{y - r}H{x + tip}M{x + tip - arm},{y - r - arm}L{x + tip},{y - r}L{x + tip - arm},{y - r + arm}"


def seal():
    """A round seal with ten soft lobes and the check cut out of it. Each lobe runs into the next through a hollow that touches both circles."""
    lobes, lobe, hollow, centre = 10, 105, 60, SIDE / 2
    around, turn = 400 - lobe, math.pi / lobes
    # The hollow's centre lies between two lobes, so far out that the circles touch.
    out = around * math.cos(turn) + math.sqrt((lobe + hollow) ** 2 - (around * math.sin(turn)) ** 2)
    at = lambda radius, angle: (centre + radius * math.sin(angle), centre - radius * math.cos(angle))
    touch = lambda i, side: tuple((a * hollow + b * lobe) / (lobe + hollow) for a, b in
                                  zip(at(around, 2 * i * turn), at(out, (2 * i + side) * turn)))
    path = f"M{points(touch(0, -1))}"
    for i in range(lobes):
        path += f"A{lobe},{lobe} 0 0 1 {points(touch(i, 1))}A{hollow},{hollow} 0 0 0 {points(touch(i + 1, -1))}"
    return path + "Z" + check((326, 492), (436, 602), (640, 382), LINE * 1.15)


def check(start, corner, end, line):
    """The outline of a check mark of one line with round ends, a hole where it lies on another shape."""
    half = line / 2
    def beside(a, b, side):
        dx, dy = b[0] - a[0], b[1] - a[1]
        away = side * half / math.hypot(dx, dy)
        return (-dy * away, dx * away)
    plus = lambda p, d: (p[0] + d[0], p[1] + d[1])
    outer1, outer2, inner1, inner2 = beside(start, corner, 1), beside(corner, end, 1), beside(start, corner, -1), beside(corner, end, -1)
    # Where the two inner edges cross.
    (x1, y1), (x2, y2) = plus(start, inner1), plus(end, inner2)
    dx1, dy1, dx2, dy2 = corner[0] - start[0], corner[1] - start[1], end[0] - corner[0], end[1] - corner[1]
    along = ((x2 - x1) * dy2 - (y2 - y1) * dx2) / (dx1 * dy2 - dy1 * dx2)
    crossing = (x1 + along * dx1, y1 + along * dy1)
    end_cap = f"A{points((half, half))} 0 0 1 "
    return (f"M{points(plus(start, inner1))}L{points(crossing)}L{points(plus(end, inner2))}{end_cap}{points(plus(end, outer2))}"
            f"L{points(plus(corner, outer2))}A{points((half, half))} 0 0 1 {points(plus(corner, outer1))}L{points(plus(start, outer1))}{end_cap}{points(plus(start, inner1))}Z")


def layers(ours, bold, scale):
    """[(path, fill type, width of its line or None, clip or None)] and who drew them."""
    kind, _, name = ours.rstrip(")").rpartition("(")
    weight = WEIGHTS[bold]
    if kind == "plain":
        return [(own(name, OWN[bold], scale), None, None)], MARK
    if name.rstrip("+") == "bubbles":
        return bubbles(name.endswith("+")), DRAWN
    if kind == "own":
        return [{
            "plane": lambda: (plane(), LINE, None), "seal": lambda: (seal(), "evenOdd", None),
            "back": lambda: (chevron(-1), CHEVRON[bold], None), "forward": lambda: (chevron(1), CHEVRON[bold], None), "reload": lambda: (reload(), RELOAD[bold], None), "dots": lambda: (dots(DOT[bold]), None, None),
            "squares": lambda: (squares(), LINE, None),
        }[name]()], DRAWN
    symbol = lambda what: material(what, weight)
    if kind == "":
        return [(symbol(name), None, None)], f"{name.rstrip('+')} of {GOOGLE}."
    source = f"Made of {name} of {GOOGLE}."
    if kind == "disc":
        r = 400
        disc = f"M480,80A{r},{r} 0 1 1 480,880A{r},{r} 0 1 1 480,80Z"
        return [(disc + within(symbol(name), 0.62), "evenOdd", None)], source
    if kind == "ring":
        return [(symbol("circle"), None, None), (within(symbol(name), 0.62), None, None)], source
    if kind == "frame":
        return [(symbol("crop_free"), None, None), (within(symbol(name), 0.58), None, None)], source
    if kind == "half":
        return [(symbol(name), None, None), (symbol(name + "+"), None, f"M0,0H{SIDE // 2}V{SIDE}H0Z")], source
    raise SystemExit(f"glyphs.tsv: {ours}")


def drawable(ours, bold, scale, mirrored):
    parts, source = layers(ours, bold, scale)
    body = ""
    for path, fill, clip in parts:
        kind = f' android:fillType="{fill}"' if isinstance(fill, str) else ""
        line = f'<path android:fillColor="#FF000000"{kind} android:pathData="{path}" />\n'
        if isinstance(fill, int):
            line = f'<path android:strokeColor="#FF000000" android:strokeWidth="{fill}" android:strokeLineCap="round" android:strokeLineJoin="round" android:pathData="{path}" />\n'
        body += f'    <group>\n        <clip-path android:pathData="{clip}" />\n        {line}    </group>\n' if clip else "    " + line
    mirror = ' android:autoMirrored="true"' if mirrored else ""
    return ('<?xml version="1.0" encoding="utf-8"?>\n<!-- Made by scripts/gen_glyphs.py. ' + source + ' -->\n'
            '<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="24dp" android:height="24dp"\n'
            f'    android:viewportWidth="{SIDE}" android:viewportHeight="{SIDE}"{mirror}>\n{body}</vector>\n')


def main():
    rows = [line.split("\t") for line in (ROOT / "scripts/glyphs.tsv").read_text().splitlines() if line and not line.startswith("#")]
    wanted = [(glyph, ours, bold, scale, mirrored == "yes") for glyph, _, ours, semibold, mirrored in rows
              for bold in (["", "_semibold"] if semibold == "yes" else [""]) for scale in (SCALES if ours.startswith("plain(") else [""])]
    names = ["glyph_" + re.sub(r"([A-Z])", r"_\1", glyph).lower() + bold + scale + ".xml" for glyph, _, bold, scale, _ in wanted]
    with ThreadPoolExecutor(12) as pool:
        texts = list(pool.map(lambda row: drawable(*row[1:]), wanted))
    OUT.mkdir(parents=True, exist_ok=True)
    for name, text in zip(names, texts):
        (OUT / name).write_text(text)
    # The licence asks that its text goes along. An asset, because the release build takes an unused resource away.
    LICENSE.parent.mkdir(parents=True, exist_ok=True)
    LICENSE.write_bytes(urllib.request.urlopen(f"https://raw.githubusercontent.com/google/material-design-icons/{MATERIAL}/LICENSE", timeout=30).read())
    strangers = sorted({file.name for file in OUT.glob("glyph_*.xml")} - set(names))
    print(f"{len(rows)} glyphs, {len(names)} drawables" + (f"; no row makes {', '.join(strangers)}" if strangers else ""))


main()
