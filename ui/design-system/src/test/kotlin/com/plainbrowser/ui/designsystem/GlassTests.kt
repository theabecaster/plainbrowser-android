package com.plainbrowser.ui.designsystem

import android.os.PowerManager
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.glassBlur
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which glass a control gets (docs/plan/03, 2.5 item 1), and what is painted of it. */
class GlassTests {
    private val free = GlassConditions(blursAcrossWindows = true, savesBattery = false, heat = PowerManager.THERMAL_STATUS_NONE, isForcedOpaque = false)

    @Test fun onlyWhereAPlainScreenLiesBehindIsTheBlurPaidFor() {
        assertEquals(GlassTier.Blur, free.tier(hasBackdrop = true, isHighContrast = false))
        assertEquals("a page is the engine's own picture", GlassTier.Frost, free.tier(hasBackdrop = false, isHighContrast = false))
    }

    @Test fun whateverForbidsItMakesBothOpaque() {
        val opaque = listOf(
            free.copy(blursAcrossWindows = false), free.copy(savesBattery = true), free.copy(heat = PowerManager.THERMAL_STATUS_SEVERE),
            free.copy(heat = PowerManager.THERMAL_STATUS_SHUTDOWN), free.copy(isForcedOpaque = true),
        )
        for (conditions in opaque) for (hasBackdrop in listOf(true, false)) {
            assertEquals("$conditions", GlassTier.Opaque, conditions.tier(hasBackdrop, isHighContrast = false))
        }
        for (hasBackdrop in listOf(true, false)) assertEquals(GlassTier.Opaque, free.tier(hasBackdrop, isHighContrast = true))
        assertEquals("warm is not hot", GlassTier.Blur, free.copy(heat = PowerManager.THERMAL_STATUS_MODERATE).tier(hasBackdrop = true, isHighContrast = false))
    }

    @Test fun overAPageTheTintIsFirm() {
        for (look in listOf(Look.Day, Look.Night)) {
            assertEquals(Palette.glassTint[look], GlassTint.Control.color(GlassTier.Blur, look))
            assertEquals(Frost.tint[look], GlassTint.Control.color(GlassTier.Frost, look))
            assertEquals("the same colour, letting nothing through", Frost.tint[look] or OPAQUE, GlassTint.Control.color(GlassTier.Opaque, look))
        }
    }

    /** What a picture of the iPhone's bar over a white page has in the middle of its glass (docs/decisions.md, "The phone's bar"): it is as dark as the paper, not lighter. */
    @Test fun frostOverAWhitePageLooksAsTheIPhonesGlass() {
        for ((look, seen) in listOf(Look.Day to 0xFFF6E6, Look.Night to 0x0D2437, Look.Coal to 0x212121)) {
            assertEquals("nothing lies over the middle", 0, GlassEdge.lift(GlassTier.Frost, look))
            val ours = over(GlassTint.Control.color(GlassTier.Frost, look), 0xFFFFFF)
            for (shift in listOf(16, 8, 0)) assertEquals("$look ${ours.toString(16)}", (seen shr shift and 255).toFloat(), (ours shr shift and 255).toFloat(), 8f)
        }
    }

    /** As [frostOverAWhitePageLooksAsTheIPhonesGlass], from the iPhone's card over its two sample pages. */
    @Test fun aCardOverAPageLooksAsTheIPhones() {
        for ((look, page, seen) in listOf(Triple(Look.Day, 0x0D1117, 0xF2D185), Triple(Look.Night, 0xFFFFFF, 0x284255))) {
            val ours = over(GlassTint.Card.color(GlassTier.Frost, look), page)
            for (shift in listOf(16, 8, 0)) assertEquals("$look ${ours.toString(16)}", (seen shr shift and 255).toFloat(), (ours shr shift and 255).toFloat(), 2f)
        }
    }

    @Test fun privateHasItsOwn() {
        assertEquals(Palette.privateGlassTint[Look.Coal], GlassTint.Control.color(GlassTier.Blur, Look.Coal))
        assertEquals(Frost.privateTint[Look.Coal], GlassTint.Control.color(GlassTier.Frost, Look.Coal))
        for (tier in listOf(GlassTier.Blur, GlassTier.Frost)) {
            assertEquals(Palette.privateBandGlassTint[Look.Coal], GlassTint.Band.color(tier, Look.Coal))
        }
    }

