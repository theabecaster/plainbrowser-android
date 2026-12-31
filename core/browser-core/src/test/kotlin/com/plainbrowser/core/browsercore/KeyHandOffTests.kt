package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class KeyHandOffTests {
    private val turns = ArrayDeque<() -> Unit>()
    private val done = mutableListOf<String>()
    private val keys = KeyHandOff { turns += it }

    @Test fun itWaitsForTheNextTurn() {
        keys.passOn { done += "page" }
        assertEquals(emptyList<String>(), done)
        turns.removeFirst()()
        assertEquals(listOf("page"), done)
        assertFalse(keys.settle())
    }

    @Test fun aKeyRunsItFirstAndOnce() {
        keys.passOn { done += "page" }
        assertTrue(keys.settle())
        turns.removeFirst()()
        assertEquals(listOf("page"), done)
    }

    @Test fun theLastOneCountsAndAsksForOneTurn() {
        keys.passOn { done += "first" }
        keys.passOn { done += "second" }
        assertEquals(1, turns.size)
        turns.removeFirst()()
        assertEquals(listOf("second"), done)
    }

    /** What it does may itself pass the keys on. */
    @Test fun oneFromInsideWaitsAgain() {
        keys.passOn { done += "first"; keys.passOn { done += "second" } }
        turns.removeFirst()()
        assertEquals(listOf("first"), done)
        turns.removeFirst()()
        assertEquals(listOf("first", "second"), done)
    }
}
