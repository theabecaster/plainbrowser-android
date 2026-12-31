package com.plainbrowser.ui.designsystem

import android.view.Choreographer

/**
 * A stage and its display, with a time that a test sets. As `Choreographer` does, a frame takes all callbacks out before it calls the first, so
 * one that is cancelled by another of the same frame is called all the same.
 */
internal class TestStage(override var isShown: Boolean = true, override var reducesMotion: Boolean = false) : MotionStage, FrameClock {
    var time = 1_000_000_000L
    private val asked = mutableListOf<Choreographer.FrameCallback>()
    /** How many motions run on it. */
    var running = 0
        private set
    val asksForFrames get() = asked.isNotEmpty()
    val framesAsked get() = asked.size

    override val clock: FrameClock get() = this
    override fun now() = time
    override fun request(frame: Choreographer.FrameCallback) { asked += frame }
    override fun requestAfter(wait: Long, frame: Choreographer.FrameCallback) {
        notBefore = time + wait
        asked += frame
    }
    override fun cancel(frame: Choreographer.FrameCallback) { asked -= frame }
    /** The one that asked to be left alone for a while: only one clock does that. */
    private var notBefore = 0L
    var framesGiven = 0
        private set
    override fun began() { running++ }
    override fun ended() { running-- }

    /** The next frame, [by] nanoseconds after the last one. */
    fun frame(by: Long) {
        time += by
        frameAt(time)
    }

    fun frameAt(at: Long) {
        if (at < notBefore) return
        if (asked.isNotEmpty()) framesGiven++
        when (asked.size) {
            0 -> return
            // Without a list: the test of what a frame costs counts these too.
            1 -> asked.removeAt(0).doFrame(at)
            else -> {
                val due = asked.toList()
                asked.clear()
                for (frame in due) frame.doFrame(at)
            }
        }
    }
}

/** A frame of the display at this many of them a second. */
internal fun hz(rate: Int) = 1_000_000_000L / rate
