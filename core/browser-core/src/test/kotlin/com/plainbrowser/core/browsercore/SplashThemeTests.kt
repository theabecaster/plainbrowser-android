package com.plainbrowser.core.browsercore

import java.util.Locale
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Each icon's colours, held against the pinned iPhone's numbers, and its sun, held against the stops in the icon's own art. */
class SplashThemeTests {
    private fun List<SrgbColor>.lists() = map { it.list() }
    private fun SrgbColor.list() = listOf(r, g, b, a)
    private fun numbers(value: Any?): Any = if (value is List<*>) value.map(::numbers) else value.toString().toDouble()

    @Test fun everyIconHasTheIPhonesColors() {
        val rows = heldContractFile("splash.json").list("themes")
        assertEquals(rows.map { it["icon"] }, AppIconChoice.entries.map { it.name })
        for ((row, icon) in rows.zip(AppIconChoice.entries)) {
            val theme = SplashTheme.of(icon)
            val ours = mapOf(
                "field" to theme.field.lists(), "bloom_near" to theme.bloomNear.list(), "bloom_far" to theme.bloomFar.list(),
                "paper" to theme.paper.lists(), "paper_warm" to theme.paperWarm.list(), "flap_shade" to theme.flapShade.list(),
                "highlight" to theme.highlight, "curl" to theme.curl.lists(), "sky" to theme.sky.lists(), "planet" to theme.planet.lists(),
                "rim" to theme.rim.list(), "sun" to theme.sun.lists(), "glow" to theme.glow,
            )
            for ((name, value) in ours) assertEquals(numbers(row.getValue(name)), value, "$icon $name")
            assertEquals(row.on("ink_ring"), theme.hasInkRing, "$icon")
            assertEquals(row.on("light_status_bar"), theme.statusBarIsLight, "$icon")
            assertEquals(row.on("night_grain"), theme.isDark, "$icon")
            assertEquals(ours.size + 4, row.size, "$icon: a colour that is not compared")
        }
    }

    /** Middle grey by WCAG's formula: the icons alone do not tell its curve from a straight line. */
    @Test fun lightIsMeasuredAsTheEyeSeesIt() = assertEquals(0.2159, SrgbColor(0x808080).luminance, 0.0001)

    private fun words(stops: List<SunArt.Stop>) = stops.map { (at, color) ->
        fun byte(value: Double) = rounded(value * 255).toInt()
        String.format(Locale.ROOT, "%.4f #%02X%02X%02X %.3f", at, byte(color.r), byte(color.g), byte(color.b), color.a)
    }

    /** `Brand/AppIcon.icon/Assets/view.svg` at the pin, gradients `sun` and `glow`. */
    @Test fun theSunIsTheIconsSun() {
        val dawn = SplashTheme.of(AppIconChoice.Dawn)
        val sun = listOf(
            "0.0000 #FFD2BB 1.000", "0.1458 #FFC7AD 1.000", "0.2500 #FFAD8E 1.000", "0.3250 #FF9474 1.000", "0.3750 #FF856A 1.000",
            "0.4042 #FF7660 1.000", "0.4125 #FF6F5A 1.000", "0.4167 #FF6453 0.900", "0.4292 #FF6E5D 0.390", "0.4583 #FF8674 0.230",
            "0.5417 #FFCBB8 0.125", "0.6667 #FFCBB8 0.055", "0.8125 #FFCBB8 0.017", "1.0000 #FFCBB8 0.000",
        )
        val haze = listOf(
            "0.0000 #FFE5D2 1.000", "0.1500 #FFE5D2 0.800", "0.3500 #FFE5D2 0.450", "0.6000 #FFE5D2 0.170", "0.8200 #FFE5D2 0.050",
            "1.0000 #FFE5D2 0.000",
        )
        assertEquals(sun, words(SunArt.sunStops(dawn.sun, dawn.glow)))
        assertEquals(haze, words(SunArt.hazeStops(dawn.sun, dawn.glow)))
        // The gradients' own sizes there: 139.2, and 340.2 by 200.1.
        assertEquals(139.2, StemGeometry.sunRadius * SunArt.reach, 1e-9)
        assertEquals(340.17, StemGeometry.sunRadius * SunArt.hazeHalfWidth, 1e-9)
        assertEquals(200.1, StemGeometry.sunRadius * SunArt.hazeHalfHeight, 1e-9)
    }

    /** Night's pale moon: its corona and haze are weaker, its disc and its edge are not. */
    @Test fun theGlowDimsTheCoronaAndTheHazeOnly() {
        val dawn = SplashTheme.of(AppIconChoice.Dawn)
        val full = SunArt.sunStops(dawn.sun, 1.0)
        val dim = SunArt.sunStops(dawn.sun, 0.5)
        for ((a, b) in full.zip(dim)) assertEquals(if (a.at <= 1 / SunArt.reach) a.color.a else a.color.a / 2, b.color.a, 1e-12, "${a.at}")
        assertEquals(0.5, SunArt.hazeStops(dawn.sun, 0.5).first().color.a)
    }
}
