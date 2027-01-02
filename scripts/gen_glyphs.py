#!/usr/bin/env python3
"""Makes Plain's glyphs from scripts/glyphs.tsv: vector drawables of 24 dp in :ui:design-system.

    python3 scripts/gen_glyphs.py

Google's Material Symbols Rounded (Apache-2.0) come from their repo at one commit, Plain's own marks from the pinned iPhone app. Weights:
an SF Symbol beside body text has lines of 1.44 dp (regular) and 1.93 dp (semibold) in a box of 24 dp, by the iPhone's own mark, which was
drawn to sit among them. Material's weights 300 and 400 have 1.5 and 2. Where Material draws another thing than the iPhone shows, Plain draws its own
here, from the idea of the sign and numbers of its own. Those of the bar have the weight that the iPhone's show in a picture of its bar.

The limit: Apple's licence allows its symbols on Apple's systems alone. So no outline of one is ever exported, traced, copied or converted, and no drawing
is fitted to one point by point. Draw from arcs, rounded boxes and straight lines, with round numbers, until a person gets the same impression: the idea,
the proportions and the line. A curve that differs a little is fine. Only a sign's size and the thickness of its lines are measured, in
stills of the iPhone app: no tool of ours draws Apple's symbols.

Each drawing is then as large as the iPhone's sign, and its lines are as thick: glyphs.tsv records both. The page sheet shows its signs larger, and there
the iPhone's lines are hardly thicker: a sign of it has a second drawing with finer lines, glyph_<name>_button.xml.
"""
import functools
import math
import os
import pathlib
import re
import subprocess
import sys
import urllib.request
from concurrent.futures import ThreadPoolExecutor

ROOT = pathlib.Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "scripts/lib"))
import glyph_ink  # noqa: E402

IOS = pathlib.Path(os.environ.get("PLAIN_IOS_REPO", pathlib.Path.home() / "plainbrowser"))
OUT = ROOT / "ui/design-system/src/main/res/drawable"
LICENSE = ROOT / "ui/design-system/src/main/assets/licenses/material-symbols.txt"
MATERIAL = "10ecc14790612ca8fd164e3f4ffe9c16fc50d5b7"
WEIGHTS = {"": ("_wght300", "_wght200"), "_semibold": ("", "_wght300")}  # the usual one, and one whose lines are too thin. Material leaves its 400 out of a file's name
WIDTHS = {"_wght200": 40, "_wght300": 60, "": 80}          # of the lines in Google's weights
THICKER = {"package_2": 7}                                # than its weight says: a box of many short edges
OWN = {"": "Regular", "_semibold": "Semibold"}
# Plain's own marks have a drawing for each of the three scales of a symbol. The first letter is the template's; the number is the box beside the medium one's
# (GlyphSize in Glyph.kt), so each drawing fills its box as the medium one does.
SCALES = {"": ("M", 1), "_small": ("S", 1 / 1.264), "_large": ("L", 1.61 / 1.264)}
SIDE = 960
MOST = 950                                                # of the ink: Android cuts a drawing at its box, and two of the iPhone's signs are wider
LINE = 60                                                 # of Material's weight 300
CHEVRON = {"": 64, "_semibold": 80}                       # between a row's and a page button's, which is the iPhone's medium
DOT = {"": 84, "_semibold": 90}
BOLD = {"": LINE, "_semibold": 80}                        # of every other drawing of ours that has two weights
USUAL = {"": 54, "_semibold": 80}                         # of the iPhone's, where a sign has too few lines to measure
GAP = 55                                                  # between a shape and the line of what stands before it
MARK, DRAWN, GOOGLE = "Plain's own mark, from the iPhone app.", "Plain's own drawing.", "Google's Material Symbols Rounded, Apache-2.0"


@functools.lru_cache(None)
def material(name, weight):
    """The symbol's path; a + asks for the filled form."""
    fill = name.endswith("+")
    name, tail = name.rstrip("+"), weight + ("fill1" if fill and weight else "_fill1" if fill else "")
    url = f"https://raw.githubusercontent.com/google/material-design-icons/{MATERIAL}/symbols/android/{name}/materialsymbolsrounded/{name}{tail}_24px.xml"
    text = urllib.request.urlopen(url, timeout=30).read().decode()
    paths = re.findall(r'android:pathData="([^"]+)"', text)
    assert len(paths) == 1 and f'viewportWidth="{SIDE}"' in text, f"{name} has another form"
    # Some have a lone point, which a line around it would show.
    return "".join(part for part in re.findall(r"M[^M]*", paths[0]) if len(set(re.findall(r"-?[\d.]+,-?[\d.]+", part))) > 1 or "H" in part or "V" in part)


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


def circle(x, y, r, turn=1):
    """[turn]: 0 runs the other way round, which makes a hole in what is around it."""
    return f"M{x - r},{y}A{r},{r} 0 1 {turn} {x + r},{y}A{r},{r} 0 1 {turn} {x - r},{y}Z"


