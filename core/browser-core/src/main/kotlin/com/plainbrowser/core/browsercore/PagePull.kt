package com.plainbrowser.core.browsercore

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.withSign

/**
 * A page pulled down past its top, as a scroll view of iOS does it: it follows the finger more and more slowly. Android's page would stretch instead. Lengths in dp.
 *
 * While it is pulled the page is told of a finger that rests where the pull began. So on the way back up it goes to its place first, and scrolls from there on
 * without a jump.
 *
 * @param height the page's
 */
class PagePull(private val height: Double) {
    private var from = Double.POSITIVE_INFINITY

    /** The page has nothing left above it, and the finger at [y] goes on down. */
    fun began(y: Double) { if (from == Double.POSITIVE_INFINITY) from = y }

    /** The finger at [y] catches it on its way back, [way] below its place. */
    fun caught(y: Double, way: Double) {
        if (way > 0 && way < height) from = y - height / RUBBER * (1 / (1 - way / height) - 1)
    }

    /** How far below its place the page stands, with the finger at [y]. */
    fun way(y: Double): Double {
        val beyond = y - from
        if (!(beyond > 0) || !(height > 0)) return 0.0
        return height * (1 - 1 / (beyond * RUBBER / height + 1))
    }

    /** Where the page is told that the finger is. */
    fun told(y: Double): Double = swiftMin(y, from)

    fun ended() { from = Double.POSITIVE_INFINITY }

    private companion object {
        /** The iPhone's scroll view: the share of the finger's way that the page goes at first. */
        const val RUBBER = 0.55
    }
}

/** How far a flick carries a page on Android: the curve of `OverScroller`, which the engine has too. It is asked as the finger leaves, before the page coasts. */
object Coast {
    private val rate = ln(0.78) / ln(0.9)
    private const val INFLEXION = 0.35
    private const val FRICTION = 0.015
    /** Gravity in dp a second squared, and the "look and feel" share of Android. */
    private const val PULL = 9.80665 * 39.37 * 160 * 0.84

    /** Slower is no flick: `ViewConfiguration`'s smallest and largest speed. */
    private const val LEAST = 50.0
    private const val MOST = 8000.0

    /** @param speed dp a second, positive down the page. The way has its sign. */
    fun of(speed: Double): Double {
        val pace = swiftMin(abs(speed), MOST)
        if (!(pace >= LEAST)) return 0.0
        val brake = FRICTION * PULL
        return (brake * exp(rate / (rate - 1) * ln(INFLEXION * pace / brake))).withSign(speed)
    }
}
