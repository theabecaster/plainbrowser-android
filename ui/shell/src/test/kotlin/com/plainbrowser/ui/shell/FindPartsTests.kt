package com.plainbrowser.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FindPartsTests {
    @Test fun theWordsComeBackOnTheSamePageAlone() {
        val last = LastFound(isPrivate = false)
        assertEquals("", last.on("https://example.com/a"))
        last.keep("paper", "https://example.com/a#top")
        assertEquals("paper", last.on("https://example.com/a"))
        assertEquals("a step inside the page", "paper", last.on("https://example.com/a#end"))
        assertEquals("", last.on("https://example.com/b"))
        assertEquals("", last.on(null))
        last.keep("", "https://example.com/a")
        assertEquals("what was erased stays so", "", last.on("https://example.com/a"))
        last.keep("lost", null)
        assertEquals("a page without an address", "", last.on(null))
    }

    @Test fun privateKeepsNoWords() {
        val last = LastFound(isPrivate = true)
        last.keep("paper", "https://example.com/a")
        assertEquals("", last.on("https://example.com/a"))
    }

    @Test fun thePagesMakeRoomOnceTheKeyboardHasArrived() {
        val room = RoomForKeyboard()
        assertFalse(room.told(900, isRising = true))
        assertEquals("the ground that it has not reached would show", 0, room.height)
        assertTrue(room.rests())
        assertEquals(900, room.height)
        assertFalse("it stands as it stood", room.rests())
    }

    @Test fun theyGrowAsItBeginsToGo() {
        val room = RoomForKeyboard()
        assertTrue("one that is there, or moves without a way", room.told(900, isRising = false))
        assertTrue(room.told(0, isRising = true))
        assertEquals(0, room.height)
        assertFalse(room.told(700, isRising = true))
        room.end()
        assertFalse("Find has closed on the way", room.rests())
        assertEquals(0, room.height)
    }

    @Test fun theCountGivesWayBeforeTheWords() {
        FindRoom(room = 200, count = 60, gap = 8, least = 72).run {
            assertTrue(showsCount)
            assertEquals(132, words)
        }
        assertTrue("to the last pixel", FindRoom(room = 140, count = 60, gap = 8, least = 72).showsCount)
        FindRoom(room = 139, count = 60, gap = 8, least = 72).run {
            assertFalse(showsCount)
            assertEquals(139, words)
        }
        FindRoom(room = 200, count = 0, gap = 8, least = 72).run {
            assertFalse(showsCount)
            assertEquals("without one there is no gap", 200, words)
        }
        assertEquals(0, FindRoom(room = -5, count = 0, gap = 8, least = 72).words)
    }
}
