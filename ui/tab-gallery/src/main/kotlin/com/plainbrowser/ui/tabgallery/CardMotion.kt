package com.plainbrowser.ui.tabgallery

import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.ui.designsystem.FrameDriver
import com.plainbrowser.ui.designsystem.Motion
import com.plainbrowser.ui.designsystem.MotionStage
import kotlin.math.abs

/**
 * How cards slide into a gap or out of the way, how new ones grow in, and how the scroll eases back after the list got shorter (CardMotion.swift).
 *
 * Every value is a way from the right place that springs to zero. A change adds to what still moves and keeps its speed, so a second close during the first makes no jump, and a scroll adds to it by
 * itself: the gallery works each card out from its place, this way and the scroll, frame by frame.
 *
 * @param onFrame after the values moved
 */
internal class CardMotion(private val onFrame: () -> Unit) : FrameDriver() {
    private class Way(var value: Double = 0.0, var speed: Double = 0.0) {
        /** False once it has come to rest. */
        fun step(seconds: Double, least: Double): Boolean {
            val from = value
            value += SPRING.value(-from, speed, seconds)
            speed = SPRING.velocity(-from, speed, seconds)
            return abs(value) >= least || abs(speed) >= least * 10
        }
    }

    private val slots = HashMap<TabID, Way>()
    private val growing = HashMap<TabID, Way>()
    private var shift = Way()
    private var settled = mutableListOf<() -> Unit>()
    private var isFirst = false
    private var before = 0L

    /** The card shows at its place plus this, in places. */
    fun slotOffset(id: TabID) = slots[id]?.value ?: 0.0
    /** 0 as a card begins to grow in, 1 once it is there. */
    fun appearance(id: TabID) = 1 + (growing[id]?.value ?: 0.0)
    /** Added to the scroll while it eases back to where it is. */
    val scrollShift get() = shift.value
    val hasMovingCards get() = slots.isNotEmpty() || growing.isNotEmpty()
    private val moves get() = hasMovingCards || shift.value != 0.0

    fun forEachMovingCard(body: (TabID) -> Unit) {
        slots.keys.forEach(body)
        growing.keys.forEach { if (it !in slots) body(it) }
    }

    /** The list moved the card by so many places: it shows where it was. */
    fun displace(id: TabID, by: Double) { if (by != 0.0) slots.getOrPut(id) { Way() }.value += by }
    fun grow(id: TabID) { growing[id] = Way(-1.0) }
    /** The scroll jumped by so many dp: the cards stay, and then ease to it. */
    fun shiftScroll(by: Double) { shift.value += by }
    fun forget(id: TabID) {
        slots -= id
        growing -= id
    }

    /** Everything stands where it would end. */
    fun reset() {
        clear()
        leave()
        finished()
    }

    /** Moves what is out of place, frame by frame. Where nothing may move it is there at once; the caller crossfades. */
    fun run(on: MotionStage, completion: (() -> Unit)? = null) {
        completion?.let(settled::add)
        if (!moves) return if (isRunning) Unit else finished()
        if (on.reducesMotion || !on.isShown) return complete()
        if (!isRunning) isFirst = true
        begin(on)
    }

    override fun complete() {
        reset()
        onFrame()
    }

    override fun step(time: Long) {
        // The first frame only takes the time: the wait before it is no motion.
        val seconds = if (isFirst) 0.0 else ((time - before) / 1e9).coerceIn(0.0, LONGEST_FRAME)
        isFirst = false
        before = time
        if (seconds > 0) {
            slots.values.removeIf { !it.step(seconds, LEAST) }
            growing.values.removeIf { !it.step(seconds, LEAST) }
            if (shift.value != 0.0 && !shift.step(seconds, LEAST_SHIFT)) shift = Way()
        }
        onFrame()
        if (!moves) {
            leave()
            finished()
        }
    }

    private fun clear() {
        slots.clear()
        growing.clear()
        shift = Way()
    }

    private fun finished() {
        val due = settled
        settled = mutableListOf()
        due.forEach { it() }
    }

    private companion object {
        val SPRING = Motion.cardReflow
        const val LONGEST_FRAME = 1.0 / 30
        /** In places, or shares of a card. */
        const val LEAST = 0.002
        /** In dp. */
        const val LEAST_SHIFT = 0.25
    }
}
