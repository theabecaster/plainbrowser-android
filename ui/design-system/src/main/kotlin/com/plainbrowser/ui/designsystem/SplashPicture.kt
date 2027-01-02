package com.plainbrowser.ui.designsystem

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import com.plainbrowser.core.browsercore.LayoutRect
import com.plainbrowser.core.browsercore.SplashCues
import com.plainbrowser.core.browsercore.SplashFold
import com.plainbrowser.core.browsercore.SplashGeometry
import com.plainbrowser.core.browsercore.SplashLayout
import com.plainbrowser.core.browsercore.SplashRise
import com.plainbrowser.core.browsercore.smooth
import kotlin.math.floor

/**
 * The splash on a view's canvas: its first frame, which is the layer's to the pixel, and all of it where the layer cannot play. Then the corner fades into its
 * fold, and the opening has no depth (iOS: `LaunchSplashView`, whose iris is as plain).
 */
internal class SplashPicture(private val set: SplashSet, private val rises: Boolean) {
    private val layout = set.layout
    private val scale = layout.scale.toFloat()
    private val folds = set.fold != null
    private val pieces = PaperPieces(rises, folds)
    val length = pieces.length
    private val leaves = SplashRise.sheenLeaves(set.theme)
    val all = RectF(0f, 0f, (layout.size.width * scale).toFloat(), (layout.size.height * scale).toFloat())
    /** Its edge lies under the ring and under the fold: past the crease the ring's paper is folded away, and the field shows. */
    private val hole = Path().apply {
        for ((i, q) in SplashGeometry.fieldHole.withIndex()) {
            val at = SplashLayout.point(q)
            val x = px(at.x + layout.markRect.x)
            val y = px(at.y + layout.markRect.y)
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }
    private val grain = Paint().apply {
        shader = BitmapShader(set.grain, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).apply {
            setLocalMatrix(Matrix().apply { setTranslate(px(layout.markRect.x), px(layout.markRect.y)) })
        }
    }
    private val stretched = Paint(Paint.FILTER_BITMAP_FLAG)
    private val paint = Paint()
    private val place = RectF()

    private fun px(dp: Double) = (dp * scale).toFloat()

    /** [t]: seconds from its first movement, below 0 for the still picture. */
    fun draw(canvas: Canvas, t: Double) {
        val d = t - pieces.dive
        if (d >= PaperDive.duration) return
        // The pictures soften as they grow, so the last of it fades.
        val left = strength(d)
        val zoom = PaperDive.zoom(d, layout.zoomEnd)
        val saved = if (left < 1) canvas.saveLayerAlpha(all, byte(left)) else canvas.save()
        canvas.scale(zoom.toFloat(), zoom.toFloat(), px(layout.pivot.x), px(layout.pivot.y))
        ground(canvas, isOpen = d >= 0)
        if (rises && t < SplashRise.duration) rise(canvas, t) else {
            show(canvas, set.view, layout.viewRect, PaperDive.dawn(d.coerceAtLeast(0.0)), zoom > 1)
            mark(canvas, if (folds) smooth((t - pieces.fold) / SplashFold.duration) else 1.0, zoom > 1)
        }
        canvas.restoreToCount(saved)
    }

    private fun ground(canvas: Canvas, isOpen: Boolean) {
        val saved = canvas.save()
        if (isOpen) canvas.clipOutPath(hole)
        canvas.drawBitmap(set.field, null, all, stretched)
        canvas.drawRect(all, grain)
        canvas.restoreToCount(saved)
    }

    private fun rise(canvas: Canvas, t: Double) {
        val imprint = checkNotNull(set.imprint)
        val size = SplashRise.scale(t)
        canvas.scale(size.toFloat(), size.toFloat(), px(layout.center.x), px(layout.center.y))
        val grown = size != 1.0
        show(canvas, set.view, layout.viewRect, SplashRise.dawn(t), grown)
        flat(canvas, SplashRise.ring(t), grown)
        val frame = set.imprintFrame.onTheMark()
        val relief = SplashRise.relief(t)
        show(canvas, imprint.shade, frame, relief, grown)
        show(canvas, imprint.sheen, frame, relief * (1 - leaves * SplashRise.ring(t)), grown)
        show(canvas, imprint.shade, frame, SplashRise.pull(t), grown)
        show(canvas, imprint.sheen, frame, SplashRise.pull(t), grown)
    }

    /** [folded]: how much of the folded mark is there, over the one whose corner lies flat. */
    private fun mark(canvas: Canvas, folded: Double, isGrown: Boolean) {
        if (folded < 1) flat(canvas, 1.0, isGrown)
        show(canvas, set.mark, layout.tileRect, folded, isGrown)
    }

    /** As one picture: each by itself, the edge that its two parts share would show as a line. */
    private fun flat(canvas: Canvas, strength: Double, isGrown: Boolean) {
        val fold = checkNotNull(set.fold)
        if (strength <= 0) return
        val saved = if (strength < 1) canvas.saveLayerAlpha(all, byte(strength)) else canvas.save()
        show(canvas, fold.base, layout.tileRect, 1.0, isGrown)
        show(canvas, fold.front, SplashLayout.capFrame(layout.scale).onTheMark(), 1.0, isGrown)
        canvas.restoreToCount(saved)
    }

    private fun LayoutRect.onTheMark() = copy(x = x + layout.markRect.x, y = y + layout.markRect.y)
    private fun byte(share: Double) = (share * 255 + 0.5).toInt().coerceIn(0, 255)

    /** In its own size each of its pixels is one of the screen's. */
    private fun show(canvas: Canvas, picture: Bitmap, frame: LayoutRect, strength: Double, isGrown: Boolean) {
        if (strength <= 0) return
        paint.alpha = byte(strength)
        paint.isFilterBitmap = isGrown
        val x = pixel(frame.x * scale)
        val y = pixel(frame.y * scale)
        place.set(x, y, x + picture.width, y + picture.height)
        canvas.drawBitmap(picture, null, place, paint)
    }
}

/** The nearest pixel, left of the window too: there a cut towards zero is the next one to the right. */
internal fun pixel(at: Double) = floor(at + 0.5).toFloat()

/** How strong the plain views' picture is [d] seconds into the dive: it fades in the last 15% of the camera's way. */
internal fun strength(d: Double): Double {
    val way = PaperDive.duration - SplashCues.DIVE_MOVES
    return (1 - (d - SplashCues.DIVE_MOVES - way * 0.85) / (way * 0.15)).coerceIn(0.0, 1.0)
}
