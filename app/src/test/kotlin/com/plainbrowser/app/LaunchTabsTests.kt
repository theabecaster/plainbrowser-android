package com.plainbrowser.app

import com.plainbrowser.core.browsercore.Profile
import com.plainbrowser.core.browsercore.TabEntry
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TabSession
import com.plainbrowser.core.browsercore.TabStore
import com.plainbrowser.core.browsercore.WindowSession
import com.plainbrowser.core.browsercore.WindowTable
import com.plainbrowser.core.browsercore.joining
import com.plainbrowser.core.browsercore.openerOf
import java.util.UUID
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LaunchTabsTests {
    private var now = Instant.fromEpochSeconds(1_798_000_000)
    private val store = TabStore(now = { now += 1.seconds; now })
    private val window = store.windows[0].id
    private fun open(name: String, isPrivate: Boolean = false) = store.open("https://$name.example/", window = window, isPrivate = isPrivate)
    private fun entered(isPrivate: Boolean = false, isFreshSearch: Boolean = true) =
        store.tabForEntered(window, isPrivate, isFreshSearch) { store.tabs[it]?.url == null }

    /** Neither the last in the list nor a private one. */
    @Test fun theOrdinaryTabSeenLast() {
        val heron = open("heron")
        val egret = open("egret")
        assertEquals(egret, store.seenLast(window))
        store.select(heron)
        val _ = open("bittern", isPrivate = true)
        assertEquals(heron, store.seenLast(window))
    }

    @Test fun afterALaunchsSearchThePageStays() {
        val heron = open("heron")
        val fresh = entered()
        assertEquals(listOf(heron, fresh), store.tabs(window).map { it.id })
        assertEquals(heron, store.openerOf(store.tabs.getValue(fresh)))
        assertEquals(fresh, store.selectedTabID(window))
    }

    /** Entered before the stored tabs are there or after: the page under the search is its opener. The window may have taken the stored one of its task. */
    @Test fun thePageUnderTheSearchIsTheOpenerWhicheverComesFirst() {
        val (shown, seen) = List(2) { TabEntry(url = "https://$it.example/", createdAt = now, lastActiveAt = now + it.seconds) }
        for (panes in listOf(listOf(shown.id), listOf(null))) for (isTaken in listOf(false, true)) for (isLate in listOf(false, true)) {
            val stored = if (isTaken) UUID.randomUUID() else window
            val saved = TabSession(listOf(WindowSession(stored, listOf(shown.id, seen.id), panes, 0)), listOf(shown, seen), profiles = listOf(Profile.personal))
            fun TabStore.join() = joining(saved, listOfNotNull(WindowTable.Take(window, stored).takeIf { isTaken })) { TabStore(it) }
            fun TabStore.enter() = tabForEntered(window, isPrivate = false, isFreshSearch = true) { tabs[it]?.url == null }
            val early = TabStore().also { it.addWindow(window) }
            val case = "$panes, $isTaken, $isLate"
            val fresh: TabID
            val store = if (isLate) { fresh = early.enter(); early.join() } else early.join().also { store ->
                if (store.selectedTabID(window) == null) store.select(store.seenLast(window)!!)
                fresh = store.enter()
            }
            val page = if (panes[0] == null) seen.id else shown.id
            assertEquals(case, page, store.openerOf(store.tabs.getValue(fresh)))
            assertEquals(case, listOf(shown.id, seen.id).flatMap { if (it == page) listOf(it, fresh) else listOf(it) }, store.tabs(window).map { it.id })
            assertEquals(case, fresh, store.selectedTabID(window))
        }
    }

    /** Whoever went on, or opened the tab in another way, has no page to go back to. */
    @Test fun noOtherEarlyTabGetsTheStoredPageForItsOpener() {
        val page = TabEntry(url = "https://heron.example/", createdAt = now)
        val saved = TabSession(listOf(WindowSession(window, listOf(page.id), listOf(page.id), 0)), listOf(page), profiles = listOf(Profile.personal))
        fun start() = TabStore().also { it.addWindow(window) }
        val early = start()
        val wentOn = early.tabForEntered(window, isPrivate = false, isFreshSearch = true) { false }
        early.forgetOpener(wentOn)
        val link = early.open("https://egret.example/", window = window)
        val store = early.joining(saved, emptyList()) { TabStore(it) }
        assertEquals(listOf(null, null), listOf(wentOn, link).map { store.tabs.getValue(it).openerID })

        val alone = start()
        val private = alone.tabForEntered(window, isPrivate = true, isFreshSearch = true) { false }
        assertNull(alone.joining(saved, emptyList()) { TabStore(it) }.tabs.getValue(private).openerID)
    }

    @Test fun otherwiseThePageGivesWay() {
        val heron = open("heron")
        assertEquals(heron, entered(isFreshSearch = false))
    }

    @Test fun anEmptyTabIsTaken() {
        val empty = store.open(window = window)
        assertEquals(empty, entered())
    }

    @Test fun withoutATabThereIsANewOneInTheWindowsMode() {
        val tab = entered(isPrivate = true)
        assertEquals(listOf(tab), store.tabs(window, isPrivate = true).map { it.id })
    }

    /** What was entered comes only now. */
    private fun comes(own: TabID?, isPrivate: Boolean = false, now: Boolean = isPrivate, isFreshSearch: Boolean = false) =
        store.tabForEntered(EnteredPlace(window, own, isPrivate, isFreshSearch), now) { store.tabs[it]?.url == null }

    @Test fun whatComesLateStaysWithItsTab() {
        val heron = open("heron")
        assertEquals("still in front", heron, comes(heron))
        val egret = open("egret")
        assertEquals(heron, comes(heron))
        assertEquals("nothing comes to the front for it", egret, store.selectedTabID(window))
        assertNull("its page stays, and no tab opens behind another one", comes(heron, isFreshSearch = true))
        store.close(heron)
        assertNull(comes(heron))
        assertEquals(listOf(egret), store.tabs(window).map { it.id })
    }

    @Test fun whatComesLateStaysInItsMode() {
        val secret = open("secret", isPrivate = true)
        assertEquals(secret, comes(secret, isPrivate = true))
        val heron = open("heron")
        assertEquals("the private tab is there, and not in front", secret, comes(secret, isPrivate = true, now = false))
        store.close(secret)
        assertNull(comes(secret, isPrivate = true, now = false))
        assertNull("there was no tab yet", comes(null, isPrivate = true, now = false))
        assertEquals(listOf(heron), store.tabs(window).map { it.id })
    }

    /** The stored page came while the words waited. */
    @Test fun aPageThatCameMeanwhileStays() {
        val heron = open("heron")
        val late = comes(null)!!
        assertEquals(listOf(heron, late), store.tabs(window).map { it.id })
        assertEquals(heron, store.openerOf(store.tabs.getValue(late)))
    }
}
