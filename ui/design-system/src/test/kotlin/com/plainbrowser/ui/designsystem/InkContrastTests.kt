package com.plainbrowser.ui.designsystem

import com.plainbrowser.ui.designsystem.PaperTexture.Sheet
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The iPhone's `InkContrastTests`: words stay readable on every ground they can stand on (WCAG AA, 4.5:1, and Coal's own, higher floors). */
class InkContrastTests {
    private class Rgb(val r: Double, val g: Double, val b: Double) {
        override fun toString() = "($r, $g, $b)"
    }

    private fun rgb(color: Int) = Rgb((color ushr 16 and 255).toDouble(), (color ushr 8 and 255).toDouble(), (color and 255).toDouble())
    private fun PlainColor.over(ground: Rgb, look: Look): Rgb {
        val top = rgb(this[look])
        val alpha = (this[look] ushr 24) / 255.0
        return Rgb(top.r * alpha + ground.r * (1 - alpha), top.g * alpha + ground.g * (1 - alpha), top.b * alpha + ground.b * (1 - alpha))
    }

    private fun luminance(c: Rgb): Double {
        fun linear(v: Double) = (v / 255).coerceIn(0.0, 1.0).let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * linear(c.r) + 0.7152 * linear(c.g) + 0.0722 * linear(c.b)
    }

