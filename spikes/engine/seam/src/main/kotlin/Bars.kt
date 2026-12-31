package com.plainbrowser.spike.engine

import kotlin.math.abs
import kotlin.math.exp

// Where the page's view lies while Plain's bars move (docs/plan/02, 2.6). Whole pixels of the screen. The shell says
// only where its bars are.

/**
 * How far the bars reach into a pane of [height]: shown, and gone. [bottomPill] is the bottom bar's rest between the two (`ChromeRest.Pill`); without
 * one it is the same as gone. A page's footer never rests under a bar, the pill included (iOS: PageInsetState).
 */
data class BarRoom(val height: Int, val topShown: Int, val topGone: Int, val bottomShown: Int, val bottomGone: Int, val bottomPill: Int = bottomGone) {
    init {
        require(bottomPill in bottomGone..bottomShown) { "the pill reaches further than the bar, or less than nothing: $this" }
        require(topShown >= topGone && bottomShown >= bottomGone && topGone >= 0 && bottomGone >= 0) { "a bar that is gone reaches further than a shown one: $this" }
        require(height > topShown + bottomShown) { "the bars leave no page: $this" }
    }
}

/**
 * The bars in one frame: how far each reaches into the pane now, and whether this is a rest. A page that has to become shorter is told shortly before the bar arrives
 * ([Settle.isNear]): [restTop] and [restBottom] say where the bars will stand, and the page's size is made for that.
 */
data class BarsNow(val top: Int, val bottom: Int, val isResting: Boolean, val restTop: Int = top, val restBottom: Int = bottom)

/** Where the view of the page goes: its upper edge and its height. */
data class PagePlace(val top: Int, val height: Int)

/** An engine's answer to the bars. Called once for each frame in which one of them moved, and once at the rest. */
interface PageRoom {
    fun place(bars: BarsNow): PagePlace
}

/** How far a view grows in the first frame in which it no longer covers what the bars leave free. */
enum class Growth {
    /** To the whole pane. From shown to gone that is one change; to the pill it is two, since the view shrinks again when the pill rests. */
    Whole,

    /** To the next rest: the pill first. To the pill that is one change; on to gone it is two, and what is behind the pill is not the page. */
    NextRest,
}

/**
 * For an engine that knows nothing of bars: the view grows in the first frame in which a bar gives a pixel free that it does not cover, and takes the
 * size that the rest leaves it when the bars rest. In between it keeps its size, also when a bar comes back over it.
 */
class SizedOnce(private val room: BarRoom, private val growth: Growth = Growth.NextRest) : PageRoom {
    private var height = 0

    /** The pixels that the last rest left open under a bar still on its way to it. A finger that catches the bar right there and lets it go again changes nothing. */
    private var open = 0

    override fun place(bars: BarsNow): PagePlace {
        val free = room.height - bars.top - bars.bottom
        if (bars.isResting) {
            height = room.height - bars.restTop - bars.restBottom
            open = maxOf(0, free - height)
        }
        height = when {
            height >= free - open -> height
            growth == Growth.NextRest && bars.bottom >= room.bottomPill -> room.height - room.topGone - room.bottomPill
            else -> room.height - room.topGone - room.bottomGone
        }
        return PagePlace(bars.top, height)
    }
}

/**
 * A bar that goes with the finger, and with it the view of the page: from [start] on, never beyond [travel] or below 0. It takes the finger's way
 * itself, after the [slop] that the engine needs to see a scroll in it. It must not follow the page's scroll offset: the engine counts the finger in the view's own coordinates, so a view that goes along
 * takes the scroll away that moved it.
 */
class BarDrag(private val slop: Float, private val travel: Float, private val start: Float = 0f) {
    /** How much of the bar is gone, 0 to [travel], with the finger [up] pixels above where it came down. */
    fun gone(up: Float): Float = (start + if (up > 0) maxOf(0f, up - slop) else minOf(0f, up + slop)).coerceIn(0f, travel)
}

/** The way of a bar that the finger let go: a spring without a bounce, `Spring.smooth` of iOS. A place at any time, so a frame that comes late is not a slower motion. */
class Settle(private val from: Float, private val to: Float, speed: Float, private val seconds: Float) {
    private val stiffness = 2 * Math.PI.toFloat() / seconds
    private val speed = if ((to - from) * speed > 0) speed else 0f

    /** [after]: seconds since the finger left. */
    fun at(after: Float): Float {
        val away = from - to
        val place = to + (away + (speed + stiffness * away) * after) * exp(-stiffness * after)
        return if (abs(place - to) < 0.5f || (place - to) * away < 0) to else place
    }

    fun isOver(after: Float) = at(after) == to

    /**
     * The page may take the size of the rest: the bar is within [by] pixels of its end and does not leave them again. It goes on to its exact end all the same.
     * An engine that needs a while for a new size is told by asking for a time that much later.
     */
    fun isNear(after: Float, by: Float): Boolean {
        val away = from - to
        val pace = speed + stiffness * away
        val fall = exp(-stiffness * after)
        val place = (away + pace * after) * fall
        return isOver(after) || staysWithin(by, place, pace * fall - stiffness * place, stiffness)
    }
}

/**
 * Whether a spring without a bounce stays within [by] of its end from now on. [away]: where it is, from its end. [speed]: how fast that grows, a second.
 * Without a bounce it still passes its end once if it comes fast enough, and turns back beyond it: that turn has to lie within [by] too.
 */
fun staysWithin(by: Float, away: Float, speed: Float, stiffness: Float): Boolean {
    if (abs(away) >= by) return false
    val pace = speed + stiffness * away
    if (pace == 0f) return true
    val turn = 1 / stiffness - away / pace
    return turn <= 0 || abs(away + pace * turn) * exp(-stiffness * turn) < by
}

/**
 * Whether a finger that pulls the page down brings a bar back that is gone: the bar does not go with it, its snap starts (iOS: ChromeCollapse.scrolled, `.reveal`). [pulled]: the page's way
 * back in this drag, in dp. [speed]: in dp a millisecond.
 */
fun reveals(pulled: Float, speed: Float) = pulled >= 24 || speed >= 0.3f && pulled >= 8

/** The finger of a measurement: straight up (or down, with a negative [way]) by [way] pixels in [millis], then still for [rest] before it leaves. */
class FingerPath(private val way: Float, private val millis: Long, private val rest: Long = 0) {
    val length get() = millis + rest

    /** How far above its first place it is. */
    fun up(at: Long): Float = way * (at.coerceIn(0, millis).toFloat() / millis)

    /** Pixels a millisecond on its way. */
    val pace get() = way / millis

    /** Pixels a second as it leaves. */
    val speed get() = if (rest > 0) 0f else way * 1000 / millis
}
