"""Plain's glyphs: each drawing is as large as the sign that scripts/glyphs.tsv records, and stays in its box."""
import re
import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts/lib"))
import glyph_ink  # noqa: E402

DRAWABLES = ROOT / "ui/design-system/src/main/res/drawable"
# Wider on the iPhone than the box, at which Android cuts a drawing.
WIDER = {"translate": 1046, "readLater": 1049, "firstPages": 1000}


def vector(body):
    return f'<vector xmlns:android="http://schemas.android.com/apk/res/android">{body}</vector>'


class Glyphs(unittest.TestCase):
    def rows(self):
        """(glyph, drawing, recorded side, recorded line) of each drawing, None for what is not recorded."""
        for line in (ROOT / "scripts/glyphs.tsv").read_text().splitlines():
            if line and not line.startswith("#"):
                glyph, *_, inks, lines, large = line.split("\t")
                name = "glyph_" + re.sub(r"([A-Z])", r"_\1", glyph).lower()
                for bold, *numbers in zip(("", "_semibold"), inks.split("/"), lines.split("/")):
                    yield glyph, (DRAWABLES / f"{name}{bold}.xml").read_text(), *(None if number == "-" else int(number) for number in numbers)
                if large != "-":
                    yield glyph, (DRAWABLES / f"{name}_button.xml").read_text(), int(inks.split("/")[0]), int(large)

    def test_each_sign_is_as_large_as_the_iphones(self):
        wrong = {}
        for glyph, xml, side, _ in self.rows():
            if side and glyph not in WIDER and abs(glyph_ink.side(xml) / side - 1) > 0.01:
                wrong[glyph] = (round(glyph_ink.side(xml)), side)
        self.assertEqual(wrong, {})

    def test_the_ones_that_are_wider_fill_the_box(self):
        self.assertEqual({glyph: side for glyph, _, side, _ in self.rows() if side and side > 960}, WIDER)
        for glyph, xml, *_ in self.rows():
            if glyph in WIDER:
                self.assertAlmostEqual(glyph_ink.side(xml), 950, delta=3)

    def test_no_drawing_is_cut(self):
        for glyph, xml, *_ in self.rows():
            left, top, right, bottom = glyph_ink.ink(xml)
            self.assertTrue(min(left, top) >= -1 and max(right, bottom) <= 961, (glyph, left, top, right, bottom))

    def test_each_sign_is_measured(self):
        self.assertEqual([glyph for glyph, _, side, _ in self.rows() if side is None], [])

    def test_the_lines_of_our_own_drawings_are_as_thick_as_the_iphones(self):
        """A group scales the lines in it, and each is drawn that much wider. Google's are outlines, and nothing says how thick they are."""
        seen = 0
        for glyph, xml, _, line in self.rows():
            widths = re.findall(r'strokeWidth="([\d.]+)"', xml)
            if line and widths and "Plain's own drawing" in xml:
                seen += 1
                scale = float((re.search(r'scaleX="([\d.]+)"', xml) or [0, 1])[1])
                # A chevron serves a page button too, whose lines are heavier.
                most = 5 if glyph in ("back", "disclosure") else 1
                self.assertTrue(any(abs(float(width) * scale - line) < most for width in widths), (glyph, line, scale, widths))
        self.assertGreater(seen, 50)

    def test_the_page_sheets_drawing_is_not_the_usual_one(self):
        finer = list(DRAWABLES.glob("glyph_*_button.xml"))
        self.assertGreater(len(finer), 25)
        for file in finer:
            self.assertNotEqual(file.read_text(), file.with_name(file.name.replace("_button", "")).read_text(), file.name)

    def test_the_ink_of_a_line_an_arc_a_clip_and_a_scaled_group(self):
        line = 'android:strokeColor="#FF000000" android:strokeWidth="20" android:pathData'
        cases = {
            f'<path {line}="M100,100H300" />': (90, 90, 310, 110),
            '<path android:fillColor="#FF000000" android:pathData="M100,200A100,100 0 0 1 300,200Z" />': (100, 100, 300, 200),
            '<path android:fillColor="#FF000000" android:pathData="M0,0Q100,200 200,0Z" />': (0, 0, 200, 100),
            f'<group><clip-path android:pathData="M0,0H200V200H0Z" /><path {line}="M100,100H300" /></group>': (90, 90, 210, 110),
            f'<group android:pivotX="100" android:pivotY="100" android:scaleX="0.5" android:scaleY="0.5"><path {line}="M100,100H300" /></group>': (95, 95, 205, 105),
        }
        for body, box in cases.items():
            for mine, theirs in zip(glyph_ink.ink(vector(body)), box):
                self.assertAlmostEqual(mine, theirs, delta=9 if "clip" in body else 0.5, msg=body)


if __name__ == "__main__":
    unittest.main()
