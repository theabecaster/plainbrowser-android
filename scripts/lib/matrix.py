#!/usr/bin/env python3
"""The rows of the screen matrix, and its contact sheets (scripts/matrix.sh, docs/device-matrix.md).

    matrix.py rows quick|full|<row,row...> [--lang <language>]   the rows, one a line: row, phone, pixels, dpi, settings, dp of the window
    matrix.py waits quick|full|<row,row...>                      those that cannot be shot yet: row, what they wait for
    matrix.py sheets <out>                                       <out>/sheets/<screen>.png from <out>/<row>/<screen>.png; needs Pillow
"""
import re
import sys
from pathlib import Path
from typing import NamedTuple

TABLE = Path(__file__).with_name("matrix-rows.tsv")
SETTING = re.compile(r"buttons|turned|half|night|contrast|still|opaque|mirrored|font=\d\.\d|lang=[a-z]{2}")
SOURCES = {"measured", "maker", "LineageOS", "inferred"}
SHEET_WIDTH, GAP, LABEL = 2400, 24, 66          # pixels; a picture has one for each dp


class Row(NamedTuple):
    name: str
    run: str
    phone: str
    pixels: tuple
    dpi: int
    corner: int
    settings: tuple
    trust: dict
    words: str

    @property
    def window(self):
        """Its size in dp, as Android rounds it, and as the person holds it."""
        wide, high = (int(side * 160 / self.dpi + 0.5) for side in self.pixels)
        return (high, wide) if "turned" in self.settings else (wide, high)

    @property
    def waits(self):
        return self.run.partition("waits: ")[2]


def read(text):
    """All rows, or a ValueError that names the line."""
    rows = []
    for number, line in enumerate(text.splitlines(), 1):
        if not line or line.startswith("#"):
            continue

        def need(is_right, what):
            if not is_right:
                raise ValueError(f"matrix-rows.tsv, line {number}: {what}")

        parts = line.split("\t")
        need(len(parts) == 9, f"9 fields expected, {len(parts)} found")
        name, run, phone, pixels, dpi, corner, settings, trust, words = parts
        need(re.fullmatch(r"[a-z0-9]+(-[a-z0-9]+)*", name), f"a name of small letters, digits and hyphens, not '{name}'")
        need(name not in {row.name for row in rows}, f"'{name}' is there twice")
        need(run in ("quick", "full") or re.fullmatch(r"waits: \S.*", run), "quick, full or waits: <what for>")
        need(re.fullmatch(r"[a-z-]+:[0-9.]+", phone), f"a phone like phone:37.2, not '{phone}'")
        need(re.fullmatch(r"\d+x\d+", pixels) and dpi.isdigit() and int(dpi), "pixels like 1080x2424, and the density")
        need(corner == "-" or corner.isdigit(), "the corner in pixels, or -")
        settings = () if settings == "-" else tuple(settings.split(","))
        need(all(SETTING.fullmatch(one) for one in settings) and len({one.split("=")[0] for one in settings}) == len(settings), f"unknown or double settings: {settings}")
        pairs = [part.partition("=")[::2] for part in trust.split()]
        need({"size", "density"} | ({"corner"} if corner != "-" else set()) == {key for key, _ in pairs} and all(source in SOURCES for _, source in pairs),
             f"a source for the size, the density and a corner, each of {sorted(SOURCES)}")
        rows.append(Row(name, run, phone, tuple(map(int, pixels.split("x"))), int(dpi), 0 if corner == "-" else int(corner), settings, dict(pairs), "" if words == "-" else words))
    return rows


def pick(rows, which):
    """quick, full (quick rows too, and those that wait) or names."""
    if which == "quick":
        return [row for row in rows if row.run == "quick"]
    if which == "full":
        return rows
    names = which.split(",")
    unknown = [name for name in names if name not in {row.name for row in rows}]
    if unknown:
        raise ValueError("no such row: " + ", ".join(unknown))
    return [row for row in rows if row.name in names]


def spoken(row, language):
    """The row in another language; one that has a language of its own keeps it."""
    if not language or any(one.startswith("lang=") for one in row.settings):
        return row
    return row._replace(settings=(*row.settings, f"lang={language}"))


def label(row, size):
    """What stands over a picture: the row, its window, and what is special or not certain about it."""
    guessed = [f"{key}: {source}" for key, source in row.trust.items() if source in ("LineageOS", "inferred")]
    return [f"{row.name}  {row.window[0]} x {row.window[1]} dp", ", ".join(filter(None, [" ".join(row.settings), row.words])), ", ".join([f"{size[0]} x {size[1]} px", *guessed])]


