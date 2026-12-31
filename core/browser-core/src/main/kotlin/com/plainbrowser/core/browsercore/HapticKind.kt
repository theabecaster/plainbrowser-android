package com.plainbrowser.core.browsercore

/**
 * Plain's haptic language (`Haptic` in DesignSystem/Haptic.swift; docs/plan/03, 2.9.3): eight kinds, each with one meaning, and the taps of a
 * signature motion's figure. A haptic marks a moment, never a tap whose result is on screen. How each feels is the player's.
 */
enum class HapticKind {
    /** The tick: a value or state changed in place, or a gesture crossed back over its threshold. */
    Selection,

    /** The commit: an action whose result is small, off-screen or delayed (a background tab). */
    Tap,

    /** A gesture crossed into a new outcome while the finger is still down. */
    Threshold,

    /** A dragged item landed in a new place. */
    Drop,

    /** Something went away: a tab, a pane, a profile. */
    Close,

    /** It worked, and the result is invisible or ends a wait (Copy Link, a finished download). */
    Success,

    /** A task the user started and waited for did not work. */
    Failed,

    /** Instant refusal, nothing to do (Back with no history). */
    NothingThere,

    /** One tap of a signature motion's figure, which gives it its strength. */
    Figure;

    /** Its name on the iPhone, which a UI test reads. */
    val word get() = name.replaceFirstChar(Char::lowercase)
}

/**
 * The both-ways threshold rule, written once: crossing into the outcome gives [HapticKind.Threshold], falling back out by more than the
 * hysteresis gives [HapticKind.Selection], and a finger resting on the line never chatters. The value grows toward the outcome (a distance, a
 * progress); feed it what is on screen, after the rubber band.
 */
class ThresholdLatch(var threshold: Double, val hysteresis: Double) {
    var isArmed = false
        private set

    /** The haptic this frame's value calls for, if it crossed the line either way. */
    fun update(value: Double): HapticKind? {
        if (!isArmed && value >= threshold) {
            isArmed = true
            return HapticKind.Threshold
        }
        if (isArmed && value < threshold - hysteresis) {
            isArmed = false
            return HapticKind.Selection
        }
        return null
    }

    /** A new gesture starts unarmed. */
    fun reset() {
        isArmed = false
    }

    /** Takes the state [value] is in without a haptic (a finger grabbing a page mid-spring). */
    fun sync(value: Double) {
        isArmed = value >= threshold
    }
}
