package com.plainbrowser.core.browsercore

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.DurationUnit

/**
 * The mark straining up under its paper before it breaks through (iOS `SplashPress`). One table for the hand and the eye: every grain is a dry crackle and one
 * uneven step up. Seconds from the press's start.
 */
object SplashPress {
    class Grain(val time: Double, val strength: Double, val sharpness: Double) {
        /** On the hand's own scale, which can be tuned without moving the picture. */
        val felt: Double get() = FixedChoices.splashCrackleHapticIntensity.let { it.from + (it.to - it.from) * (strength - 0.15) / (STRONGEST - 0.15) }
    }

    private const val STRONGEST = 0.45
    val grains = listOf(
        Grain(0.000, 0.17, 0.95), Grain(0.043, 0.22, 0.70), Grain(0.071, 0.15, 1.00), Grain(0.112, 0.27, 0.80), Grain(0.137, 0.20, 0.65),
        Grain(0.168, 0.31, 0.92), Grain(0.186, 0.24, 0.75), Grain(0.214, 0.35, 1.00), Grain(0.231, 0.28, 0.72), Grain(0.255, 0.39, 0.88),
        Grain(0.268, 0.33, 0.62), Grain(0.288, 0.42, 0.97), Grain(0.300, STRONGEST, 0.80),
    )
    private val whole = grains.sumOf { it.strength }

    /** The silence before the mark breaks free is part of it. */
    val length = grains.last().time + 0.05

    /** A step is taken in this time. */
    private const val SNAP = 1.0 / 120

    /** How far the paper has given, 0 to about 1: up with every grain, a little back after it. */
    fun strain(t: Double): Double {
        var level = 0.0
        var reached = 0.0
        for ((i, grain) in grains.withIndex()) {
            if (t <= grain.time) break
            val passed = (if (i + 1 < grains.size) min(t, grains[i + 1].time) else t) - grain.time
            val step = grain.strength / whole
            reached += step
            level += (reached - level) * min(passed / SNAP, 1.0)
            level -= 0.35 * step * ((passed - SNAP) / 0.03).coerceIn(0.0, 1.0)
        }
        return level
    }

    /** How sharply the paper moves now, 0 to 1: there with a grain, as strong as it, and gone in 35 ms. */
    fun flinch(t: Double): Double = grains.maxOf { grain ->
        val passed = t - grain.time
        if (passed <= 0) 0.0 else grain.strength / STRONGEST * min(passed / SNAP, 1.0) * (1 - ((passed - SNAP) / 0.035).coerceIn(0.0, 1.0))
    }
}

/**
 * The mark coming up out of its imprint, before the fold (iOS `SplashRise`): it strains at the paper, breaks free, stands off it for a moment, larger and over a
 * wider shadow, and settles onto it. Seconds from the press's start.
 */
object SplashRise {
    val burst = SplashPress.length
    private val top = burst + 0.08
    /** It lies flat. */
    val duration = burst + 0.25

    /** The mark's size, about the ring's centre. */
    fun scale(t: Double) = 1 + 0.08 * height(t)

    fun height(t: Double): Double = when {
        t <= 0 || t >= duration -> 0.0
        t < burst -> 0.4 * SplashPress.strain(t)
        t < top -> (0.4 * SplashPress.strain(burst)).let { it + (1 - it) * up(t) }
        else -> (1 + cos(PI * (t - top) / (duration - top))) / 2
    }

    private fun up(t: Double) = sin(PI / 2 * (t - burst) / (top - burst))
    private fun ramp(t: Double, from: Double, to: Double) = smooth((t - from) / (to - from))

    /** The paper mark's opacity: there within three frames, so none shows it half clear and still. */
    fun ring(t: Double) = ramp(t, burst, burst + 0.05)
    /** The dawn goes on under the ring, so it waits until the ring all but covers it. */
    fun dawn(t: Double) = ramp(t, burst + 0.04, burst + 0.08)

    /** The light on the pressed paper: stronger as it is pulled tighter, and gone little by little as the mark comes down. */
    fun relief(t: Double) = (REST + (1 - REST) * min(SplashPress.strain(min(t, burst)), 1.0)) * (1 - ramp(t, burst + 0.02, burst + 0.2))

    /** As much as the imprint on the start screen has just before its colour comes. */
    private const val REST = 0.8600934191014847

