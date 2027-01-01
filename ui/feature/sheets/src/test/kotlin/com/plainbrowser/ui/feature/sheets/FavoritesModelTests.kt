package com.plainbrowser.ui.feature.sheets

import com.plainbrowser.core.storage.Favorite
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** HistoryAndFavoritesModelTests.swift, and what one row at a time adds. */
class FavoritesModelTests {
    private val scope = CoroutineScope(Dispatchers.Unconfined + Job())
    @After fun end() = scope.cancel()

    private class Store : FavoritesStore {
        val stored = "abcde".mapIndexed { at, name -> Favorite("https://$name.example/", name.uppercase(), at, 10L + at) }.toMutableList()
        var readsFail = false
        var changesFail = false
        /** So many of the next changes fail. */
        var failsNext = 0
        /** The next call ends when this does. */
        var gate: CompletableDeferred<Unit>? = null

        override suspend fun favorites(): List<Favorite> {
            waits()
            if (readsFail) throw IOException()
            return stored.toList()
        }
        override suspend fun rename(id: Long, title: String) = changes { stored.replaceAll { if (it.id == id) it.copy(title = title) else it } }
        override suspend fun remove(id: Long) = changes { val _ = stored.removeAll { it.id == id } }
        override suspend fun move(id: Long, after: List<Long>) = changes {
            val row = stored.removeAt(stored.indexOfFirst { it.id == id })
            stored.add(after.map { before -> stored.indexOfFirst { it.id == before } }.firstOrNull { it >= 0 }?.plus(1) ?: 0, row)
        }

        val told = MutableSharedFlow<Unit>()
        override fun changes() = told

        private suspend fun waits() { gate?.also { gate = null }?.await() }
        private suspend fun changes(work: () -> Unit) {
            waits()
            if (changesFail || failsNext-- > 0) throw IOException()
            work()
        }
        fun names() = stored.joinToString("") { it.title.orEmpty() }
    }

    private fun FavoritesModel.names() = state.value.rows.joinToString("") { it.name }
    private fun FavoritesModel.row(name: String) = state.value.rows.first { it.name == name }
    private fun loaded(store: Store) = FavoritesModel(store, scope).apply { load() }

    @Test fun aMoveIsTheSameInTheStore() {
        for ((name, to, expected) in listOf(Triple("A", 2, "BCADE"), Triple("E", 0, "EABCD"), Triple("B", 4, "ACDEB"), Triple("C", 2, "ABCDE"), Triple("A", 9, "BCDEA"))) {
            val store = Store()
            val model = loaded(store)
            model.move(model.row(name), to)
            assertEquals("$name to $to", expected, model.names())
            assertEquals("$name to $to, stored", expected, store.names())
        }
    }

    /** The store hears which rows were above, not a number: it may have other rows by then. */
    @Test fun aMoveGoesBehindTheRowThatThePersonSaw() {
        val store = Store()
        val model = loaded(store)
        val _ = store.stored.removeAt(1)
        store.stored.add(0, Favorite("https://f.example/", "F", 0, 20))
        model.move(model.row("A"), 1)
        assertEquals("BACDE", model.names())
        assertEquals("B has gone, and nothing was above it", "AFCDE", store.names())
        model.move(model.row("E"), 3)
        assertEquals("AFCED", store.names())
    }

    @Test fun renameAndDelete() {
        val store = Store()
        val model = loaded(store)
        model.rename(model.row("B"), "  Bravo ")
        model.rename(model.row("C"), "   ")
        model.delete(model.row("A"))
        model.delete(model.row("E"))
        assertEquals("BravoCD", model.names())
        assertEquals("BravoCD", store.names())
    }

    @Test fun aPageWithoutATitleShowsItsAddress() {
        val store = Store().apply { stored += Favorite("https://www.example.com/start/", " ", 5, 20) }
        assertEquals("example.com/start", loaded(store).state.value.rows.last().name)
    }

    @Test fun aReadWaitsForTheChangesBeforeIt() {
        val store = Store()
        val model = loaded(store)
        val gate = CompletableDeferred<Unit>().also { store.gate = it }
        model.rename(model.row("A"), "Alpha")
        model.load()
        assertEquals("AlphaBCDE", model.names())
        assertTrue(gate.complete(Unit))
        assertEquals("AlphaBCDE", model.names())
        assertEquals("AlphaBCDE", store.names())
    }

