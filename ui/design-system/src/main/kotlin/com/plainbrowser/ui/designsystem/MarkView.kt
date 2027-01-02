package com.plainbrowser.ui.designsystem

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.RenderNode
import android.graphics.Shader
import android.view.View
import com.plainbrowser.core.browsercore.AppIconChoice
import com.plainbrowser.core.browsercore.LayoutPoint
import com.plainbrowser.core.browsercore.SplashTheme
import com.plainbrowser.core.browsercore.StemGeometry
import com.plainbrowser.core.browsercore.SunArt
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Plain's Stem mark on a page (iOS `MarkView`), by day and by night the same; in the private look its window shows Coal and a closed eye. It is drawn once
 * for its size, into a layer of the graphics chip. Its shadow falls outside the view: no group around it may clip.
 */
class MarkView(context: Context) : View(context) {
    private val look = Look.of(context)
    private val density = resources.displayMetrics.density
    private val layer = RenderNode("mark").apply { val _ = setUseCompositingLayer(true, null) }
    private var art: MarkArt? = null

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        art = if (width > 0 && height > 0) MarkArt(width, height, density, look) else null
        layer.discardDisplayList()
    }

    override fun onDraw(canvas: Canvas) {
        val art = art ?: return
        if (!canvas.isHardwareAccelerated) return art.draw(canvas)
        // Android may drop it while the window is not seen.
        if (!layer.hasDisplayList()) {
            val reach = ceil(MarkArt.SHADOW_DOWN * density + shadowReach(MarkArt.SHADOW_RADIUS * density)).toInt()
            val _ = layer.setPosition(-reach, -reach, width + reach, height + reach)
            val record = layer.beginRecording()
            try {
                record.translate(reach.toFloat(), reach.toFloat())
                art.draw(record)
            } finally { layer.endRecording() }
        }
        canvas.drawRenderNode(layer)
    }
}

/** The mark's shapes in a box of [width] and [height] pixels, from the icon's own units: 600 wide, 620 high, the ring's centre at 300, 300. */
private class MarkArt(width: Int, height: Int, private val density: Float, private val look: Look) {
    private val unit = min(width / StemGeometry.box.width, height / StemGeometry.box.height).toFloat()
    private val left = (width - StemGeometry.box.width.toFloat() * unit) / 2
    private val top = (height - StemGeometry.box.height.toFloat() * unit) / 2
    private val middleX = left + OUTER * unit
    private val middleY = top + OUTER * unit
    private val inner = INNER * unit
    private val skyTop = middleY - inner

    private val disc = Path().apply { addCircle(middleX, middleY, inner, Path.Direction.CW) }
    private val flap = outline(StemGeometry.flap.map { icon(it) })
    /** Filled non-zero: the ring without the corner past the crease, the window the other way round, and the stem, which only touches the window. */
    private val paper = outline(StemGeometry.cut(StemGeometry.circle(StemGeometry.center, StemGeometry.outer), keepsOutside = false).map { icon(it) }).apply {
        addCircle(middleX, middleY, inner, Path.Direction.CCW)
        val foot = FOOT * unit
        val stem = RectF(left, middleY, left + BAND * unit, top + StemGeometry.box.height.toFloat() * unit)
        addRoundRect(stem, floatArrayOf(0f, 0f, 0f, 0f, foot, foot, foot, foot), Path.Direction.CW)
    }

    private val window: List<Pair<Path, Paint>> = if (look.isPrivate) eye() else dawn()
    /** What goes on past the window: the air, and the planet over it. */
    private val beyond: List<Pair<Path, Paint>> = if (look.isPrivate) emptyList() else hills()
    private val sheet = filled().apply {
        color = Palette.Mark.paper[look]
        setSoftShadow(SHADOW_RADIUS * density, SHADOW_DOWN * density, Palette.Mark.shadow[look].withAlpha(SHADOW_INK))
    }
    /** The fold's shadow alone: a soft one under the lift and a tight one at the edge. */
    private val shades = listOf(shade(3f, 10f, 12f, 0.28), shade(1f, 3f, 2.5f, 0.36))
    private val fold = filled().apply {
        val from = icon(StemGeometry.creasePoint)
        // The free edge lies as far inside the crease as the ring's edge did outside.
        val deep = ((StemGeometry.outer - StemGeometry.creaseDistance) * unit).toFloat()
        val to = LayoutPoint(from.x - StemGeometry.normal.x * deep, from.y - StemGeometry.normal.y * deep)
        shader = linear(from, to, Palette.Mark.fold, SplashTheme.curlStops)
    }

    fun draw(canvas: Canvas) {
        for ((path, paint) in window) canvas.drawPath(path, paint)
        canvas.within(disc) { for ((path, paint) in beyond) drawPath(path, paint) }
        canvas.drawPath(paper, sheet)
        // None in the window: the dawn is far behind the ring.
        canvas.within(paper) { for (shade in shades) drawPath(flap, shade) }
        canvas.drawPath(flap, fold)
    }

    private inline fun Canvas.within(shape: Path, draw: Canvas.() -> Unit) {
        val saved = save()
        val _ = clipPath(shape)
        draw()
        restoreToCount(saved)
    }

    // --- The window ---

    private val horizon get() = skyTop + inner * 1.3f

