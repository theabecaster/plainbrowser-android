package com.plainbrowser.ui.designsystem

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.View
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/**
 * What lies behind a menu or a page's question as it opens, a page included, as one small blurred picture in the card's glass. A page that moves on under the open card does not move
 * in it. It is in memory only, for this one opening. Main thread only, but for the work.
 *
 * @param come gets the glass over all of the host, and how many of the host's pixels one of its own is, across and down; not after [drop]
 */
internal class MenuBehind(private val come: (Bitmap, Float, Float) -> Unit) {
    /** The worker looks at it too: what nobody waits for any more is not blurred. */
    @Volatile private var asked: Any? = null
    private var wide = 0
    private var high = 0

    /** Before the frame in which the card comes: the copy is made of the last one that [host]'s window showed. A window that has none leaves the glass opaque. */
    fun take(host: View, look: Look, lit: Double) {
        drop()
        if (!host.isAttachedToWindow || host.width == 0 || host.height == 0) return
        val root = host.rootView
        val at = IntArray(2).also(host::getLocationInWindow)
        val part = Rect(at[0], at[1], at[0] + host.width, at[1] + host.height)
        if (!Rect(0, 0, root.width, root.height).contains(part)) return
        val scale = host.resources.displayMetrics.density * MenuBlur.COPIED
        val width = (part.width() / scale).roundToInt().coerceAtLeast(1)
        val height = (part.height() / scale).roundToInt().coerceAtLeast(1)
        val asking = Any().also { asked = it }
        wide = host.width
        high = host.height
        val copy = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { GlassForTests.pictures?.invoke(it) }
        try {
            PixelCopy.request(PixelCopy.Request.Builder.ofWindow(host).setSourceRect(part).setDestinationBitmap(copy).build(), GlassForTests.copies ?: work) { result ->
                if (result.status != PixelCopy.SUCCESS || asked !== asking) return@request copy.recycle()
                val pixels = IntArray(width * height).also { copy.getPixels(it, 0, width, 0, 0, width, height) }
                copy.recycle()
                val glass = MenuBlur.glass(pixels, width, height, look, lit)
                if (asked !== asking) return@request
                val picture = Bitmap.createBitmap(glass, MenuBlur.small(width), MenuBlur.small(height), Bitmap.Config.ARGB_8888).also { GlassForTests.pictures?.invoke(it) }
                // Not the view's own line: one that has left its window would keep the picture until it is back.
                main.post { if (asked === asking) come(picture, part.width() * MenuBlur.MEAN / width.toFloat(), part.height() * MenuBlur.MEAN / height.toFloat()) else picture.recycle() }
            }
        } catch (_: RuntimeException) {
            // Android throws where the window has no surface, as it goes off the screen.
            drop()
            copy.recycle()
        }
    }

    /** The picture that was asked for last is of a host of this size. */
    fun isOf(width: Int, height: Int) = width == wide && height == high

    /** One that is still on its way does not come any more. */
    fun drop() { asked = null }

    private companion object {
        val work: Executor by lazy { Executors.newSingleThreadExecutor { Thread(it, "menu glass").apply { isDaemon = true } } }
    }
}

/**
 * Runs [then] once the next frame of this view's window is on its way to the screen: a copy of the window has that frame, and nothing from before it. Where no chip
 * draws the window Android tells of no frame, and [then] runs with the next turn. Main thread.
 *
 * @return nobody waits any more
 */
internal fun View.afterNextFrame(then: () -> Unit): () -> Unit {
    var isWanted = true
    val comes = Runnable {
        if (!isWanted) return@Runnable
        isWanted = false
        then()
    }
    if (isAttachedToWindow && isHardwareAccelerated) {
        viewTreeObserver.registerFrameCommitCallback(comes)
        invalidate()
    } else main.post(comes)
    return { isWanted = false }
}

private val main = Handler(Looper.getMainLooper())