def box(left, top, right, bottom, r, lean=0, turn=1):
    """A rectangle with round corners, leaning by degrees around its middle."""
    x, y, a = (left + right) / 2, (top + bottom) / 2, math.radians(lean)
    at = lambda px, py: (x + (px - x) * math.cos(a) - (py - y) * math.sin(a), y + (px - x) * math.sin(a) + (py - y) * math.cos(a))
    way = [(left + r, top), (right - r, top), (right, top + r), (right, bottom - r), (right - r, bottom), (left + r, bottom), (left, bottom - r), (left, top + r)]
    way = [at(*p) for p in (way if turn else way[1::-1] + way[:1:-1])]
    path = f"M{points(way[0])}"
    for i in range(1, 9):
        path += f"L{points(way[i % 8])}" if i % 2 else f"A{r},{r} 0 0 {turn} {points(way[i % 8])}"
    return path + "Z"


def outside(hole):
    """A clip that leaves out [hole], whose path runs the other way round."""
    return f"M0,0H{SIDE}V{SIDE}H0Z{hole}"


def page(left, top, right, bottom, fold, r=70, turn=1):
    """A sheet of paper whose upper right corner is folded, without the line of the fold."""
    if turn:
        return (f"M{left + r},{top}H{right - fold}L{right},{top + fold}V{bottom - r}A{r},{r} 0 0 1 {right - r},{bottom}H{left + r}"
                f"A{r},{r} 0 0 1 {left},{bottom - r}V{top + r}A{r},{r} 0 0 1 {left + r},{top}Z")
    return (f"M{left + r},{top}A{r},{r} 0 0 0 {left},{top + r}V{bottom - r}A{r},{r} 0 0 0 {left + r},{bottom}H{right - r}"
            f"A{r},{r} 0 0 0 {right},{bottom - r}V{top + fold}L{right - fold},{top}Z")


def folded(right, top, fold):
    return f"M{right - fold},{top}V{top + fold - 50}A50,50 0 0 0 {right - fold + 50},{top + fold}H{right}"


def link():
    """Two links of a chain that hang in each other, along a slope. Each is open where the other lies over it."""
    r, half, apart = 160, 120, 165
    s = math.sqrt(0.5)
    near, far, aside = apart - half, apart + half, 75
    path = ""
    for side in (1, -1):
        # Along the slope and across it; the second link is the first one turned round.
        at = lambda x, y: points((SIDE / 2 + side * (x + y) * s, SIDE / 2 + side * (y - x) * s))
        path += f"M{at(near - math.sqrt(r * r - aside * aside), aside)}A{r},{r} 0 0 1 {at(near, -r)}L{at(far, -r)}A{r},{r} 0 0 1 {at(far, r)}L{at(near + 95, r)}"
    return [(path, LINE, None)]


def star(x, y, r):
    inner = 0.4 * r
    corners = [(x + (inner if i % 2 else r) * math.sin(i * math.pi / 5), y - (inner if i % 2 else r) * math.cos(i * math.pi / 5)) for i in range(10)]
    return f"M{points(corners[0])}" + "".join(f"L{points(c)}" for c in corners[1:]) + "Z"


def favorite(isFilled):
    return ([(star(480, 510, 400), None, None)] if isFilled else []) + [(star(480, 510, 400), LINE, None)]


def favorites():
    """The two squares with a star on the one in front."""
    return [(squares(), LINE, None), (star(588, 605, 175), None, None), (star(588, 605, 175), 30, None)]


def warning():
    """The two bubbles, and the one in front calls out."""
    return bubbles(False) + [("M662,425V530", 64, None), (circle(662, 612, 36), None, None)]


def letters():
    """A small A and a large one on one line."""
    return [("M85,735L210,405L335,735M128,622H292M450,735L660,215L870,735M524,552H796", LINE, None)]


SQUARE = (145, 145, 815, 815, 140)


def turn_page(tip):
    """A chevron in a square. [tip]: as of chevron()."""
    return [(box(*SQUARE), LINE, None), (f"M{480 - tip * 75},330L{480 + tip * 75},480L{480 - tip * 75},630", LINE, None)]


def leave():
    """An arrow that climbs to the right, in a square."""
    return [(box(*SQUARE), LINE, None), ("M345,615L605,355M405,345H615V555", LINE, None)]


def cards():
    """Two windows that lean away from each other."""
    front = (270, 395, 860, 805, 90, 6)
    behind = (115, 165, 690, 565, 90, -10)
    left, top, right, bottom, r, lean = front
    return [(box(*behind), LINE, outside(box(left - GAP, top - GAP, right + GAP, bottom + GAP, r + GAP, lean, 0))), (box(*front), LINE, None)]


def answer():
    """A broad arrow that bends back to the left."""
    return [("M95,425L400,145V305C690,320 850,510 872,810C760,640 610,555 400,550V705Z", LINE, None)]


def pages():
    """A page over another, both with a folded corner."""
    fold = 150
    near, far = (150, 290, 590, 865), (370, 95, 810, 670)
    hole = page(near[0] - GAP, near[1] - GAP, near[2] + GAP, near[3] + GAP, fold + 20, turn=0)
    return [(page(*far, fold) + folded(far[2], far[1], fold), LINE, outside(hole)), (page(*near, fold) + folded(near[2], near[1], fold), LINE, None)]


