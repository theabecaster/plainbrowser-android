package com.plainbrowser.ui.designsystem

import com.plainbrowser.core.browsercore.LayoutPoint
import com.plainbrowser.core.browsercore.SplashLayout
import com.plainbrowser.core.browsercore.SplashTheme
import com.plainbrowser.core.browsercore.StemGeometry
import com.plainbrowser.ui.designsystem.PaperTexture.Sheet
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** A picture as a bitmap and a texture hold it: red, green, blue and alpha in memory, premultiplied, the top row first. */
internal class SplashPixels(val width: Int, val height: Int, val rgba: IntArray)

/** Red, green and blue from 0 to 1. */
internal class Tone(val r: Float, val g: Float, val b: Float) {
    val most: Float get() = max(r, max(g, b))
}

/** The icon's fill and bloom over a window of any shape, from (0, 0) to (1, 1), as the icon lays them out. */
internal class SplashField(private val theme: SplashTheme) {
    fun color(x: Double, y: Double): Tone {
        // Along the line from (0.2, 0) to (0.8, 1).
        val at = (((x - 0.2) * 0.6 + y) / 1.36).coerceIn(0.0, 1.0)
        val near = theme.bloomNear.a * bloom(x - 150.0 / 1024, y - 120.0 / 1024, 640.0 / 1024)
        val far = theme.bloomFar.a * bloom(x - 960.0 / 1024, y - 980.0 / 1024, 660.0 / 1024)
        val (from, to) = theme.field
        fun lit(from: Double, to: Double, first: Double, second: Double): Float {
            val fill = from + (to - from) * at
            val once = fill + (first - fill) * near
            return (once + (second - once) * far).toFloat()
        }
        return Tone(
            lit(from.r, to.r, theme.bloomNear.r, theme.bloomFar.r), lit(from.g, to.g, theme.bloomNear.g, theme.bloomFar.g),
            lit(from.b, to.b, theme.bloomNear.b, theme.bloomFar.b)
        )
    }

    private fun bloom(dx: Double, dy: Double, radius: Double) = max(0.0, 1 - sqrt(dx * dx + dy * dy) / radius)

    /** The colour under a place of the window. */
    fun under(place: LayoutPoint, layout: SplashLayout): Tone = color(place.x / layout.size.width, place.y / layout.size.height)

    /** A small square to stretch over the window. It has no detail: on the largest screen neighbours still differ by less than one step of 8 bits. */
    fun picture(): SplashPixels = SplashPixels(side, side, IntArray(side * side) {
        val tone = color((it % side + 0.5) / side, (it / side + 0.5) / side)
        pixel(tone.r, tone.g, tone.b, 1f)
    })

    companion object {
        const val side = 256
    }
}

/** From 0 to 1, premultiplied. */
internal fun pixel(r: Float, g: Float, b: Float, a: Float): Int {
    fun byte(v: Float) = (v * 255 + 0.5f).toInt().coerceIn(0, 255)
    return byte(r) or (byte(g) shl 8) or (byte(b) shl 16) or (byte(a) shl 24)
}

/**
 * How the light looks on paper of any colour (iOS `SplashImprintLook`). The shade takes the field's weakest channel first, so a shadow keeps the
 * field's hue. The lit edge is the field's own light tone, as strong as the relief needs to stand as deep to the eye as it does on cream.
 */
internal class SplashImprintLook(field: Tone) {
    val shade = shade(field)
    val foot = Tone(shade.r * 0.94f, shade.g * 0.94f, shade.b * 0.94f)
    val sheenGain: Float

    init {
        val wanted = depth(Tone(1f, 246 / 255f, 230 / 255f), Tone(0.80f, 0.92f, 1.05f), Tone(0.75f, 0.88f, 1f), Tone(1f, 1f, 1f), 6.2f)
        val sheen = lit(field)
        var least = 1.2f
        var most = 7f
        repeat(16) {
            val gain = (least + most) / 2
            if (depth(field, shade, foot, sheen, gain) < wanted) least = gain else most = gain
        }
        sheenGain = most
    }

    companion object {
        /** The step of lightness between the relief's strongest walls: what the light takes and gives there. */
        private fun depth(paper: Tone, shade: Tone, foot: Tone, sheen: Tone, gain: Float): Float {
            val bright = min(0.1f * gain, 1f)
            fun kept(shade: Float, foot: Float) = ((1 - 0.3f * shade) * (1 - 0.1f * foot)).coerceIn(0f, 1f)
            val high = Tone(
                paper.r * (1 - bright) + sheen.r * bright, paper.g * (1 - bright) + sheen.g * bright, paper.b * (1 - bright) + sheen.b * bright
            )
            return lightness(high) - lightness(Tone(paper.r * kept(shade.r, foot.r), paper.g * kept(shade.g, foot.g), paper.b * kept(shade.b, foot.b)))
        }

        private fun shade(c: Tone): Tone {
            val base = 1.3f - 0.5f * min(lightness(c) / 95, 1f)
            val most = max(c.most, 0.01f)
            fun part(v: Float) = (base * (1 + 1.1f * (1 - v / most))).coerceIn(0f, 1.35f)
            return Tone(part(c.r), part(c.g), part(c.b))
        }

        /** The light tone of a colour: nearly white on a pale one, its own hue on a dark one. */
        fun lit(c: Tone): Tone {
            val white = 0.6f + 0.35f * min(lightness(c) / 95, 1f)
            val most = max(c.most, 0.01f)
            return Tone(c.r / most * (1 - white) + white, c.g / most * (1 - white) + white, c.b / most * (1 - white) + white)
        }

        /** CIE L*. */
        private fun lightness(c: Tone): Float {
            fun linear(v: Float) = if (v <= 0.04045f) v / 12.92f else ((v + 0.055f) / 1.055f).pow(2.4f)
            val y = 0.2126f * linear(c.r) + 0.7152f * linear(c.g) + 0.0722f * linear(c.b)
            return if (y > 0.008856f) 116 * cbrt(y) - 16 else 903.3f * y
        }
    }
}

