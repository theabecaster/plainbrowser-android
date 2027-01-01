package com.plainbrowser.engine.web

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PagePickTests {
    private val picks = PagePick()
    private val step = HistoryStep("B", "https://b/", -2, Any())

    @Test fun theNewestAloneIsOpen() {
        val first = picks.begin(step, "https://c/", 3)
        assertTrue(picks.isOpen(first))
        val second = picks.begin(step, "https://c/", 3)
        assertFalse(picks.isOpen(first))
        assertTrue(picks.isOpen(second))
        picks.drop()
        assertFalse(picks.isOpen(second))
    }

    /** The phone tests run them. Here: each of the four proofs is in them, and an address cannot end its own text. */
    @Test fun theScriptsProveWhereTheyStand() {
        val pick = picks.begin(step, "https://c/\"\\\u2028", 3)
        val stands = """location.href === "https://c/\u0022\u005c\u2028" && history.length === 3"""
        assertEquals("$stands ? String(globalThis.navigation?.currentEntry?.key) : null", pick.question)
        assertEquals("$stands && String(globalThis.navigation?.currentEntry?.key) === \"k\" && Date.now() < 99 && (history.go(-2), true)", pick.move("\"k\"", 99))
    }
}
