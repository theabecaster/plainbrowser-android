package com.plainbrowser.engine.webwebview

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** What the script says of a real document: `WebViewWindowsTests`. */
class EmptyDocumentTests {
    private var isThere = true
    private val asked = ArrayDeque<(String?) -> Unit>()
    private var fillings = 0
    private val document = EmptyDocument({ isThere }, { _, answer -> asked += answer }) { fillings++ }

    private fun answer(isWritten: Boolean) = asked.removeFirst()("$isWritten")

    @Test fun itIsAskedOnceAtATimeAndAgainForWhatWasDrawnMeanwhile() {
        isThere = false
        document.look()
        assertEquals(0, asked.size, "nobody would answer")
        isThere = true
        document.look()
        document.look()
        assertEquals(1, asked.size)
        answer(false)
        assertEquals(1, asked.size, "it was drawn since")
        answer(false)
        assertEquals(0, asked.size)
        document.look()
        answer(true)
        assertFalse(document.isEmpty)
        document.look()
        assertEquals(1 to 0, fillings to asked.size)
    }

    @Test fun anAnswerIsAboutTheDocumentThatWasAsked() {
        document.look()
        document.isAnother()
        assertEquals(2, asked.size, "the next one is asked at once")
        answer(true)
        assertTrue(document.isEmpty, "the one before was written into")
        assertEquals(0, fillings)
        document.look()
        assertEquals(1, asked.size, "its own question is still open")
        answer(true)
        assertEquals(false to 1, document.isEmpty to fillings)
    }

    @Test fun theNextOneBeginsEmptyAgain() {
        document.look()
        answer(true)
        document.isAnother()
        assertTrue(document.isEmpty)
        answer(false)
        assertTrue(document.isEmpty)
        document.look()
        answer(true)
        assertEquals(false to 2, document.isEmpty to fillings)
    }
}
