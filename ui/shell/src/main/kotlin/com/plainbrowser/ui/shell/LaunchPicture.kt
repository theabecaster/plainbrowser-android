package com.plainbrowser.ui.shell

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.View
import com.plainbrowser.ui.designsystem.Motion
import com.plainbrowser.ui.designsystem.SpringDriver
import com.plainbrowser.ui.designsystem.ViewStage

/** The picture of a page over [view], which stays under it as it is: no view of its own, so it takes no touch and no reader hears of it. */
internal class LaunchPicture(private val view: View) {
    private val strength = SpringDriver(Motion.quick)
    private var shown: Page? = null

    fun show(picture: Bitmap, fades: Boolean) {
        val page = Page(picture)
        shown = page
        view.foreground = page
        strength.jump(if (fades) 0.0 else 1.0)
        page.alpha = if (fades) 0 else OPAQUE
        if (fades) turnTo(page, 1.0) {}
    }

    /** The bitmap, a few megabytes, goes with it. */
    fun hide() {
        val page = shown ?: return
        shown = null
        turnTo(page, 0.0) { if (view.foreground === page) view.foreground = null }
    }

    private fun turnTo(page: Page, to: Double, then: () -> Unit) =
        strength.animate(to, ViewStage(view), completion = then) { page.alpha = (it.coerceIn(0.0, 1.0) * OPAQUE).toInt() }

    /** As wide as its place, from the top. A page is cut at the bottom, never stretched. */
    private class Page(private val picture: Bitmap) : Drawable() {
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val place = RectF()

        override fun draw(canvas: Canvas) {
            val height = picture.height * bounds.width().toFloat() / picture.width
            place.set(bounds.left.toFloat(), bounds.top.toFloat(), bounds.right.toFloat(), bounds.top + height)
            canvas.save()
            canvas.clipRect(bounds)
            canvas.drawBitmap(picture, null, place, paint)
            canvas.restore()
        }

        override fun getAlpha() = paint.alpha

        override fun setAlpha(alpha: Int) {
            if (paint.alpha == alpha) return
            paint.alpha = alpha
            invalidateSelf()
        }

        override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter }

        @Deprecated("Android asks no more", ReplaceWith("PixelFormat.TRANSLUCENT", "android.graphics.PixelFormat")) override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    private companion object { const val OPAQUE = 255 }
}
