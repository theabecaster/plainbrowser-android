package com.plainbrowser.ui.shell

import com.plainbrowser.core.browsercore.ChromeState
import com.plainbrowser.core.browsercore.ControlRules
import com.plainbrowser.core.browsercore.HeldPage
import com.plainbrowser.core.browsercore.PageMarks
import com.plainbrowser.core.browsercore.PageOrigin
import com.plainbrowser.core.browsercore.SiteChoice
import com.plainbrowser.ui.designsystem.MenuItem
import org.junit.Assert.assertEquals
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
        override fun copy(address: String) = Unit
        override fun site(choice: SiteChoice, of: PageOrigin) = null
        override fun held(address: String) = error("no row of this menu holds a page")
        override fun share(page: HeldPage) = Unit
        override fun marks(page: HeldPage, then: (PageMarks?) -> Unit) = Unit
        override fun setFavorite(page: HeldPage, isOne: Boolean) = {}
        override fun setSaved(page: HeldPage, isOne: Boolean) = {}
        override fun history(forward: Boolean) = emptyList<PageStep>()
    }

    private fun menu(state: ChromeState) = tabsMenu(Names, ControlRules(state), actions).sections
    private fun said(state: ChromeState) = menu(state).map { section -> section.items.map { if (it.isEnabled) it.title else "[${it.title}]" } }
    private val page = ChromeState(hasTab = true, hasPage = true, isWebPage = true, listCount = 1)

    @Test fun rows() {
        assertEquals("no tab at all", listOf(listOf("new_tab")), said(ChromeState()))
        assertEquals("one", listOf(listOf("new_tab"), listOf("show_all_tabs")), said(page))
        val three = page.copy(listCount = 3, others = 2)
        assertEquals("the first of three", listOf(listOf("new_tab"), listOf("[previous_tab]", "next_tab", "show_all_tabs")), said(three.copy(hasNext = true)))
        assertEquals("the last", listOf(listOf("new_tab"), listOf("previous_tab", "[next_tab]", "show_all_tabs")), said(three.copy(hasPrevious = true)))
    }

    @Test fun eachDoesWhatItSays() {
        val items = menu(page.copy(listCount = 3, others = 2, hasPrevious = true, hasNext = true)).flatMap { it.items }
        for (item in items) (item as MenuItem.Action).action()
        assertEquals(listOf("menu.newTab", "menu.previousTab", "menu.nextTab", "menu.allTabs"), items.map { it.id })
        assertEquals(listOf("new", "previous", "next", "all"), asked)
    }
}
