package com.plainbrowser.ui.designsystem

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Shader
import com.plainbrowser.core.browsercore.LayoutPoint
import com.plainbrowser.core.browsercore.LayoutRect
import com.plainbrowser.core.browsercore.SplashGeometry
import com.plainbrowser.core.browsercore.SplashLayout
import com.plainbrowser.core.browsercore.SplashTheme
import com.plainbrowser.core.browsercore.SrgbColor
import com.plainbrowser.core.browsercore.StemGeometry
import com.plainbrowser.core.browsercore.SunArt
import kotlin.math.max

/**
 * The launch splash's pictures of the chosen icon's world, from the icon's own shapes and colours (iOS `SplashArt`, `SplashFoldArt`). They depend only
 * on the theme and the density. Drawn on a canvas in memory, never on the main thread.
 */
internal object SplashArt {
    /** What the fold throws on the ring's paper: alone, as it comes in while the corner lands. */
    fun shadow(theme: SplashTheme, scale: Double): Bitmap {
        val flap = path(listOf(StemGeometry.flap))
        return picture(SplashLayout.tileFrame(scale), scale) { canvas, k ->
            // Tight at the hinge, softer under the lift.
            canvas.drawPath(flap, shadow(theme.flapShade.copy(a = 0.28), deviation = 12.0, k), across = 3f, down = 10f)
            canvas.drawPath(flap, shadow(theme.flapShade.copy(a = 0.36), deviation = 2.5, k), across = 1f, down = 3f)
            canvas.keep(path(StemGeometry.paper))
        }
    }

    /** The mark without its fold, up to where its paper can bend: the rest is [front]. */
    fun base(theme: SplashTheme, scale: Double): Bitmap =
        ring(theme, scale, StemGeometry.paper.map { StemGeometry.cut(it, keepsOutside = false, SplashGeometry.bendsFrom) })

    /** The ring, the stem and the fold, with their shadow on the field. The window is a real hole. [shadow]: the fold's. */
    fun mark(theme: SplashTheme, scale: Double, shadow: Bitmap): Bitmap {
        val mark = ring(theme, scale, StemGeometry.paper)
        val canvas = Canvas(mark)
        canvas.drawBitmap(shadow, 0f, 0f, null)
        canvas.toUnits(SplashLayout.tileFrame(scale), scale)
        canvas.drawPath(path(listOf(StemGeometry.flap)), curl(theme))
        return mark
    }

    /** [lit]: the outlines whose paper is drawn, on the whole mark's shadow. */
    private fun ring(theme: SplashTheme, scale: Double, lit: List<List<LayoutPoint>>) = picture(SplashLayout.tileFrame(scale), scale) { canvas, k ->
        // Soft and low, so the paper sits on the field as it does in the icon.
        val cast = path(StemGeometry.paper).apply { addPath(path(listOf(StemGeometry.flap))) }
        canvas.drawPath(cast, shadow(SrgbColor(0x000000, 0.24), deviation = 16.0, k), down = 10f)
        canvas.drawPath(cast, Paint(Paint.ANTI_ALIAS_FLAG).apply { setColor(theme.paper[1].packed()) })
        // None in the window: the dawn is far behind the ring.
        canvas.drawPath(path(listOf(StemGeometry.circle(StemGeometry.center, StemGeometry.inner))), mode(PorterDuff.Mode.DST_OUT))
        paper(theme).forEach { canvas.drawPath(path(lit), it) }
    }

    /** The rest of the ring's paper, from where it can bend, lying flat. */
    fun front(theme: SplashTheme, scale: Double): Bitmap = picture(SplashLayout.capFrame(scale), scale) { canvas, k ->
        // A pixel into the ring, which never lifts: two edges that each cover a part of a pixel would leave a faint seam.
        val from = max(SplashGeometry.bendsFrom - 1 / k, StemGeometry.inner)
        val corner = StemGeometry.cut(StemGeometry.circle(StemGeometry.center, StemGeometry.outer), keepsOutside = true, from)
        paper(theme).forEach { canvas.drawPath(path(listOf(corner)), it) }
    }

    /** The dawn in the window, a little past its edge, so that it lies under the ring. */
    fun view(theme: SplashTheme, scale: Double): Bitmap = picture(SplashLayout.viewFrame(scale), scale) { canvas, _ ->
        val c = StemGeometry.center
        val sun = StemGeometry.sunCenter
        val top = c.y - StemGeometry.inner - 10
        val bottom = c.y + StemGeometry.inner + 10
        canvas.drawPaint(linear(theme.sky, listOf(0.0, 0.6, 1.0), LayoutPoint(c.x, top), LayoutPoint(c.x, sun.y)))

        val haze = SunArt.hazeStops(theme.sun, theme.glow)
        val low = Matrix().apply {
            setScale((StemGeometry.sunRadius * SunArt.hazeHalfWidth).toFloat(), (StemGeometry.sunRadius * SunArt.hazeHalfHeight).toFloat())
            postTranslate(sun.x.toFloat(), sun.y.toFloat())
        }
        canvas.drawPaint(radial(haze.map { it.color }, haze.map { it.at }, LayoutPoint(0.0, 0.0), 1.0).apply { shader.setLocalMatrix(low) })
        val disc = SunArt.sunStops(theme.sun, theme.glow)
        canvas.drawPaint(radial(disc.map { it.color }, disc.map { it.at }, sun, StemGeometry.sunRadius * SunArt.reach))

        // The planet's thin atmosphere: a soft line just outside its edge, whose inner part the planet covers.
        val radius = 520.0
        val planet = LayoutPoint(sun.x, sun.y + radius)
        val rim = listOf(0.9, 0.45, 0.0).map { theme.rim.copy(a = it) }
        canvas.drawPaint(radial(rim, listOf(-7.0, 5.0, 17.0).map { (radius + it) / (radius + 17) }, planet, radius + 17))
        // As points: the canvas draws a circle of this size a quarter of a pixel beside its edge, which is the horizon under the sun.
        canvas.drawPath(path(listOf(StemGeometry.circle(planet, radius))), radial(theme.planet, listOf(0.0, 1.0), sun, bottom - sun.y + 40))

        // The ring's shade on the top of the view.
        val shade = SrgbColor(0x0A0830)
        canvas.drawPaint(linear(listOf(shade.copy(a = 0.45), shade.copy(a = 0.0)), listOf(0.0, 1.0), LayoutPoint(c.x, top), LayoutPoint(c.x, top + 60)))
        canvas.keep(path(listOf(SplashLayout.viewOutline)))
    }

