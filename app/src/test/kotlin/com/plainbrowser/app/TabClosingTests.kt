package com.plainbrowser.app

import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TabStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** What a close leaves on the screen, and what it can bring back. Which tabs a batch takes: `CloseOtherTabsTests`. */
class TabClosingTests {
    private val store = TabStore()
    private val here = store.windows[0].id
    private val wentOn = mutableSetOf<TabID>()
    private val closing = TabClosing(here, { store }) { it in wentOn }

    private fun tab(name: String?, opener: TabID? = null, isPrivate: Boolean = false) =
        store.open(url = name?.let { "https://$it.example/" }, title = name, window = here, opener = opener, isPrivate = isPrivate)
    private fun closeAll(isPrivate: Boolean) = closing.closeAll(isPrivate, store.tabsToClose(here, isPrivate))
    private val shown get() = store.selectedTabID(here)?.let { store.tabs[it]?.title }

    /** In the list: opener, child, neighbour. */
    private fun family(): TabID {
        val opener = tab("opener")
        val _ = tab("neighbour")
        store.select(opener)
        return tab("child", opener)
    }

    @Test fun aChildOnItsFirstPageGivesWayToItsOpener() {
        val _ = closing.close(family())
        assertEquals("opener", shown)
    }

    @Test fun aChildThatWentOnGivesWayToItsNeighbour() {
        val child = family()
        wentOn += child
        val _ = closing.close(child)
        assertEquals("neighbour", shown)
    }

    @Test fun onlyAPageComesBack() {
        val page = tab("page")
        val batch = closing.close(page)
        assertEquals(listOf(page), store.recentlyClosed.single { it.id == batch }.tabs.map { it.entry.id })
        assertNull("an empty tab: not the close before it", closing.close(tab(null)))
        assertNull(closing.close(tab("hidden", isPrivate = true)))
        assertNull("gone already", closing.close(page))
    }

    @Test fun theOthersCloseAsOneAndOnlyThoseThatWereNamed() {
        val one = tab("one")
        val kept = tab("kept")
        val three = tab("three")
        val named = store.otherTabs(closedByCloseOthersOn = kept)
        val late = tab("late")
        val batch = closing.closeOthers(kept, named)
        assertEquals(listOf(one, three), store.recentlyClosed.single { it.id == batch }.tabs.map { it.entry.id })
        assertEquals(listOf(kept, late), store.tabs(here).map { it.id })
    }

    @Test fun allOfAListCloseAndTheOtherListStays() {
        for (name in listOf("one", "two")) { val _ = tab(name) }
        val hidden = tab("hidden", isPrivate = true)
        assertNotNull(closeAll(isPrivate = false))
        assertEquals("the private screen stays", hidden, store.selectedTabID(here))
        assertNull(closeAll(isPrivate = true))
        assertNull(store.selectedTabID(here))
    }

    @Test fun aPinnedTabStaysAndShows() {
        store.setPinned(true, tab("pinned"))
        for (name in listOf("one", "two")) { val _ = tab(name) }
        val batch = closeAll(isPrivate = false)
        assertEquals(2, store.recentlyClosed.single { it.id == batch }.tabs.size)
        assertEquals("pinned", shown)
    }

    @Test fun aTabThatCameAfterTheQuestionStaysAndShows() {
        val named = listOf("one", "two").map { tab(it) }
        val _ = tab("late")
        store.select(named[0])
        val batch = closing.closeAll(isPrivate = false, named)
        assertEquals(named, store.recentlyClosed.single { it.id == batch }.tabs.map { it.entry.id })
        assertEquals("late", shown)
    }
}
