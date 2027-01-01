package com.plainbrowser.ui.tabgallery

import com.plainbrowser.ui.designsystem.FrameDriver
import com.plainbrowser.ui.designsystem.MotionStage
import kotlin.math.E
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max

/**
 * How a scroll goes on once the finger let go: it slows down as the iPhone's does and rests exactly on a card or a page. In dp and seconds.
 *
 * It is the one curve that dies away from the finger's speed without a corner. Where the scroll would have ended there by itself, it is the iPhone's slowing down to the point; a nearer end makes it slow
 * down sooner, and a farther one takes it on.
 *
 * @param speed the finger's, in dp in a second
 * @param room how far it may shoot over the end and come back, as at the first and the last card; 0 where it must not
 */
internal class ScrollEnd(from: Double, val to: Double, private val speed: Double, room: Double) {
    private val way = from - to
    private val pace = max(PACE, if (speed == 0.0) 0.0 else abs(speed) / (abs(way) + E * room).coerceAtLeast(NEAREST)).coerceAtMost(FASTEST_PACE)
    private val push = speed + pace * way

    fun offset(seconds: Double) = to + (way + push * seconds) * exp(-pace * seconds)
    fun speed(seconds: Double) = (push - pace * (way + push * seconds)) * exp(-pace * seconds)
    fun isOver(seconds: Double) = abs(offset(seconds) - to) < LEAST && abs(speed(seconds)) < LEAST_SPEED

    private companion object {
        /** The iPhone's fast slowing down: a hundredth of the speed goes with each millisecond. */
        const val PACE = 10.05
        const val FASTEST_PACE = 60.0
        const val NEAREST = 0.001
        const val LEAST = 0.25
        const val LEAST_SPEED = 5.0
    }
}

/** Past an end the content follows the finger less and less (UIScrollView's rubber band). */
internal object RubberBand {
    private const val GIVE = 0.55

    /** Where the content shows for a finger that asks for [wanted], in a view of [width]. */
    fun shown(wanted: Double, max: Double, width: Double) = when {
        wanted < 0 -> -give(-wanted, width)
        wanted > max -> max + give(wanted - max, width)
        else -> wanted
    }

    /** What a finger must ask for to have it there: a finger that takes hold of it past the end goes on from that. */
    fun wanted(shown: Double, max: Double, width: Double) = when {
        shown < 0 -> -taken(-shown, width)
        shown > max -> max + taken(shown - max, width)
        else -> shown
    }

    private fun give(over: Double, width: Double) = (1 - 1 / (over * GIVE / width + 1)) * width
    private fun taken(shown: Double, width: Double) = width / GIVE * (1 / (1 - (shown / width).coerceAtMost(0.99)) - 1)
}

/** The scroll's place, and its way to rest. The finger sets it with [stand]. */
internal class CardScroll(private val onFrame: () -> Unit) : FrameDriver() {
    /** In dp. */
    var offset = 0.0
        private set
    private var end: ScrollEnd? = null
    private var shown = 0.0
    private var completion: (() -> Unit)? = null

    fun stand(at: Double) {
        stop()
        offset = at
    }

    fun stop() {
        leave()
        end = null
        completion = null
    }

    fun settle(to: Double, speed: Double, room: Double, on: MotionStage, completion: () -> Unit) {
        stop()
        end = ScrollEnd(offset, to, speed, room)
        shown = 0.0
        this.completion = completion
        if (!on.isShown || (offset == to && speed == 0.0)) return complete()
        beginAt(on.clock.now(), isFresh = true)
        begin(on)
    }

    /** The list got shorter: one that runs on past [last] comes to rest there instead, from the speed it has. */
    fun keepWithin(last: Double, on: MotionStage) {
        val end = end?.takeIf { it.to > last } ?: return
        settle(last, end.speed(shown), room = 0.0, on, completion ?: {})
    }

    override fun complete() {
        val done = completion
        end?.let { offset = it.to }
        stop()
        onFrame()
        done?.invoke()
    }

    override fun step(time: Long) {
        val end = end ?: return leave()
        val seconds = max(0L, time - start) / 1e9
        if (end.isOver(seconds)) return complete()
        shown = seconds
        offset = end.offset(seconds)
        onFrame()
    }
}