    /** The same light once more on top, while the paper is pulled. None at rest, and gone as the ring covers the paper. */
    fun pull(t: Double) = min(t, burst).let { min(0.6 * SplashPress.strain(it) + 0.4 * SplashPress.flinch(it), 1.0) } * (1 - ramp(t, burst, burst + 0.05))

    /** What the mark throws on the paper round it while it is up, beside its own shadow at rest. In dp; [softness] is the blur's deviation. */
    data class Shadow(val x: Double, val y: Double, val softness: Double, val opacity: Double)

    fun shadow(t: Double): Shadow {
        fun thrown(height: Double, opacity: Double) = Shadow(4 * height, 11 * height, 2 + 8 * height, opacity)
        if (t >= top) return thrown(height(t), 0.5 * height(t))
        val pulled = SplashPress.strain(min(t, burst))
        val up = if (t <= burst) 0.0 else up(t)
        return thrown(0.6 * pulled + (1 - 0.6 * pulled) * up, 0.42 * pulled + (0.5 - 0.42 * pulled) * up)
    }

    /** How much of the lit edge goes as the colour comes in. */
    fun sheenLeaves(theme: SplashTheme) = if (theme.hasInkRing) 1.0 else if (theme.isDark) 0.75 else 0.9
}

/** When each piece of a splash begins, in seconds from Plain's first frame (iOS `SplashPlan`). The mark is still before the first of them. */
data class SplashStarts(val rise: Double?, val fold: Double?, val dive: Double) {
    /** The first movement. */
    val first get() = rise ?: fold ?: dive

    companion object {
        /** [age]: of the process at the first frame, in seconds. [rises]: it opens with the imprint, and then it folds too. */
        fun of(age: Double, rises: Boolean, folds: Boolean): SplashStarts {
            val least = FixedChoices.splashMinimumTime.inSeconds - age
            val rise = if (rises) FixedChoices.splashRiseHandoff.inSeconds else null
            val still = when {
                rise != null -> rise + SplashRise.duration + FixedChoices.splashFoldHandoff.inSeconds
                folds -> max(least - SplashFold.added, FixedChoices.splashFoldHandoff.inSeconds)
                else -> max(least, FixedChoices.splashHandoff.inSeconds)
            }
            return if (folds) SplashStarts(rise, still, still + SplashFold.added) else SplashStarts(rise, null, still)
        }

        private val Duration.inSeconds get() = toDouble(DurationUnit.SECONDS)
    }
}

/** What is felt with the splash, each on the clock of its own piece (iOS `SplashHaptics`). */
object SplashCues {
    val press = HapticCue(HapticCue.Name.SplashPress, SplashPress.grains.map { HapticCue.Tap(it.time.seconds, it.felt, it.sharpness) }, isWhole = true)

    /** From the press's start: the mark breaking free, and lying down. */
    val burst = HapticCue(HapticCue.Name.SplashBurst, listOf(
        FixedChoices.splashBurstHaptic.let { HapticCue.Tap(SplashRise.burst.seconds, it.intensity, it.sharpness, it.body.seconds) },
        FixedChoices.splashSettleHaptic.let { HapticCue.Tap(SplashRise.duration.seconds, it.intensity, it.sharpness) },
    ))

    val fold = HapticCue(HapticCue.Name.SplashFold, listOf(FixedChoices.splashFoldHaptic.let { HapticCue.Tap(SplashFold.landTime.seconds, it.intensity, it.sharpness) }))

    /** From the camera's first movement until the opening has left the window, closer together and stronger each time. */
    val dive = HapticCue(HapticCue.Name.SplashDive, List(FixedChoices.splashDiveHapticTaps) { i ->
        val u = i.toDouble() / (FixedChoices.splashDiveHapticTaps - 1)
        fun between(range: FromTo) = range.from + (range.to - range.from) * u
        val whole = FixedChoices.splashDive.toDouble(DurationUnit.SECONDS)
        HapticCue.Tap(
            (DIVE_MOVES + (whole - DIVE_MOVES) * u.pow(FixedChoices.splashDiveHapticSpacing)).seconds,
            between(FixedChoices.splashDiveHapticIntensity), between(FixedChoices.splashDiveHapticSharpness),
        )
    })

    /** From here on into the dive the camera moves. */
    const val DIVE_MOVES = 0.10
}
