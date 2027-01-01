package com.plainbrowser.ui.feature.sheets

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.storage.ReadingListItem
import java.io.IOException
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ReadingListModelTests.swift, and what a store that fails, waits or is changed by another adds. */
class ReadingListModelTests {
    private val time = TestTime()
    private val scope = CoroutineScope(time + Job())
    @After fun end() = scope.cancel()

    private val start = Instant.fromEpochSeconds(1_000)
    private var clock = start + 100.seconds
    private fun item(id: Long, title: String?, copyLength: Int? = null) =
        ReadingListItem("https://www.news.example/$id/", "", title, addedAt = start + id.seconds, copyLength = copyLength, id = id)

    /** In the store's own order, as its query has it. */
    private inner class Store(vararg items: ReadingListItem) : ReadingListStore {
        var items = items.toList()
        var readsFail = false
        var changesFail = false
        val asked = ArrayList<String>()
        /** The next change ends when this does. */
        var gate: CompletableDeferred<Unit>? = null
        /** The next read answers when it is told to, cancelled or not. */
        var holdsARead = false
        var held: Continuation<Unit>? = null
        /** True for a change, false for a fault that ends the watching. */
        val told = MutableSharedFlow<Boolean>()
        var watched = 0
        var opened = 0

        override suspend fun items(text: String, limit: Int): List<ReadingListItem> {
            asked += text
            val items = items
            val fails = readsFail
            if (holdsARead) suspendCoroutine<Unit> { holdsARead = false; held = it }
            if (fails) throw IOException()
            return items.filter { text in it.title.orEmpty() }.sortedWith(compareBy<ReadingListItem> { it.readAt != null }.thenByDescending { it.readAt }.thenByDescending { it.addedAt })
        }
        override suspend fun opened(url: String, date: Instant) {
            opened++
            changes { all -> all.map { if (it.url == url && it.readAt == null) it.copy(readAt = date) else it } }
        }
        override suspend fun setRead(id: Long, date: Instant?) = changes { all -> all.map { if (it.id == id) it.copy(readAt = date) else it } }
        override suspend fun remove(id: Long) = changes { all -> all.filter { it.id != id } }
        override fun changes() = flow {
            watched++
            told.collect { if (it) emit(Unit) else throw IOException() }
        }
        private suspend fun changes(work: (List<ReadingListItem>) -> List<ReadingListItem>) {
            gate?.also { gate = null }?.await()
            if (changesFail) throw IOException()
            items = work(items)
        }
    }

    private fun loaded(store: Store) = ReadingListModel(store, scope) { clock }.apply { load() }
    private fun ReadingListModel.said() = state.value.run { "${unread.joinToString(" ") { it.title }} | ${read.joinToString(" ") { it.title }}" }
    private fun ReadingListModel.row(title: String) = state.value.run { unread + read }.first { it.title == title }

    @Test fun unreadPagesNewestFirstWithTheirSiteAndTime() {
        val model = ReadingListModel(Store(item(1, "Old", copyLength = 2_500), item(2, "  ")), scope) { clock }
        assertFalse(model.state.value.isLoaded)
        model.load()
        val state = model.state.value
        assertEquals(listOf("news.example/2" to null, "Old" to 2), state.unread.map { it.title to it.minutes })
        assertEquals("news.example", state.unread.first().site)
        assertTrue(state.isLoaded && !state.isEmpty)
    }

    @Test fun anOpenedPageIsReadFromThenOn() {
        val store = Store(item(1, "A"), item(2, "B"))
        val model = loaded(store)
        model.opened(model.row("B"))
        assertEquals("A | B", model.said())
        assertEquals(clock, store.items.last().readAt)
        clock += 5.seconds
        model.opened(model.row("B"))
        assertEquals("the first time counts", clock - 5.seconds, store.items.last().readAt)
        assertEquals(1, store.opened)
    }

    /** The second window has not heard yet that the page was read in the first. */
    @Test fun aPageOpenedInTwoWindowsKeepsItsFirstDate() {
        val store = Store(item(1, "A"))
        val (first, second) = List(2) { loaded(store) }
        first.opened(first.row("A"))
        clock += 5.seconds
        second.opened(second.row("A"))
        assertEquals(clock - 5.seconds, store.items.single().readAt)
    }

    /** A swipe acts once the row has moved away: until then the list may have lost the page, or got another title for it. */
    @Test fun aMarkTakesTheRowAsTheListHasItNow() {
        val store = Store(item(1, "A"), item(2, "B"))
        val model = loaded(store)
        val (b, a) = model.state.value.unread
        store.items = listOf(item(1, "Anew"))
        runBlocking { store.told.emit(true) }
        val gate = CompletableDeferred<Unit>().also { store.gate = it }
        model.toggleRead(b)
        assertEquals("a page that has gone stays away", "Anew | ", model.said())
        model.toggleRead(a)
        assertEquals(" | Anew", model.said())
        val _ = gate.complete(Unit)
        assertTrue(store.items.single().isRead)
    }

