package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class FirstFrameTests {
    private val done = mutableListOf<String>()

    @Test fun whatWaitsRunsOnceInOrderAfterTheFrame() {
        val frame = FirstFrame()
        frame.after { done += "first ${frame.isDrawn}" }
        frame.after { done += "second"; frame.after { done += "from the second" } }
        assertEquals(emptyList<String>(), done)
        frame.drawn()
        frame.drawn()
        assertEquals(listOf("first true", "second", "from the second"), done)
        frame.after { done += "late" }
        assertEquals("late", done.last())
    }

    /** One window opened beside another, or after a push started the process: it waits for its own. */
    @Test fun eachWindowHasItsOwn() {
        val first = FirstFrame().apply { drawn() }
        val second = FirstFrame()
        second.after { done += "second" }
        assertEquals(listOf(true, false), listOf(first.isDrawn, second.isDrawn))
        assertEquals(emptyList<String>(), done)
    }
}
