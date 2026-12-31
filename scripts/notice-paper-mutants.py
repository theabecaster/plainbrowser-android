#!/usr/bin/env python3
"""Breaks the solver of the message sticker's leaving line by line, in a copy, and checks that its tests notice each.

scripts/notice-paper-mutants.py [part of a name ...]

Runs in the job queue. Exit 1: a broken rule that no test noticed, or a rule whose line is gone.
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402

PAPER = "NoticePaper.kt"

# Name, file, the line as it is, the line broken.
BREAKS = [(name, PAPER, line, broken) for name, line, broken in [
    ("it works on when nobody wants it", "if (!goOn()) return null", "goOn()"),
    ("it never gives up", "top <= room && frames < MOST_FRAMES", "top <= room"),
    ("it stops a frame early", "top <= room &&", "top + 20 <= room &&"),
    ("the end is a frame late", "(frames - 1) * FRAME", "frames * FRAME"),
    ("a moment is a frame early", ".roundToInt() - 1", ".roundToInt().coerceAtMost(frames - 1)"),
    ("far before it began is the end", ".coerceIn(1.0, frames.toDouble()).roundToInt() - 1", ".roundToInt().minus(1).coerceIn(0, frames - 1)"),
    ("points that are nowhere are a leaving", "if (top.isNaN()) return null", ""),
    ("every screen is as high", "top <= room &&", "top <= 775f &&"),
    ("pi is Kotlin's", "PI = 3.1415925f", "PI = 3.1415927f"),
    ("no picture between two frames", "val part = (f - a).toFloat()", "val part = 0f"),
    ("it cannot be pressed on again", "here + (flat[k] - here) * laid", "here"),
    ("the seed is not spread", "seed * -0x61c8864680b583ebL or 1", "seed or 1"),
    ("mirrored lets go at the words", "val far = if (mirrored) -1f else 1f", "val far = 1f"),
    ("mirrored holds at the wrong corner", "if (mirrored) NX - 1 else 0", "0"),
    ("the last corner breaks as any other", "if (k == last) {", "if (false) {"),
    ("the last corner never tires", " || alone > TIRES", ""),
    ("the last corner holds any pull", "aside > hold || ", ""),
    ("the glue gives anywhere", "!(rim[k] || isOpen(k)) || ", ""),
    ("the rim does not lift first", "rim[k] || isOpen(k)", "isOpen(k)"),
    ("the glue fails while it dries", "!(late > 0 || dried[k])", "false"),
    ("a loose neighbour above does not count", "(j > 0 && !stuck[k - NX]) || ", ""),
    ("glue does not wear", "if (load > 1 || worn[k] > patch[k])", "if (load > 1)"),
    ("glue does not break", "if (load > 1 || worn[k] > patch[k])", "if (worn[k] > patch[k])"),
    ("it wears at once with full strength", " * min(late / 0.1f, 1f)", ""),
    ("the peel does not run away", "URGES * power(hangs, 3)", "0f"),
    ("the last of it is slow", " + LAST * power(hangs, 8)", ""),
    ("glue is even", "patch[k] = uneven() * spread[i]", "patch[k] = 1f"),
    ("the page is not behind it", "z[k] = max(z[k], 0f)", "z[k] = z[k]"),
    ("a glued point is pushed off the page", "if (!(rim[k] || isOpen(k)) || !(late > 0 || dried[k])) continue", "if (!(rim[k] || isOpen(k)) || !(late > 0 || dried[k])) { z[k] = max(z[k], 0f); continue }"),
    ("no draught", "DRAUGHT = 190f", "DRAUGHT = 0f"),
    ("the air is thinner", "BROAD = 0.0045f", "BROAD = 0.004f"),
    ("no drag along it", "ALONG = 1.05f", "ALONG = 0f"),
    ("dry corners do not curl", "return sum * DRY_CURL", "return 0f"),
    ("loose paper does not curl", "min(loose[k] + DT / 0.12f, 1f)", "0f"),
    ("the lazy curl has no twist", "(1 + twist * down)", "1"),
    ("the paper shears freely", "SHEAR = 4e-7f", "SHEAR = 4e-6f"),
    ("the paper shivers", "speed[k] + DAMPING * s", "speed[k]"),
    ("glued points keep their speed", "if (stuck[k]) 1 - 60 * DT else 1f", "1f"),
    ("one way along the sheet", "for (i in 1 until NX - 1 step 2)", "for (i in 1 until 1 step 2)"),
    ("the cross product is rounded twice", "fused(ay, dz, -(az * dy))", "fused(ay * dz, 1f, -(az * dy))"),
    ("the root is the nearest number", "        val bits = v.toRawBits()\n", "        if (v > 0) return (1 / StrictMath.sqrt(v.toDouble())).toFloat()\n        val bits = v.toRawBits()\n"),
]]

TESTS = {PAPER: ["NoticePaperTests"]}

if __name__ == "__main__":
    sys.exit(mutants.main("notice-paper-mutants", BREAKS, TESTS, only=["NoticePaperTests"]))
