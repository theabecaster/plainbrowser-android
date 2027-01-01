package com.plainbrowser.ui.designsystem.compose

import kotlin.math.abs
import kotlin.math.sign

/** Where a row that a finger moved sideways comes to rest. */
internal enum class SwipeRest { Closed, Open, Acts }

internal object SwipeRules {
    /** Past this share of the row the lift does what the button at its start says. */
    const val ACTS_FROM = 0.5f
    /** The same for the button at its end, which deletes: only a pull over nearly the whole row does that. Null: a pull alone never does it. */
    val END_ACTS_FROM: Float? = 0.92f
    /** A button can be as wide as half of a narrow row. Where it rests it must not act, so its line lies this many times its width away. */
    private const val PAST_ITS_BUTTON = 1.25f
    /** How long the speed of the lift is taken to go on, in seconds. A throw opens the row or closes it, and never acts. */
    private const val GOES_ON = 0.1f
    /** Past the line a row to its start gives way: [EASE] of the finger's way at first, and never more than [GIVES] dp. */
    private const val GIVES = 51f
    private const val EASE = 0.715f
    /** In dp: a finger that has pulled the row this far sees the button come. A lift before that opens the row all the same. */
    const val COMES_AT = 50f
    /** In dp: a shut row that a finger has pulled this far opens. An open one shuts once less than half of its button is left. */
    const val OPENS_FROM = 20f

    private fun line(width: Float, button: Float, from: Float = ACTS_FROM) = maxOf(width * from, button * PAST_ITS_BUTTON)

    /** A finger that lifts with the row [at] this place does what the button says. */
    fun isPast(at: Float, width: Float, button: Float, endActsFrom: Float? = END_ACTS_FROM): Boolean {
        val from = if (at > 0) ACTS_FROM else endActsFrom
        return from != null && abs(at) >= line(width, button, from)
    }

    /** @param at how far the row is from its place, in pixels, above 0 to its start, [speed] in pixels a second, and [button] the width of the action on that side, [opensFrom] a shut row's way to it */
    fun rest(at: Float, speed: Float, width: Float, button: Float, opensFrom: Float = button / 2, endActsFrom: Float? = END_ACTS_FROM): SwipeRest {
        if (at == 0f || button <= 0f || width <= 0f) return SwipeRest.Closed
        if (isPast(at, width, button, endActsFrom) && speed * at.sign >= 0) return SwipeRest.Acts
        return if ((at + speed * GOES_ON) * at.sign >= opensFrom) SwipeRest.Open else SwipeRest.Closed
    }

    /**
     * Where the row lies under a finger that has [pulled] it. A side without an action does not open.
     *
     * @param button the width of the one at the row's start, 0 while that is not known
     * @param dp the pixels of one
     */
    fun held(pulled: Float, width: Float, button: Float, dp: Float, hasStart: Boolean, hasEnd: Boolean): Float {
        val at = pulled.coerceIn(if (hasEnd) -width else 0f, if (hasStart) Float.MAX_VALUE else 0f)
        val line = line(width, button)
        if (at <= line) return at
        val gives = GIVES * dp
        return (line + gives * (1 - 1 / ((at - line) * EASE / gives + 1))).coerceAtMost(width)
    }
}
