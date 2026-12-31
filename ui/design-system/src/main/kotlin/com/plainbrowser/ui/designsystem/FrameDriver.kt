package com.plainbrowser.ui.designsystem

import android.view.Choreographer
import kotlin.time.Duration

/** Gets the value of a frame. An interface of our own: Kotlin's function type would make an object of every number. */
fun interface OnFrame {
    fun show(value: Double)
}

/** Where frames come from. The app has one, [DisplayClock]; a test has its own. Times are in nanoseconds, on the clock of `System.nanoTime`. */
interface FrameClock {
    fun now(): Long
    /** Calls [frame] once, at the next frame, with the time of that frame. */
    fun request(frame: Choreographer.FrameCallback)
    /** At the first frame after [wait]. The display is not woken for those before it. */
    fun requestAfter(wait: Long, frame: Choreographer.FrameCallback) = request(frame)
    fun cancel(frame: Choreographer.FrameCallback)
}

/** The display's own beat, for Views and Compose alike. Main thread only. */
object DisplayClock : FrameClock {
    private val choreographer by lazy(LazyThreadSafetyMode.NONE) { Choreographer.getInstance() }

    override fun now() = System.nanoTime()
    override fun request(frame: Choreographer.FrameCallback) = choreographer.postFrameCallback(frame)
    override fun requestAfter(wait: Long, frame: Choreographer.FrameCallback) = choreographer.postFrameCallbackDelayed(frame, wait / 1_000_000)
    override fun cancel(frame: Choreographer.FrameCallback) = choreographer.removeFrameCallback(frame)
}

/** What a motion is seen on: the views that a [SpringDriver] moves ([ViewStage]), or a part of a Compose screen. */
interface MotionStage {
    val clock: FrameClock get() = DisplayClock
    /** Whether a person can see it: in a window, and nothing around it hidden. Asked again at each frame. */
    val isShown: Boolean
    /** Whether the person asked for less movement ([MotionPolicy.reduces]). */
    val reducesMotion: Boolean
    /** A motion begins on it, and that motion is over. Several may run at a time. */
    fun began()
    fun ended()
    /** The values of a frame are set. */
    fun framed() = Unit
}

/**
 * What [SpringDriver] and [CurveDriver] share: a frame after the other while something moves, none at rest, and nothing new made for one. The
 * time is that of the frame, never of the call, so a frame that is drawn late is still drawn right, at any rate of the display.
 *
 * A stage that goes away in the middle, or is hidden, ends the motion on its target with the next frame, as if it had come to rest: no hidden
 * view asks for frames, and what waits for the end is not left waiting (AP-033).
 *
 * A frame that was asked for is never taken back: `Choreographer` takes all callbacks of a frame out before it calls the first, so one that another
 * of them cancels comes all the same, and with a second one asked for, the motion would run twice a frame from then on. One that comes to a
 * driver at rest does nothing, and a motion that begins before it uses it.
 *
 * Main thread only.
 */
abstract class FrameDriver internal constructor() {
    private var stage: MotionStage? = null
    /** The clock that owes this driver a frame. */
    private var asked: FrameClock? = null
    private var isFresh = false
    private val frame = Choreographer.FrameCallback(::tick)

    /** The time that counts as the beginning, and that of the last frame. */
    protected var start = 0L
    protected var last = 0L

    val isRunning get() = stage != null
    protected val runningOn get() = stage

    /** Ends a running motion on its target now, as if it had come to rest. Nothing happens when none runs. */
    abstract fun complete()

    /** Sets the value for a frame at [time], or ends. */
    protected abstract fun step(time: Long)

    protected fun begin(on: MotionStage) {
        if (stage !== on) {
            leave()
            stage = on
            on.began()
        }
        ask()
    }

    /** The motion begins now. If the next frame is one that had begun already, the finger's own frame for one, it begins with that. */
    protected fun beginAt(now: Long, isFresh: Boolean) {
        start = now
        last = now
        this.isFresh = isFresh
    }

    protected fun leave() {
        val left = stage ?: return
        stage = null
        left.ended()
    }

    private fun ask() {
        val clock = stage?.clock ?: return
        if (asked === clock) return
        // Only a test has a second clock.
        asked?.cancel(frame)
        asked = clock
        clock.request(frame)
    }

    private fun tick(time: Long) {
        asked = null
        val on = stage ?: return
        if (!on.isShown) complete() else {
            if (isFresh && time < start) beginAt(time, isFresh = false)
            isFresh = false
            step(time)
        }
        on.framed()
        // The end may have begun the next motion already.
        if (stage != null) ask()
    }
}

/**
 * Runs a change that is no spring, a fade above all: [OnFrame] gets how far it is, 0 to 1. It has a clock of its own, because Android's animators
 * jump to their end where the person asked for less movement, and a crossfade is just what the iPhone shows then.
 */
class CurveDriver : FrameDriver() {
    private var curve = Curve.Linear
    private var length = 0L
    private var onFrame: OnFrame? = null
    private var completion: (() -> Unit)? = null

    /** From 0 again, also when it runs. [completion] is called at the end, not when it is stopped or begun again. */
    fun run(duration: Duration, curve: Curve, on: MotionStage, completion: (() -> Unit)? = null, onFrame: OnFrame) {
        this.curve = curve
        this.onFrame = onFrame
        this.completion = completion
        length = duration.inWholeNanoseconds
        if (!on.isShown || length <= 0) return finish()
        beginAt(on.clock.now(), isFresh = true)
        begin(on)
    }

    fun stop() {
        leave()
        onFrame = null
        completion = null
    }

    override fun complete() {
        if (isRunning) finish()
    }

    override fun step(time: Long) {
        last = maxOf(time, start)
        if (last - start >= length) finish() else onFrame?.show(curve.at((last - start).toDouble() / length))
    }

    private fun finish() {
        val show = onFrame
        val ended = completion
        stop()
        show?.show(1.0)
        ended?.invoke()
    }
}
