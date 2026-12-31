package com.plainbrowser.ui.designsystem

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What pops up on its own waits while a menu is open (MenuPresenceTests.swift). */
class MenuPresenceTests {
    @Test fun aWaiterGoesOnOnceTheLastMenuEnds() = runBlocking {
        val first = Any()
        val second = Any()
        MenuPresence.opened(first)
        MenuPresence.opened(second)
        var wentOn = false
        val waiter = async { MenuPresence.untilClosed(); wentOn = true }
        yield()
        MenuPresence.ended(Any())
        yield()
        assertFalse("a token that never opened changes nothing", wentOn)
        MenuPresence.ended(first)
        yield()
        assertFalse("one menu is still open", wentOn)
        MenuPresence.ended(second)
        waiter.await()
        assertTrue(wentOn && !MenuPresence.isOpen)
        MenuPresence.untilClosed()
    }

    @Test fun aWaitThatIsDroppedHoldsNothing() = runBlocking {
        val menu = Any()
        MenuPresence.opened(menu)
        val waiter = launch { MenuPresence.untilClosed() }
        yield()
        assertEquals(1, MenuPresence.waiting)
        waiter.cancelAndJoin()
        assertEquals("it is forgotten", 0, MenuPresence.waiting)
        assertTrue(MenuPresence.isOpen)
        MenuPresence.ended(menu)
        assertFalse(MenuPresence.isOpen)
    }

    /** A wait may be dropped on any thread, while the main one ends the menu. */
    @Test fun droppedOnAnotherThreadAsTheMenuEnds() = runBlocking {
        repeat(300) {
            val menu = Any()
            MenuPresence.opened(menu)
            val waiters = List(40) { launch(Dispatchers.Unconfined) { MenuPresence.untilClosed() } }
            val other = launch(Dispatchers.Default) { waiters.forEach { it.cancel() } }
            MenuPresence.ended(menu)
            other.join()
            waiters.joinAll()
            assertEquals(0, MenuPresence.waiting)
        }
    }

    @Test fun twoEqualThingsAreTwoMenus() {
        val one = listOf(1)
        val other = ArrayList(one)
        MenuPresence.opened(one)
        MenuPresence.ended(other)
        assertTrue(MenuPresence.isOpen)
        MenuPresence.ended(one)
        assertFalse(MenuPresence.isOpen)
    }
}