def file():
    """A page with a folded corner and an arrow down on it."""
    return [(page(185, 90, 775, 870, 210) + folded(775, 90, 210), LINE, None), ("M480,430V725M370,620L480,730L590,620", LINE, None)]


def somebody(clip=None):
    """A person in a circle; the shoulders end on its line."""
    shoulders = "M219,742C262,628 360,560 480,560C600,560 698,628 741,742A370,370 0 0 1 219,742Z"
    return [(circle(480, 480, 370), LINE, clip), (circle(480, 385, 125), None, clip), (shoulders, None, clip)]


def badge(sign, x, y, r=200):
    """A disc with [sign], an outline, cut out of it."""
    return circle(x, y, r) + sign, "evenOdd", None


def asks(x, y):
    """The outline of a question mark: three quarters of a ring that end in a stem, and the dot under it."""
    r, half = 62, 23
    out, in_ = math.sqrt((r + half) ** 2 - half ** 2), math.sqrt((r - half) ** 2 - half ** 2)
    top, cap = y - 45, f"A{half},{half} 0 0 1 "
    return (f"M{x - r - half},{top}A{r + half},{r + half} 0 1 1 {points((x + half, top + out))}V{y + 62}{cap}{x - half},{y + 62}V{points((0, top + in_)).split(',')[1]}"
            f"A{r - half},{r - half} 0 1 0 {x - r + half},{top}{cap}{x - r - half},{top}Z" + circle(x, y + 122, 29))


def cross(x, y, arm, half):
    way = [(-half, -arm), (half, -arm), (half, -half), (arm, -half), (arm, half), (half, half), (half, arm), (-half, arm), (-half, half), (-arm, half), (-arm, -half), (-half, -half)]
    return "M" + "L".join(f"{x + a},{y + b}" for a, b in way) + "Z"


def known(sign):
    """A person in a circle with a badge at the lower left."""
    x, y = 245, 735
    keep = outside(circle(x, y, 200 + GAP, 0))
    mark = check(*tick(x, y, 185), 52) if sign == "check" else asks(x, y)
    return somebody(keep) + [badge(mark, x, y)]


def newcomer(line):
    """The outline of a person with a plus at the lower right."""
    x, y = 690, 700
    keep = outside(circle(x, y, 195 + GAP, 0))
    body = "M105,770C105,620 235,545 410,545C585,545 715,620 715,770C715,805 690,825 655,825H165C130,825 105,805 105,770Z"
    return [(circle(410, 270, 150), line, None), (body, line, keep), badge(cross(x, y, 108, line * 0.42), x, y, 195)]


def bubble(clip=None):
    """One round bubble, its tail at the lower left."""
    return ("M306,715A370,300 0 1 0 177,622C192,700 172,765 128,812C212,812 268,772 306,715Z", LINE, clip)


def unread():
    return [bubble(outside(circle(765, 215, 130 + GAP, 0))), (circle(765, 215, 130), None, None)]


def waves():
    """A dot that sends to both sides."""
    path = ""
    for r, wide in ((180, 48), (305, 46), (430, 44)):
        x, y = r * math.cos(math.radians(wide)), r * math.sin(math.radians(wide))
        for side in (1, -1):
            path += f"M{points((480 + side * x, 480 - y))}A{r},{r} 0 0 {1 if side > 0 else 0} {points((480 + side * x, 480 + y))}"
    return [(path, LINE, None), (circle(480, 480, 66), None, None)]


def pile():
    """A card, and the edges of two behind it."""
    return [(box(125, 385, 835, 845, 110) + "M200,255H760M280,130H680", LINE, None)]


def short():
    """Lines of text, and an arrow beside them that goes on under them."""
    head = "M715,670V830L845,750Z"
    return [("M150,165V530A220,220 0 0 0 370,750H715M345,165H720M345,335H720M345,505H550", LINE, None), (head, None, None), (head, LINE, None)]


def clock():
    """Nine o'clock."""
    return [(circle(480, 480, 370), LINE, None), ("M480,225V480H290", 48, None)]


def text_page():
    """A page with three lines, its corners round."""
    return [(box(185, 95, 775, 865, 70), LINE, None), ("M330,290H630M330,430H630M330,570H480", 52, None)]


def find_page():
    """A page with two lines, and a glass before its lower right corner."""
    x, y, r = 605, 675, 118
    return [(box(155, 90, 690, 800, 70), LINE, outside(circle(x, y, r + LINE / 2 + GAP, 0))), ("M300,275H545M300,405H545", 52, None),
            (circle(x, y, r) + f"M{points((x + r * math.sqrt(0.5), y + r * math.sqrt(0.5)))}L815,885", LINE, None)]


def folder():
    """A folder with a tab, and the edge of its front."""
    return [("M90,695V290A105,105 0 0 1 195,185H330C395,185 400,275 465,275H765A105,105 0 0 1 870,380V695A105,105 0 0 1 765,800H195A105,105 0 0 1 90,695Z", LINE, None),
            ("M205,410H755", 50, None)]


