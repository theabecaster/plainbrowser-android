package com.plainbrowser.core.browsercore

import kotlin.math.pow

/** The app's icons. Dawn is the one it is installed with. */
enum class AppIconChoice { Dawn, Night, Coral, Paper }

/** An sRGB colour, each part from 0 to 1, not premultiplied. */
data class SrgbColor(val r: Double, val g: Double, val b: Double, val a: Double = 1.0) {
    constructor(hex: Int, alpha: Double = 1.0) : this((hex shr 16 and 0xFF) / 255.0, (hex shr 8 and 0xFF) / 255.0, (hex and 0xFF) / 255.0, alpha)

    /** WCAG relative luminance. */
    val luminance: Double get() {
        fun linear(c: Double) = if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        return 0.2126 * linear(r) + 0.7152 * linear(g) + 0.0722 * linear(b)
    }

    internal fun mixed(other: SrgbColor, t: Double) =
        SrgbColor(r + (other.r - r) * t, g + (other.g - g) * t, b + (other.b - b) * t, a + (other.a - a) * t)
}

/** One icon's world (iOS `SplashTheme`). The same by day and by night, as the icon is on the Home Screen, so the splash is the icon that was tapped. */
data class SplashTheme(
    /** From (0.2, 0) to (0.8, 1) of the window. */
    val field: List<SrgbColor>,
    /** Over the field, top left and bottom right. */
    val bloomNear: SrgbColor,
    val bloomFar: SrgbColor,
    /** The ring: top left, middle, lower right, then the warm light at its lower right. */
    val paper: List<SrgbColor>,
    val paperWarm: SrgbColor,
    /** What the fold throws on the ring. */
    val flapShade: SrgbColor,
    /** The strength of the paper's light at the top left. */
    val highlight: Double,
    /** The fold, from the crease to its free edge, at [curlStops]. */
    val curl: List<SrgbColor>,
    /** From the top to the horizon. */
    val sky: List<SrgbColor>,
    val planet: List<SrgbColor>,
    val rim: SrgbColor,
    /** Core, body and rim. */
    val sun: List<SrgbColor>,
    val glow: Double,
) {
    /** An ink ring needs a light edge on a dark ground. */
    val hasInkRing: Boolean get() = paper[1].luminance < 0.2
    val statusBarIsLight: Boolean get() = this.field[0].luminance < 0.35
    /** Its grain is that of the night paper. */
    val isDark: Boolean get() = (this.field[0].luminance + this.field[1].luminance) / 2 < 0.1

    companion object {
        val curlStops = listOf(0.0, 0.18, 0.6, 1.0)

        fun of(icon: AppIconChoice) = when (icon) {
            AppIconChoice.Dawn -> dawn
            AppIconChoice.Night -> night
            AppIconChoice.Coral -> coral
            AppIconChoice.Paper -> paper
        }

        private val dawn = SplashTheme(
            field = listOf(SrgbColor(0.20, 0.86, 0.78), SrgbColor(0.16, 0.45, 1.0)),
            bloomNear = SrgbColor(0xB8FFE0, 0.9), bloomFar = SrgbColor(0x6B4BFF, 0.85),
            paper = listOf(SrgbColor(0xFFFDF8), SrgbColor(0xFFF6E6), SrgbColor(0xFFE6D2)), paperWarm = SrgbColor(0xFFC9B0),
            flapShade = SrgbColor(0x7A2E22), highlight = 0.9,
            curl = listOf(SrgbColor(0xFFB096), SrgbColor(0xFF9174), SrgbColor(0xFF6E5E), SrgbColor(0xEC4A57)),
            sky = listOf(SrgbColor(0x3A2FCF), SrgbColor(0x3F86FF), SrgbColor(0xFFC08E)),
            planet = listOf(SrgbColor(0x1B2A8F), SrgbColor(0x121552)), rim = SrgbColor(0x9CFFE8),
            sun = listOf(SrgbColor(0xFFF8E8), SrgbColor(0xFF9A78), SrgbColor(0xFF5A4C)), glow = 1.0,
        )

        private val night = dawn.copy(
            field = listOf(SrgbColor(0.04, 0.12, 0.25), SrgbColor(0.10, 0.06, 0.31)),
            bloomNear = SrgbColor(0x1FB5A0, 0.45), bloomFar = SrgbColor(0x5B3BFF, 0.7),
            paper = listOf(SrgbColor(0xFFF8EE), SrgbColor(0xF7EAD8), SrgbColor(0xEED8C2)), paperWarm = SrgbColor(0xE8B9A4),
            flapShade = SrgbColor(0x2A0E10),
            sky = listOf(SrgbColor(0x0B0A3A), SrgbColor(0x26248A), SrgbColor(0x7A6BE8)),
            planet = listOf(SrgbColor(0x141F70), SrgbColor(0x0B0D3A)), rim = SrgbColor(0x7CFFE0),
            sun = listOf(SrgbColor(0xFFFFFF), SrgbColor(0xF1EEFF), SrgbColor(0xB9B0FF)), glow = 0.55,
        )

        private val coral = dawn.copy(
            field = listOf(SrgbColor(1.0, 0.62, 0.50), SrgbColor(0.93, 0.29, 0.34)),
            bloomNear = SrgbColor(0xFFE2C8, 0.85), bloomFar = SrgbColor(0x6B4BFF, 0.5),
            curl = listOf(SrgbColor(0xA9C8FF), SrgbColor(0x6FA0FF), SrgbColor(0x2973FF), SrgbColor(0x1F4FD8)),
        )

        private val paper = dawn.copy(
            field = listOf(SrgbColor(1.0, 0.97, 0.92), SrgbColor(0.95, 0.88, 0.78)),
            bloomNear = SrgbColor(0xFFFFFF, 0.8), bloomFar = SrgbColor(0xFFC9B0, 0.55),
            paper = listOf(SrgbColor(0x33496E), SrgbColor(0x1E3050), SrgbColor(0x14223D)), paperWarm = SrgbColor(0x4A3C7A),
            flapShade = SrgbColor(0x000000), highlight = 0.25,
        )
    }
}
