package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HistoryMenuTests {
    private fun menus(back: Boolean, forward: Boolean, isNarrow: Boolean = false, state: ChromeState.() -> ChromeState = { this }) = HistoryMenus.of(
        HistoryReach(back, forward),
        ControlRules(ChromeState(hasTab = true, hasPage = true, canGoBack = back, canGoForward = forward, isNarrowWindow = isNarrow, listCount = 1).state()),
    )

    @Test fun aButtonListsThePagesItReaches() {
        assertEquals(HistoryMenus(), menus(back = false, forward = false))
        assertEquals(HistoryMenus(back = true), menus(back = true, forward = false))
        assertEquals(HistoryMenus(back = true, forward = true), menus(back = true, forward = true))
        assertEquals(HistoryMenus(forward = true), menus(back = false, forward = true))
    }

    /** Back is live, and the tab's own history is empty: a list would have no row. */
    @Test fun backToAnOpenerHasNoList() = assertEquals(HistoryMenus(), menus(back = false, forward = false) { copy(canGoBack = true) })

    @Test fun aNarrowBarsBackListsForwardToo() {
        assertEquals(HistoryMenus(back = true, forward = true, forwardInBack = true), menus(back = true, forward = true, isNarrow = true))
        // With nowhere back Forward has Back's place, and its own list.
        assertEquals(HistoryMenus(forward = true), menus(back = false, forward = true, isNarrow = true))
    }

    @Test fun aRowHasTheTitleAndTheSite() {
        assertEquals(HistoryRow("Herons", "example.com"), HistoryRow.of("Herons", "https://www.example.com/a?b"))
        assertEquals(HistoryRow("Herons", "en.example.com"), HistoryRow.of("Herons", "https://en.example.com/"))
        assertEquals(HistoryRow("example.com", null), HistoryRow.of("", "https://www.example.com/a"))
        assertEquals(HistoryRow("data:text/plain,x", null), HistoryRow.of("", "data:text/plain,x"))
        assertEquals(HistoryRow("Notes", null), HistoryRow.of("Notes", "data:text/plain,x"))
    }

    @Test fun aGroundIsDarkBelowTheMiddle() {
        for (dark in listOf(0x000000, 0x0D0D0F, 0x121212, 0x152354, 0x5A5A5A, 0x7F7F7F, 0x0000FF, 0xFF0000)) assertTrue(PageGround.isDark(dark), dark.toString(16))
        for (light in listOf(0xFFFFFF, 0xFFF6E6, 0xE2EFDF, 0x999999, 0x808080, 0xFFD000, 0x00C000)) assertFalse(PageGround.isDark(light), light.toString(16))
        assertEquals(PageGround.isDark(0x123456), PageGround.isDark(0xFF123456.toInt()))
    }
}
