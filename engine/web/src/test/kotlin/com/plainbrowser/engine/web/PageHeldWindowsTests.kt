package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.popupRetellAfterTap
import com.plainbrowser.engine.web.scripts.FrameDocument
import com.plainbrowser.engine.web.scripts.HeldPopup
import kotlin.time.TestTimeSource
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** From a window that the engine refused to the new tab. The rules themselves: `HeldPopupsTests`. */
class PageHeldWindowsTests {
    private val engine = FakeEngine()
    private val clock = TestTimeSource()
    private val shell = FakeShell()
    private val pool = EnginePool(engine, FakeTime(), shell, FakeProfiles().gate, mostPages = 2, clock = clock)
    private val window = pool.window(FakeWindow("A", engine.said))

    init {
        pool.prepare()
        engine.isThere()
        window.isSeen = true
    }

    @AfterEach fun end() = pool.end()

    /** A tab on the screen with a page of a.com, and its view. */
    private fun opener(isPrivate: Boolean = false): Pair<EngineTab, FakePage> {
        val tab = pool.makeTab(address = "https://a.com/", isPrivate = isPrivate)
        window.show(listOf(tab))
        val page = engine.pages.last()
        page.comes()
        page.events.began(document)
        return tab to page
    }

    private val document = FrameDocument("https://a.com", true, 1)
    private fun FakePage.wants(address: String) = events.heldBack(document, HeldPopup(address, ""))

    @Test fun anAllowedSitesOpensBesideItAndComesFromNobody() {
        shell.allowed += "a.com"
        val (tab, page) = opener()
        page.wants("https://b.com/pay")
        val (child, from) = shell.windows.single()
        assertTrue(from === tab)
        assertEquals("https://b.com/pay", child.state.value.address, "where it goes shows at once")
        assertTrue(child.state.value.isLoading)
        val view = engine.pages.last()
        assertEquals("https://b.com/pay", view.address)
        assertTrue(view.isNobodys)
        view.comes()
        view.events.began(document)
        // It is there: from now on the person's own reload is one.
        child.load("https://b.com/pay")
        assertFalse(view.isNobodys)
        window.show(listOf(child))
        shell.allowed += "b.com"
        view.wants("https://c.com/")
        assertEquals(1, shell.windows.size, "one that opened by itself opens none by itself")
    }

    /** The page sheet's row goes by it. */
    @Test fun theTabSaysHowManyWereHeld() {
        val (tab, page) = opener()
        assertEquals(0, tab.heldPopups.value)
        page.wants("https://b.com/1")
        page.wants("https://b.com/2")
        assertEquals(2, tab.heldPopups.value)
        page.events.ended(document)
        assertEquals(0, tab.heldPopups.value)
    }

    /** It waits for a place, or its view went before its page was there. */
    @Test fun oneThatIsLoadedLaterStillComesFromNobody() {
        shell.allowed += "a.com"
        val (_, page) = opener()
        page.wants("https://b.com/pay")
        val child = shell.windows.single().first
        engine.pages.last().events.died()
        engine.said.clear()
        window.show(listOf(child))
        assertTrue(engine.pages.last().isNobodys)
        val name = engine.pages.last().name
        assertEquals(listOf("$name into A, pane 0", "$name loads https://b.com/pay"), engine.said.filter { " into " in it || " loads " in it }, "its place gives it a size, and a page needs that")
        engine.pages.last().events.died()
        child.load("https://b.com/pay")
        assertFalse(engine.pages.last().isNobodys, "the person asks for it")
    }

    /** Its page may go on in the background, for music or a call. */
    @Test fun nothingOpensAndNothingIsSaidInAWindowThatNobodySees() {
        val (_, page) = opener()
        window.isSeen = false
        page.wants("https://a.com/1")
        assertEquals(0, shell.notices.size)
        shell.allowed += "a.com"
        page.wants("https://a.com/2")
        assertEquals(0, shell.windows.size)
        window.isSeen = true
        page.wants("https://a.com/3")
        assertEquals("https://a.com/3", shell.windows.single().first.state.value.address)
    }

    @Test fun onceItsPageWasThereItComesBackLikeAnyOther() {
        shell.allowed += "a.com"
        val (_, page) = opener()
        page.wants("https://b.com/pay")
        val child = shell.windows.single().first
        val view = engine.pages.last()
        view.comes()
        view.events.died()
        window.show(listOf(child))
        val next = engine.pages.last()
        assertTrue(next !== view)
        assertEquals("https://b.com/pay", next.address)
        assertFalse(next.isNobodys)
    }

    @Test fun afterAnEndOfPlainItIsLikeAnyOther() {
        shell.allowed += "a.com"
        val (_, page) = opener()
        page.wants("https://b.com/pay")
        val child = shell.windows.single().first
        assertNull(child.restoration(), "no page of it was there")
        val next = pool.makeTab(address = child.state.value.address, isAwaited = true)
        window.show(listOf(next))
        next.comesBack(null)
        assertEquals("https://b.com/pay", engine.pages.last().address)
        assertFalse(engine.pages.last().isNobodys)
    }

    @Test fun openIsThePersonsWish() {
        val (tab, page) = opener()
        page.wants("https://b.com/pay")
        assertEquals(0, shell.windows.size)
        assertTrue(shell.notices.single().open())
        assertTrue(shell.windows.single().second === tab)
        assertEquals("https://b.com/pay", engine.pages.last().address)
        assertFalse(engine.pages.last().isNobodys)
    }

    @Test fun aTabWithoutAPlaceIsClosed() {
        shell.allowed += "a.com"
        shell.takesWindows = false
        val (_, page) = opener()
        page.wants("https://b.com/pay")
        assertEquals(1, engine.pages.size, "no view was made for it, and nothing was loaded")
    }

    @Test fun aNoticeGoesWithItsPageAndWithItsPlaceOnTheScreen() {
        val (tab, page) = opener()
        page.wants("https://a.com/1")
        val first = shell.notices.single()
        page.events.ended(document)
        assertEquals(0, shell.notices.size)
        assertFalse(first.open())
        page.events.began(document)
        page.wants("https://a.com/2")
        assertEquals(1, shell.notices.size)
        window.show(listOf(pool.makeTab()))
        assertEquals(0, shell.notices.size, "another tab is there")
        window.show(listOf(tab))
        assertEquals(0, shell.notices.size)
        page.events.tapped()
        clock += FixedChoices.popupRetellAfterTap
        page.wants("https://a.com/3")
        assertEquals(listOf(2), shell.notices.map { it.count }, "a tap makes it be told again")
        pool.close(tab)
        assertEquals(0, shell.notices.size)
    }

    @Test fun whatAPrivateTabAllowsStaysThere() {
        val (tab, page) = opener(isPrivate = true)
        page.wants("https://a.com/1")
        assertTrue(shell.notices.single().allow())
        assertEquals(emptySet<String>(), shell.allowed)
        val child = shell.windows.single().first
        assertTrue(child.isPrivate)
        window.show(listOf(tab))
        page.wants("https://a.com/2")
        assertEquals(2, shell.windows.size, "it is allowed now")
        listOf(tab, child, shell.windows[1].first).forEach(pool::close)
        pool.endPrivateSession()
        assertEquals(1, shell.sessionsEnded)
        assertFalse("a.com" in shell.popupSites.of(isPrivate = true))
    }
}
