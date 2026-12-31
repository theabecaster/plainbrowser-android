package com.plainbrowser.engine.web

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class PageGroundTests {
    private val ground = PageGround<Any>()
    private val page = Any()

    @Test fun aColourIsOpaque() {
        assertNull(ground.of(page))
        ground.told(page, "\"#0a0b0c\"")
        assertEquals(0xFF0A0B0C.toInt(), ground.of(page))
        ground.told(page, "\"#ffffff\"")
        assertEquals(-1, ground.of(page))
    }

    @Test fun anythingElseIsNone() {
        for (json in listOf("null", "1", "\"#fff\"", "\"#0a0b0c0d\"", "\"#0A0B0C\"", "\"red\"", "#0a0b0c", "[\"#0a0b0c\"]", "\"#0a0b0c\" ", "")) {
            ground.told(page, "\"#0a0b0c\"")
            ground.told(page, json)
            assertNull(ground.of(page), json)
        }
    }

    @Test fun itGoesWithItsDocument() {
        ground.told(page, "\"#0a0b0c\"")
        assertNull(ground.of(Any()))
        assertNull(ground.of(null))
        assertEquals(0xFF0A0B0C.toInt(), ground.of(page))
    }
}