def shut():
    """A pane, and the cross that closes it."""
    return [(box(180, 90, 780, 870, 110), LINE, None), ("M350,350L610,610M610,350L350,610", LINE, None)]


def shut_wide():
    """Tabs behind this one, and the cross that closes them."""
    return [(box(70, 170, 890, 790, 125), LINE, None), ("M365,365L595,595M595,365L365,595", LINE, None)]


def shut_square():
    """The same of a whole list."""
    return [(box(150, 150, 810, 810, 125), LINE, None), ("M360,360L600,600M600,360L360,600", LINE, None)]


def remark():
    """A round bubble with two lines of text, its tail at the lower left."""
    return [("M250,125H710A150,150 0 0 1 860,275V545A150,150 0 0 1 710,695H490L335,835V695H250A150,150 0 0 1 100,545V275A150,150 0 0 1 250,125Z", LINE, None),
            ("M300,335H660M300,490H555", 52, None)]


def sliders():
    """Three lines, each with a round knob on it, whose own line is finer."""
    lines = knobs = ""
    for y, x in ((235, 655), (480, 305), (725, 655)):
        lines += f"M110,{y}H{x - 120}M{x + 120},{y}H850"
        knobs += box(x - 108, y - 72, x + 108, y + 72, 72)
    return [(lines, LINE, None), (knobs, 48, None)]


def desktop():
    """A screen on its foot: the picture is grey, the edge under it full."""
    edge = "M85,620H875V650A80,80 0 0 1 795,730H165A80,80 0 0 1 85,650Z"
    return [(box(85, 150, 875, 730, 80), "grey", None), (box(85, 150, 875, 730, 80), LINE, None), (edge, None, None),
            ("M400,730H560V835H400Z", None, None), ("M375,845H585", LINE, None)]


def bar(x1, y1, x2, y2, half):
    """The outline of a straight line with round ends, run the other way round: a hole."""
    away = math.hypot(x2 - x1, y2 - y1) / half
    dx, dy = (x2 - x1) / away, (y2 - y1) / away
    arc = f"A{half},{half} 0 0 0 "
    return f"M{points((x1 + dy, y1 - dx))}{arc}{points((x1 - dy, y1 + dx))}L{points((x2 - dy, y2 + dx))}{arc}{points((x2 + dy, y2 - dx))}Z"


def languages():
    """Two bubbles, each with a sign of another script, the one in front full. Its sign is left out of it, one line after the other."""
    near = "M530,385H805A120,120 0 0 1 925,505V640A120,120 0 0 1 805,760V865L690,760H530A120,120 0 0 1 410,640V505A120,120 0 0 1 530,385Z"
    hole = f"M530,{385 - 85}A205,205 0 0 0 {410 - 85},505V640A205,205 0 0 0 530,{760 + 85}H805A205,205 0 0 0 {925 + 85},640V505A205,205 0 0 0 805,{385 - 85}Z"
    far = "M155,95H505A120,120 0 0 1 625,215V430A120,120 0 0 1 505,550H290L165,665V550H155A120,120 0 0 1 35,430V215A120,120 0 0 1 155,95Z"
    holes = tuple(outside(bar(*line, 24)) for line in ((667, 445, 667, 470), (560, 522, 775, 522), (722, 530, 580, 690), (612, 530, 755, 690)))
    return [(far, LINE, outside(hole)), ("M125,450L210,205L295,450M158,365H262", 52, None), (near, None, holes), (near, LINE, holes)]


WINDOW = (85, 180, 875, 780, 125)


def halves():
    return [(box(*WINDOW) + "M480,180V780", LINE, None)]


def side():
    """A window with a column at its end."""
    return [(box(*WINDOW) + "M610,180V780", LINE, None), ("M705,325H780M705,440H780M705,555H780", 50, None)]


def windows():
    """A window with its three buttons over another."""
    near = (245, 345, 885, 825, 110)
    hole = box(near[0] - GAP, near[1] - GAP, near[2] + GAP, near[3] + GAP, near[4] + GAP, 0, 0)
    return [(box(75, 135, 715, 615, 110), LINE, outside(hole)), (box(*near), LINE, None), (circle(375, 470, 34) + circle(475, 470, 34) + circle(575, 470, 34), None, None)]


def quote():
    """Two quotation marks where the text begins, and its lines."""
    marks = [part for x in (185, 385) for part in ((circle(x, 335, 78), None, None), (f"M{x - 50},330C{x - 50},240 {x - 15},180 {x + 50},160", 54, None))]
    return marks + [("M575,200H850M575,365H850M130,560H850M130,745H850", LINE, None)]


def swap():
    return [("M125,305H835M270,160L125,305L270,450M125,655H835M690,510L835,655L690,800", LINE, None)]


def glasses():
    """Two round glasses, a low bridge and short straight temples."""
    return [(circle(250, 480, 160) + circle(710, 480, 160) + "M410,465Q480,430 550,465M90,480H35M870,480H925", LINE, None)]


