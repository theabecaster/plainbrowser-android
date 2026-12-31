#!/usr/bin/env python3
"""Makes Plain's serif (docs/plan/03, 2.5 item 6), the stand-in for the iPhone's New York: Adobe's Source Serif 4 at one commit, cut to the
letters of Latin, Greek and Cyrillic and to the weights from regular up. Needs fontTools:

    python3 -m venv <folder> && <folder>/bin/pip install fonttools==4.60.2 && <folder>/bin/python scripts/gen_serif.py

The Open Font License keeps the name "Source" for Adobe's own files, so a cut one is called Plain Serif. Its license text goes into the app.
"""
import io
import pathlib
import urllib.request

from fontTools import subset
from fontTools.ttLib import TTFont
from fontTools.varLib import instancer

ROOT = pathlib.Path(__file__).resolve().parent.parent
RES = ROOT / "ui/design-system/src/main/res"
ASSETS = ROOT / "ui/design-system/src/main/assets"          # not a resource: the release build would take an unused one away
AT = "https://raw.githubusercontent.com/adobe-fonts/source-serif/2823e993c53fca27c5c8749f529b56a5a7c77b6b/"
LETTERS = [(0x20, 0x7E), (0xA0, 0x24F), (0x2B0, 0x36F), (0x370, 0x3FF), (0x400, 0x52F), (0x1E00, 0x1EFF), (0x1F00, 0x1FFF), (0x2000, 0x206F),
           (0x20A0, 0x20BF), (0x2116, 0x2116), (0x2122, 0x2122), (0x2212, 0x2212), (0xFB01, 0xFB02)]
NAME = "Plain Serif"


def fetch(name):
    return urllib.request.urlopen(AT + name, timeout=60).read()


font = TTFont(io.BytesIO(fetch("VAR/SourceSerif4Variable-Roman.ttf")))
options = subset.Options(layout_features=["kern", "liga", "mark", "mkmk", "ccmp", "locl", "calt", "lnum", "pnum"], hinting=False, name_IDs=[0, 1, 2, 3, 4, 5, 6, 13, 14, 16, 17, 25])
cut = subset.Subsetter(options)
cut.populate(unicodes=[code for first, last in LETTERS for code in range(first, last + 1)])
cut.subset(font)
instancer.instantiateVariableFont(font, {"wght": (400, 900)}, inplace=True)
names = font["name"]
for record in list(names.names):
    text = record.toUnicode()
    if record.nameID in (0, 13, 14):
        continue
    text = {1: NAME, 3: NAME + " 4.005", 4: NAME, 6: "PlainSerif", 16: NAME, 25: "PlainSerif"}.get(record.nameID, text)
    names.setName(text.replace("Source Serif 4", NAME).replace("SourceSerif4", "PlainSerif"), record.nameID, record.platformID, record.platEncID, record.langID)
font["head"].modified = font["head"].created          # the same bytes at every run
font.recalcTimestamp = False
(RES / "font").mkdir(exist_ok=True)
(ASSETS / "licenses").mkdir(parents=True, exist_ok=True)
font.save(RES / "font/plain_serif.ttf")
(ASSETS / "licenses/source-serif.txt").write_bytes(fetch("LICENSE.md"))
axes = ", ".join(f"{axis.axisTag} {axis.minValue:g} to {axis.maxValue:g}" for axis in font["fvar"].axes)
print(f"{len(font.getBestCmap())} letters, {axes}, {(RES / 'font/plain_serif.ttf').stat().st_size // 1024} KB")
