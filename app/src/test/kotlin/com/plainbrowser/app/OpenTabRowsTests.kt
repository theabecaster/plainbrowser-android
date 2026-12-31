package com.plainbrowser.app

import com.plainbrowser.core.browsercore.TabStore
import com.plainbrowser.core.browsercore.WindowID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.Runnable
import kotlin.coroutines.CoroutineContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Which open tabs the field offers, and when their words are folded. How a text matches: `OpenTabSearchTests`. */
class OpenTabRowsTests {
    private val store = TabStore()
    private val here = store.windows[0].id
    private var changes = 0

    /** Folds when the test says so. */
    private class Held : CoroutineDispatcher() {
        val waiting = ArrayDeque<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { waiting += block }
        fun run() { while (waiting.isNotEmpty()) waiting.removeFirst().run() }
    }

    private fun rows(window: WindowID = here, folding: CoroutineDispatcher = Dispatchers.Unconfined) =
        OpenTabRows(store, window, CoroutineScope(Dispatchers.Unconfined), folding) { changes++ }

    private fun OpenTabRows.found(typed: String) = matches(typed).map { it.candidate.title }

    private fun tab(title: String, window: WindowID = here, isPrivate: Boolean = false) =
        store.open(url = "https://${title.lowercase()}.example/", title = title, window = window, isPrivate = isPrivate)

    /** The one in front is on the screen, so none of these is. */
    private fun front(window: WindowID = here, isPrivate: Boolean = false) = tab("Front", window, isPrivate)

    @Test fun aPrivateTabIsOfferedInAPrivateFieldOfItsOwnWindowAlone() {
        val there = store.addWindow()
        tab("GardenOpen")
        tab("GardenSecret", isPrivate = true)
        tab("GardenAway", there)
        tab("GardenAwaySecret", there, isPrivate = true)
        front(there)
        front(there, isPrivate = true)
        front()
        val regular = rows().apply { open(isPrivate = false) }
        assertEquals(setOf("GardenOpen", "GardenAway"), regular.found("garden").toSet())
        front(isPrivate = true)
        val private = rows().apply { open(isPrivate = true) }
        assertEquals(listOf("GardenSecret"), private.found("garden"))
    }

    @Test fun anotherProfilesTabsAreNotOffered() {
        val work = store.addProfile(named = "Work")!!
        val there = store.addWindow()
        val _ = store.open(url = "https://gardenwork.example/", title = "GardenWork", window = there, profile = work)
        val _ = store.open(url = "https://front.example/", title = "Front", window = there, profile = work)
        assertEquals("the control", listOf("GardenWork", "Front"), store.tabs(there).map { it.title })
        tab("GardenOpen")
        front()
        assertEquals(listOf("GardenOpen"), rows().apply { open(isPrivate = false) }.found("garden"))
    }

    @Test fun theTabOnTheScreenIsNotOffered() {
        val shown = tab("Garden")
        val rows = rows().apply { open(isPrivate = false) }
        assertEquals(emptyList<String>(), rows.found("garden"))
        front()
        rows.tabsChanged()
        assertEquals("the control", listOf("Garden"), rows.found("garden"))
        store.select(shown)
        assertEquals(emptyList<String>(), rows.found("garden"))
    }

    @Test fun aKeyFoldsNothingAndTheRowsFollowWhenTheWordsAreThere() {
        val held = Held()
        tab("Garden")
        front()
        val rows = rows(folding = held).apply { open(isPrivate = false) }
        assertEquals(emptyList<String>(), rows.found("garden"))
        assertEquals(0, changes)
        held.run()
        assertEquals(1, changes)
        assertEquals(listOf("Garden"), rows.found("garden"))
    }

    @Test fun aTabThatOpensWhileOthersAreFoldedIsFoldedToo() {
        val held = Held()
        tab("Games")
        front()
        val rows = rows(folding = held).apply { open(isPrivate = false) }
        tab("Garden")
        front()
        rows.tabsChanged()
        held.run()
        assertEquals(listOf("Garden"), rows.found("garden"))
    }

    @Test fun aClosedTabLeavesTheRowsAndCannotBeTaken() {
        val garden = tab("Garden")
        front()
        val rows = rows().apply { open(isPrivate = false) }
        val offered = rows.matches("garden").single().candidate
        assertNotNull(rows.stillOffered(offered))
        changes = 0
        store.close(garden)
        rows.tabsChanged()
        assertEquals(1, changes)
        assertNull(rows.stillOffered(offered))
    }

    @Test fun aFieldThatClosesStopsTheFolding() {
        val job = Job()
        tab("Garden")
        front()
        val rows = OpenTabRows(store, here, CoroutineScope(Dispatchers.Unconfined + job), Held()) { changes++ }
        rows.open(isPrivate = false)
        assertEquals("the control", 1, job.children.count { it.isActive })
        rows.close()
        assertEquals(0, job.children.count { it.isActive })
    }

    @Test fun aClosedFieldHasNoRowsAndHearsNothing() {
        val held = Held()
        tab("Garden")
        front()
        val rows = rows(folding = held).apply { open(isPrivate = false) }
        rows.matches("garden")
        rows.close()
        held.run()
        rows.tabsChanged()
        assertEquals(0, changes)
        assertEquals(emptyList<String>(), rows.found("garden"))
    }
}