    /** The paper's fill: the body, its light at the top left and its warmth at the lower right, across the whole mark, so ring and corner are one sheet. */
    private fun paper(theme: SplashTheme): List<Paint> {
        val box = StemGeometry.box
        val white = SrgbColor(0xFFFFFF)
        return listOf(
            linear(theme.paper, listOf(0.0, 0.5, 1.0), LayoutPoint(box.minX, box.minY), LayoutPoint(box.minX + box.width * 0.35, box.maxY)),
            radial(listOf(white.copy(a = theme.highlight), white.copy(a = 0.0)), listOf(0.0, 1.0), LayoutPoint(box.minX + 60, box.minY + 40), StemGeometry.outer * 1.2),
            radial(listOf(theme.paperWarm.copy(a = 0.38), theme.paperWarm.copy(a = 0.0)), listOf(0.0, 1.0), LayoutPoint(box.maxX, box.maxY), StemGeometry.outer * 1.6),
        )
    }

    /** From the crease to the free edge, which lies over the ring. */
    private fun curl(theme: SplashTheme): Paint {
        val reach = StemGeometry.creaseDistance - StemGeometry.outer
        val from = StemGeometry.creasePoint
        return linear(theme.curl, SplashTheme.curlStops, from, LayoutPoint(from.x + StemGeometry.normal.x * reach, from.y + StemGeometry.normal.y * reach))
    }

    // --- The canvas, in units of the icon's ---

    /** [draw] gets how many pixels one unit has. */
    private fun picture(frame: LayoutRect, scale: Double, draw: (Canvas, Double) -> Unit): Bitmap {
        val bitmap = Bitmap.createBitmap(ReliefArt.pixels(frame.width, scale), ReliefArt.pixels(frame.height, scale), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.toUnits(frame, scale)
        draw(canvas, scale * SplashLayout.unit)
        return bitmap
    }

    private fun Canvas.toUnits(frame: LayoutRect, scale: Double) {
        val k = (scale * SplashLayout.unit).toFloat()
        translate((-frame.x * scale).toFloat(), (-frame.y * scale).toFloat())
        scale(k, k)
        translate(-StemGeometry.box.minX.toFloat(), -StemGeometry.box.minY.toFloat())
    }

    private fun Canvas.drawPath(path: Path, paint: Paint, across: Float = 0f, down: Float) {
        translate(across, down)
        drawPath(path, paint)
        translate(-across, -down)
    }

    /** Leaves of the picture what lies within [path]. */
    private fun Canvas.keep(path: Path) = drawPath(Path(path).apply { toggleInverseFillType() }, mode(PorterDuff.Mode.DST_OUT))

    private fun mode(mode: PorterDuff.Mode) = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(mode) }

    /** [deviation] in units. A mask filter's radius is not the blur's deviation (`shadowBlur`), and the canvas does scale it. */
    private fun shadow(color: SrgbColor, deviation: Double, k: Double) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        setColor(color.packed())
        maskFilter = BlurMaskFilter((shadowBlur((deviation * k).toFloat()) / k).toFloat(), BlurMaskFilter.Blur.NORMAL)
    }

    private fun path(outlines: List<List<LayoutPoint>>) = Path().apply {
        for (outline in outlines) {
            outline.forEachIndexed { i, p -> if (i == 0) moveTo(p.x.toFloat(), p.y.toFloat()) else lineTo(p.x.toFloat(), p.y.toFloat()) }
            close()
        }
    }

    private fun linear(colors: List<SrgbColor>, stops: List<Double>, from: LayoutPoint, to: LayoutPoint) = shaded(
        LinearGradient(from.x.toFloat(), from.y.toFloat(), to.x.toFloat(), to.y.toFloat(), packed(colors), floats(stops), Shader.TileMode.CLAMP)
    )

    private fun radial(colors: List<SrgbColor>, stops: List<Double>, center: LayoutPoint, radius: Double) = shaded(
        RadialGradient(center.x.toFloat(), center.y.toFloat(), radius.toFloat(), packed(colors), floats(stops), Shader.TileMode.CLAMP)
    )

    private fun shaded(shader: Shader) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.shader = shader }
    private fun floats(values: List<Double>) = FloatArray(values.size) { values[it].toFloat() }
    private fun packed(colors: List<SrgbColor>) = LongArray(colors.size) { colors[it].packed() }
    private fun SrgbColor.packed() = Color.pack(r.toFloat(), g.toFloat(), b.toFloat(), a.toFloat())
}
