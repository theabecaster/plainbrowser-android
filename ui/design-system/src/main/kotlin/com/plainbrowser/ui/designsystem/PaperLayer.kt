package com.plainbrowser.ui.designsystem

import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.view.Choreographer
import android.view.SurfaceHolder
import android.view.SurfaceView
import com.plainbrowser.ui.designsystem.PaperTurn.Said
import java.util.concurrent.CountDownLatch

/**
 * One paper figure above the views, once (docs/plan/03, 2.9.5). It gets ready as soon as it is on the screen, shows the figure at rest, and [play] sets it
 * going. It takes no touch.
 *
 * [onEnd] comes once, on the main thread, however it goes: true after the last picture, which stays until the layer is taken out; false when it was refused,
 * lost or stopped, and then the caller plays its fallback. The surface's end frees everything, so a caller only has to take the view out.
 */
class PaperLayer internal constructor(
    context: Context, private val length: Double, private val faults: PaperFaults, onEnd: (Boolean) -> Unit, private val make: (PaperGl) -> PaperFigure,
) : SurfaceView(context), SurfaceHolder.Callback {
    private val main = Handler(context.mainLooper)
    private val stage = PaperStage(onEnd)
    private var worker: Worker? = null

    init {
        setZOrderOnTop(true)
        holder.setFormat(PixelFormat.TRANSLUCENT)
        holder.addCallback(this)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    val isReady: Boolean get() = stage.isReady

    /** False: play without me. A layer that is still getting ready goes on, for the next time, and never joins this one. */
    fun play(): Boolean = stage.play().also { if (it) worker?.play() }

    /** Nothing is drawn any more, and everything is let go. */
    fun stop() {
        worker?.stop(waits = false)
        stage.end(false)
    }

    override fun surfaceCreated(holder: SurfaceHolder) = Unit

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        val worker = worker
        when {
            worker == null && !stage.isOver -> this.worker = Worker(holder, width, height)
            // The figure is made for one size.
            worker != null && (worker.width != width || worker.height != height) -> stop()
        }
    }

    /** Nobody may draw into the surface after this, so it waits for the thread: while that gets ready, for the one step it is at. */
    override fun surfaceDestroyed(holder: SurfaceHolder) {
        worker?.stop(waits = true)
        stage.end(false)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        // One that never had a surface.
        stage.end(false)
    }

    private inner class Worker(holder: SurfaceHolder, val width: Int, val height: Int) {
        private val thread = HandlerThread("paper", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
        private val handler = Handler(thread.looper)
        private val turn = PaperTurn(length, { goOn -> PaperGl(holder.surface, width, height, faults, goOn) }, make) { said ->
            if (said != Said.Ready) thread.quitSafely()
            main.post { if (said == Said.Ready) stage.ready() else stage.end(said == Said.Played) }
        }

        init { handler.post(turn::prepare) }

        fun play() { handler.post(::next) }

        private fun next() {
            Choreographer.getInstance().postVsyncCallback { data ->
                if (turn.frame(data.preferredFrameTimeline.expectedPresentationTimeNanos)) next()
            }
        }

        fun stop(waits: Boolean) {
            turn.halt()
            val gone = CountDownLatch(1)
            // A thread that has ended takes no more work, and has let go before.
            val isTaken = handler.post {
                turn.stop()
                gone.countDown()
            }
            if (waits && isTaken) gone.await()
        }
    }

    companion object {
        /** The splash's fold and dive, or with [folds] false the dive alone, in the size [set] was made for. */
        fun splash(context: Context, set: SplashSet, folds: Boolean, onEnd: (Boolean) -> Unit) =
            PaperLayer(context, PaperSplash.length(folds), PaperFaults(), onEnd) { PaperSplash(it, set, folds) }
    }
}
