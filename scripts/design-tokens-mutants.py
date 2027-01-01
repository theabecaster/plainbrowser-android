#!/usr/bin/env python3
"""Breaks rules of the design tokens one by one and checks that the tests of :ui:design-system notice each (docs/testing.md).

    scripts/design-tokens-mutants.py [<words of a break's name> ...]    a build job on test Mac 2
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants

LOOK, COLOR, PALETTE, PAPER, TILE, GLYPH, CYCLE, AVATAR, SERIF = (name + ".kt" for name in
    ("Look", "PlainColor", "Palette", "Paper", "PaperTexture", "Glyph", "ColorCycle", "Avatar", "Serif"))

BREAKS = [
    ("look: private is not dark", LOOK, "Look(index or DARK or PRIVATE)", "Look(index or PRIVATE)"),
    ("look: private forgets contrast", LOOK, "Look(index or DARK or PRIVATE)", "Look(DARK or PRIVATE)"),
    ("look: contrast from anything", LOOK, "contrast >= HIGH_FROM", "contrast > 0f"),
    ("look: contrast from the most alone", LOOK, "contrast >= HIGH_FROM", "contrast >= 1f"),
    ("look: half contrast is not enough", LOOK, "contrast >= HIGH_FROM", "contrast > HIGH_FROM"),
    ("color: alpha cut, not rounded", COLOR, "Math.round(alpha * 255).toInt()", "(alpha * 255).toInt()"),
    ("color: light and dark swapped", COLOR, "(if (it.isDark) dark else light)[it]", "(if (it.isDark) light else dark)[it]"),
    ("color: private as regular", COLOR, "(if (it.isPrivate) inside else regular)[it]", "regular[it]"),
    ("color: private in the dark alone", COLOR, "(if (it.isPrivate) inside", "(if (it.isPrivate && it.isDark) inside"),
    ("palette: Paper's cream on Coal", PALETTE, "if (look.isPrivate) 0xF4F4F4 else CREAM", "CREAM"),
    ("palette: ink without higher contrast", PALETTE, "if (it.isHighContrast) high else regular", "regular"),
    ("palette: a wash in another order", PALETTE, "of(light = of(0xCFE0FF), dark = of(0x254A85)),\n        of(light = of(0xC5F2EA), dark = of(0x1C5A5A)),",
     "of(light = of(0xC5F2EA), dark = of(0x1C5A5A)),\n        of(light = of(0xCFE0FF), dark = of(0x254A85)),"),
    ("palette: weaker supporting ink", PALETTE, "regular = 0.72 to 0.76", "regular = 0.71 to 0.76"),
    ("paper: a texture under higher contrast", PAPER, "look.isHighContrast -> null", "false -> null"),
    ("paper: Coal behind the light status bar", PAPER, "if (look.isDark) Sheet.Coal else null", "Sheet.Coal"),
    ("paper: private on Paper", PAPER, "(if (look.isPrivate) Palette.privateBackground else Palette.background)", "(Palette.background)"),
    ("tile: Coal has the day's seed", TILE, "sheet == Sheet.Day) 0x", "sheet != Sheet.Night) 0x"),
    ("tile: no dither", TILE, "random.unit() - random.unit()", "0.0 * (random.unit() - random.unit())"),
    ("tile: strands that do not fade", TILE, "strength * sin(travelled / length * PI)", "strength"),
    ("tile: the cloud of the strands stays", TILE, "field[it] - cloud[it]", "field[it]"),
    ("tile: no wrap at the edge", TILE, "((i % side) + side) % side", "i.coerceIn(0, side - 1)"),
    ("glyph: never the heavier drawing", GLYPH, "val isSemibold = size.isSemibold && semibold != 0", "val isSemibold = false"),
    ("glyph: a hole where there is no heavier one", GLYPH, "size.isSemibold && semibold != 0", "size.isSemibold"),
    ("glyph: a plate that grows with text", GLYPH, "PLATE_SHARE).toFloat(), GlyphScale.Medium, isSemibold = true, growsWithText = false", "PLATE_SHARE).toFloat(), GlyphScale.Medium, isSemibold = true"),
    ("glyph: the mark's one drawing for all", GLYPH, "size.scale.takeIf { mark != null }", "GlyphScale.Medium"),
    ("glyph: the mark's scales swapped", GLYPH, "if (isSemibold) mark!!.semiboldSmall else mark!!.small", "if (isSemibold) mark!!.semiboldLarge else mark!!.large"),
    ("glyph: beside text without the scale", GLYPH, "text * BOX * scale.share", "text * BOX"),
    ("glyph: another box", GLYPH, "BOX = 24f / 17f", "BOX = 1.35f"),
    ("glyph: a header as a row", GLYPH, "GlyphSize(TextStyle.Body.sp, GlyphScale.Large, isSemibold = true)", "GlyphSize(TextStyle.Body.sp, GlyphScale.Medium, isSemibold = true)"),
    ("glyph: the page sheet's signs as the bars'", GLYPH, "Button(1.222f)", "Button(1.61f / 1.264f)"),
    ("glyph: the page sheet's lines only enlarged", GLYPH, "size.scale == GlyphScale.Button && button != 0", "false"),
    ("glyph: the page sheet's fine lines everywhere", GLYPH, "size.scale == GlyphScale.Button && button != 0", "button != 0"),
    ("glyph: the page sheet's glasses end at the box", GLYPH, "TextStyle.Body.sp * 1.11f", "TextStyle.Body.sp"),
    ("glyph: half the plate", GLYPH, "PLATE_SHARE = 0.45f", "PLATE_SHARE = 0.5f"),
    ("cycle: no way back to the first", CYCLE, "labs[(from + 1) % labs.size]", "labs[minOf(from + 1, labs.size - 1)]"),
    ("cycle: any lightness", CYCLE, "mixed.lightness.coerceIn(lightness)", "mixed.lightness"),
    ("cycle: cut into the screen's colours", CYCLE, "mixed.b).intoGamut().color()", "mixed.b).color()"),
    ("cycle: an even pace", CYCLE, "turns * it * it", "turns * it"),
    ("cycle: past the threshold", CYCLE, "fraction.coerceIn(0.0, 1.0)", "fraction"),
    ("wash: another byte", AVATAR, "byte(account.leastSignificantBits, 1)", "byte(account.leastSignificantBits, 2)"),
    ("wash: seven bits", AVATAR, "and 0xFF).toInt()", "and 0x7F).toInt()"),
    ("wash: byte 0 for byte 7", AVATAR, "byte(account.mostSignificantBits, 0)", "byte(account.mostSignificantBits, 7)"),
    ("serif: the drawing of its own size", SERIF, "(size * 0.7f).roundToInt()", "size.roundToInt()"),
]

# Which classes test the rules of a file.
TESTS = {LOOK: ["PaletteTests"], COLOR: ["PaletteTests"], PALETTE: ["PaletteTests", "AvatarTests"], PAPER: ["PaperTextureTests"], TILE: ["PaperTextureTests"],
         GLYPH: ["GlyphTests", "GlyphSizeTests"], CYCLE: ["ColorCycleTests"], AVATAR: ["AvatarTests"], SERIF: ["SerifTests"]}

if __name__ == "__main__":
    sys.exit(mutants.main("design-tokens-mutants", BREAKS, TESTS, "ui/design-system", "testDebugUnitTest"))