def fieldglass():
    """Two lenses, a tube over each that narrows to the eye, and the bridge between them."""
    return [(circle(235, 640, 175) + circle(725, 640, 175) + "M67,590L152,265C163,222 190,200 232,200L305,200C352,200 380,228 380,275L380,540M893,590L808,265C797,222 770,200 728,200L655,200"
             "C608,200 580,228 580,275L580,540M380,400L580,400M410,640L550,640", LINE, None)]


def gear():
    """Eight teeth around a ring."""
    teeth, rim, root, centre = 8, 385, 300, SIDE / 2
    at = lambda r, degrees: points((centre + r * math.sin(math.radians(degrees)), centre - r * math.cos(math.radians(degrees))))
    path = f"M{at(root, -15)}"
    for i in range(teeth):
        turn = i * 360 / teeth
        path += f"L{at(rim, turn - 9)}A{rim},{rim} 0 0 1 {at(rim, turn + 9)}L{at(root, turn + 15)}A{root},{root} 0 0 1 {at(root, turn + 30)}"
    return [(path + "Z", LINE, None), (circle(480, 480, 130), LINE, None)]


def photo():
    """Hills under a sun, in a frame."""
    return [("M85,720L320,505Q350,480 380,505L490,605L640,455Q670,425 700,455L875,625V790H85Z", None, box(*WINDOW)), (circle(305, 365, 70), None, None), (box(*WINDOW), LINE, None)]


def play(line):
    return [("M335,265V695L705,480Z", None, None), ("M335,265V695L705,480Z", line, None)]


def down(line):
    return [("M195,345L480,625L765,345", line, None)]


def up(line):
    return [("M195,615L480,335L765,615", line, None)]


def up_down():
    """An angle that points up over one that points down: the row opens a menu."""
    return [("M321,383L480,232L639,383M321,577L480,728L639,577", LINE, None)]


def palette():
    """A painter's board: an oval with a bay at its lower right, four paints along the upper edge and the hole for the thumb."""
    paint = lambda x, y, r: f"M{x - r},{y}A{r},{r} 0 1 1 {x + r},{y}A{r},{r} 0 1 1 {x - r},{y}Z"
    return [("M108,482C108,311 298,176 533,176C719,176 851,263 851,372C851,502 658,481 658,574C658,623 713,639 713,696C713,757 606,783 508,783C282,783 108,660 108,482Z", LINE, None),
            (paint(248, 478, 55) + paint(366, 362, 62) + paint(536, 318, 57) + paint(688, 350, 48), None, None), (paint(481, 587, 74), LINE * 0.7, None)]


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
    return path + "Z" + check(*tick(480, 480, 340), LINE * 1.1)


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


def tick(x, y, size):
    """A check mark around a point: the corner low and left of the middle, the long arm steep. (start, corner, end)"""
    return (x - 0.42 * size, y + 0.1 * size), (x - 0.12 * size, y + 0.47 * size), (x + 0.42 * size, y - 0.47 * size)


def ticked(x, y, size):
    return "M" + "L".join(points(p) for p in tick(x, y, size))


DISC = "M480,80A400,400 0 1 1 480,880A400,400 0 1 1 480,80Z"


def letter_i():
    """The letter i in a ring, with a short serif at its head and a foot to both sides."""
    return [(DISC, LINE, None), (circle(474, 290, 50), None, None), ("M408,430H486V672M395,672H577", LINE, None)]


def shield():
    top = "M480,95L770,200Q810,215 810,258V450C810,655 680,800 480,870C280,800 150,655 150,450V258Q150,215 190,200Z"
    return [(top, LINE, None), (ticked(480, 480, 300), LINE, None)]


def slashed(parts):
    """A line from corner to corner, and a gap between it and the rest."""
    return [(path, kind, outside(bar(165, 165, 815, 815, LINE / 2 + GAP))) for path, kind, _ in parts] + [("M150,150L810,810", LINE, None)]


def needle(isFilled):
    """A pin from the side: a cap, a waist, a collar that widens in a curve, and the point."""
    body = "M345,120H615C640,120 650,150 630,170L580,215L600,420C690,455 735,520 735,590H225C225,520 270,455 360,420L380,215L330,170C310,150 320,120 345,120Z"
    return ([(body, None, None)] if isFilled else []) + [(body, LINE, None), ("M480,590V855", LINE, None)]


def banner():
    """A flag in the wind on its pole."""
    return [("M200,870V165C330,95 430,115 530,155C620,190 700,190 775,160V560C690,595 610,590 520,555C420,515 320,505 200,570", LINE, None)]


def ring(isFilled):
    """A bell: its dome runs out into a brim, and the clapper hangs under it."""
    dome = "M480,140C340,140 265,245 260,385C255,530 225,590 165,660C145,685 155,715 190,715H770C805,715 815,685 795,660C735,590 705,530 700,385C695,245 620,140 480,140Z"
    clapper = "M375,775A110,110 0 0 0 585,775Z" if isFilled else "M370,715A110,110 0 0 0 590,715"
    return ([(dome, None, None)] if isFilled else []) + [(dome, LINE, None), (clapper, None if isFilled else LINE, None), ("M435,135A45,45 0 0 1 525,135", LINE, None)]


