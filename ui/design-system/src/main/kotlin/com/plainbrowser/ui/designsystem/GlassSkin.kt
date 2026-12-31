package com.plainbrowser.ui.designsystem

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Frost, drawn once and stretched: its fill with a soft shadow, and the light at its edge ([GlassLight]). The ends stand as they are, one column between them
 * is drawn as wide as the glass is. So a capsule that changes its width draws nothing anew, and all of a bar share the drawings.
 */
internal class GlassSkin private constructor(private val key: Key, density: Float) {
    /** @property endX from the glass's side to its straight part, in pixels, and [endY] from its top */
    private data class Key(val shape: GlassShape, val fill: Int, val look: Look, val isOverDark: Boolean, val density: Float, val endX: Int, val endY: Int, val height: Int)

    private val margin = ceil(MARGIN * density).toInt()
    private val wide = key.endX * 2 + 1
    private val high = if (key.shape is GlassShape.Capsule) key.height else key.endY * 2 + 1
    private val body = bitmap()
    private val rim = bitmap()

    private fun bitmap() = Bitmap.createBitmap(wide + margin * 2, high + margin * 2, Bitmap.Config.ARGB_8888)

    init {
        val area = RectF(margin.toFloat(), margin.toFloat(), (margin + wide).toFloat(), (margin + high).toFloat())
        val form = Path().apply { add(key.shape, area, 0f, density) }
        val light = GlassLight.of(key.look, key.isOverDark)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        Canvas(body).run {
            paint.color = light.around.withAlpha(light.shadow)
            paint.maskFilter = BlurMaskFilter(light.shadowSoft * density, BlurMaskFilter.Blur.NORMAL)
            save()
            translate(0f, light.shadowDown * density)
            drawPath(form, paint)
            restore()
            paint.maskFilter = null
            // Nothing of it under the glass, which lets a little through.
            paint.xfermode = OUT
            paint.color = BLACK
            drawPath(form, paint)
            paint.xfermode = ADD
            paint.color = key.fill
            drawPath(form, paint)
        }
        Canvas(rim).run {
            val ring = Path()
            // Each ring takes the place of what the wider ones left there.
            paint.xfermode = SOURCE
            var depth = 0
            while (depth <= GlassLight.DEPTH * density) {
                ring.rewind()
                ring.add(key.shape, area, depth.toFloat(), density)
                paint.color = light.light.withAlpha(light.ink((depth + 0.5) / density))
                drawPath(ring, paint)
                depth++
            }
            ring.rewind()
            ring.add(key.shape, area, depth.toFloat(), density)
            paint.color = 0
            drawPath(ring, paint)
            val parts = List(STOPS) { it / (STOPS - 1.0) }
            fun down(color: (Double) -> Int) = LinearGradient(
                0f, area.top, 0f, area.bottom, IntArray(STOPS) { color(parts[it]) }, FloatArray(STOPS) { parts[it].toFloat() }, Shader.TileMode.CLAMP,
            )
            paint.xfermode = INSIDE
            paint.color = BLACK
            paint.shader = down { 0.withAlpha(light.share(it)) }
            drawRect(0f, 0f, rim.width.toFloat(), rim.height.toFloat(), paint)
            paint.xfermode = null
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = maxOf(1f, (light.line * density).roundToInt().toFloat())
            paint.shader = down { light.shade.withAlpha(light.shadeInk(it)) }
            ring.rewind()
            ring.add(key.shape, area, paint.strokeWidth / 2, density)
            drawPath(ring, paint)
        }
    }

    // One column and, in a shape with corners, one row between the ends.
    private val bodyDrawn = Stretched(body, margin + key.endX, margin + key.endY)
    private val rimDrawn = Stretched(rim, margin + key.endX, margin + key.endY)
    private val ink = Paint()

    /** @param edge how much of the light at the edge shows */
    fun draw(canvas: Canvas, area: RectF, edge: Float) {
        val left = area.left.roundToInt() - margin
        val top = area.top.roundToInt() - margin
        val right = area.right.roundToInt() + margin
        val bottom = area.bottom.roundToInt() + margin
        ink.alpha = 255
        bodyDrawn.draw(canvas, left, top, right, bottom, ink)
        ink.alpha = (edge * 255).roundToInt()
        if (ink.alpha > 0) rimDrawn.draw(canvas, left, top, right, bottom, ink)
    }

    companion object {
        private const val BLACK = 0xFF shl 24
        /** Room for the widest shadow. */
        const val MARGIN = 10f
        private const val STOPS = 13
        private const val KEPT = 16
        private val OUT = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
        private val ADD = PorterDuffXfermode(PorterDuff.Mode.ADD)
        private val SOURCE = PorterDuffXfermode(PorterDuff.Mode.SRC)
        private val INSIDE = PorterDuffXfermode(PorterDuff.Mode.DST_IN)

        private val skins = Drawings<Key, GlassSkin>(KEPT)

        /** Null for glass too small to be stretched. */
        fun of(shape: GlassShape, fill: Int, look: Look, isOverDark: Boolean, area: RectF, density: Float): GlassSkin? =
            key(shape, fill, look, isOverDark, area, density)?.let { key -> skins.of(key) { GlassSkin(key, density) } }

        /** The same for another thread to make. */
        fun ahead(shape: GlassShape, fill: Int, look: Look, isOverDark: Boolean, area: RectF, density: Float): Runnable? =
            key(shape, fill, look, isOverDark, area, density)?.let { key -> skins.ahead(key) { GlassSkin(key, density) } }

        private fun key(shape: GlassShape, fill: Int, look: Look, isOverDark: Boolean, area: RectF, density: Float): Key? {
            val width = area.width().roundToInt()
            val height = area.height().roundToInt()
            // Private glass has one look over any page.
            val hasDarkLook = isOverDark && !look.isPrivate
            val key = if (shape is GlassShape.Rounded) {
                val corner = ceil(maxOf(shape.corner(area.width(), area.height(), density), GlassLight.DEPTH.toFloat() * density)).toInt()
                Key(shape, fill, look, hasDarkLook, density, corner, corner, 0)
            } else {
                val end = minOf(ceil(CapsuleEnd.of(width.toFloat(), height.toFloat()).reach).toInt(), (width - 1) / 2)
                Key(shape, fill, look, hasDarkLook, density, end, height / 2, height)
            }
            return key.takeIf { width >= it.endX * 2 + 1 && height >= 2 && (shape !is GlassShape.Rounded || height >= it.endY * 2 + 1) }
        }
    }
}
