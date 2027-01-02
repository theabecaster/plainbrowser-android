package com.plainbrowser.app

import com.plainbrowser.core.browsercore.GalleryAfterLastCard
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TabStore
import com.plainbrowser.core.browsercore.TabThumbnail
import kotlin.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the gallery's cards do to the tabs, and where its last card leads (`GalleryRules`). */
class GalleryTabsTests {
    private var time = 0L
    /** No two moments are the same: the order in which tabs were seen counts. */
    private val store = TabStore(now = { Instant.fromEpochSeconds(++time) })
    private val here = store.windows[0].id
    private val closing = TabClosing(here, { store }) { false }
    private val regular = GalleryTabs(here, isPrivate = false, closing) { store }
    private val private = GalleryTabs(here, isPrivate = true, closing) { store }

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

    /** The card looks for its picture again when the number is another. */
    @Test fun aCardHasTheNumberOfItsPicture() {
        val one = tab("one")
        assertNull(regular.tabs.single().picture)
        store.setThumbnail(TabThumbnail("one.jpg", 3), one)
        assertEquals(3, regular.tabs.single().picture)
    }

    @Test fun threeWaysBackFromPrivateLeaveOneEmptyTab() {
        val page = tab("one")
        val hidden = tab("hidden", isPrivate = true)
        regular.emptyOrNew()
        val empty = regular.selected
        assertEquals("beside the page", listOf(page, empty), regular.tabs.map { it.id })
        repeat(2) {
            store.select(hidden)
            regular.emptyOrNew()
            assertEquals(empty, regular.selected)
        }
        assertEquals(listOf(page, empty), regular.tabs.map { it.id })
        store.select(page)
        store.select(hidden)
        regular.emptyOrNew()
        assertEquals("the page was seen last, so a new one comes", 3, regular.tabs.size)
        assertFalse(regular.selected in listOf(page, empty))
    }

    @Test fun reopenBringsBackWhatThisCloseTookAndOnlyOnce() {
        val one = tab("one")
        val two = tab("two")
        val _ = tab("three")
        regular.close(one)
        regular.close(two)
        assertEquals(listOf(two), regular.reopen())
        assertEquals(listOf("two", "three"), regular.tabs.map { it.name })
        assertEquals(emptyList<TabID>(), regular.reopen())
    }

    @Test fun theOthersCloseAndComeBackTogether() {
        val tabs = listOf("one", "two", "three").map { tab(it) }
        val hidden = tab("hidden", isPrivate = true)
        val asked = regular.others(tabs[1])
        assertEquals(listOf(tabs[0], tabs[2]), asked)
        val late = tab("late")
        assertEquals(2, regular.closeOthers(tabs[1], asked))
        assertEquals("one that came since stays", listOf(tabs[1], late), regular.tabs.map { it.id })
        assertEquals(listOf(hidden), private.tabs.map { it.id })
        assertEquals(listOf(tabs[0], tabs[2]), regular.reopen().sortedBy(tabs::indexOf))
    }

    @Test fun otherPrivateTabsAreGoneForGood() {
        val before = tab("before")
        regular.close(before)
        val tabs = listOf("one", "two").map { tab(it, isPrivate = true) }
        assertEquals("not those of the close before it", 0, private.closeOthers(tabs[0], private.others(tabs[0])))
        assertEquals(listOf(tabs[0]), private.tabs.map { it.id })
        assertEquals(emptyList<TabID>(), private.reopen())
        assertEquals("the close before it is still there, and nothing else", listOf(before), store.recentlyClosed.flatMap { batch -> batch.tabs.map { it.entry.id } })
    }

    @Test fun aTabThatIsGoneAlreadyTakesNoOfferWithIt() {
        val one = tab("one")
        val two = tab("two")
        val _ = tab("three")
        regular.close(one)
        store.close(two)
        regular.close(two)
        assertEquals(listOf(one), regular.reopen())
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

    @Test fun aWholeListComesBackWhole() {
        val _ = tab("pinned").also { store.setPinned(true, it) }
        val names = listOf("one", "two").onEach { val _ = tab(it) }
        assertEquals("the pinned one stays", 2, regular.closable.size)
        regular.closeAll(regular.closable)
        assertEquals(listOf("pinned"), regular.tabs.map { it.name })
        assertEquals(2, regular.reopen().size)
        assertEquals(listOf("pinned") + names, regular.tabs.map { it.name })
        for (name in names) { val _ = tab(name, isPrivate = true) }
        assertEquals(2, private.closable.size)
        private.closeAll(private.closable)
        assertNull(private.closed)
    }

    @Test fun plainsOwnEmptyTabIsNothingToClose() {
        val _ = store.openFallback(here, isPrivate = false)
        assertEquals(emptyList<TabID>(), regular.closable)
    }

    @Test fun aClosedTabOfAnotherWindowComesBackThere() {
        assertFalse(regular.canReopen)
        val there = store.addWindow()
        val far = store.open(url = "https://far.example/", window = there)
        val _ = store.open(url = "https://rest.example/", window = there)
        store.close(far)
        assertTrue("closed in another window of the profile", regular.canReopen)
        assertFalse("private has no closed tabs", private.canReopen)
        assertEquals(emptyList<TabID>(), private.reopenLast())
        assertEquals(listOf(far), regular.reopenLast())
        assertEquals(there, store.windowID(far))
        assertFalse(regular.canReopen)
    }

    @Test fun theWindowsOwnLastCloseComesBackFirst() {
        val near = tab("near")
        store.close(near)
        val there = store.addWindow()
        val far = store.open(url = "https://far.example/", window = there)
        store.close(far)
        assertEquals(listOf(near), regular.reopenLast())
        assertEquals(listOf(far), regular.reopenLast())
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
