package com.plainbrowser.ui.designsystem

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.HapticCue
import com.plainbrowser.core.browsercore.HapticFigure
import com.plainbrowser.core.browsercore.HapticKind
import com.plainbrowser.core.browsercore.hapticLatest
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** Android's short movements of a motor, each with a strength of its own. */
internal enum class Primitive { Tick, LowTick, Click }

/** Android's ready-made effects. Every motor plays them, a poor one as a short buzz. */
internal enum class Preset { Tick, Click, HeavyClick, DoubleClick }

/** What a motor is asked to do in one call. */
internal sealed interface MotorPlay {
    /** One composition: each tap begins at its own time after the call. */
    data class Taps(val taps: List<Tap>) : MotorPlay {
        /** Up to Android 15 a tap is given the pause before it, not its start: the way from the tap before, less that one's [lengths]. */
        fun pauses(lengths: Map<Primitive, Duration>) = taps.mapIndexed { at, tap ->
            val before = taps.getOrNull(at - 1) ?: return@mapIndexed tap.at
            (tap.at - before.at - lengths.getValue(before.primitive)).coerceAtLeast(Duration.ZERO)
        }

        /** From Android 16 on: the way from the start of the tap before. */
        val steps get() = taps.mapIndexed { at, tap -> tap.at - (taps.getOrNull(at - 1)?.at ?: Duration.ZERO) }
    }
    data class Tap(val at: Duration, val primitive: Primitive, val strength: Double)
    /** [at]: after the call. It cannot wait inside the motor, so whoever has it waits. */
    data class Ready(val preset: Preset, val at: Duration = Duration.ZERO) : MotorPlay
}

/**
 * What a phone's motor says of itself, never who made the phone (docs/plan/03, 2.9.15). [lengths]: how long each primitive takes, null if the motor lacks one
 * of the three or cannot give strengths. [hasOwnEffects]: it does not say that it has neither a click nor a tick of its own.
 */
internal data class MotorTraits(val lengths: Map<Primitive, Duration>?, val hasOwnEffects: Boolean)

/** One of the eight kinds. A phone without primitives still tells a gesture from its way back. */
internal fun MotorTraits.play(kind: HapticKind): MotorPlay = if (lengths == null) MotorPlay.Ready(
    when (kind) {
        HapticKind.Selection, HapticKind.Drop, HapticKind.NothingThere, HapticKind.Figure -> Preset.Tick
        HapticKind.Tap, HapticKind.Close -> Preset.Click
        HapticKind.Threshold -> Preset.HeavyClick
        HapticKind.Success, HapticKind.Failed -> Preset.DoubleClick
    },
) else when (kind) {
    HapticKind.Selection -> one(Primitive.Tick, 0.45)
    HapticKind.Tap -> one(Primitive.Click, 0.55)
    HapticKind.Threshold -> one(Primitive.Click, 0.85)
    HapticKind.Drop -> one(Primitive.Tick, 1.0)
    HapticKind.Close, HapticKind.Figure -> one(Primitive.LowTick, 1.0)
    HapticKind.NothingThere -> one(Primitive.LowTick, 0.5)
    HapticKind.Success -> two(Primitive.Click, 0.6, 90, Primitive.Click, 1.0)
    HapticKind.Failed -> two(Primitive.Click, 1.0, 110, Primitive.Tick, 0.6)
}

