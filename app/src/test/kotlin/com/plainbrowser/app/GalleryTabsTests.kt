package com.plainbrowser.app

import com.plainbrowser.core.browsercore.GalleryAfterLastCard
import com.plainbrowser.core.browsercore.TabStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** What the gallery's cards do to the tabs, and where its last card leads (`GalleryRules`). */
class GalleryTabsTests {
    private val store = TabStore()
    private val here = store.windows[0].id
    private val regular = GalleryTabs(here, isPrivate = false) { store }
    private val private = GalleryTabs(here, isPrivate = true) { store }

    private fun tab(name: String?, isPrivate: Boolean = false) =
        store.open(url = name?.let { "https://$it.example/" }, title = name, window = here, isPrivate = isPrivate)

    @Test fun eachListShowsItsOwnTabsOfThisWindow() {
        val one = tab("one")
        val hidden = tab("hidden", isPrivate = true)
        val _ = store.open(url = "https://away.example/", window = store.addWindow())
        val two = tab("two")
        assertEquals(listOf(one, two), regular.tabs.map { it.id })
        assertEquals(listOf(hidden), private.tabs.map { it.id })
        assertEquals(two, regular.selected)
    }

    @Test fun aTabThatDidNotChangeIsTheSameCard() {
        val one = tab("one")
        val _ = tab("two")
        val before = regular.tabs
        store.updatePage(one, "https://one.example/next", "Next")
        val after = regular.tabs
        assertEquals("Next", after[0].name)
        assertSame(before[1], after[1])
    }

    @Test fun reopenBringsBackWhatThisCloseTookAndOnlyOnce() {
        val one = tab("one")
        val two = tab("two")
        val _ = tab("three")
        regular.close(one)
        regular.close(two)
        assertEquals(two, regular.reopen())
        assertEquals(listOf("two", "three"), regular.tabs.map { it.name })
        assertNull(regular.reopen())
    }

    @Test fun aTabThatIsGoneAlreadyTakesNoOfferWithIt() {
        val one = tab("one")
        val two = tab("two")
        val _ = tab("three")
        regular.close(one)
        store.close(two)
        regular.close(two)
        assertEquals(one, regular.reopen())
    }

    @Test fun anEmptyOrAPrivateTabLeavesNothingToReopen() {
        val page = tab("page")
        val _ = tab("other")
        regular.close(page)
        assertNotNull(regular.closed)
        val empty = tab(null)
        regular.close(empty)
        assertNull("not the close before it", regular.closed)
        val hidden = tab("hidden", isPrivate = true)
        private.close(hidden)
        assertNull(private.closed)
    }

    @Test fun newTabIsOneMoreUnlessPlainsOwnEmptyTabIsAllThereIs() {
        val own = store.openFallback(here, isPrivate = false)
        assertEquals("it is no tab", emptyList<Any>(), regular.tabs)
        regular.new()
        assertEquals(listOf(own), regular.tabs.map { it.id })
        regular.new()
        assertEquals(2, regular.tabs.size)
        assertEquals(regular.tabs.last().id, regular.selected)
    }

    @Test fun itOpensOnTheListOfTheTabOnScreen() {
        assertNull("no tab at all", GalleryTabs.listToOpen(store, here))
        val _ = tab("one")
        val hidden = tab("hidden", isPrivate = true)
        assertEquals(true, GalleryTabs.listToOpen(store, here))
        private.close(hidden)
        assertEquals(false, GalleryTabs.listToOpen(store, here))
    }

    @Test fun theLastCardOfTheWindowsOwnListLeavesItsScreenAtRest() {
        regular.close(tab("one"))
        assertEquals(GalleryAfterLastCard.OpenScreenTab, regular.afterLastCard(showsPrivate = false))
    }

    @Test fun theLastCardOfTheOtherListLeadsWhereTabsAre() {
        val hidden = tab("hidden", isPrivate = true)
        val one = tab("one")
        regular.close(one)
        assertEquals(GalleryAfterLastCard.SwitchList, regular.afterLastCard(showsPrivate = true))
        private.close(hidden)
        assertEquals("nothing is left", GalleryAfterLastCard.Search, regular.afterLastCard(showsPrivate = true))
    }
}
