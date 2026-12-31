#!/usr/bin/env python3
"""Lays pictures of the iPhone and of an Android phone side by side, at the same size in points and dp, for a person to compare.

    python3 -B scripts/side-by-side.py <out.png> <title> <row>...
    a row: <words>|<iPhone picture>|<its pixels per point>|<Android picture>|<its pixels per dp>[|<from the bottom: how many points to show, 0 for all>[|<lowest point>]]
"""
import sys
from PIL import Image, ImageDraw, ImageFont

ZOOM, GAP, SIDE = 2.0, 26, 40
PAPER, INK, QUIET = (244, 244, 246), (20, 20, 24), (110, 110, 118)
font = lambda size: ImageFont.truetype("/System/Library/Fonts/Helvetica.ttc", size)


def cut(path, density, high, low):
    image = Image.open(path).convert("RGB")
    if high:
        bottom = image.height - round(low * density)
        image = image.crop((0, bottom - round(high * density), image.width, bottom))
    zoom = ZOOM if high else 0.9
    return image.resize((round(image.width / density * zoom), round(image.height / density * zoom)), Image.LANCZOS)


out, title, *rows = sys.argv[1:]
pairs = []
for row in rows:
    words, left, a, right, b, *more = row.split("|")
    high, low = (float(more[0]) if more else 0), (float(more[1]) if len(more) > 1 else 0)
    pairs.append((words, cut(left, float(a), high, low), cut(right, float(b), high, low)))
column = max(max(l.width, r.width) for _, l, r in pairs)
wide = column * 2 + SIDE * 3
high = 150 + sum(max(l.height, r.height) + 50 + GAP for _, l, r in pairs)
sheet = Image.new("RGB", (wide, high), PAPER)
draw = ImageDraw.Draw(sheet)
draw.text((SIDE, 26), title, INK, font(38))
draw.text((SIDE, 92), "iPhone", INK, font(28))
draw.text((SIDE * 2 + column, 92), "Android", INK, font(28))
y = 140
for words, left, right in pairs:
    draw.text((SIDE, y), words, QUIET, font(24))
    y += 40
    sheet.paste(left, (SIDE, y))
    sheet.paste(right, (SIDE * 2 + column, y))
    y += max(left.height, right.height) + 10 + GAP
sheet.save(out)
