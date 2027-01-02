package com.plainbrowser.ui.designsystem

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.view.AttachedSurfaceControl
import android.view.Choreographer
import android.view.Surface
import android.view.SurfaceControl
import android.view.View
import com.plainbrowser.ui.designsystem.PaperTurn.Said

/**
 * One paper figure above the views of its window, once (docs/plan/03, 2.9.5). It gets ready as soon as it has its place on the screen, [show] brings the
 * figure at rest, and [play] sets it going. It takes no touch.
 *
 * It has a surface of its own under the window's, not a `SurfaceView`: that one's end has to wait for whoever draws, and a driver may take its time. Here the
 * main thread only takes the surface off the screen, and the paper thread lets go of what it draws with when it comes back.
 *
 * [onReady]: the picture at rest is there. [onEnd] comes once, however it goes: true after the last picture, which stays until the layer is taken out; false
 * when it was refused, lost or stopped, and then the caller plays its fallback. [onLetGo]: nobody draws any more, so what the figure is made of may be freed;
 * after a driver that never comes back it never comes. All on the main thread. A caller only has to take the view out.
 */
@SuppressLint("ViewConstructor") // Never from a layout file.
class PaperLayer internal constructor(
    context: Context, private val length: Double, private val faults: PaperFaults, onReady: () -> Unit = {}, onEnd: (Boolean) -> Unit,
    private val onLetGo: () -> Unit = {}, private val make: (PaperGl) -> PaperFigure,
) : View(context) {
    private val main = Handler(context.mainLooper)
    private val stage = PaperStage(onReady, onEnd)
    private var worker: Worker? = null
    private var place: Place? = null
    private var isLetGo = false

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    val isReady: Boolean get() = stage.isReady

    /** At once, for the main thread may be held right after: what lies under it has the same picture, and goes with the next frame of the window. */
    fun show() { place?.now { setVisibility(it, true) } }

    /** It goes in the frame in which something else takes its place. Nothing is drawn any more. */
    fun giveWay() {
        place?.onDraw { reparent(it, null) }
        end()
    }

    /** How strong it is from the next frame on. */
    fun fade(strength: Float) { place?.onDraw { setAlpha(it, strength) } }

    /**
     * Anything but [PaperAnswer.Plays]: play without me. A layer that is still getting ready goes on, for the next time, and never joins this one.
     * [at]: when the motion begins, in nanoseconds of `System.nanoTime`, so that others can keep time with it; null for at once.
     */
    fun play(at: Long? = null): PaperAnswer = stage.play().also { if (it == PaperAnswer.Plays) worker?.play(at) }

    /** Nothing is drawn any more, and everything is let go. Nobody waits for the paper thread. */
    fun stop() {
        place?.now { reparent(it, null) }
        end()
    }

    private fun end() {
        val worker = worker
        // One that never had a surface.
        if (worker == null) letGo() else worker.stop()
        place?.letGo()
        place = null
        stage.end(false)
    }

    private fun letGo() {
        if (isLetGo) return
        isLetGo = true
        onLetGo()
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        // The figure is made for one size.
        if (worker != null) return stop()
        if (stage.isOver || width <= 0 || height <= 0) return
        val at = IntArray(2).also(::getLocationInSurface)
        val place = rootSurfaceControl?.let { Place.make(it, faults, width, height, at[0], at[1]) } ?: return stop()
        this.place = place
        worker = Worker(place, width, height)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        stop()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility != VISIBLE && worker != null) stop()
    }

    /** The surface's place on the screen. The main thread has it, and the paper thread what it draws into; whoever lets go last frees both. */
    private class Place private constructor(private val root: AttachedSurfaceControl, private val control: SurfaceControl) {
        val surface = Surface(control)
        private val shared = SharedByTwo {
            surface.release()
            control.release()
        }

        fun letGo() = shared.letGo()

        fun now(change: SurfaceControl.Transaction.(SurfaceControl) -> Unit) = SurfaceControl.Transaction().use {
            it.change(control)
            it.apply()
        }

        fun onDraw(change: SurfaceControl.Transaction.(SurfaceControl) -> Unit) {
            val _ = root.applyTransactionOnDraw(SurfaceControl.Transaction().apply { change(control) })
        }

        companion object {
            /** Null: the window is not on the screen, or the system has no surface left. */
            fun make(root: AttachedSurfaceControl, faults: PaperFaults, width: Int, height: Int, x: Int, y: Int): Place? {
                val control = try {
                    faults.check("place", true)
                    SurfaceControl.Builder().setName("Plain paper").setBufferSize(width, height).setFormat(PixelFormat.RGBA_8888).setHidden(true).build()
                } catch (_: PaperError) {
                    return null
                } catch (_: Surface.OutOfResourcesException) {
                    return null
                }
                // Over every view of the window, and under whatever lies over the window.
                root.buildReparentTransaction(control)?.use { it.setLayer(control, 1).setPosition(control, x.toFloat(), y.toFloat()).apply() } ?: return null.also { control.release() }
                return Place(root, control)
            }
        }
    }

    /** Whoever asks a `HandlerThread` for its looper waits until it runs. This one takes what it is given before that, and nobody waits. */
    private class PaperThread : HandlerThread("paper", Process.THREAD_PRIORITY_DISPLAY) {
        private val early = mutableListOf<() -> Unit>()
        private var handler: Handler? = null

        @Synchronized fun post(act: () -> Unit) {
            val _ = handler?.post(act) ?: early.add(act)
        }

        @Synchronized override fun onLooperPrepared() {
            handler = Handler(looper).also { early.forEach { act -> it.post(act) } }
            early.clear()
        }
    }

    private inner class Worker(place: Place, width: Int, height: Int) {
        private val thread = PaperThread()
        private val turn = PaperTurn(length, { goOn -> PaperGl(place.surface, width, height, faults, goOn) }, make) { said ->
            if (said != Said.Ready) {
                place.letGo()
                thread.quitSafely()
            }
            main.post {
                if (said == Said.Ready) return@post stage.ready()
                stage.end(said == Said.Played)
                letGo()
            }
        }

        init {
            thread.post(turn::prepare)
            thread.start()
        }

        fun play(at: Long?) {
            thread.post {
                turn.startsAt = at
                next()
            }
        }

        private fun next() {
            Choreographer.getInstance().postVsyncCallback { data ->
                if (turn.frame(data.preferredFrameTimeline.expectedPresentationTimeNanos)) next()
            }
        }

        fun stop() {
            turn.halt()
            thread.post(turn::stop)
        }
    }

    companion object {
        /** The splash in the size [set] was made for, and folding if [set] has the pictures. [rises] needs those of the fold and of the imprint. */
        internal fun splash(context: Context, set: SplashSet, rises: Boolean, faults: PaperFaults, onEnd: (Boolean) -> Unit, onLetGo: () -> Unit): PaperLayer {
            val folds = set.fold != null
            return PaperLayer(context, PaperPieces(rises, folds).length, faults, onEnd = onEnd, onLetGo = onLetGo) { PaperSplash(it, set, rises, folds) }
        }
    }
}