    private fun contrast(a: Rgb, b: Rgb): Double {
        val (la, lb) = luminance(a) to luminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    private fun PlainColor.on(ground: Rgb, look: Look) = contrast(over(ground, look), ground)
    private fun atLeast(least: Double, ratio: Double, what: String) = assertTrue("$what: $ratio, not $least", ratio >= least)

    private val high = listOf(false, true)
    private val pages = listOf(Rgb(255.0, 255.0, 255.0), Rgb(0.0, 0.0, 0.0))

    /** The tile's means over 9 by 9 pixels, about a stroke and its counter, with the texture [strength] times as strong. */
    private fun boxMeans(sheet: Sheet, strength: Double): List<Rgb> {
        val side = PaperTexture.side
        val pixels = PaperTexture.pixels(sheet).map(::rgb)
        val mean = Rgb(pixels.sumOf { it.r } / pixels.size, pixels.sumOf { it.g } / pixels.size, pixels.sumOf { it.b } / pixels.size)
        val box = 0 until 9
        return (0 until side step 3).flatMap { y ->
            (0 until side step 3).map { x ->
                var (r, g, b) = Triple(0.0, 0.0, 0.0)
                for (dy in box) for (dx in box) {
                    val p = pixels[(y + dy) % side * side + (x + dx) % side]
                    r += p.r; g += p.g; b += p.b
                }
                Rgb(mean.r + (r / 81 - mean.r) * strength, mean.g + (g / 81 - mean.g) * strength, mean.b + (b / 81 - mean.b) * strength)
            }
        }
    }

    /** With the start screen's glow at full strength on top, and at 2.5 times the texture, so a stronger paper cannot quietly break it. */
    @Test fun `supporting ink on the textured paper`() {
        for ((sheet, look) in listOf(Sheet.Day to Look.Day, Sheet.Night to Look.Night, Sheet.Coal to Look.Coal)) for (strength in listOf(1.0, 2.5)) {
            val glow = if (look.isPrivate) Palette.privateGlow else Palette.startGlow
            val worst = boxMeans(sheet, strength).minOf { Palette.inkSecondary.on(glow.over(it, look), look) }
            atLeast(4.5, worst, "$sheet x$strength")
        }
    }

    @Test fun `the words of a glass card over any page`() {
        for (look in listOf(Look.Day, Look.Night)) for (page in pages) for (tint in listOf(Palette.cardGlassTint, Frost.card)) {
            val glass = tint.over(page, look)
            atLeast(4.5, Palette.textPrimary.on(glass, look), "text, dark ${look.isDark}, $page")
            atLeast(4.5, Palette.accentTextOnGlass.on(glass, look), "accent, dark ${look.isDark}, $page")
        }
    }

    /** By day the usual hint and a row's second line have the iPhone's own colour, and are under 4.5:1. So is the ring's mint end; the other end tells where the field is. */
    @Test fun `the search field on its card`() {
        for (dark in high) for (private in high) for (more in high) {
            val look = Look(isDark = dark || private, isPrivate = private, isHighContrast = more)
            val field = rgb(SearchGround.field[look])
            val cards = listOf(SearchGround.card, SearchGround.cardOverLight).map { rgb(it[look]) }
            atLeast(if (more || look.isDark) 4.5 else 3.3, Palette.placeholderInk.on(field, look), "the hint, $look")
            atLeast(7.0, Palette.textPrimary.on(field, look), "the address, $look")
            for (card in cards) {
                atLeast(7.0, Palette.textPrimary.on(card, look), "a row's title, $look, $card")
                atLeast(if (more || look.isDark) 4.5 else 3.3, Palette.textSecondary.on(card, look), "under a row's title, $look, $card")
            }
            // By day a hair under 3:1, as on the iPhone.
            atLeast(if (more) 4.5 else 2.9, SearchGround.sign.on(field, look), "a quiet sign, $look")
            for (ground in cards + field) atLeast(3.0, contrast(rgb(Palette.focusRim(look).last()), ground), "the ring, $look")
        }
    }

    /** Its usual looks are the iPhone's own colours, and under this. Paper is flat in higher contrast. */
    @Test fun `the word that deletes in higher contrast`() {
        for (dark in high) for (private in high) {
            val look = Look(isDark = dark, isPrivate = private, isHighContrast = true)
            val paper = rgb(Palette.background[look])
            val red = rgb(Palette.destructive[look])
            fun thin(top: Double, under: Double) = top * BorderedButton.GROUND + under * (1 - BorderedButton.GROUND)
            val button = Rgb(thin(red.r, paper.r), thin(red.g, paper.g), thin(red.b, paper.b))
            atLeast(4.5, BorderedButton.destructive.on(button, look), "on its button, $look")
            atLeast(4.5, BorderedButton.destructive.on(paper, look), "on paper, $look")
        }
    }

    @Test fun `the word that deletes is the iPhone's red in every usual look`() {
        for (dark in high) for (private in high) Look(isDark = dark, isPrivate = private).let { assertEquals(Palette.destructive[it], BorderedButton.destructive[it]) }
    }

    @Test fun `supporting ink on private's paper`() {
        val paper = rgb(Palette.privateBackground[Look.Coal])
        for (ground in listOf(paper, Palette.privateGlow.over(paper, Look.Coal))) atLeast(4.5, Palette.inkSecondary.on(ground, Look.Coal), "$ground")
    }

    @Test fun `Coal over any page, in the light and the dark app`() {
        for (dark in listOf(false, true)) for (more in high) for (page in pages) {
            val look = Look(isDark = dark, isHighContrast = more)
            val grounds = mapOf(
                "glass" to Palette.privateGlassLift.over(Palette.privateGlassTint.over(page, look), look),
                "sheet" to Palette.privateSheetTint.over(page, look),
                "band" to Palette.privateBandLift.over(Palette.privateBandGlassTint.over(page, look), look),
            )
            for ((name, ground) in grounds) {
                atLeast(10.0, Palette.privateGlyph.on(ground, look), "a glyph on the $name")
                atLeast(8.0, Palette.privateAccent.on(ground, look), "the mark on the $name")
                atLeast(7.0, Palette.privateInactiveTitle.on(ground, look), "a title on the $name")
                atLeast(4.0, Palette.privateGlyphDimmed.on(ground, look), "a dimmed glyph on the $name")
            }
        }
        atLeast(10.0, Palette.privateSelectionInk.on(rgb(Palette.privateSelection[Look.Night]), Look.Night), "the selected side")
    }

    @Test fun `the accent follows what is private`() {
        assertEquals(255, Palette.accent[Look.Day] and 255)
        val roles = listOf(
            Palette.accent, Palette.accentOnGlass, Palette.accentOnPaper, Palette.pressed, Palette.surface, Palette.paperCard, Palette.onAccent,
            Palette.onAccentOnPaper, Palette.ink, Palette.inkSecondary, Palette.inkDisabled, Palette.placeholderInk, Palette.paperHairline, Palette.sheetGrabber,
            Palette.floatingGrabber, Palette.shareGrabber,
            Palette.tabPlateEdge, Palette.cardEdge, Palette.iconTileEdge, Palette.iconLetterFill, Palette.iconTileForDarkMark, Palette.sheetScrim, Palette.drawerScrim,
        )
        for (more in high) for (role in roles) neutral(role[Look(isDark = true, isPrivate = true, isHighContrast = more)])
        atLeast(10.0, Palette.onAccent.on(rgb(Palette.accent[Look.Coal]), Look.Coal), "words on a filled button")
        val card = rgb(Palette.paperCard[Look.Coal])
        for (ink in listOf(Palette.accentOnPaper, Palette.ink, Palette.inkSecondary)) atLeast(4.5, ink.on(card, Look.Coal), "ink on a card")
    }

    private fun neutral(color: Int) = assertTrue("%08X".format(color), color and 255 == (color ushr 8 and 255) && color and 255 == (color ushr 16 and 255))

    /** By the name, so a new private colour is in it by itself. */
    @Test fun `everything private is black, grey or white`() {
        val roles = PaletteRoles.groups.flatMap { it.second }.filter { it.name.startsWith("private") || it.name.startsWith("coal") }
        assertTrue(roles.size > 25)
        for (role in roles) for (color in role.colors) for (dark in listOf(false, true)) for (more in high) neutral(color[Look(dark, isPrivate = true, more)])
    }

    /** A deeper step cannot be seen on black. */
    @Test fun `what stands on Coal is lifted`() {
        val (ground, raised, lifted) = listOf(Palette.coal, Palette.coalRaised, Palette.coalLifted).map { it[Look.Night] and 255 }
        assertTrue(raised - ground >= 12)
        assertTrue(lifted - raised >= 9)
        assertTrue(Palette.paperCard[Look(isDark = true, isPrivate = true, isHighContrast = true)] and 255 > lifted)
    }

    /** More contrast is never less. */
    @Test fun `higher contrast raises the contrast on paper`() {
        for (look in listOf(Look.Day, Look.Night, Look.Coal)) {
            val stronger = Look(look.isDark, look.isPrivate, isHighContrast = true)
            val ground = rgb(Paper.flat(look))
            for (role in listOf(Palette.inkSecondary, Palette.inkDisabled, Palette.paperHairline, Palette.sheetGrabber, Palette.floatingGrabber)) {
                assertTrue(role.on(ground, stronger) > role.on(ground, look))
            }
        }
    }
}