    private fun dawn(): List<Pair<Path, Paint>> {
        val sun = inner * 0.28f
        // Dawn's in every icon: the page shows Plain's own mark.
        val theme = SplashTheme.of(AppIconChoice.Dawn)
        val sky = down(Palette.Mark.sky, listOf(0.0, 0.5, 0.82))
        val haze = radial(SunArt.hazeStops(theme.sun, theme.glow)).apply {
            shader.setLocalMatrix(Matrix().apply {
                setScale((sun * SunArt.hazeHalfWidth).toFloat(), (sun * SunArt.hazeHalfHeight).toFloat())
                postTranslate(middleX, horizon)
            })
        }
        val light = radial(SunArt.sunStops(theme.sun, theme.glow)).apply {
            shader.setLocalMatrix(Matrix().apply {
                setScale((sun * SunArt.reach).toFloat(), (sun * SunArt.reach).toFloat())
                postTranslate(middleX, horizon - sun * 0.25f)
            })
        }
        return listOf(disc to sky, disc to haze, disc to light)
    }

    private fun hills(): List<Pair<Path, Paint>> {
        // As points: the canvas draws a circle of this size a part of a pixel beside its edge, which is the horizon.
        val radius = inner * 3
        fun hill(more: Float) = outline(StemGeometry.circle(LayoutPoint(middleX.toDouble(), (horizon + radius).toDouble()), (radius + more).toDouble()))
        val air = filled().apply { color = Palette.Mark.atmosphere[look] }
        return listOf(hill(max(density, inner * 0.03f)) to air, hill(0f) to down(Palette.Mark.planet, listOf(0.0, 1.0)))
    }

    /** As the private sign has it: the lid and three lashes. */
    private fun eye(): List<Pair<Path, Paint>> {
        val across = inner * 0.64f
        val sag = inner * 0.22f
        val radius = (across * across + sag * sag) / (2 * sag)
        val center = skyTop + inner * 1.06f - radius
        val spread = asin(across / radius)
        val line = inner * 0.115f
        val lid = Path().apply {
            val degrees = (spread * 180 / PI).toFloat()
            addArc(RectF(middleX - radius, center - radius, middleX + radius, center + radius), 90 - degrees, 2 * degrees)
        }
        val lashes = Path().apply {
            for (share in listOf(-0.62f, 0f, 0.62f)) {
                val at = spread * share
                val lean = at * 1.1f
                val long = inner * 0.17f + line / 2
                moveTo(middleX + radius * sin(at), center + radius * cos(at))
                rLineTo(sin(lean) * long, cos(lean) * long)
            }
        }
        fun stroke(wide: Float) = filled().apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = wide
            color = Palette.coalInk[look]
        }
        return listOf(disc to down(listOf(Palette.coalUnderside[0], Palette.coalDeep), listOf(0.0, 1.0)), lid to stroke(line), lashes to stroke(line * 0.72f))
    }

    // --- Paths and paints ---

    private fun icon(at: LayoutPoint) = LayoutPoint(left + (at.x - StemGeometry.box.minX) * unit, top + (at.y - StemGeometry.box.minY) * unit)

    private fun outline(points: List<LayoutPoint>) = Path().apply {
        points.forEachIndexed { i, p -> if (i == 0) moveTo(p.x.toFloat(), p.y.toFloat()) else lineTo(p.x.toFloat(), p.y.toFloat()) }
        close()
    }

    private fun filled() = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun shade(across: Float, down: Float, deviation: Float, ink: Double) = filled().apply {
        color = 0
        setShadowLayer(shadowBlur(deviation * unit), across * unit, down * unit, Palette.Mark.foldShade[look].withAlpha(ink))
    }

    /** From the window's top to its foot. */
    private fun down(colors: List<PlainColor>, stops: List<Double>) = filled().apply {
        shader = linear(LayoutPoint(0.0, skyTop.toDouble()), LayoutPoint(0.0, (skyTop + 2 * inner).toDouble()), colors, stops)
    }

    private fun linear(from: LayoutPoint, to: LayoutPoint, colors: List<PlainColor>, stops: List<Double>) = LinearGradient(
        from.x.toFloat(), from.y.toFloat(), to.x.toFloat(), to.y.toFloat(), IntArray(colors.size) { colors[it][look] }, FloatArray(stops.size) { stops[it].toFloat() }, Shader.TileMode.CLAMP,
    )

    /** One wide around nothing: its matrix places it. */
    private fun radial(stops: List<SunArt.Stop>) = filled().apply {
        val colors = LongArray(stops.size) { at -> stops[at].color.let { Color.pack(it.r.toFloat(), it.g.toFloat(), it.b.toFloat(), it.a.toFloat()) } }
        shader = RadialGradient(0f, 0f, 1f, colors, FloatArray(stops.size) { stops[it].at.toFloat() }, Shader.TileMode.CLAMP)
    }

    companion object {
        /** The ring, its window, its band and the corners of the stem's foot, in units: the page's, which are not the icon's. */
        const val OUTER = 300f
        const val INNER = 210f
        const val BAND = 90f
        const val FOOT = 10f
        /** The shadow on the page, in dp. */
        const val SHADOW_RADIUS = 6f
        const val SHADOW_DOWN = 3f
        const val SHADOW_INK = 0.2
    }
}
