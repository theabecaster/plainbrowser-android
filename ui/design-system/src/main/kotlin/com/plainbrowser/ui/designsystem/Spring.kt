package com.plainbrowser.ui.designsystem

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.ZERO
import kotlin.time.Duration.Companion.nanoseconds

/**
 * SwiftUI's `Spring`: a mass of one on a damped spring, said as the time it seems to take and how much it bounces. The place at a moment is
 * a formula and not a sum of steps, so it is the same at any rate of the display and after a frame that was dropped. No objects are made by [value]
 * and [velocity].
 *
 * @property duration the time it seems to take. It creeps on for a while after that: [settling].
 * @property bounce 0: it goes to its target and no further. Up to 1: how much it swings. Below 0: flatter still. The
 *   [velocity] of such a spring is that of its own curve, and is not compared with SwiftUI's.
 */
class Spring(val duration: Duration, val bounce: Double = 0.0) {
    private val frequency = 2 * PI / (duration.inWholeNanoseconds / 1e9)

    /** For APIs that take these two instead, Compose's for one. */
    val stiffness = frequency * frequency
    val damping = if (bounce >= 0) 1 - bounce else 1 / (1 + bounce)

    /** How fast the swing dies away, and how fast it swings, or how far apart the two ways to creep are. */
    private val decay = damping * frequency
    private val swing = frequency * sqrt(abs(1 - damping * damping))

    /** How far it has come from 0 on its way to [target], [seconds] after it began there with [speed] in units a second. */
    fun value(target: Double, speed: Double, seconds: Double): Double {
        val push = speed - decay * target
        val left = exp(-decay * seconds)
        return target + when {
            damping < 1 -> left * (push / swing * sin(swing * seconds) - target * cos(swing * seconds))
            damping == 1.0 -> left * (push * seconds - target)
            else -> crept(-target, push, seconds)
        }
    }

    /** Its speed at that moment, in units a second. */
    fun velocity(target: Double, speed: Double, seconds: Double): Double {
        val push = speed - decay * target
        val left = exp(-decay * seconds)
        return when {
            damping < 1 -> left * (speed * cos(swing * seconds) + (swing * target - decay * push / swing) * sin(swing * seconds))
            damping == 1.0 -> left * (speed - decay * push * seconds)
            else -> creepSpeed(-target, push, seconds)
        }
    }

    // Two ways to creep, of which the slower one is what is left at the end.
    private fun crept(from: Double, push: Double, seconds: Double) =
        ((from + push / swing) * exp((swing - decay) * seconds) + (from - push / swing) * exp((-swing - decay) * seconds)) / 2

    private fun creepSpeed(from: Double, push: Double, seconds: Double) =
        ((from + push / swing) * (swing - decay) * exp((swing - decay) * seconds) - (from - push / swing) * (swing + decay) * exp((-swing - decay) * seconds)) / 2

    /**
     * When it is over by itself, in nanoseconds: SwiftUI's `settlingDuration` for a difference of 0.001. Apple does not say how it is found; this
     * gives the same answers (contract/generated/motion.json). With a bounce it is when the swing has died away. Without one it is looked at
     * every tenth of a second, and over at the first of two looks in a row that find it that near: one alone may see it on its way past the target.
     */
    fun settling(target: Double, speed: Double): Long {
        if (target == 0.0 && speed == 0.0) return 0
        if (damping < 1) return minOf(Math.round(maxOf(0.0, ln((abs(target) + abs(speed - decay * target)) / NEAR) / decay) * 1e9), MOST_LOOKS * LOOK_EVERY)
        var look = 0
        while (look < MOST_LOOKS && (!isNear(target, speed, look) || !isNear(target, speed, look + 1))) look++
        return look * LOOK_EVERY
    }

    private fun isNear(target: Double, speed: Double, look: Int) = abs(value(target, speed, look * LOOK_EVERY / 1e9) - target) < NEAR

    /**
     * How long it takes to cover this [share] of its way for the first time, from rest: a part that must wait for a moving edge to pass it starts
     * then. 0 or less: at once; 1 or more: when it is over.
     */
    fun timeToReach(share: Double): Duration {
        if (share <= 0) return ZERO
        var low = 0L
        var high = settling(1.0, 0.0)
        if (share >= 1) return high.nanoseconds
        // Without a bounce it never goes back, so the first time is the only one.
        while (high - low > 1) {
            val middle = (low + high) / 2
            if (value(1.0, 0.0, middle / 1e9) < share) low = middle else high = middle
        }
        return high.nanoseconds
    }

    /**
     * The speed of a finger as a spring that runs from 0 to 1 takes it: its [speed] in pixels a second over the [distance] that is left, at most what
     * covers all of it in a sixth of the spring's time, or a flick close to the end would throw the motion far past it. 0 where nothing is left, as before a
     * layout or in the middle of a change of size.
     */
    fun releaseVelocity(speed: Double, distance: Double): Double = 
        if (distance >= 1 && !(speed / distance).isNaN()) (speed / distance).coerceIn(-frequency, frequency) else 0.0

    override fun equals(other: Any?) = other is Spring && duration == other.duration && bounce == other.bounce
    override fun hashCode() = 31 * duration.hashCode() + bounce.hashCode()
    override fun toString() = "Spring($duration, bounce = $bounce)"

    private companion object {
        const val NEAR = 0.001
        const val LOOK_EVERY = 100_000_000L
        /** A minute. No spring of the app comes near it; a bounce of 1 never ends by itself, and neither do numbers that overflow. */
        const val MOST_LOOKS = 600
    }
}
