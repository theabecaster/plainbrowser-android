package com.plainbrowser.ui.designsystem

import com.plainbrowser.core.browsercore.HapticKind

/** The measures of the circle that says a round button is on, in the unit of what is given. */
internal object ToggleCircle {
    /** The disc's side in a target, in dp. A bar's glyphs keep their size at every text size, and so does their disc. */
    const val SIDE = 40f

    /** The share of a glyph's size that a circle may begin away from its middle: out of the glyph's own ink, however far off the finger is. */
    const val REACH = 0.3f

    fun radius(share: Float, side: Float) = share * side / 2

    /**
     * The filled glyph's size against the outline's for Messages, whose two bubbles are wide, beside text of [text] dp: a little less where larger text
     * makes them larger than the disc has room for.
     */
    fun bubbles(text: Float) = 0.8f - 0.02f * (text - TextStyle.Body.sp)

    /** Both glyphs keep one size through a turn, so the circle's edge never splits them. */
    fun scale(share: Float, onScale: Float) = 1 + (onScale - 1) * share
}

/**
 * How a round button that turns on in place moves (`OnCircle` in DesignSystem/OnCircle.swift; docs/plan/03, TD-105). Turning on is one thing: a circle
 * grows out of the glyph from where the finger is; in it the glyph is filled, round it the outline is untouched. Turning off runs the same circle back
 * to the same point. One share, [share], says it all.
 *
 * It is felt here and nowhere else: a turn that a person's tap asked for plays one haptic as the circle's edge passes the glyph's, the commit on, the
 * tick off. A turn with no press behind it is silent.
 *
 * Where the person asked for less movement the circle is whole, and the two looks fade.
 */
internal class CircleTurn(private val stage: MotionStage, private val later: Later, private val feel: (HapticKind) -> Unit, private val changed: () -> Unit) {
    var isOn = false
        private set
    /** Where the circle begins, and ends when it goes, from the middle. */
    var originX = 0f
        private set
    var originY = 0f
        private set
    /** How much of the circle there is. */
    val share get() = if (fades) 1f else circle.value.toFloat().coerceIn(0f, 1f)
    val onInk get() = if (fades) ink.toFloat() else 1f
    /** The outline's: a whole circle leaves none of it. */
    val offInk get() = if (fades) (1 - ink).toFloat() else if (share < 1) 1f else 0f
    /** The filled glyph as a nudge has it. */
    var swell = 1f
        private set
    var dim = 1f
        private set
    /** The haptic on its way. */
    var pendingHaptic: HapticKind? = null
        private set

    private val circle = SpringDriver(Motion.optionTurn, restDistance = LEAST)
    private val fade = CurveDriver()
    private val nudging = CurveDriver()
    private var fades = stage.reducesMotion
    /** How much of the filled look there is, while the looks fade. */
    private var ink = 0.0

    private var isPressed = false
    private var hasPlace = false
    private var pressX = 0f
    private var pressY = 0f
    private var isFelt = false
    private var pressedAt = 0L
    private var takeBackHaptic: (() -> Unit)? = null

    /** A finger came down [x] and [y] from the middle; [isFelt] false for a pointer. */
    fun pressed(x: Float, y: Float, isFelt: Boolean) {
        hasPlace = true
        pressX = x
        pressY = y
        press(isFelt)
    }

    /** TalkBack's tap, which has no place. */
    fun pressedByName() {
        hasPlace = false
        press(isFelt = true)
    }

    private fun press(isFelt: Boolean) {
        isPressed = true
        this.isFelt = isFelt
        pressedAt = stage.clock.now()
    }

    /** The finger lifted, however long it was down: the turn it asks for comes now. */
    fun pressEnded() { pressedAt = stage.clock.now() }

    /** The press ended as no tap. */
    fun pressCancelled() { isPressed = false }

    /**
     * Turns on or off from where it stands, for the press it answers where there was one. The same state again, as the bars set it on every update, leaves
     * a press under way alone.
     *
     * @param reach how far from the middle the circle may begin
     */
    fun setOn(on: Boolean, animated: Boolean, reach: Float) {
        if (on == isOn) return
        // Later than this it is not the press's: a tap that was refused never lends its place or its haptic to a change that comes by itself.
        val answers = isPressed && stage.clock.now() - pressedAt < PRESS_LASTS
        isPressed = false
        dropHaptic()
        val moves = animated && stage.isShown
        if (on && !circle.isRunning) {
            originX = if (answers && hasPlace) pressX.coerceIn(-reach, reach) else 0f
            originY = if (answers && hasPlace) pressY.coerceIn(-reach, reach) else 0f
        }
        isOn = on
        if (!moves) return settle()
        if (answers && isFelt) feelLater(if (on) HapticKind.Tap else HapticKind.Selection)
        if (stage.reducesMotion != fades) stand(isOn = !on)
        // Turned back in the middle it begins from rest: with the speed of the way it was on, the circle would first go on that way.
        if (fades) turnInk() else circle.animate(goal, stage, velocity = 0.0) { changed() }
    }

    private val goal get() = if (isOn) 1.0 else 0.0

    private fun turnInk() {
        val from = ink
        val to = goal
        fade.run(Motion.crossfadeDuration, Motion.crossfade.curve, stage) {
            ink = from + (to - from) * it
            changed()
        }
    }

    /** At once as [isOn] says, whatever was moving. */
    fun settle() = stand(isOn)

    private fun stand(isOn: Boolean) {
        fades = stage.reducesMotion
        fade.stop()
        ink = if (isOn) 1.0 else 0.0
        circle.jump(ink)
        changed()
    }

    private fun feelLater(haptic: HapticKind) {
        pendingHaptic = haptic
        takeBackHaptic = later.after(Motion.optionTurnFelt) {
            dropHaptic()
            if (stage.isShown) feel(haptic)
        }
    }

    private fun dropHaptic() {
        takeBackHaptic?.invoke()
        takeBackHaptic = null
        pendingHaptic = null
    }

    /** The glyph swells once inside its disc: it still listens. With less movement it dims and comes back. */
    fun nudge() {
        val stands = stage.reducesMotion
        nudging.run(Motion.micNudgeDuration, Curve.Linear, stage) {
            val out = if (it < NUDGE_OUT) Curve.EaseInOut.at(it / NUDGE_OUT) else 1 - Curve.EaseInOut.at((it - NUDGE_OUT) / (1 - NUDGE_OUT))
            swell = if (stands) 1f else (1 + (NUDGE_SCALE - 1) * out).toFloat()
            dim = if (stands) (1 - (1 - NUDGE_INK) * out).toFloat() else 1f
            changed()
        }
    }

    private companion object {
        /** Half a dp at the edge of the largest disc. */
        const val LEAST = 0.5 / 22
        const val PRESS_LASTS = 1_000_000_000L
        const val NUDGE_OUT = 0.4
        const val NUDGE_SCALE = 1.45
        const val NUDGE_INK = 0.35
    }
}