def mic(isFilled):
    """A microphone on its foot: a capsule in a cradle with straight ends, the stem and the foot's line."""
    capsule = box(380, 150, 580, 570, 100)
    return ([(capsule, None, None)] if isFilled else []) + [(capsule, LINE, None), ("M270,410V460A210,210 0 0 0 690,460V410M480,670V810M340,810H620", LINE, None)]


def phones():
    """A band over the head that runs down around the pads, a full one at each end, leaning inwards."""
    return [("M215,755C95,520 110,130 480,130C850,130 865,520 745,755", LINE, None),
            ("M255,620L295,765", ("pad", 145), None), ("M705,620L665,765", ("pad", 145), None)]


def lock():
    """A full box with round corners under a half circle on two legs."""
    return [(box(190, 415, 770, 890, 85), None, None), ("M295,440V280A185,185 0 0 1 665,280V440", LINE, None)]


def open_box(arrow):
    """A box with round corners, and an arrow through a clean gap in its upper edge."""
    return [(box(195, 335, 765, 870, 150), LINE, outside(box(385, 250, 575, 420, 1, turn=0))), (arrow, LINE, None)]


def share():
    return open_box("M480,100V590M350,230L480,100L610,230")


def save():
    return open_box("M480,140V650M350,520L480,650L610,520")


def corners():
    """The four round corners of a frame."""
    near, far, r, arm = 150, 810, 120, 180
    return [(f"M{near},{near + arm}V{near + r}A{r},{r} 0 0 1 {near + r},{near}H{near + arm}M{far - arm},{near}H{far - r}A{r},{r} 0 0 1 {far},{near + r}V{near + arm}"
             f"M{far},{far - arm}V{far - r}A{r},{r} 0 0 1 {far - r},{far}H{far - arm}M{near + arm},{far}H{near + r}A{r},{r} 0 0 1 {near},{far - r}V{far - arm}", LINE, None)]


def phones_disc():
    """The same, smaller and cut out of a disc, one part after the other."""
    band = "M634,662C745,490 725,244 480,244C235,244 215,490 326,662L352,640C283,518 281,296 480,296C679,296 677,518 608,640Z"
    return [(DISC, None, (outside(band), outside(bar(345, 564, 369, 651, 44)), outside(bar(615, 564, 591, 651, 44))))]


def pencil(line, scale=1, dx=0, dy=0):
    """A full pencil that leans to the right: the point at the lower left, and a gap before its end."""
    at = lambda path: moved(path, scale, dx, dy)
    return [(at("M170,790L220,670L642,248L712,318L290,740Z"), None, None), (at("M170,790L220,670L642,248L712,318L290,740Z"), 24, None),
            (at("M700,190L735,155Q755,135 775,155L805,185Q825,205 805,225L770,260Z"), None, None), (at("M700,190L735,155Q755,135 775,155L805,185Q825,205 805,225L770,260Z"), 24, None)]


def note(line):
    """A sheet whose upper right corner is open, and the pencil that writes on it."""
    return [("M520,190H290A150,150 0 0 0 140,340V700A150,150 0 0 0 290,850H650A150,150 0 0 0 800,700V470", line, None)] + pencil(line, 0.78, 240, 20)


def sheet():
    """A page with a folded corner."""
    return [(page(185, 90, 775, 870, 250) + folded(775, 90, 250), LINE, None)]


def report():
    """A page with a letter, lines beside it and a picture under them."""
    hills = "M300,745V575A45,45 0 0 1 345,530H615A45,45 0 0 1 660,575V745L570,655L485,735L400,665Z"
    return [(box(185, 90, 775, 870, 105), LINE, None), ("M310,400L380,230L450,400M335,345H425M545,275H650M545,385H650", 46, None),
            (hills, None, outside(circle(400, 600, 34, turn=0)))]


def zipped():
    """A page that a zip runs down: its pull over the upper edge, and teeth on both sides."""
    teeth = "".join(f"M480,{y}H{x}" for y, x in ((430, 565), (490, 395), (550, 565), (610, 395), (670, 565)))
    return [(box(185, 130, 775, 870, 105), LINE, None), ("M480,110V270", 110, outside(circle(480, 265, 26, turn=0))), (teeth, 42, None)]


def film():
    """A strip of film: two pictures, and holes along both edges."""
    frame = box(95, 165, 865, 795, 75)
    return [(frame + "M275,165V795M685,165V795M275,480H685", LINE, None), ("".join(f"M95,{y}H275M685,{y}H865" for y in (291, 417, 543, 669)), 46, None)]


def music():
    """One note with a broad flag."""
    return [("M530,715V225L735,180V330L530,375", LINE, None), ("M530,225L735,180V330L530,375Z", None, None),
            ("M323,715A117,100 0 1 1 557,715A117,100 0 1 1 323,715Z", None, None)]


def stop(sign):
    return [(DISC, LINE, None), (sign, LINE, None)]


def eye():
    """Two lids that meet in a round corner at each side, and a full iris with a small hole."""
    return [("M90,480C210,320 340,235 480,235C620,235 750,320 870,480C750,640 620,725 480,725C340,725 210,640 90,480Z", LINE, None),
            (circle(480, 480, 175) + circle(480, 480, 60, turn=0), None, None)]


