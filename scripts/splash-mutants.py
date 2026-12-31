#!/usr/bin/env python3
"""Breaks the launch splash's shapes, colours and pictures one by one, in a copy, and checks that the tests of :core:browser-core and :ui:design-system
notice each. What a canvas paints is not here: its tests need a phone.

scripts/splash-mutants.py [part of a name ...]

Runs in the job queue. Exit 1: a broken rule that no test noticed, or a rule whose line is gone.
The names begin with the part they belong to (stem, opening, place, theme, sun; light, look, grain, cache, work), to run one alone.
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402

STEM, SPLASH, THEME, SUN = "StemGeometry.kt", "SplashGeometry.kt", "SplashTheme.kt", "SunArt.kt"

# Name, file, the line as it is, the line broken.
BREAKS = [
    ("stem: the crease is a unit nearer", STEM, "creaseDistance = 222.0", "creaseDistance = 221.0"),
    ("stem: the horizon is lower", STEM, "inner * 0.26", "inner * 0.27"),
    ("stem: the sun stands to the right", STEM, "center.x - inner * 0.14", "center.x + inner * 0.14"),
    ("stem: the fold is not mirrored", STEM, "foot * 2.0 - p", "p"),
    ("stem: the window is no hole", STEM, "oriented(circle(center, inner), -1)", "oriented(circle(center, inner), 1)"),
    ("stem: the ring keeps its corner", STEM, "cut(circle(center, outer), keepsOutside = false)", "circle(center, outer)"),
    ("stem: no web", STEM, "oriented(web(), 1), ", ""),
    ("stem: the web has no inner corner", STEM, " + LayoutPoint(x - 6, y - 6)", ""),
    ("stem: the web is straight", STEM, "LayoutPoint(x, y) * (2 * (1 - t) * t)", "(a + b) * ((1 - t) * t)"),
    ("stem: a sharper foot", STEM, "footRadius / tan(angle / 2)", "footRadius / 2"),
    ("stem: the box ends at the ring", STEM, "2 * outer + stemDrop)\n", "2 * outer)\n"),
    ("opening: the fold covers past the crease", SPLASH, "along <= StemGeometry.creaseDistance && ", ""),
    ("opening: the fold is not in the way", SPLASH, " && !flapContains(q)", ""),
    ("opening: the pivot is the ring's centre", SPLASH, "center.x + normal.x * (flapReach - StemGeometry.inner) / 2", "center.x"),
    ("opening: the edge rolls whole beside the fold", SPLASH, "((b - sqrt(disc) - StemGeometry.inner) / max(reach, 1e-3)).coerceIn(0.0, 1.0)", "1.0"),
    ("opening: it reaches through the fold", SPLASH, "min(window, crossing(mirrored, StemGeometry.outer, cos(angle), sin(angle), far = false) ?: Double.POSITIVE_INFINITY)", "window"),
    ("opening: the edge's shadow stays in sight", SPLASH, "most * 1.08", "most"),
    ("opening: the longer way to the edge", SPLASH, "max(min(x, y), 0.0)", "max(max(x, y), 0.0)"),
    ("place: the mark is between pixels", SPLASH, "rounded((size.width - StemGeometry.box.width * unit) / 2 * scale) / scale", "(size.width - StemGeometry.box.width * unit) / 2"),
    ("place: a half goes down", SPLASH, "rounded((size.height - StemGeometry.box.height * unit) / 2 * scale) / scale", "floor((size.height - StemGeometry.box.height * unit) / 2 * scale) / scale"),
    ("place: a narrower margin", SPLASH, "tileMargin = 32.0", "tileMargin = 31.0"),
    ("place: less dawn under the ring", SPLASH, "viewOverscan = 60.0", "viewOverscan = 50.0"),
    ("place: a picture ends within a pixel", SPLASH, "ceil(right * scale) / scale - x", "right - x"),
    ("place: a picture begins within a pixel", SPLASH, "val y = floor(top * scale) / scale", "val y = top"),
    ("theme: luminance without the curve", THEME, "((c + 0.055) / 1.055).pow(2.4)", "c"),
    ("theme: every ring is ink", THEME, "paper[1].luminance < 0.2", "paper[1].luminance < 2"),
    ("theme: Coral's status bar is light", THEME, "this.field[0].luminance < 0.35", "this.field[0].luminance < 0.6"),
    ("theme: Coral has night's grain", THEME, "/ 2 < 0.1", "/ 2 < 0.5"),
    ("theme: Night has the day's sun", THEME, "sun = listOf(SrgbColor(0xFFFFFF), SrgbColor(0xF1EEFF), SrgbColor(0xB9B0FF)), glow = 0.55", "glow = 0.55"),
    ("sun: the disc does not deepen", SUN, "val t = 1 - sqrt(max(0.0, 1 - x * x))", "val t = 0.0"),
    ("sun: the rim is the edge's colour", SUN, "body.mixed(edge, 0.85)", "edge"),
    ("sun: the corona keeps the rim's colour", SUN, "rim.mixed(bloom, min(1.0, (x - 1) / 0.3) * 0.8)", "rim"),
    ("sun: a pale moon's edge is weak", SUN, "if (x == 1.0) opacity else opacity * glow", "opacity * glow"),
    ("sun: a pale moon has a full haze", SUN, "color.copy(a = opacity * glow)", "color.copy(a = opacity)"),
    ("sun: a round haze", SUN, "3.45 * 1.7", "3.45"),
]

TESTS = {STEM: ["StemGeometryTests"], SPLASH: ["StemGeometryTests"], THEME: ["SplashThemeTests"], SUN: ["SplashThemeTests"]}

RELIEF, IMPRINT, GRAIN, CACHE, WORK = "ReliefArt.kt", "SplashImprint.kt", "SplashGrain.kt", "SplashCache.kt", "SplashWork.kt"

PICTURES = [
    ("light: from the right", RELIEF, "x = -0.35f / length", "x = 0.35f / length"),
    ("light: stronger", RELIEF, "diffuse = 0.45f", "diffuse = 0.5f"),
    ("light: higher walls", RELIEF, "depth = 6.4f / 3", "depth = 7f / 3"),
    ("light: a lower imprint", RELIEF, "peak = 1.22f", "peak = 1.2f"),
    ("light: edges are full pixels", RELIEF, "val share = min(abs(sum), 1f)", "val share = if (abs(sum) > 0.5f) 1f else 0f"),
    ("light: an outline that runs the other way is no hole", RELIEF, "val sign = if (fromY < toY) 1 else -1", "val sign = 1"),
    ("light: a flat sun", RELIEF, "stamp.rise * (hill", "0f * (hill"),
    ("light: a ball for a hill", RELIEF, "hill[step] + (hill[step + 1] - hill[step]) * (at - step)", "sqrt(1 - at / 24 * (at / 24))"),
    ("light: no fine edge", RELIEF, "0.5f * fine[i] + 0.32f * soft[i]", "0.82f * soft[i]"),
    ("light: the wide blur in steps", RELIEF, "(9 * soft[near + x / 2] + 3 * soft[near + beside] + 3 * soft[next + x / 2] + soft[next + beside]) / 16", "soft[near + x / 2]"),
    ("light: walls without a foot", RELIEF, ".coerceIn(0f, 1f) * 0.2f)", ".coerceIn(0f, 1f) * 0f)"),
    ("light: the fibres lie elsewhere", RELIEF, "val column = left + x and last", "val column = x and last"),
    ("light: fibres on flat paper", RELIEF, "stretched * min(near * 1.6f, 1f)", "stretched"),
    ("look: the first bloom is larger", IMPRINT, "640.0 / 1024", "660.0 / 1024"),
    ("look: the field runs straight down", IMPRINT, "((x - 0.2) * 0.6 + y) / 1.36", "y"),
    ("look: the shade is grey", IMPRINT, "1 + 1.1f * (1 - v / most)", "1f"),
    ("look: the lit edge is as on cream", IMPRINT, "sheenGain = most\n", "sheenGain = 6.2f\n"),
    ("look: the lit edge is white", IMPRINT, "val white = 0.6f + 0.35f * min(lightness(c) / 95, 1f)", "val white = 1f"),
    ("look: the horizon is a scratch", IMPRINT, "if (day) 0.70f else 0.62f", "if (day) 0.62f else 0.62f"),
    ("look: Night's window is as deep as the day's", IMPRINT, "if (day) 0.12f else 0.30f", "0.12f"),
    ("look: Night's fibres are the day's", IMPRINT, "if (sheet == Sheet.Day) 0.24f else 0.13f", "0.24f"),
    ("look: the crease shows", IMPRINT, "ReliefArt.Stamp.Fill(ring.map(::placed), 1f),", ""),
    ("look: one colour for the whole field", IMPRINT, "i / width / block * columns + i % width / block", "0"),
    ("grain: flecks stand out", GRAIN, "if (day) 6f else 3.5f", "if (day) 9f else 3.5f"),
    ("grain: patches stay", GRAIN, "levels[it] - soft[it]", "levels[it]"),
    ("grain: a dark spot takes too little", GRAIN, "min(-level / mean + 0.5f, 255f)", "min(-level + 0.5f, 255f)"),
    ("cache: the checksum is not looked at", CACHE, "if (read.getLong() != checksum(bytes)) return null", "read.getLong()"),
    ("cache: a file for other sizes is used", CACHE, "if (read.getInt() != width || read.getInt() != height) return null", "read.getInt(); read.getInt()"),
    ("cache: a broken file stays", CACHE, "?: null.also { file.delete() }", ""),
    ("cache: half files stay for good", CACHE, " && !it.endsWith(\".new\")", ""),
    ("cache: every window has one name", CACHE, "if (kind == Kind.Grain || kind == Kind.Imprint) listOf", "if (false) listOf"),
    ("cache: a colour's opacity is not in the name", CACHE, "listOf(color.r, color.g, color.b, color.a)", "listOf(color.r, color.g, color.b)"),
    ("cache: the oldest stay", CACHE, "sortedByDescending", "sortedBy"),
    ("work: a launch without a splash draws at once", WORK, "if (!maySplash) {", "if (false) {"),
    ("work: a first run looks on the disk", WORK, "if (reads) job.painter.read(kind) else null", "job.painter.read(kind)"),
    ("work: what was read is written again", WORK, "if (kept == null) job.fresh += kind", "job.fresh += kind"),
    ("work: ready with half of them", WORK, "if (job.left == 0 && state == Pictures.Missing)", "if (state == Pictures.Missing)"),
    ("work: too late is forgotten", WORK, "job.left == 0 && state == Pictures.Missing", "job.left == 0"),
    ("work: a deadline loses ready pictures", WORK, "if (state == Pictures.Missing) state = Pictures.TooLate", "state = Pictures.TooLate"),
    ("work: pictures that come late are not kept", WORK, "job.left == 0 && job.isOver", "false"),
    ("work: they are freed under the painter", WORK, "?.takeIf { it.left == 0 }", ""),
    ("work: the set is held after the splash", WORK, "if (this.job === job) this.job = null", ""),
    ("work: the bitmaps are not freed", WORK, "for (picture in job.made.values.flatten()) job.painter.free(picture)", ""),
    ("work: a prepared set is not freed", WORK, "for (picture in pictures) painter.free(picture)", ""),
    ("work: a set on its way out is given", WORK, "?.takeIf { !it.isOver }?.made", "?.made"),
    ("work: no memory to keep it ends the app", WORK, "        } catch (_: OutOfMemoryError) {\n        } finally {\n", "        } finally {\n"),
    ("work: a prepared set that is not kept is not freed", WORK, "                    } finally {\n                        for (picture in pictures) painter.free(picture)\n                    }", "                    } finally {}\n                    for (picture in pictures) painter.free(picture)"),
    ("work: every order is drawn", WORK, "if (synchronized(this) { order != orders }) return@run", ""),
]

LIGHT = ["SplashImprintTests"]
PICTURE_TESTS = {RELIEF: LIGHT, IMPRINT: LIGHT, GRAIN: LIGHT, CACHE: ["SplashCacheTests"], WORK: ["SplashWorkTests"]}


def main():
    wanted = sys.argv[1:]

    def some(breaks):
        return not wanted or any(word in b[0] for b in breaks for word in wanted)

    shapes = mutants.main("splash-mutants", BREAKS, TESTS) if some(BREAKS) else 0
    pictures = mutants.main(
        "splash-mutants", PICTURES, PICTURE_TESTS, module="ui/design-system", task="testDebugUnitTest",
        sources="ui/design-system/src/main/kotlin/com/plainbrowser/ui/designsystem/", only=["SplashImprintTests", "SplashCacheTests", "SplashWorkTests"],
    ) if some(PICTURES) else 0
    return shapes or pictures


if __name__ == "__main__":
    sys.exit(main())