    @Test fun everyTintIsAsFirmOrFirmerWhereItCannotBlur() {
        for (tint in GlassTint.entries) for (look in listOf(Look.Day, Look.Night, Look.Coal)) {
            val inks = GlassTier.entries.map { tint.color(it, look) ushr 24 }
            assertTrue("$tint ${inks}", inks[0] <= inks[1] && inks[1] <= inks[2])
            assertEquals(255, inks[2])
        }
    }

    /** Words and glyphs of glass keep 4.5:1 over the worst page there is: black under it by day, white by night. */
    @Test fun wordsOnFrostReadOverAnyPage() {
        for ((look, page) in listOf(Look.Day to 0x000000, Look.Day to 0xFFFFFF, Look.Night to 0xFFFFFF, Look.Night to 0x000000)) {
            for (tier in listOf(GlassTier.Frost, GlassTier.Opaque)) {
                val ground = over(GlassTint.Control.color(tier, look), page)
                assertTrue("$tier over ${page.toString(16)}", contrast(Palette.ink[look], ground) >= 4.5)
            }
        }
    }

    /** Private's glass is black: over a black page only its lift and its line are seen, outside private see-through glass has neither. */
    @Test fun theEdgeIsPrivates() {
        assertEquals(0, GlassEdge.lift(GlassTier.Blur, Look.Day))
        assertEquals(0, GlassEdge.line(Look.Night))
        assertEquals(Palette.privateGlassEdge[Look.Coal], GlassEdge.line(Look.Coal))
        assertEquals("two thirds of a point", 2f, GlassEdge.width(Look.Coal, density = 3f), 0f)
        assertEquals("a pixel at least", 1f, GlassEdge.width(Look.Coal, density = 1f), 0f)
        assertEquals(Palette.privateGlassLift[Look.Coal], GlassEdge.lift(GlassTier.Blur, Look.Coal))
        assertEquals("half gone with its glass", (Palette.privateGlassEdge[Look.Coal] ushr 24) / 2f, (GlassEdge.faded(Palette.privateGlassEdge[Look.Coal], 0.5f) ushr 24).toFloat(), 1f)
    }

    /** The glass is as light as the paper then: its line alone says where a button ends (WCAG 1.4.11). */
    @Test fun higherContrastHasAClearLine() {
        for (own in listOf(Look.Day, Look.Night, Look.Coal)) {
            val look = Look(own.isDark, own.isPrivate, isHighContrast = true)
            val paper = (if (look.isPrivate) Palette.privateBackground else Palette.background)[look]
            assertEquals("a whole point", 3f, GlassEdge.width(look, density = 3f), 0f)
            for (tint in GlassTint.entries) {
                val glass = tint.color(GlassTier.Opaque, look)
                val edge = over(GlassEdge.line(look), glass)
                assertTrue("$tint, $look: ${contrast(edge, glass)} against the glass", contrast(edge, glass) >= 3)
                assertTrue("$tint, $look: ${contrast(edge, paper)} against the paper", contrast(edge, paper) >= 3)
            }
        }
    }

    /** Real glass has the page's own light. Frost keeps its own when Battery Saver makes it opaque, so the bar stays the same one; a clear line stands alone. */
    @Test fun frostAndOpaqueGlassHaveTheLight() {
        for (look in listOf(Look.Day, Look.Night, Look.Coal)) {
            assertEquals(listOf(GlassTier.Frost, GlassTier.Opaque), GlassTier.entries.filter { GlassEdge.hasLight(it, look) })
            assertEquals(false, GlassEdge.hasLight(GlassTier.Opaque, Look(look.isDark, look.isPrivate, isHighContrast = true)))
        }
        assertTrue(FixedChoices.glassBlur > 0)
    }