    @Test fun aChangeDuringAReadStaysOnTheScreen() {
        val store = Store()
        val model = loaded(store)
        val gate = CompletableDeferred<Unit>().also { store.gate = it }
        model.load()
        model.delete(model.row("A"))
        assertTrue(gate.complete(Unit))
        assertEquals("BCDE", model.names())
        assertEquals("BCDE", store.names())
    }

    @Test fun aFailedReadIsNotAnEmptyList() {
        val store = Store().apply { readsFail = true }
        val model = loaded(store)
        assertTrue(model.state.value.hasFailed)
        assertFalse(model.state.value.isEmpty)
        assertFalse(model.state.value.couldNotChange)
        store.readsFail = false
        model.load()
        assertFalse(model.state.value.hasFailed)
        assertEquals("ABCDE", model.names())
        store.readsFail = true
        model.load()
        assertEquals("old rows do not stay under the failure", "", model.names())
    }

    @Test fun aFailedChangeShowsWhatIsStored() {
        val store = Store()
        val model = loaded(store)
        store.changesFail = true
        model.delete(model.row("A"))
        assertTrue(model.state.value.couldNotChange)
        assertEquals("ABCDE", model.names())
        model.told()
        assertFalse(model.state.value.couldNotChange)
    }

    /** The disk takes nothing and gives nothing: what was read last is what is stored, and not what the person asked for. */
    @Test fun aFailedChangeWithoutANewReadShowsWhatWasLastSure() {
        val store = Store()
        val model = loaded(store)
        model.rename(model.row("B"), "Bravo")
        fun fail(areFailing: Boolean) {
            store.changesFail = areFailing
            store.readsFail = areFailing
        }
        for (change in listOf<() -> Unit>({ model.move(model.row("A"), 2) }, { model.delete(model.row("C")) }, { model.rename(model.row("D"), "Delta") })) {
            fail(true)
            change()
            assertTrue(model.state.value.couldNotChange)
            assertFalse("the list is there", model.state.value.hasFailed)
            assertEquals("with the change that was saved", "ABravoCDE", model.names())
            fail(false)
        }
        model.move(model.row("E"), 0)
        assertEquals("EABravoCD", model.names())
        assertEquals("EABravoCD", store.names())
    }

    /** The first change fails, its read too, and the second one waits behind both. */
    @Test fun aChangeThatWaitsBehindAFailedOneStaysOnTheScreen() {
        val store = Store()
        val model = loaded(store)
        val gate = CompletableDeferred<Unit>().also { store.gate = it }
        model.move(model.row("A"), 2)
        model.delete(model.row("E"))
        store.failsNext = 1
        store.readsFail = true
        assertTrue(gate.complete(Unit))
        assertEquals("ABCD", store.names())
        assertEquals("ABCD", model.names())
    }

    /** Else the screen would show a row that the next change has already moved. */
    @Test fun aChangeAfterAFailedOneIsKept() {
        val store = Store()
        val model = loaded(store)
        val gate = CompletableDeferred<Unit>().also { store.gate = it }
        store.changesFail = true
        model.delete(model.row("A"))
        model.move(model.row("E"), 0)
        assertTrue(gate.complete(Unit))
        assertEquals("ABCDE", model.names())
        store.changesFail = false
        model.move(model.row("E"), 0)
        assertEquals("EABCD", model.names())
        assertEquals("EABCD", store.names())
    }

    @Test fun theLastOneLeavesAnEmptyList() {
        val store = Store()
        val model = loaded(store)
        for (row in model.state.value.rows) model.delete(row)
        assertTrue(model.state.value.isEmpty)
    }

    @Test fun whatAnotherAppSavesComesIntoTheOpenListAlone() {
        val store = Store()
        val model = loaded(store)
        val _ = store.stored.add(Favorite("https://f.example/", "F", 5, 20))
        runBlocking { store.told.emit(Unit) }
        assertEquals("ABCDEF", model.names())
        store.readsFail = true
        runBlocking { store.told.emit(Unit) }
        assertEquals("the list that is there stays", "ABCDEF", model.names())
        store.readsFail = false
        model.close()
        val _ = store.stored.removeAt(0)
        runBlocking { store.told.emit(Unit) }
        assertEquals("a screen that has gone reads nothing", "ABCDEF", model.names())
    }
}
