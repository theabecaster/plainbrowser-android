package com.plainbrowser.ui.designsystem

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a menu does from its opening to its end, without a view. */
class MenuTurnsTests {
    private val said = mutableListOf<String>()
    private var left: (() -> Unit)? = null

    private val paper = object : MenuPaper {
        override fun arrive() { said += "arrive" }
        override fun show(page: MenuPage, change: MenuChange) { said += "$change ${page.title} ${page.sections.flatMap { it.items }.map { it.title }}" }
        override fun leave(gone: () -> Unit) { said += "leave"; left = gone }
    }
    private val turns = MenuTurns(paper) { said += "closed" }

    private fun does(title: String, id: String? = null, stays: Boolean = false, isEnabled: Boolean = true) =
        MenuItem.Action(title, id = id, keepsOpen = stays, isEnabled = isEnabled) { said += "does $title" }

    private val copy = does("Copy")
    private val faster = does("Faster", stays = true)
    private val speed = MenuItem.More("Speed", listOf(MenuSection(listOf(faster))), id = "speed")
    private val menu = Menu(listOf(MenuSection(listOf(copy, speed))), title = "Page")

    @After fun nothingStaysOpen() {
        turns.end()
        assertFalse(MenuPresence.isOpen)
    }

    private fun open() { turns.open(menu); said.clear() }

    @Test fun itShowsItsFirstPageAsItComes() {
        turns.open(menu)
        assertEquals(listOf("Fresh Page [Copy, Speed]", "arrive"), said)
        assertTrue(turns.isOpen && MenuPresence.isOpen)
    }

    @Test fun aChoiceSendsItAwayAndHappensOnce() {
        open()
        turns.choose(copy)
        turns.choose(copy)
        assertEquals(listOf("leave", "does Copy"), said)
        assertTrue("what pops up by itself waits until it is gone", MenuPresence.isOpen)
        left!!()
        assertEquals("closed", said.last())
        assertFalse(MenuPresence.isOpen)
    }

    @Test fun aChoiceThatStaysHappensEachTime() {
        open()
        turns.choose(speed)
        turns.choose(faster)
        turns.choose(faster)
        assertEquals(listOf("Deeper Speed [Faster]", "does Faster", "does Faster"), said)
        assertTrue(turns.isOpen)
    }

    @Test fun aDimmedChoiceDoesNothing() {
        val dimmed = does("Zoom Out", isEnabled = false)
        turns.open(Menu(listOf(MenuSection(listOf(dimmed)))))
        said.clear()
        turns.choose(dimmed)
        assertEquals(emptyList<String>(), said)
        assertTrue(turns.isOpen)
    }

    @Test fun aRowOfAnotherPageDoesNothing() {
        open()
        turns.choose(faster)
        assertEquals(emptyList<String>(), said)
        turns.choose(speed)
        said.clear()
        turns.choose(copy)
        assertEquals(emptyList<String>(), said)
    }

    @Test fun theHeadOfAPageLeadsBack() {
        open()
        assertFalse(turns.back())
        turns.choose(speed)
        said.clear()
        assertTrue(turns.back())
        assertEquals(listOf("Back Page [Copy, Speed]"), said)
        assertFalse(turns.back())
    }

    @Test fun newChoicesTakeThePlaceOfThePageThatIsOpen() {
        open()
        turns.choose(speed)
        said.clear()
        turns.change(Menu(listOf(MenuSection(listOf(MenuItem.More("Speed 2×", listOf(MenuSection(listOf(does("Slower")))), id = "speed")))), title = "Page"))
        assertEquals(listOf("Same Speed 2× [Slower]"), said)
    }

    @Test fun aPageThatIsGoneGivesWayToTheOneAboveIt() {
        open()
        turns.choose(speed)
        said.clear()
        turns.change(Menu(listOf(MenuSection(listOf(copy))), title = "Page"))
        assertEquals(listOf("Back Page [Copy]"), said)
        assertFalse(turns.back())
    }

    @Test fun aMenuWithNothingLeftGoes() {
        open()
        turns.change(Menu(emptyList()))
        assertEquals(listOf("leave"), said)
    }

    @Test fun aMenuWithNothingInItNeverComes() {
        turns.open(Menu(listOf(MenuSection(emptyList()))))
        assertEquals(listOf("closed"), said)
        assertFalse(turns.isOpen || MenuPresence.isOpen)
    }

    @Test fun oneOnItsWayOutTakesNothing() {
        open()
        turns.close()
        said.clear()
        turns.choose(copy)
        turns.choose(speed)
        turns.change(menu)
        turns.close()
        assertFalse(turns.back())
        assertEquals(emptyList<String>(), said)
    }

    @Test fun anotherThatOpensEndsTheOneThatLeaves() {
        open()
        turns.close()
        val late = left!!
        turns.open(menu)
        assertEquals(listOf("leave", "closed", "Fresh Page [Copy, Speed]", "arrive"), said)
        late()
        assertTrue("the end of the first is not the second's", turns.isOpen && MenuPresence.isOpen)
        assertEquals(1, said.count { it == "closed" })
    }

    @Test fun itsWindowGoes() {
        open()
        turns.end()
        turns.end()
        assertEquals(listOf("closed"), said)
        assertFalse(MenuPresence.isOpen)
    }

    @Test fun aChoiceMayOpenTheNextMenu() {
        val next = Menu(listOf(MenuSection(listOf(copy))), title = "Next")
        val opens = MenuItem.Action("Open") { turns.open(next) }
        turns.open(Menu(listOf(MenuSection(listOf(opens)))))
        said.clear()
        turns.choose(opens)
        assertEquals(listOf("leave", "closed", "Fresh Next [Copy]", "arrive"), said)
        assertTrue(turns.isOpen)
    }

    /** Who waited for the end opens a menu at once: the old one is put away before, or it would take the new one with it. */
    @Test fun whoWaitedForItsEndMayOpenTheNext() {
        open()
        turns.close()
        said.clear()
        val waits = CoroutineScope(Dispatchers.Unconfined).launch { MenuPresence.untilClosed(); turns.open(menu) }
        left!!()
        assertTrue(waits.isCompleted)
        assertEquals(listOf("closed", "Fresh Page [Copy, Speed]", "arrive"), said)
        assertTrue(turns.isOpen && MenuPresence.isOpen)
    }

    /** One takes the place of another: for who waits there was no moment without a menu. */
    @Test fun betweenTwoNobodyWhoWaitsComesIn() {
        open()
        val waits = CoroutineScope(Dispatchers.Unconfined).launch { MenuPresence.untilClosed() }
        turns.open(menu)
        assertFalse(waits.isCompleted)
        turns.end()
        assertTrue(waits.isCompleted)
    }

    /** What an opening needs is set after the end of the one before it, and before anything of its own. */
    @Test fun itsOwnThingsComeAfterTheEndOfTheLast() {
        open()
        turns.open(menu) { said += "begins" }
        assertEquals(listOf("closed", "begins", "Fresh Page [Copy, Speed]", "arrive"), said)
    }

    @Test fun aRowIsFoundByItsNameForAPlaceMark() {
        open()
        assertNull(turns.found("copy"))
        assertSame(speed, turns.found("speed"))
        turns.choose(speed)
        assertNull("a mark is for the page on screen", turns.found("speed"))
    }
}