    /** How much white lies on the glass at this depth under its top edge, in pictures of the iPhone's bar over a white page. */
    @Test fun theLightInsideTheEdgeIsTheIPhones() {
        for ((look, seen) in listOf(
            Look.Day to listOf(0.4 to 0.68, 1.0 to 0.4, 2.0 to 0.2, 3.0 to 0.12, 6.0 to 0.0), Look.Night to listOf(0.4 to 0.32, 1.0 to 0.2, 2.0 to 0.116, 3.0 to 0.062, 6.0 to 0.0),
        )) for ((depth, ink) in seen) assertEquals("$look at $depth", ink, GlassLight.of(look).ink(depth), 0.05)
        // At the capsule's sides, half way down, by night 50 of the 77 steps that it has at the top; by day next to nothing, and a fine shade instead.
        for ((look, side) in listOf(Look.Day to 0.15, Look.Night to 0.65)) {
            assertEquals(1.0, GlassLight.of(look).share(0.0), 1e-6)
            assertEquals(1.0, GlassLight.of(look).share(1.0), 1e-6)
            assertEquals(side, GlassLight.of(look).share(0.5), 0.06)
        }
    }

    /** Glass has its light from the page: over a dark one the iPhone's is a finer line by night, and by day its edge is golden and dark instead of white. */
    @Test fun overADarkPageTheLightIsAnother() {
        val night = GlassLight.of(Look.Night, isOverDark = true)
        // Red, green and blue of the iPhone's first five rows, above its glass of 11, 34, 53: over paper, and over a grey page. Ours stands between them.
        val paper = listOf(listOf(43.0, 53.0, 60.0), listOf(31.0, 39.0, 43.3), listOf(21.0, 27.0, 31.0), listOf(12.7, 16.3, 18.3), listOf(9.7, 13.3, 14.7))
        val page = listOf(listOf(46.7, 49.0, 51.7), listOf(34.7, 35.3, 36.3), listOf(23.7, 24.7, 25.3), listOf(14.3, 13.3, 13.3), listOf(11.0, 11.0, 10.3))
        for (row in paper.indices) for ((at, glass) in listOf(11, 34, 53).withIndex()) {
            val ours = night.ink((row + 0.5) / 3) * ((night.light shr (16 - 8 * at) and 255) - glass)
            val seen = listOf(paper[row][at], page[row][at])
            assertTrue("row $row, colour $at: $ours", ours in seen.min() - 2..seen.max() + 2)
        }
        val day = GlassLight.of(Look.Day, isOverDark = true)
        // Its paper of 250, 240, 222 is 222, 204, 165 at the edge, and half as far from itself two points in.
        for ((depth, seen) in listOf(0.4 to 0xDECCA5, 1.8 to 0xEBDDBF)) for (shift in listOf(16, 8, 0)) {
            val ours = over(day.light.withAlpha(day.ink(depth)), 0xFAF0DE)
            assertEquals("$depth ${ours.toString(16)}", (seen shr shift and 255).toFloat(), (ours shr shift and 255).toFloat(), 8f)
        }
        assertEquals("private has its line", GlassLight.of(Look.Coal), GlassLight.of(Look.Coal, isOverDark = true))
    }

    /** From the capsule's end to its outline, row by row from the top, as measured there on a bar of 48 pt: a softer way into the straight part than a circle's. */
    @Test fun aCapsulesEndIsTheIPhones() {
        val seen = listOf(26.7, 16.3, 13.0, 10.3, 8.7, 7.0, 5.7, 4.7, 3.7, 3.0, 2.3, 1.7, 1.0, 0.7, 0.3, 0.0)
        val end = CapsuleEnd.of(width = 190f, height = 48f)
        for ((row, inset) in seen.withIndex()) assertEquals("row $row", inset, insetAt(end, row * 4 / 3f + 1 / 6f), if (row == 0) 1.5 else 0.6)
        assertTrue("a circle has 21.2 there", insetAt(end, 1 / 6f) > 24)
    }

    /** Where two curves meet, an eye finds a bend that is much sharper than its neighbours. */
    @Test fun aCapsulesOutlineHasNoCorner() {
        for (width in listOf(48f, 52f, 60f, 190f)) {
            val end = CapsuleEnd.of(width, 48f)
            val c = end.curves.map { it / end.radius }
            for (at in 0 until (c.size - 2) / 6) for (step in 0..100) {
                val t = step / 100f
                fun slope(axis: Int): Pair<Float, Float> {
                    val p = List(4) { c[at * 6 + it * 2 + axis] }
                    val u = 1 - t
                    return 3 * (u * u * (p[1] - p[0]) + 2 * u * t * (p[2] - p[1]) + t * t * (p[3] - p[2])) to 6 * (u * (p[2] - 2 * p[1] + p[0]) + t * (p[3] - 2 * p[2] + p[1]))
                }
                val (x, xx) = slope(0)
                val (y, yy) = slope(1)
                val speed = Math.hypot(x.toDouble(), y.toDouble())
                if (speed > 1e-3) assertTrue("$width, curve $at, $step", Math.abs(x * yy - y * xx) / Math.pow(speed, 3.0) < 1.3)
            }
        }
    }