def fold(row):
    """From where to where the fold of a book lies on its sheet, in dp: down the middle, and across once it is turned. No picture shows it."""
    wide, high = row.window
    return (0, high // 2, wide, high // 2) if "turned" in row.settings else (wide // 2, 0, wide // 2, high)


def lines_of(widths, limit=SHEET_WIDTH, gap=GAP):
    """Which pictures stand in one line of a sheet: [[0, 1], [2]]. One that is wider than the sheet has a line alone."""
    lines, used = [], 0
    for index, width in enumerate(widths):
        if not lines or used + gap + width > limit:
            lines.append([index])
            used = width
        else:
            lines[-1].append(index)
            used += gap + width
    return lines


def sheet(title, tiles, file):
    """[(row, path of its picture)] as one picture, all at one pixel for a dp."""
    from PIL import Image, ImageDraw, ImageFont
    fonts = {size: ImageFont.truetype("/System/Library/Fonts/Helvetica.ttc", size) for size in (15, 20, 30)}
    made = []
    for row, path in tiles:
        shot = Image.open(path).convert("RGB")
        size = shot.size
        if row.corner:
            mask = Image.new("L", size, 0)
            ImageDraw.Draw(mask).rounded_rectangle((0, 0, size[0] - 1, size[1] - 1), row.corner, 255)
            shot = Image.composite(shot, Image.new("RGB", size, (120, 120, 128)), mask)
        words = label(row, size)
        shot = shot.resize(row.window, Image.LANCZOS)
        if "half" in row.settings:
            ImageDraw.Draw(shot).line(fold(row), (214, 60, 60), 1)
        wide = max(shot.width, *(int(fonts[20 if at == 0 else 15].getlength(line)) for at, line in enumerate(words)))
        tile = Image.new("RGB", (wide, shot.height + LABEL), (232, 232, 234))
        draw = ImageDraw.Draw(tile)
        for at, line in enumerate(words):
            draw.text((0, (0, 24, 43)[at]), line, (20, 20, 24), fonts[20 if at == 0 else 15])
        tile.paste(shot, (0, LABEL))
        made.append(tile)
    lines = lines_of([tile.width for tile in made])
    heights = [max(made[index].height for index in line) for line in lines]
    wide = max(sum(made[index].width + GAP for index in line) for line in lines) + GAP
    paper = Image.new("RGB", (wide, 60 + sum(heights) + GAP * len(lines)), (232, 232, 234))
    ImageDraw.Draw(paper).text((GAP, 14), title, (20, 20, 24), fonts[30])
    top = 60
    for line, height in zip(lines, heights):
        left = GAP
        for index in line:
            paper.paste(made[index], (left, top))
            left += made[index].width + GAP
        top += height + GAP
    paper.save(file)


def sheets(out, rows):
    """One sheet for each screen that a row has, in the table's order. How many."""
    shots = {}
    for row in rows:
        for path in sorted((out / row.name).glob("*.png")):
            shots.setdefault(path.stem, []).append((row, path))
    (out / "sheets").mkdir(exist_ok=True)
    for name, tiles in shots.items():
        sheet(name, tiles, out / "sheets" / f"{name}.png")
    return len(shots)


def main(words):
    rows = read(TABLE.read_text(encoding="utf-8"))
    if words[:1] == ["sheets"] and len(words) == 2:
        made = sheets(Path(words[1]), rows)
        print(f"sheets: {made} in {words[1]}/sheets")
        return 0 if made else 1
    language = words[3] if len(words) == 4 and words[2] == "--lang" else ""
    if words[:1] == ["rows"] and (len(words) == 2 or language):
        for row in pick(rows, words[1]):
            if not row.waits:
                row = spoken(row, language)
                print(row.name, row.phone, "%dx%d" % row.pixels, row.dpi, ",".join(row.settings) or "-", "%dx%d" % row.window, sep="\t")
        return 0
    if words[:1] == ["waits"] and len(words) == 2:
        for row in pick(rows, words[1]):
            if row.waits:
                print(row.name, row.waits, sep="\t")
        return 0
    print(__doc__, file=sys.stderr)
    return 2


if __name__ == "__main__":
    try:
        sys.exit(main(sys.argv[1:]))
    except ValueError as wrong:
        sys.exit(f"matrix: {wrong}")
