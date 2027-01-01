package com.plainbrowser.ui.tabgallery

import android.view.Choreographer
import com.plainbrowser.ui.designsystem.FrameClock
import com.plainbrowser.ui.designsystem.MotionStage

/** A stage and its display, with a time that the test sets. */
internal class TestStage(override var isShown: Boolean = true, override var reducesMotion: Boolean = false) : MotionStage, FrameClock {
    private var time = 1_000_000_000L
    private var asked = mutableListOf<Choreographer.FrameCallback>()
    val asksForFrames get() = asked.isNotEmpty()

    override val clock get() = this
    override fun now() = time
    override fun request(frame: Choreographer.FrameCallback) { asked += frame }
    override fun cancel(frame: Choreographer.FrameCallback) { asked -= frame }
    override fun began() = Unit
    override fun ended() = Unit

    fun frame(seconds: Double = 1.0 / 120) {
        time += (seconds * 1e9).toLong()
        val due = asked
        asked = mutableListOf()
        due.forEach { it.doFrame(time) }
    }

    /** Frames until nothing asks for one. @return how many */
    fun rest(): Int {
        var count = 0
        while (asksForFrames && count < 1_200) {
            frame()
            count++
        }
        return count
    }
}