    /** One without a straight part has plain ends, as wide as they can be, and in between nothing jumps. */
    @Test fun aShortCapsulesEndIsACircles() {
        assertEquals(22.4f, CapsuleEnd.of(44.8f, 48f).reach, 1e-3f)
        assertEquals(24f, CapsuleEnd.of(48f, 48f).reach, 1e-3f)
        var last = 22f
        for (width in 44..90) {
            val reach = CapsuleEnd.of(width.toFloat(), 48f).reach
            assertTrue("$width", reach >= last && reach <= width / 2f + 1e-3f && reach - last <= 2.5f)
            last = reach
        }
        assertEquals("it has all of its curve", CapsuleEnd.of(500f, 48f).reach, last, 1e-3f)
    }

    /** Where the outline stands at this height, from the end of the capsule, by walking along its curves. */
    private fun insetAt(end: CapsuleEnd, y: Float): Double {
        val c = end.curves
        for (at in 0 until (c.size - 2) / 6) {
            fun along(axis: Int, t: Float): Float {
                val u = 1 - t
                fun p(n: Int) = c[at * 6 + n * 2 + axis]
                return u * u * u * p(0) + 3 * u * u * t * p(1) + 3 * u * t * t * p(2) + t * t * t * p(3)
            }
            for (step in 0..2000) if (along(1, step / 2000f) >= y) return along(0, step / 2000f).toDouble()
        }
        return 0.0
    }

    @Test fun theCornersAreACapsulesOrTheirOwn() {
        assertEquals(22f, GlassShape.Capsule.corner(width = 200f, height = 44f, density = 1f), 0f)
        assertEquals(10f, GlassShape.Capsule.corner(20f, 44f, 1f), 0f)
        assertEquals(48f, GlassShape.Rounded(24f).corner(400f, 300f, 2f), 0f)
        assertEquals("never past the half", 22f, GlassShape.Rounded(40f).corner(400f, 44f, 1f), 0f)
    }

    /** More colour through the glass, and grey stays grey. */
    @Test fun theBackdropsColoursAreStronger() {
        val matrix = saturation(1.4f)
        fun channel(row: Int, r: Float, g: Float, b: Float) = matrix[row * 5] * r + matrix[row * 5 + 1] * g + matrix[row * 5 + 2] * b
        for (row in 0..2) assertEquals(0.5f, channel(row, 0.5f, 0.5f, 0.5f), 1e-4f)
        assertTrue(channel(0, 0.8f, 0.4f, 0.4f) > 0.8f)
        assertTrue(channel(1, 0.8f, 0.4f, 0.4f) < 0.4f)
        assertEquals(1f, matrix[18], 0f)
    }

    /** The iPhone's shadow radius is the blur's deviation; Android makes that of its own number by 0.57735 r + 0.5. */
    @Test fun aSoftShadowIsAsSoftAsTheIPhones() {
        assertEquals(10f, shadowBlur(10f) * 0.57735f + 0.5f, 1e-4f)
        assertTrue(shadowBlur(0f) > 0)
    }

    private fun over(color: Int, page: Int): Int {
        val ink = (color ushr 24) / 255.0
        fun mix(shift: Int) = Math.round((color shr shift and 255) * ink + (page shr shift and 255) * (1 - ink)).toInt() shl shift
        return mix(16) or mix(8) or mix(0)
    }

    private fun contrast(a: Int, b: Int): Double {
        fun light(color: Int): Double {
            fun part(shift: Int) = (color shr shift and 255) / 255.0
            fun linear(value: Double) = if (value <= 0.04045) value / 12.92 else Math.pow((value + 0.055) / 1.055, 2.4)
            return 0.2126 * linear(part(16)) + 0.7152 * linear(part(8)) + 0.0722 * linear(part(0))
        }
        val (low, high) = listOf(light(a), light(b)).sorted()
        return (high + 0.05) / (low + 0.05)
    }

    private companion object { const val OPAQUE = 0xFF shl 24 }
}
