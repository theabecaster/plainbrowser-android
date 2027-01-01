package com.plainbrowser.app

import com.plainbrowser.core.browsercore.Profile
import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.core.storage.Databases
import com.plainbrowser.core.storage.HistoryVisit
import com.plainbrowser.core.storage.RestoreGate
import com.plainbrowser.core.storage.visits
import com.plainbrowser.ui.feature.sheets.HistoryClearRange
import com.plainbrowser.ui.feature.sheets.HistoryModel
import com.plainbrowser.ui.feature.sheets.HistoryState
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Two windows of one profile and one of another, each with its own store over the real files. */
class HistoryOfProfileTests {
    @get:Rule val folder = TemporaryFolder()
    private val databases by lazy { Databases(RestoreGate.NothingToRestore) { folder.root.resolve("Plain") } }
    private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(main + Job())

    @After fun end() {
        scope.cancel()
        main.close()
    }

    private inner class Window(profile: ProfileID) {
        val reads = AtomicInteger()
        // What each read waits for first.
        val model = HistoryModel(HistoryOfProfile({ val _ = reads.incrementAndGet() }, { true }) { databases.database(profile) }, scope)
        suspend fun until(holds: (HistoryState) -> Boolean) = withTimeout(10_000) { model.state.first(holds) }
        /** None has been asked for some time. */
        suspend fun rests(): Int {
            var last = -1
            while (last != reads.get()) {
                last = reads.get()
                // Nothing tells of a read that does not come.
                delay(300)
            }
            return last
        }
    }

    private fun HistoryState.pages() = days.flatMap { it.rows }.map { it.url }

    private suspend fun visit(profile: ProfileID, vararg urls: String) {
        val history = databases.database(profile)!!.history
        for (url in urls) history.record(HistoryVisit(url, null, Clock.System.now()))
        history.flush()
    }

    @Test fun aChangeIsHeardInEveryWindowOfItsProfileAndInNoOther() = runBlocking {
        val birds = Profile(name = "Birds").id
        visit(Profile.defaultID, HERON, EGRET, REEDS)
        visit(birds, HERON, EGRET)
        val here = Window(Profile.defaultID)
        val there = Window(Profile.defaultID)
        val other = Window(birds)
        withContext(main) {
            for (window in listOf(here, there, other)) window.model.load()
            there.model.search("example")
        }
        assertEquals(3, here.until { it.days.isNotEmpty() }.pages().size)
        val _ = there.until { it.pages().toSet() == setOf(HERON, EGRET) }
        val _ = other.until { it.pages().size == 2 }
        val _ = there.rests()
        val untouched = other.rests()
        withContext(main) { here.model.run { delete(state.value.days.flatMap { it.rows }.first { it.url == HERON }) } }
        assertEquals("its search stays", listOf(EGRET), there.until { it.pages().size == 1 }.pages())
        // A page that is visited meanwhile is a change too.
        visit(Profile.defaultID, "https://ibis.example/")
        val _ = there.until { it.pages().size == 2 }
        assertEquals("the other profile reads nothing", untouched, other.rests())
        assertEquals(2, other.model.state.value.pages().size)

        withContext(main) { there.model.close() }
        val closed = there.rests()
        visit(Profile.defaultID, "https://avocet.example/")
        val _ = here.until { "https://avocet.example/" in it.pages() }
        assertEquals("nor does a screen that has gone", closed, there.rests())
    }

    /** For every range, and first: the visits are still there. They go also when the site stays, and it is said. */
    @Test fun aClearTakesTheSuggestionsSiteFirst() = runBlocking {
        for (range in HistoryClearRange.entries) for (isForgotten in listOf(true, false)) {
            visit(Profile.defaultID, HERON)
            val database = databases.database(Profile.defaultID)!!
            val seen = ArrayList<Int>()
            val model = withContext(main) {
                HistoryModel(HistoryOfProfile({}, { isForgotten.also { seen += database.visits("", 10).size } }) { database }, scope).apply { load(); clear(range) }
            }
            val state = withTimeout(10_000) { model.state.first { it.isEmptyHistory } }
            assertEquals("$range", listOf(1), seen)
            assertEquals("$range", !isForgotten, state.couldNotChange)
            withContext(main) { model.close() }
        }
    }

    private companion object {
        const val HERON = "https://heron.example/"
        const val EGRET = "https://egret.example/"
        const val REEDS = "https://reeds.test/"
    }
}
