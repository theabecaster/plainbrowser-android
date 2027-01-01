package com.plainbrowser.ui.shell

import com.plainbrowser.core.browsercore.ChromeState
import com.plainbrowser.core.browsercore.ControlRules
import com.plainbrowser.core.browsercore.HeldPage
import com.plainbrowser.core.browsercore.Localized
import com.plainbrowser.core.browsercore.PageMarks
import com.plainbrowser.core.browsercore.PageOrigin
import com.plainbrowser.core.browsercore.SiteChoice
import com.plainbrowser.ui.designsystem.Menu
import com.plainbrowser.ui.designsystem.MenuItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The menu behind a long press on More, in each state. A row that can do nothing now stands in brackets. */
class TabsMenuTests {
    private val asked = mutableListOf<String>()
    private val actions = object : BrowserActions {
        override fun goTo(text: String) = false
        override fun back() = Unit
        override fun forward() = Unit
        override fun reload() = Unit
        override fun reloadFromOrigin() = Unit
        override fun stop() = Unit
        override fun previousTab() { asked += "previous" }
        override fun nextTab() { asked += "next" }
        override fun newTab() { asked += "new" }
        override fun showAllTabs() { asked += "all" }
        override fun reopenClosedTab() { asked += "reopen" }
        override val canReopen = false
        override fun closes() = others?.let { TabCloses(it, everyOne = it + 1, { asked += "close" }, { asked += "close others" }, { asked += "close all" }) }
        override fun copy(address: String) = Unit
        override fun site(choice: SiteChoice, of: PageOrigin) = null
        override fun held(address: String) = error("no row of this menu holds a page")
        override fun share(page: HeldPage) = Unit
        override fun marks(page: HeldPage, then: (PageMarks?) -> Unit) = Unit
        override fun setFavorite(page: HeldPage, isOne: Boolean) = {}
        override fun setSaved(page: HeldPage, isOne: Boolean) = {}
        override fun history(forward: Boolean) = emptyList<PageStep>()
    }

    /** The tabs beside the one on screen that the store would close. Null: there is no tab. */
    private var others: Int? = null
    private var question: Menu? = null
    private val words = object : MenuWords by Names {
        override fun read(word: Localized) = (listOf(word.english) + word.arguments).joinToString(" ")
    }
    private fun menu(state: ChromeState) = tabsMenu(words, ControlRules(state), actions) { question = it }.sections
    private fun said(state: ChromeState) = menu(state).map { section -> section.items.map { if (it.isEnabled) it.title else "[${it.title}]" } }
    private val page = ChromeState(hasTab = true, hasPage = true, isWebPage = true, listCount = 1)

    @Test fun rows() {
        assertEquals("no tab at all", listOf(listOf("new_tab")), said(ChromeState()))
        assertEquals("one", listOf(listOf("new_tab"), listOf("show_all_tabs")), said(page))
        val three = page.copy(listCount = 3, others = 2)
        assertEquals("the first of three", listOf(listOf("new_tab"), listOf("[previous_tab]", "next_tab", "show_all_tabs")), said(three.copy(hasNext = true)))
        assertEquals("the last", listOf(listOf("new_tab"), listOf("previous_tab", "[next_tab]", "show_all_tabs")), said(three.copy(hasPrevious = true)))
    }

    private fun closing(state: ChromeState) = menu(state).last().items.filterIsInstance<MenuItem.Action>()
    private val three = page.copy(listCount = 3, others = 2, closableInList = 3, closableOthers = 2)

    @Test fun whatIsClosedStandsLastInRed() {
        others = 0
        assertEquals(listOf("close_tab"), closing(page).map { it.title })
        others = 2
        val rows = closing(three)
        assertEquals(listOf("close_tab", "Close %lld Other Tabs 2", "Close All %lld Tabs 3"), rows.map { it.title })
        assertEquals(listOf("menu.closeTab", "menu.closeOtherTabs", "menu.closeAllTabs"), rows.map { it.id })
        assertTrue(rows.all { it.isDestructive })
        val private = closing(three.copy(isPrivate = true, hasClosed = true))
        assertEquals(listOf("close_tab", "Close %lld Other Private Tabs 2", "Close All %lld Private Tabs 3"), private.map { it.title })
        assertEquals("menu.closeAllPrivateTabs", private.last().id)
        others = 0
        assertEquals("the bar is older than the list", listOf("menu.closeTab", "menu.closeAllTabs"), closing(three).map { it.id })
        others = 3
        assertEquals("each row says how many it closes", listOf("Close %lld Other Tabs 3", "Close All %lld Tabs 4"), closing(three).drop(1).map { it.title })
        others = null
        assertEquals("no tab, nothing to close", listOf("new_tab"), menu(ChromeState()).flatMap { it.items }.map { it.title })
    }

    @Test fun aClosedTabComesBackButNotInPrivate() {
        others = 0
        val rows = menu(page.copy(hasClosed = true)).flatMap { it.items }.filterIsInstance<MenuItem.Action>()
        rows.firstOrNull { it.id == "menu.reopenClosedTab" }?.action?.invoke()
        assertEquals(listOf("reopen"), asked)
        assertTrue(menu(page.copy(hasClosed = true, isPrivate = true)).flatMap { it.items }.none { it.id == "menu.reopenClosedTab" })
    }

    /** One tab closes at once. More are asked about by what the row said, and nothing closes before the answer. */
    @Test fun severalTabsAreAskedAbout() {
        others = 1
        val two = page.copy(listCount = 2, others = 1, closableInList = 2, closableOthers = 1)
        val (one, other, all) = closing(two)
        one.action()
        other.action()
        assertEquals(listOf("close", "close others"), asked)
        assertNull(question)
        all.action()
        assertEquals(2, asked.size)
        fun answer() = question!!.sections.single().items.single() as MenuItem.Action
        assertEquals(all.title to "confirm.closeAllTabs", answer().run { title to id })
        answer().action()
        assertEquals("close all", asked.last())
        others = 2
        closing(three)[1].action()
        assertEquals("close all", asked.last())
        assertEquals("Close %lld Other Tabs 2" to "confirm.closeOtherTabs", answer().run { title to id })
        answer().action()
        assertEquals("close others", asked.last())
    }

    @Test fun eachDoesWhatItSays() {
        val items = menu(page.copy(listCount = 3, others = 2, hasPrevious = true, hasNext = true)).flatMap { it.items }
        for (item in items) (item as MenuItem.Action).action()
        assertEquals(listOf("menu.newTab", "menu.previousTab", "menu.nextTab", "menu.allTabs"), items.map { it.id })
        assertEquals(listOf("new", "previous", "next", "all"), asked)
    }
}
