package com.plainbrowser.spike.engine

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AwaitedTest {
    private var begun = 0
    private val both = Awaited("painted", "finished") { begun++ }

    @Test fun `it begins once, with the last one, in either order`() {
        both.came("finished")
        assertEquals(0, begun)
        both.came("painted")
        both.came("painted")
        both.came("finished")
        assertEquals(1, begun)
    }

    /** As from an engine that says of no painting for a page of colours alone. */
    @Test fun `it says what did not come`() {
        both.came("finished")
        both.came("finished")
        assertEquals(listOf("painted"), both.missing)
        assertEquals(0, begun)
    }
}
