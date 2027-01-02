package com.plainbrowser.core.browsercore

import com.plainbrowser.core.browsercore.SystemBars.ComesBack
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** What of the system's bars is away: on a phone on its side, in frameless, and in both. */
class SystemBarsRuleTests {
    private val upright = SystemBarsRule(width = 412.0, height = 915.0, screenWidth = 412.0, screenHeight = 915.0)
    private val side = SystemBarsRule(width = 915.0, height = 412.0, screenWidth = 915.0, screenHeight = 412.0)
    private val tablet = SystemBarsRule(width = 1280.0, height = 800.0, screenWidth = 1280.0, screenHeight = 800.0)
    private val all = listOf(
        upright, side, tablet, tablet.copy(width = 852.0, height = 600.0, screenWidth = 852.0, screenHeight = 600.0),
        side.copy(width = 450.0), side.copy(width = 600.0), upright.copy(height = 400.0),
        // A small phone's both sides are under a tablet's.
        SystemBarsRule(width = 320.0, height = 568.0, screenWidth = 320.0, screenHeight = 568.0)
    )

    @Test fun onlyAPhoneOnItsSideThatHasTheScreenHidesItsClock() {
        for (rule in all) assertEquals(SystemBars(rule == side, false, ComesBack.ForAMoment), rule.bars, "$rule")
    }

    @Test fun framelessHidesBothEverywhereAndLeavesTheThreeButtons() {
        for (rule in all) for (buttons in listOf(false, true)) {
            assertEquals(SystemBars(true, !buttons, ComesBack.ToStay), rule.copy(isFrameless = true, hasButtons = buttons).bars, "$rule")
        }
    }

    @Test fun withoutFramelessTheButtonsChangeNothing() {
        for (rule in all) assertEquals(rule.bars, rule.copy(hasButtons = true).bars, "$rule")
    }
}
