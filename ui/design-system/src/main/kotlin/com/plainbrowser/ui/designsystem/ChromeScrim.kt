package com.plainbrowser.ui.designsystem

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Bitmap.createBitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import com.plainbrowser.core.browsercore.LightDark
import java.nio.ByteBuffer
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * A soft glow of paper under a floating control's glass, so its words and glyphs read over any page (`ChromeScrim` in DesignSystem/ChromeScrim.swift;
 * docs/plan/03, TD-039). It is local, never a band: the shape of each piece of glass, softened at its edge, and nothing past it. It sits inside the
 * control, behind its glass, and moves, scales and fades with it, with no work of its own for a frame.
 *
 * Its values are Plain's (`FixedChoices.chromeGlowFeather`, `chromeGlowInset`, `chromeGlowOpacity`); the control that owns it passes them in.
 *
 * @param feather the softening at the glass's edge, in dp
 * @param inset how far inside that edge the glow is drawn, in dp, so the softening stays under the glass's own rim
 */
@SuppressLint("ViewConstructor")
class ChromeScrim(context: Context, feather: Double, inset: Double, private val opacity: LightDark) : View(context) {
    private val density = resources.displayMetrics.density
    private val feather = feather.toFloat() * density
    private val inset = inset.toFloat() * density
    private var color = 0
    /** Where each glow stands, with what is seen of it past its glass. */
    private var glows: List<Pair<Rect, Stretched>> = emptyList()
    private var ownLook = Look.Day

    /** How far the glow reaches past the shapes, in pixels: the view is as much bigger than they are, or its parent does not clip it. */
    val reach = ceil(shadowReach(this.feather) - this.inset).toInt().coerceAtLeast(0)

    /** The pieces of glass to glow under, in this view's pixels. */
    var shapes: List<RectF> = emptyList()
        set(value) {
            if (field == value) return
            // Its own copy: rectangles can be changed in place, and then no change would be seen.
            field = value.map(::RectF)
            shapeUp()
        }

    /** How much wider each glow is at its left and right than its shape, in pixels. As `GlassView.outset`, for each frame. */
    var outset = 0
        set(value) {
            val by = value - field
            if (by == 0) return
            field = value
            for (at in glows.indices) glows[at].first.run {
                left -= by
                right += by
            }
            invalidate()
        }

    /** Private's ground in place of paper. */
    var isPrivate = context.isPrivateLook
        set(value) {
            if (field == value) return
            field = value
            color()
        }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        followLook {
            ownLook = it
            color()
        }
    }

    private fun color() {
        val look = if (isPrivate) ownLook.inPrivate else ownLook
        val ground = (if (isPrivate) Palette.privateBackground else Palette.background)[look]
        color = ground.withAlpha(if (look.isDark) opacity.dark else opacity.light)
        shapeUp()
    }

    private fun shapeUp() {
        glows = shapes.mapNotNull { area ->
            if (area.width() <= inset * 2 || area.height() <= inset * 2) return@mapNotNull null
            val place = Rect(area.left.roundToInt() - reach, area.top.roundToInt() - reach, area.right.roundToInt() + reach, area.bottom.roundToInt() + reach)
            val glow = Glow.of(place.width() - reach * 2, place.height() - reach * 2, feather, inset, reach, color)
            place.left -= outset
            place.right += outset
            place to glow
        }
        invalidate()
    }

    /** The glow under a piece of glass as big as [piece], for another thread to make while the window is made. */
    fun ahead(piece: RectF): Runnable = Glow.ahead(piece.width().roundToInt(), piece.height().roundToInt(), feather, inset, reach, color)

    override fun hasOverlappingRendering() = false
    override fun onDraw(canvas: Canvas) {
        for (at in glows.indices) glows[at].run { second.draw(canvas, first.left, first.top, first.right, first.bottom, null) }
    }
}

/**
 * The glow of one capsule, drawn once in memory for its height and its colour and then stretched. Blurred by the graphics chip it took a cold start's first frame
 * six shaders.
 */
private object Glow {
    /** @property width of the glass, at most what its two ends and a column take */
    private data class Key(val width: Int, val height: Int, val feather: Float, val inset: Float, val reach: Int, val color: Int)
    private const val KEPT = 16
    private val drawings = Drawings<Key, Stretched>(KEPT)

    fun of(width: Int, height: Int, feather: Float, inset: Float, reach: Int, color: Int): Stretched =
        key(width, height, feather, inset, reach, color).let { drawings.of(it) { make(it) } }

    fun ahead(width: Int, height: Int, feather: Float, inset: Float, reach: Int, color: Int): Runnable =
        key(width, height, feather, inset, reach, color).let { drawings.ahead(it) { make(it) } }

    private fun key(width: Int, height: Int, feather: Float, inset: Float, reach: Int, color: Int): Key {
        // Past the round end and the blur's own reach each column is like the next.
        val end = ceil(height / 2f + shadowReach(feather)).toInt()
        return Key(minOf(width, end * 2 + 1), height, feather, inset, reach, color)
    }

    private fun make(key: Key) = Stretched(draw(key), key.reach + key.width / 2, key.reach + key.height / 2)

    /** Android's own blur in memory (`BlurMaskFilter`) is a rougher one: 5 of 255 beside the graphics chip's. */
    private fun draw(key: Key): Bitmap {
        val wide = key.width + key.reach * 2
        val high = key.height + key.reach * 2
        val form = createBitmap(wide, high, Bitmap.Config.ALPHA_8)
        val from = key.reach + key.inset
        val corner = minOf(key.width, key.height) / 2f - key.inset
        Canvas(form).drawRoundRect(from, from, wide - from, high - from, corner, corner, Paint(Paint.ANTI_ALIAS_FLAG))
        val inks = ByteArray(form.rowBytes * high)
        form.copyPixelsToBuffer(ByteBuffer.wrap(inks))
        val soft = GaussianBlur.ofSymmetric(inks, form.rowBytes, wide, high, key.feather)
        val alpha = key.color ushr 24
        val ground = key.color and 0xFFFFFF
        return createBitmap(IntArray(wide * high) { ground or ((alpha * soft[it]).roundToInt() shl 24) }, wide, high, Bitmap.Config.ARGB_8888)
    }
}