def reload_disc():
    """The arrow of Reload, smaller and cut out of a disc, one part after the other."""
    x, y, r, half, tip, arm = 480, 505, 155, 29, 75, 78
    out, inner, top = r + half, r - half, y - r
    way = f"M{x + out},{y}A{half},{half} 0 0 0 {x + inner},{y}A{inner},{inner} 0 1 1 {x},{y - inner}V{y - out}A{out},{out} 0 1 0 {x + out},{y}Z"
    straight = (bar(x, top, x + tip, top, half), bar(x + tip - arm, top - arm, x + tip, top, half), bar(x + tip - arm, top + arm, x + tip, top, half))
    return [(DISC, None, tuple(outside(one) for one in (way, *straight)))]


# Each takes the width of its weight's line; those that have one weight leave it.
SIGNS = {
    "link": lambda _: link(), "share": lambda _: share(), "save": lambda _: save(), "corners": lambda _: corners(), "star": lambda _: favorite(False), "star_full": lambda _: favorite(True), "favorites": lambda _: favorites(), "warning": lambda _: warning(), "letters": lambda _: letters(),
    "tab_back": lambda _: turn_page(-1), "tab_forward": lambda _: turn_page(1), "leave": lambda _: leave(), "cards": lambda _: cards(),
    "answer": lambda _: answer(), "pages": lambda _: pages(), "file": lambda _: file(), "somebody": lambda _: somebody(),
    "known": lambda _: known("check"), "stranger": lambda _: known("asks"), "newcomer": newcomer, "bubble": lambda _: [bubble()], "unread": lambda _: unread(),
    "waves": lambda _: waves(), "pile": lambda _: pile(), "short": lambda _: short(), "halves": lambda _: halves(), "side": lambda _: side(),
    "windows": lambda _: windows(), "quote": lambda _: quote(), "swap": lambda _: swap(), "glasses": lambda _: glasses(), "fieldglass": lambda _: fieldglass(), "gear": lambda _: gear(),
    "photo": lambda _: photo(), "lock": lambda _: lock(), "clock": lambda _: clock(), "text_page": lambda _: text_page(), "find_page": lambda _: find_page(), "folder": lambda _: folder(), "shut": lambda _: shut(), "shut_wide": lambda _: shut_wide(), "shut_square": lambda _: shut_square(), "remark": lambda _: remark(),
    "sliders": lambda _: sliders(), "desktop": lambda _: desktop(), "languages": lambda _: languages(), "play": lambda line: play(line + 25), "down": down, "up": up,
    "tick": lambda line: [("M225,505L414,727L731,234", line, None)], "tick_ring": lambda _: [(DISC, LINE, None), (ticked(480, 480, 370), LINE, None)],
    "tick_disc": lambda _: [(DISC + check(*tick(480, 480, 370), LINE), "evenOdd", None)], "shield": lambda _: shield(), "letter_i": lambda _: letter_i(),
    "pin": lambda _: needle(False), "pin_full": lambda _: needle(True), "pin_off": lambda _: slashed(needle(False)), "banner": lambda _: banner(),
    "bell": lambda _: ring(False), "bell_off": lambda _: slashed(ring(False)), "bell_off_full": lambda _: slashed(ring(True)), "mic": lambda _: mic(False), "mic_full": lambda _: mic(True), "phones": lambda _: phones(),
    "phones_disc": lambda _: phones_disc(), "up_down": lambda _: up_down(), "palette": lambda _: palette(), "pencil": pencil, "note": note,
    "sheet": lambda _: sheet(), "report": lambda _: report(), "zipped": lambda _: zipped(), "film": lambda _: film(), "music": lambda _: music(),
    "came": lambda _: stop("M480,307V653M346,519L480,653L614,519"),
    "came_not": lambda _: stop("M480,275V505M480,655V660"), "crossed": lambda _: stop("M345,345L615,615M615,345L345,615"), "reload_disc": lambda _: reload_disc(), "eye": lambda _: eye(),
}


def layers(ours, bold, scale, weight):
    """[(path, its fill or the width of its line, clip, clips or None)] and who drew them. "thin": Google's lines, filled outlines that lose width with their size."""
    kind, _, name = ours.rstrip(")").rpartition("(")
    if kind == "plain":
        return [(own(name, OWN[bold], scale), None, None)], MARK
    if name.rstrip("+") == "bubbles":
        return bubbles(name.endswith("+")), DRAWN
    if kind == "own" and name in SIGNS:
        return SIGNS[name](BOLD[bold]), DRAWN
    if kind == "own":
        return [{
            "plane": lambda: (plane(), LINE, None), "seal": lambda: (seal(), "evenOdd", None),
            "back": lambda: (chevron(-1), CHEVRON[bold], None), "forward": lambda: (chevron(1), CHEVRON[bold], None), "reload": lambda: (reload(), BOLD[bold], None), "dots": lambda: (dots(DOT[bold]), None, None),
            "squares": lambda: (squares(), LINE, None),
        }[name]()], DRAWN
    symbol = lambda what: material(what, weight)
    if kind == "":
        return [(symbol(name), None if name.endswith("+") else "thin", None)], f"{name.rstrip('+')} of {GOOGLE}."
    source = f"Made of {name} of {GOOGLE}."
    if kind == "disc":
        return [(DISC + within(symbol(name), 0.62), "evenOdd", None)], source
    if kind == "ring":
        return [(symbol("circle"), "thin", None), (within(symbol(name), 0.62), "thin", None)], source
    if kind == "frame":
        return corners() + [(within(symbol(name), 0.58), "thin", None)], source
    if kind == "half":
        return [(symbol(name), "thin", None), (symbol(name + "+"), None, f"M0,0H{SIDE // 2}V{SIDE}H0Z")], source
    raise SystemExit(f"glyphs.tsv: {ours}")


