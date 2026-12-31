package com.plainbrowser.engine.web

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PageRefreshTests {
    private val modes = mutableListOf<Boolean>()
    private val refresh = PageRefresh<String> { modes += it }

    private fun isUnderWay() {
        refresh.wanted()
        refresh.started("reload", isAsked = true)
        assertEquals(listOf(true), modes)
    }

    @Test fun theModeStandsFromTheWishToTheEnd() {
        refresh.wanted()
        assertEquals(listOf(true), modes, "the page's own request is made before the engine says that it begins")
        refresh.started("reload", isAsked = true)
        refresh.allThere()
        assertEquals(listOf(true, false), modes)
        refresh.started("next", isAsked = true)
        assertEquals(listOf(true, false), modes, "for one load")
    }

    @Test fun everyOtherEndPutsItBack() {
        val ends = mapOf<String, () -> Unit>(
            "a newer command, a stop, the end of the process" to { refresh.over() }, "it came to nothing" to { refresh.ended("reload") },
            "another load" to { refresh.started("link", isAsked = false) },
        )
        for ((what, end) in ends) {
            modes.clear()
            isUnderWay()
            end()
            assertEquals(listOf(true, false), modes, what)
            refresh.started("next", isAsked = true)
            assertEquals(listOf(true, false), modes, "$what, and the next load")
        }
    }

    @Test fun oneThatWasDeclinedIsNotTheNextLoads() {
        refresh.wanted()
        refresh.over()
        refresh.started("next", isAsked = true)
        assertEquals(listOf(true, false), modes)
    }

    /** The page before may still tell its end, or go on to a link. */
    @Test fun whatThePageBeforeDoesIsNotIts() {
        refresh.wanted()
        refresh.allThere()
        assertEquals(listOf(true), modes)
        refresh.started("link", isAsked = false)
        assertEquals(listOf(true, false), modes)
        refresh.started("reload", isAsked = true)
        assertEquals(listOf(true, false, true), modes)
    }

    @Test fun aSecondWishIsForItsOwnLoad() {
        isUnderWay()
        refresh.wanted()
        refresh.ended("reload")
        assertEquals(listOf(true), modes)
        refresh.started("the second", isAsked = true)
        refresh.ended("the second")
        assertEquals(listOf(true, false), modes)
    }

    @Test fun theEndOfAnotherLoadIsNotItsEnd() {
        isUnderWay()
        refresh.ended("the load before")
        assertEquals(listOf(true), modes)
    }
}