/** One [tap] of [figure], or nothing. A motor without primitives gets the figure's one firm tap, and small ones beside it only if it has a tick of its own. */
internal fun MotorTraits.play(figure: HapticFigure.Name, tap: HapticFigure.Tap): MotorPlay? {
    val isPrivate = figure == HapticFigure.Name.PrivateIn || figure == HapticFigure.Name.PrivateOut
    if (lengths != null) return one(
        when (tap.style) {
            HapticFigure.Style.Soft -> Primitive.LowTick
            HapticFigure.Style.Light -> Primitive.Tick
            HapticFigure.Style.Medium -> Primitive.Click
            // The crease of the fold is a landing; the other crisp ones are an edge that lets go.
            HapticFigure.Style.Rigid -> if (isPrivate) Primitive.Click else Primitive.Tick
        },
        tap.strength,
    )
    return when (tap.style) {
        // The lift into frameless differs from the way back, as a threshold does.
        HapticFigure.Style.Medium -> MotorPlay.Ready(if (figure == HapticFigure.Name.FramelessIn) Preset.HeavyClick else Preset.Click)
        HapticFigure.Style.Rigid -> if (isPrivate) MotorPlay.Ready(Preset.Click) else null
        HapticFigure.Style.Soft, HapticFigure.Style.Light -> if (hasOwnEffects) MotorPlay.Ready(Preset.Tick) else null
    }
}

/**
 * [cue] as one call, made [late] after its start: a negative time is still to come. A row of taps is a crackle or a build-up, which only a motor with
 * primitives can play; the others get the one blow of a short cue, at its moment.
 */
internal fun MotorTraits.play(cue: HapticCue, late: Duration = Duration.ZERO): MotorPlay? {
    if (lengths == null) {
        val first = cue.taps.firstOrNull()?.takeIf { cue.taps.size <= SHORT_CUE && it.strength >= BLOW && late - it.time <= FixedChoices.hapticLatest } ?: return null
        val preset = if (first.body == Duration.ZERO) Preset.Click else if (hasOwnEffects) Preset.HeavyClick else return null
        return MotorPlay.Ready(preset, (first.time - late).coerceAtLeast(Duration.ZERO))
    }
    val left = cue.left(late)
    // Fine grains are ticks on every motor.
    val isGrain = left.zipWithNext().any { (one, next) -> next.time - one.time < FixedChoices.hapticMinimumGap }
    return fitting(left.map { tap ->
        val isDull = cue.taps.size <= SHORT_CUE && tap.sharpness < DULL
        MotorPlay.Tap(tap.time - late, if (isGrain) Primitive.Tick else if (isDull) Primitive.LowTick else Primitive.Click, tap.strength)
    })
}

/**
 * A primitive that is longer than the way to the next one makes the motor leave taps out without a word. So [taps] are ticks where the wanted ones are too
 * long, all of them, because a row that changes its primitive on the way does not grow. Where even those are too long there are fewer.
 */
private fun MotorTraits.fitting(taps: List<MotorPlay.Tap>): MotorPlay.Taps? {
    if (taps.isEmpty()) return null
    if (taps.zipWithNext().all { (one, next) -> next.at - one.at >= lengths!!.getValue(one.primitive) }) return MotorPlay.Taps(taps)
    if (lengths!!.getValue(Primitive.Tick) > FixedChoices.hapticMinimumGap) return null
    return MotorPlay.Taps(apart(taps.map { it.copy(primitive = Primitive.Tick) }))
}

/** The first, and after each the next that is an event of its own. */
private fun apart(taps: List<MotorPlay.Tap>) = taps.fold(emptyList<MotorPlay.Tap>()) { kept, tap ->
    if (kept.isEmpty() || tap.at - kept.last().at >= FixedChoices.hapticMinimumGap) kept + tap else kept
}

private fun one(primitive: Primitive, strength: Double) = MotorPlay.Taps(listOf(MotorPlay.Tap(Duration.ZERO, primitive, strength)))

/** A motor too slow for two plays the first. */
private fun MotorTraits.two(first: Primitive, strong: Double, after: Int, second: Primitive, then: Double) =
    fitting(listOf(MotorPlay.Tap(Duration.ZERO, first, strong), MotorPlay.Tap(after.milliseconds, second, then))) ?: one(first, strong)

/** The iPhone's cues of one or two taps are single blows; the longer ones are rows. */
private const val SHORT_CUE = 2
private const val BLOW = 0.9
/** Duller than this is the mark that lies down (0.35), sharper the burst (0.45) and the landing (0.7). */
private const val DULL = 0.4
