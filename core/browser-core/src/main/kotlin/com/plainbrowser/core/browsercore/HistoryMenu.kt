package com.plainbrowser.core.browsercore

import kotlin.math.pow
import kotlin.math.roundToInt

/** Where the page on screen can go in its own history. Back to an opener or out of the reader is no page of that list. */
data class HistoryReach(val back: Boolean = false, val forward: Boolean = false)

/** Which of the bar's buttons lists pages at a long press (BrowserViewController+Gestures.swift: `updateHistoryMenus`). */
data class HistoryMenus(
    val back: Boolean = false, val forward: Boolean = false,
    /** A narrow phone's bar has no Forward beside Back: Back's list has the pages forward too, in a section after its own. */
    val forwardInBack: Boolean = false,
) {
    companion object {
        /** @param rules of the phone's bar */
        fun of(reach: HistoryReach, rules: ControlRules): HistoryMenus {
            val forward = reach.forward && rules.forward.isEnabled
            val forwardInBack = forward && !rules.forwardInPhoneBar
            return HistoryMenus(back = reach.back && rules.back.isEnabled || forwardInBack, forward, forwardInBack)
        }
    }
}

/** What a page's row says: its title and its site, or the site alone. */
data class HistoryRow(val title: String, val site: String?) {
    override fun toString() = "HistoryRow"

    companion object {
        fun of(title: String, address: String): HistoryRow {
            val site = HostDisplay.host(address)?.removePrefix("www.")
            return if (title.isEmpty()) HistoryRow(site ?: address, null) else HistoryRow(title, site)
        }
    }
}

/** Whether the ground of a page is a dark one, for the light at the edge of the glass over it and for the signs of the status bar. */
object PageGround {
    /** @param color its red, green and blue; what is above them does not count */
    fun isDark(color: Int): Boolean {
        fun light(value: Double) = if (value <= 0.04045) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
        fun light(shift: Int) = light((color shr shift and 0xFF) / 255.0)
        return 0.2126 * light(16) + 0.7152 * light(8) + 0.0722 * light(0) < light(FixedChoices.darkGroundWhite)
    }

    /** What is seen of [color] with the colour of [veil] over it, as strong as [strength] of 1. */
    fun under(veil: Int, strength: Double, color: Int): Int {
        fun mixed(shift: Int) = ((color shr shift and 0xFF) * (1 - strength) + (veil shr shift and 0xFF) * strength).roundToInt() shl shift
        return 0xFF shl 24 or mixed(16) or mixed(8) or mixed(0)
    }

    /** From which strength of a dark [veil] on [color] is a dark ground: 0 if it is one by itself. */
    fun turnsAt(veil: Int, color: Int): Double {
        if (isDark(color)) return 0.0
        var light = 0.0
        var dark = 1.0
        // To a tenth of a step of a colour.
        repeat(12) {
            val middle = (light + dark) / 2
            if (isDark(under(veil, middle, color))) dark = middle else light = middle
        }
        return dark
    }
}
