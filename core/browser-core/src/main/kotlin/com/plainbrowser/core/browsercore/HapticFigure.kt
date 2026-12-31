package com.plainbrowser.core.browsercore

import kotlin.time.Duration

/** One to three taps on a signature motion's own moments (the fold into private, a notice that sticks). They answer a touch, so each passes the [HapticGate]. */
data class HapticFigure(val name: Name, val taps: List<Tap>) {
    enum class Name { PrivateIn, PrivateOut, StartIn, StartMade, StartOut, FramelessIn, FramelessBack, NoticeSticker }
    enum class Style { Soft, Light, Medium, Rigid }

    /** [time]: from the motion's first frame. */
    data class Tap(val time: Duration, val style: Style, val strength: Double)

    /** A figure is never a buzz: few taps, in order, and so far apart that each is an event of its own. */
    val keepsLimits get() = taps.size <= MOST_TAPS && taps.all { it.time >= Duration.ZERO && it.strength in 0.0..1.0 } &&
        taps.zipWithNext().all { (one, next) -> next.time - one.time >= FixedChoices.hapticMinimumGap }

    private companion object { const val MOST_TAPS = 3 }
}

/**
 * What is felt with an animation that nobody touches: the splash and the intro's opening. Its taps have their own times and no gate. [isWhole]: played from
 * its first tap or not at all.
 */
data class HapticCue(val name: Name, val taps: List<Tap>, val isWhole: Boolean = false) {
    enum class Name { SplashPress, SplashBurst, SplashFold, SplashDive, IntroSheet }

    /** [time]: from the cue's start. [body]: a tail that dies away, which makes a thump of a click. */
    data class Tap(val time: Duration, val strength: Double, val sharpness: Double, val body: Duration = Duration.ZERO)

    /** What is still to be felt when the motor is asked [late] after the cue's start. */
    fun left(late: Duration): List<Tap> = if (isWhole && late > Duration.ZERO) emptyList() else taps.filter { it.time >= late }
}
