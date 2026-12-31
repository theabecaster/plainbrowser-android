package com.plainbrowser.ui.designsystem

import kotlin.time.Duration

/** Things that happen after a time, on the time of a [TestStage]. */
internal class TestLater(private val stage: TestStage) : Later {
    private class Item(val at: Long, val run: () -> Unit)

    private val items = mutableListOf<Item>()
    val waiting get() = items.size

    override fun after(time: Duration, run: () -> Unit): () -> Unit {
        val item = Item(stage.time + time.inWholeNanoseconds, run)
        items += item
        return { items -= item }
    }

    /** Lets [time] go by: what is due happens at its moment, and between two moments the display draws at 60 Hz while something moves. */
    fun pass(time: Duration) {
        val end = stage.time + time.inWholeNanoseconds
        while (true) {
            val due = items.minByOrNull { it.at }?.takeIf { it.at <= end }
            val until = due?.at ?: end
            // One at a time: what a frame begins may be due before the end.
            if (stage.asksForFrames && stage.time + FRAME <= until) {
                stage.frame(FRAME)
                continue
            }
            stage.time = maxOf(stage.time, until)
            if (due == null) return
            items -= due
            due.run()
        }
    }

    private companion object { val FRAME = hz(60) }
}
