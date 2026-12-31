package com.plainbrowser.ui.designsystem

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.glassDrawingWait
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.time.Duration

/**
 * A picture whose ends stand as they are, while the one column between them is drawn as wide as it is needed, and one row as high. The graphics chip only copies
 * it: each other kind of drawing costs a first frame milliseconds for a shader of its own (docs/decisions.md, "The phone's bar").
 *
 * @param endX from the picture's side to that column, in pixels, and [endY] from its top to that row
 */
internal class Stretched(private val picture: Bitmap, private val endX: Int, private val endY: Int) {
    private val from = Rect()
    private val to = Rect()

    init { picture.prepareToDraw() }

    fun draw(canvas: Canvas, left: Int, top: Int, right: Int, bottom: Int, ink: Paint?) {
        if (bottom - top == picture.height) return row(canvas, 0, picture.height, left, top, right, bottom, ink)
        row(canvas, 0, endY, left, top, right, top + endY, ink)
        row(canvas, endY, endY + 1, left, top + endY, right, bottom - endY, ink)
        row(canvas, endY + 1, picture.height, left, bottom - endY, right, bottom, ink)
    }

    private fun row(canvas: Canvas, fromTop: Int, fromBottom: Int, left: Int, top: Int, right: Int, bottom: Int, ink: Paint?) {
        if (right - left == picture.width) return part(canvas, 0, fromTop, picture.width, fromBottom, left, top, right, bottom, ink)
        part(canvas, 0, fromTop, endX, fromBottom, left, top, left + endX, bottom, ink)
        part(canvas, endX, fromTop, endX + 1, fromBottom, left + endX, top, right - endX, bottom, ink)
        part(canvas, endX + 1, fromTop, picture.width, fromBottom, right - endX, top, right, bottom, ink)
    }

    private fun part(canvas: Canvas, a: Int, b: Int, c: Int, d: Int, left: Int, top: Int, right: Int, bottom: Int, ink: Paint?) {
        if (left >= right || top >= bottom) return
        from.set(a, b, c, d)
        to.set(left, top, right, bottom)
        canvas.drawBitmap(picture, from, to, ink)
    }
}

/**
 * The drawings that all of a bar share, by what they show; the one used longest ago goes first. Main thread, but for the work that [ahead] gives out.
 */
internal class Drawings<K, V>(private val kept: Int, private val wait: Duration = FixedChoices.glassDrawingWait) {
    private val drawings = object : LinkedHashMap<K, FutureTask<V>>(kept, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<K, FutureTask<V>>) = size > kept
    }

    /** Makes it now, unless another thread has made it or is at it: that one is waited for, but not for long. */
    fun of(key: K, make: () -> V): V {
        val task = task(key, make)
        task.run()
        return try {
            task.get(wait.inWholeMilliseconds, TimeUnit.MILLISECONDS)
        } catch (failure: Exception) {
            // Somebody interrupted this thread, which is theirs to deal with: it only does not wait.
            if (failure is InterruptedException) Thread.currentThread().interrupt()
            else if (failure !is TimeoutException && failure !is ExecutionException) throw failure
            // The other thread is stuck, or failed.
            make().also { drawn -> drawings[key] = FutureTask { drawn }.apply { run() } }
        }
    }

    /** The making of a drawing that will be wanted soon, for another thread. Nothing is lost when it comes too late, or never. */
    fun ahead(key: K, make: () -> V): Runnable = task(key, make)

    private fun task(key: K, make: () -> V) = drawings.getOrPut(key) {
        FutureTask(Callable {
            GlassForTests.makes?.invoke()
            make()
        })
    }
}