    @Test fun anAnswerThatAChangeOvertookShowsNothing() {
        for (fails in listOf(false, true)) {
            val store = Store(item(1, "A"), item(2, "B"))
            val model = loaded(store)
            store.holdsARead = true
            store.readsFail = fails
            model.load()
            store.readsFail = false
            val gate = CompletableDeferred<Unit>().also { store.gate = it }
            model.delete(model.row("A"))
            store.held!!.resume(Unit)
            assertEquals("B | ", model.said())
            assertFalse(model.state.value.hasFailed)
            val _ = gate.complete(Unit)
            assertEquals("B | ", model.said())
        }
    }

    @Test fun aWatchThatBreaksIsSetUpOnceMore() {
        val store = Store(item(1, "A"))
        val model = loaded(store)
        store.items += item(2, "B")
        runBlocking { store.told.emit(false) }
        assertEquals("what was missed meanwhile", "B A | ", model.said())
        assertEquals("one read for it", 2, store.asked.size)
        store.items += item(3, "C")
        runBlocking { store.told.emit(true) }
        assertEquals("C B A | ", model.said())
        runBlocking { store.told.emit(false) }
        assertEquals("not for ever", 2, store.watched)
        model.load()
        assertEquals(3, store.watched)
    }

    @Test fun changesShowAtOnceAndAreSavedInTheirOrder() {
        val store = Store(item(1, "A"), item(2, "B"), item(3, "C"))
        val model = loaded(store)
        val gate = CompletableDeferred<Unit>().also { store.gate = it }
        model.toggleRead(model.row("A"))
        model.toggleRead(model.row("B"))
        model.toggleRead(model.row("A"))
        model.delete(model.row("C"))
        assertEquals("before anything is saved", "A | B", model.said())
        val _ = gate.complete(Unit)
        assertEquals("A | B", model.said())
        assertEquals(listOf(1L to false, 2L to true), store.items.map { it.id to it.isRead })
    }

    @Test fun anUnreadPageGoesBackToItsPlace() {
        val store = Store(item(1, "A"), item(2, "B"))
        val model = loaded(store)
        model.toggleRead(model.row("A"))
        val gate = CompletableDeferred<Unit>().also { store.gate = it }
        model.toggleRead(model.row("A"))
        assertEquals("on top at first", "A B | ", model.said())
        val _ = gate.complete(Unit)
        assertEquals("B A | ", model.said())
    }

    @Test fun aChangeThatFailsIsSaidAndTheListIsTheStoresAgain() {
        val store = Store(item(1, "A"), item(2, "B"))
        val model = loaded(store)
        store.changesFail = true
        model.delete(model.row("A"))
        assertEquals("B A | ", model.said())
        assertTrue(model.state.value.couldNotChange)
        model.told()
        assertFalse(model.state.value.couldNotChange)
    }

    @Test fun aListThatCannotBeReadIsNotAnEmptyOne() {
        val store = Store(item(1, "A")).apply { readsFail = true }
        val model = loaded(store)
        assertTrue(model.state.value.run { isLoaded && hasFailed && !isEmpty })
        store.readsFail = false
        model.load()
        assertEquals("A | ", model.said())
        assertFalse(model.state.value.hasFailed)
    }

    @Test fun aSearchAsksOnceTheTypingRests() {
        val store = Store(item(1, "tides"), item(2, "bread"))
        val model = loaded(store)
        for (text in listOf("t", "ti", "tid", " tid ")) model.search(text)
        time.passes(FixedChoices.historySearchDelay - 1.milliseconds)
        assertEquals(listOf(""), store.asked)
        time.passes(1.milliseconds)
        assertEquals("tides | ", model.said())
        assertEquals(listOf("", "tid"), store.asked)
    }

    @Test fun whatAnotherAppSavesComesIntoTheOpenListAlone() {
        val store = Store(item(1, "A"))
        val model = loaded(store)
        store.items += item(2, "B")
        runBlocking { store.told.emit(true) }
        assertEquals("B A | ", model.said())
        model.close()
        store.items += item(3, "C")
        runBlocking { store.told.emit(true) }
        assertEquals("a screen that has gone reads nothing", "B A | ", model.said())
        assertEquals(2, store.asked.size)
    }

    @Test fun aChangeIsSavedAlsoWhenTheScreenHasGone() {
        val store = Store(item(1, "A"))
        val model = loaded(store)
        val gate = CompletableDeferred<Unit>().also { store.gate = it }
        model.opened(model.row("A"))
        model.close()
        val _ = gate.complete(Unit)
        assertTrue(store.items.single().isRead)
    }
}