def drawn(ours, bold, scale, mirrored, line, size):
    """The drawable with its drawing [size] times as large, around the middle, and its lines [line] thick after that, None for the usual."""
    # What is cut out of a filled shape has no line to add to, so that keeps Google's usual weight.
    weight = WEIGHTS[bold][0] if line is None else next((one for one in WEIGHTS[bold] if WIDTHS[one] * size <= line + 1), WEIGHTS[bold][-1])
    line = line or USUAL[bold]
    parts, source = layers(ours, bold, scale, weight)
    # Google's lines are outlines: what they lack goes around them.
    lack = max(0, line - WIDTHS[weight] * size - THICKER.get(ours, 0)) / size
    black, rounded = 'android:fillColor="#FF000000"', 'android:strokeLineCap="round" android:strokeLineJoin="round"'
    width = lambda w: f"{w:.1f}".removesuffix(".0")
    body = ""
    for path, kind, clip in parts:
        how = f'{black} android:fillType="evenOdd"' if kind == "evenOdd" else black
        if kind == "grey":
            how = f'{black} android:fillAlpha="0.35"'
        elif kind == "thin" and lack > 1.5:
            how = f'{black} android:strokeColor="#FF000000" android:strokeWidth="{width(lack)}" {rounded}'
        elif isinstance(kind, tuple):
            # A full shape, which stays as wide when the lines get finer.
            how = f'android:strokeColor="#FF000000" android:strokeWidth="{width(kind[1] / size)}" {rounded}'
        elif isinstance(kind, (int, float)):
            how = f'android:strokeColor="#FF000000" android:strokeWidth="{width(kind * line / BOLD[bold] / size)}" {rounded}'
        shape = f'<path {how} android:pathData="{path}" />\n'
        clips = "".join(f'        <clip-path android:pathData="{one}" />\n' for one in ((clip,) if isinstance(clip, str) else clip or ()))
        body += f"    <group>\n{clips}        {shape}    </group>\n" if clips else "    " + shape
    if size != 1:
        body = f'<group android:pivotX="{SIDE // 2}" android:pivotY="{SIDE // 2}" android:scaleX="{size:.4f}" android:scaleY="{size:.4f}">\n{body}</group>\n'
    mirror = ' android:autoMirrored="true"' if mirrored else ""
    return ('<?xml version="1.0" encoding="utf-8"?>\n<!-- Made by scripts/gen_glyphs.py. ' + source + ' -->\n'
            '<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="24dp" android:height="24dp"\n'
            f'    android:viewportWidth="{SIDE}" android:viewportHeight="{SIDE}"{mirror}>\n{body}</vector>\n')


def drawable(ours, bold, scale, mirrored, want, line):
    """[want]: the larger side of the iPhone's ink, None for one that nobody measured. [line]: how thick its lines are."""
    size = 1.0
    want = want and min(want, MOST)
    for _ in range(8 if want else 0):
        found = glyph_ink.side(drawn(ours, bold, scale, mirrored, line, size))
        if abs(found - want) < 1:
            break
        # The width of the lines stays, so only the rest of the ink follows the size.
        size *= (want - USUAL[bold]) / (found - USUAL[bold])
    return drawn(ours, bold, scale, mirrored, line, size)


def recorded(field, bold):
    """The number of a weight, or None."""
    number = field.split("/")[bool(bold)]
    return None if number == "-" else int(number)


def main():
    rows = [line.split("\t") for line in (ROOT / "scripts/glyphs.tsv").read_text().splitlines() if line and not line.startswith("#")]
    wanted = [(glyph, ours, bold, scale, mirrored == "yes", recorded(inks, bold), recorded(lines, bold)) for glyph, _, ours, semibold, mirrored, inks, lines, _ in rows
              for bold in (["", "_semibold"] if semibold == "yes" else [""]) for scale in (SCALES if ours.startswith("plain(") else [""])]
    wanted += [(glyph, ours, "", "_button", mirrored == "yes", recorded(inks, ""), int(large)) for glyph, _, ours, _, mirrored, inks, _, large in rows if large != "-"]
    names = ["glyph_" + re.sub(r"([A-Z])", r"_\1", glyph).lower() + bold + scale + ".xml" for glyph, _, bold, scale, *_ in wanted]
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
