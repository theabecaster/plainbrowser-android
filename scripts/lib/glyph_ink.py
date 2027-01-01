"""The box that a glyph's drawing fills: of a vector drawable with absolute paths, lines with round ends, scaled groups and clips."""
import math
import re
import xml.etree.ElementTree as ElementTree

ANDROID = "{http://schemas.android.com/apk/res/android}"
STEPS = 24


def arc(x1, y1, rx, ry, turn, large, sweep, x2, y2):
    """The points of an elliptical arc after its first one (SVG 1.1, F.6)."""
    if (x1, y1) == (x2, y2) or not rx or not ry:
        return [(x2, y2)]
    a = math.radians(turn)
    dx, dy = (x1 - x2) / 2, (y1 - y2) / 2
    px, py = math.cos(a) * dx + math.sin(a) * dy, -math.sin(a) * dx + math.cos(a) * dy
    grow = math.sqrt(max(1, (px / rx) ** 2 + (py / ry) ** 2))
    rx, ry = rx * grow, ry * grow
    share = max(0, (rx * ry) ** 2 - (rx * py) ** 2 - (ry * px) ** 2) / ((rx * py) ** 2 + (ry * px) ** 2)
    k = math.sqrt(share) * (-1 if large == sweep else 1)
    cx, cy = k * rx * py / ry, -k * ry * px / rx
    begin, end = math.atan2((py - cy) / ry, (px - cx) / rx), math.atan2((-py - cy) / ry, (-px - cx) / rx)
    way = (end - begin) % (2 * math.pi) if sweep else -((begin - end) % (2 * math.pi))
    mx, my = math.cos(a) * cx - math.sin(a) * cy + (x1 + x2) / 2, math.sin(a) * cx + math.cos(a) * cy + (y1 + y2) / 2
    points = []
    for i in range(1, STEPS + 1):
        u = begin + way * i / STEPS
        points.append((mx + rx * math.cos(u) * math.cos(a) - ry * math.sin(u) * math.sin(a), my + rx * math.cos(u) * math.sin(a) + ry * math.sin(u) * math.cos(a)))
    return points


def outlines(path):
    """The path as lists of points close to each other."""
    found, now, x, y, turned = [], [], 0.0, 0.0, None
    for command, text in re.findall(r"([A-Za-z])([^A-Za-z]*)", path):
        values = [float(v) for v in re.findall(r"-?(?:\d+\.?\d*|\.\d+)", text)]
        size = {"M": 2, "L": 2, "H": 1, "V": 1, "Q": 4, "T": 2, "C": 6, "A": 7, "Z": 0}[command]
        if command == "Z":
            x, y = now[0]
            now.append((x, y))
            continue
        for at in range(0, len(values), size):
            v = values[at:at + size]
            if command == "M" and at == 0:
                now = [(v[0], v[1])]
                found.append(now)
            elif command == "A":
                now += arc(x, y, *v)
            elif command in "QT":
                one = v[:2] if command == "Q" else (2 * x - turned[0], 2 * y - turned[1]) if turned else (x, y)
                to, turned = v[-2:], one
                now += [tuple((1 - t) ** 2 * a + 2 * t * (1 - t) * b + t * t * c for a, b, c in zip((x, y), one, to)) for t in (i / STEPS for i in range(1, STEPS + 1))]
            elif command == "C":
                now += [tuple((1 - t) ** 3 * a + 3 * t * (1 - t) ** 2 * b + 3 * t * t * (1 - t) * c + t ** 3 * d for a, b, c, d in zip((x, y), v[:2], v[2:4], v[4:]))
                        for t in (i / STEPS for i in range(1, STEPS + 1))]
            else:
                to = (v[0], y) if command == "H" else (x, v[0]) if command == "V" else (v[0], v[1])
                now += [(x + (to[0] - x) * i / STEPS, y + (to[1] - y) * i / STEPS) for i in range(1, STEPS + 1)]
            x, y = now[-1]
            if command not in "QT":
                turned = None
    return found


def holds(clip, x, y):
    """Whether the point is inside, by the rule that Android clips with."""
    winding = 0
    for line in clip:
        for (x1, y1), (x2, y2) in zip(line, line[1:] + line[:1]):
            if (y1 > y) != (y2 > y) and x < x1 + (y - y1) * (x2 - x1) / (y2 - y1):
                winding += 1 if y2 > y1 else -1
    return winding != 0


def ink(xml):
    """(left, top, right, bottom) in the drawable's own numbers."""
    box = [math.inf, math.inf, -math.inf, -math.inf]

    def look(node, place, clips):
        clips = list(clips)
        for part in node:
            name = lambda key, other=None: part.get(ANDROID + key, other)
            if part.tag == "group":
                scale, px, py = float(name("scaleX", 1)), float(name("pivotX", 0)), float(name("pivotY", 0))
                look(part, lambda x, y, s=scale, px=px, py=py: place(px + (x - px) * s, py + (y - py) * s), clips)
            elif part.tag == "clip-path":
                clips.append(outlines(name("pathData")))
            else:
                zero, one = place(0, 0), place(1, 0)
                half = float(name("strokeWidth", 0)) * (one[0] - zero[0]) / 2 if name("strokeColor") else 0
                for line in outlines(name("pathData")):
                    for x, y in line:
                        if all(holds(clip, x, y) for clip in clips):
                            a, b = place(x, y)
                            box[:] = min(box[0], a - half), min(box[1], b - half), max(box[2], a + half), max(box[3], b + half)

    look(ElementTree.fromstring(xml), lambda x, y: (x, y), [])
    return tuple(box)


def side(xml):
    """The larger side of the ink."""
    left, top, right, bottom = ink(xml)
    return max(right - left, bottom - top)