/**
 * The mark pressed into the chosen icon's own field: two pictures of the light over it, the shade and the lit edge. The iPhone ships the light as
 * maps for its two densities; Android's lie between, so it is worked out here.
 */
internal object SplashImprint {
    class Pictures(val shade: SplashPixels, val sheen: SplashPixels)

    /** The mark as the splash's first frame has it, its corner lying flat. */
    fun part(sheet: Sheet): ReliefArt.Part {
        val day = sheet == Sheet.Day
        // Night's light shows every step. On a paler field the window lies deeper and the dawn in it stands higher, or its horizon is a scratch.
        val low = if (day) 0.12f else 0.30f
        val unit = SplashLayout.unit
        fun placed(points: List<LayoutPoint>) = points.map(SplashLayout::point)
        val c = StemGeometry.center
        val window = StemGeometry.circle(c, StemGeometry.inner)
        val ring = listOf(StemGeometry.circle(c, StemGeometry.outer), window.reversed())
        return ReliefArt.Part(
            StemGeometry.box.width * unit, StemGeometry.box.height * unit,
            listOf(
                ReliefArt.Stamp.Fill(listOf(placed(window)), low),
                ReliefArt.Stamp.Dome(SplashLayout.point(StemGeometry.sunCenter), StemGeometry.inner * 0.28 * unit, low, if (day) 0.62f else 0.34f),
                ReliefArt.Stamp.Fill(listOf(placed(land(window))), if (day) 0.70f else 0.62f),
                ReliefArt.Stamp.Fill(StemGeometry.paper.map(::placed), 1f),
                // The ring whole, so the crease leaves no line.
                ReliefArt.Stamp.Fill(ring.map(::placed), 1f),
            ),
            ReliefArt.Wall.mark,
        )
    }

    /** The planet where the window shows it. Both are round, so their common part is the points of each within the other, in order around its middle. */
    private fun land(window: List<LayoutPoint>): List<LayoutPoint> {
        val radius = 520.0
        val planet = LayoutPoint(StemGeometry.sunCenter.x, StemGeometry.horizonY + radius)
        val c = StemGeometry.center
        fun within(p: LayoutPoint, middle: LayoutPoint, radius: Double) = hypot(p.x - middle.x, p.y - middle.y) <= radius
        // The planet's upper edge, finer than the window's: it is 2.5 times as large.
        val edge = List(721) { k ->
            val t = -PI + PI * k / 720
            LayoutPoint(planet.x + radius * cos(t), planet.y + radius * sin(t))
        }
        val points = window.filter { within(it, planet, radius) } + edge.filter { within(it, c, StemGeometry.inner) }
        val low = LayoutPoint(c.x, c.y + StemGeometry.inner * 0.6)
        return points.sortedBy { atan2(it.y - low.y, it.x - low.x) }
    }

    /** [tile]: the sheet of paper whose fibres the field shows. */
    fun draw(theme: SplashTheme, layout: SplashLayout, tile: IntArray): Pictures {
        val sheet = sheet(theme)
        val part = part(sheet)
        val scale = layout.scale
        val frame = part.pictureFrame(scale)
        val width = ReliefArt.pixels(frame.width, scale)
        val height = ReliefArt.pixels(frame.height, scale)
        val under = SplashField(theme)
        val look = SplashImprintLook(under.under(layout.center, layout))
        // The field turns slowly: its colour is read every eighth pixel.
        val columns = (width + block - 1) / block
        val fields = Array(columns * ((height + block - 1) / block)) {
            val x = it % columns * block + block / 2
            val y = it / columns * block + block / 2
            under.under(LayoutPoint(layout.markRect.x + frame.x + x / scale, layout.markRect.y + frame.y + y / scale), layout)
        }
        val tones = Array(fields.size) { SplashImprintLook.lit(fields[it]) }
        val shade = IntArray(width * height)
        val sheen = IntArray(width * height)
        ReliefArt.light(part, tile, fibre = if (sheet == Sheet.Day) 0.24f else 0.13f, scale) { i, under, over, foot ->
            val place = i / width / block * columns + i % width / block
            val r = ((1 - under * look.shade.r) * (1 - foot * look.foot.r)).coerceIn(0f, 1f)
            val g = ((1 - under * look.shade.g) * (1 - foot * look.foot.g)).coerceIn(0f, 1f)
            val b = ((1 - under * look.shade.b) * (1 - foot * look.foot.b)).coerceIn(0f, 1f)
            // One opacity for three channels: what a channel keeps beyond the darkest one is added back in the field's own colour.
            val least = min(r, min(g, b))
            val field = fields[place]
            shade[i] = pixel((r - least) * field.r, (g - least) * field.g, (b - least) * field.b, 1 - least)
            val bright = min(over * look.sheenGain, 1f)
            val tone = tones[place]
            sheen[i] = pixel(tone.r * bright, tone.g * bright, tone.b * bright, bright)
        }
        return Pictures(SplashPixels(width, height, shade), SplashPixels(width, height, sheen))
    }

    fun sheet(theme: SplashTheme): Sheet = if (theme.isDark) Sheet.Night else Sheet.Day

    private const val block = 8
}
