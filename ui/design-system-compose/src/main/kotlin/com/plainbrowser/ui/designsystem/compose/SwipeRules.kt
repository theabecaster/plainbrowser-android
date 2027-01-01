package com.plainbrowser.ui.designsystem.compose

import kotlin.math.abs
import kotlin.math.sign

/** Where a row that a finger moved sideways comes to rest. */
internal enum class SwipeRest { Closed, Open, Acts }

internal object SwipeRules {
    /** Past this share of the row the lift does what the button says, as on the iPhone. */
    const val ACTS_FROM = 0.6f
    /** How long the speed of the lift is taken to go on, in seconds. A throw opens the row or closes it, and never acts. */
    private const val GOES_ON = 0.1f

    /** A lift here does it, however wide the button is. */
    fun acts(at: Float, speed: Float, width: Float) = at != 0f && abs(at) >= width * ACTS_FROM && speed * at.sign >= 0

    /** @param at how far the row is from its place, in pixels, [speed] in pixels a second, and [button] the width of the action on that side */
    fun rest(at: Float, speed: Float, width: Float, button: Float): SwipeRest {
        if (at == 0f || button <= 0f) return SwipeRest.Closed
        if (acts(at, speed, width)) return SwipeRest.Acts
        return if ((at + speed * GOES_ON) * at.sign >= button / 2) SwipeRest.Open else SwipeRest.Closed
    }

    /** A side without an action does not open. */
    fun held(at: Float, width: Float, hasStart: Boolean, hasEnd: Boolean) = at.coerceIn(if (hasEnd) -width else 0f, if (hasStart) width else 0f)
}
