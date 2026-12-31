package com.plainbrowser.ui.designsystem

import kotlin.math.abs

/**
 * How a change that is no spring spends its time: the Bézier curve from (0, 0) to (1, 1) of Core Animation, CSS and Android's
 * `PathInterpolator`, with the same four numbers. Views and Compose use this one, so both draw the same. No objects are made by [at].
 */
class Curve(private val x1: Double, private val y1: Double, private val x2: Double, private val y2: Double) {
    /** How far the change is, 0 to 1 and a little past them for a curve that swings, when [time] of its time (0 to 1) is over. */
    fun at(time: Double): Double {
        if (time <= 0) return 0.0
        if (time >= 1) return 1.0
        // Newton's steps, and halving where the curve is too flat for them.
        var t = time
        repeat(8) {
            val miss = bezier(t, x1, x2) - time
            if (abs(miss) < CLOSE) return bezier(t, y1, y2)
            val slope = slope(t)
            if (abs(slope) < 1e-6) return@repeat
            t = (t - miss / slope).coerceIn(0.0, 1.0)
        }
        var low = 0.0
        var high = 1.0
        repeat(40) {
            t = (low + high) / 2
            if (bezier(t, x1, x2) < time) low = t else high = t
        }
        return bezier(t, y1, y2)
    }

    private fun bezier(t: Double, a: Double, b: Double) = ((1 - 3 * b + 3 * a) * t + 3 * b - 6 * a) * t * t + 3 * a * t
    private fun slope(t: Double) = (3 * (1 - 3 * x2 + 3 * x1) * t + 2 * (3 * x2 - 6 * x1)) * t + 3 * x1

    override fun equals(other: Any?) = other is Curve && x1 == other.x1 && y1 == other.y1 && x2 == other.x2 && y2 == other.y2
    override fun hashCode() = listOf(x1, y1, x2, y2).hashCode()
    override fun toString() = "Curve($x1, $y1, $x2, $y2)"

    companion object {
        private const val CLOSE = 1e-9

        /** The same pace all the way: two contents that crossfade always add up to one. */
        val Linear = Curve(0.0, 0.0, 1.0, 1.0)
        val EaseIn = Curve(0.42, 0.0, 1.0, 1.0)
        val EaseOut = Curve(0.0, 0.0, 0.58, 1.0)
        val EaseInOut = Curve(0.42, 0.0, 0.58, 1.0)
    }
}
