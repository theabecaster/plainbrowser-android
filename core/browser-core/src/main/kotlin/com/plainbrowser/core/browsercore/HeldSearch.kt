package com.plainbrowser.core.browsercore

import kotlin.time.Duration

/**
 * The search of a new tab, while its start screen is made in front of the person ([StartMaking.MadeThenSearch]). The field is open and has the
 * keys from the first moment, so nothing typed waits here; only what is drawn over the start screen does. The times are readings of one clock.
 */
class HeldSearch {
    private var waitsForFrame = false
    private var notBefore: Duration? = null

    /** The start screen is blank paper. It is made on the first frame that shows it ([made]), and the search waits for that. */
    fun hold() {
        waitsForFrame = true
        notBefore = null
    }

    /**
     * The start screen begins to be made.
     *
     * @return when the search comes; null where none waits: it was asked for before the first frame, or never held
     */
    fun made(now: Duration): Duration? {
        if (!waitsForFrame) return null
        waitsForFrame = false
        return (now + FixedChoices.newTabSheetDelay).also { notBefore = it }
    }

    fun isWaiting(now: Duration) = waitsForFrame || notBefore.let { it != null && now < it }

    /**
     * A key, a paste or a tap asks for it; so does all that ends the wait (the field closes, something covers the start screen, the window goes).
     *
     * @return whether it waited. A tap that brought it does nothing else
     */
    fun bring(now: Duration): Boolean = isWaiting(now).also {
        waitsForFrame = false
        notBefore = null
    }
}
