package com.plainbrowser.spike.engine

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.Choreographer
import android.view.SurfaceHolder
import android.view.SurfaceView

/**
 * A few pixels in the corner that change with every frame of the display, on a surface and a thread of their own, so a busy app does
 * not stop them. The screen then never rests: when the eye has no new frame, it has missed one, and does not take that for quiet.
 */
@SuppressLint("ViewConstructor")
class Pulse(context: Context) : SurfaceView(context), SurfaceHolder.Callback {
    private val thread = HandlerThread("pulse")
    @Volatile private var isOn = false
    private val beats = LongArray(BEATS)
    @Volatile private var count = 0

    /** When the first of its pictures were handed over, on the uptime clock: whether a low rate on the screen began here or after it. */
    fun beats(): List<Long> = beats.take(count)

    init {
        setZOrderOnTop(true)
        holder.addCallback(this)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        isOn = true
        thread.start()
        Handler(thread.looper).post { beat(0) }
    }

    private fun beat(number: Int) {
        if (!isOn) return
        try {
            // Not a hardware canvas: Android draws that one later, on a thread of its own, and crashed when the surface was gone by then.
            holder.lockCanvas()?.let {
                it.drawColor(if (number % 2 == 0) Color.DKGRAY else Color.LTGRAY)
                holder.unlockCanvasAndPost(it)
                if (count < BEATS) { beats[count] = SystemClock.uptimeMillis(); count++ }
            }
        } catch (_: IllegalStateException) {
            return                          // the surface went between the question and the drawing
        }
        Choreographer.getInstance().postFrameCallback { beat(number + 1) }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        isOn = false
        thread.quitSafely()
        thread.join()                       // the surface lives until this returns, and a drawing is short
    }

    companion object {
        const val SIZE = 12
        private const val BEATS = 250       // two seconds at 120 Hz, and a line that the log takes whole
    }
}
