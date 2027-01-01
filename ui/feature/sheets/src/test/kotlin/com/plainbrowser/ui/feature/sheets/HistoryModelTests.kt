package com.plainbrowser.ui.feature.sheets

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.storage.HistoryVisit
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryModelTests {
    private val time = TestTime()
    private val scope = CoroutineScope(time + Job())
    @After fun end() = scope.cancel()

    private var zone = ZoneId.of("America/New_York")
    /** 15:00 in New York. */
    private val now = Instant.parse("2026-12-10T20:00:00Z")
    private var clock = now

    private fun visit(id: Long, url: String, at: Instant, title: String? = null) = HistoryVisit(url, title, at, id = id)

    private inner class Store(var visits: List<HistoryVisit>) : HistoryStore {
        val asked = ArrayList<String>()
        var fails = false
        /** The next read ends when this does. */
        var gate: CompletableDeferred<Unit>? = null
        /** The next delete does when this does. */
        var deleting: CompletableDeferred<Unit>? = null
        var clearing: CompletableDeferred<Unit>? = null
        /** A read that is stopped ends when this does. */
        var stopping: CompletableDeferred<Unit>? = null
        /** Null: this store tells of no change. */
        var word: MutableSharedFlow<Unit>? = null
        override fun changes(): Flow<Unit> = word?.onStart { emit(Unit) } ?: emptyFlow()

        override suspend fun visits(text: String, limit: Int): List<HistoryVisit> {
            asked += "$text $limit"
            val found = visits.filter { text in it.url }.take(limit)
            // As a database that is stopped in the middle: it tells of a failure of its own, in its own time.
            try { gate?.also { gate = null }?.await() } catch (_: CancellationException) {
                withContext(NonCancellable) { stopping?.await() }
                throw IOException()
            }
            if (fails) throw IOException()
            return found
        }
        override suspend fun delete(url: String) {
            if (fails) throw IOException()
            deleting?.await()
            visits = visits.filter { it.url != url }
            word?.emit(Unit)
        }
        override suspend fun clear(start: Instant?) {
            clearing?.await()
            if (fails) throw IOException()
            visits = if (start == null) emptyList() else visits.filter { it.visitedAt < start }
            word?.emit(Unit)
        }
    }

    private var cleared = 0
    private val failure = HistoryFailure()
    private fun model(store: Store) = HistoryModel(store, scope, { clock }, { zone }, time, failure) { cleared++ }
    private fun HistoryState.said() = days.map { day -> "${day.date}: ${day.rows.joinToString(" ") { it.address }}" }

    private val few = listOf(
        visit(4, "https://www.example.com/birds/", now - 1.minutes, "Birds"), visit(3, "https://example.org/", now - 10.hours, ""),
        visit(2, "https://example.com:8080/a%20b?q=1", now - 16.hours), visit(1, "https://example.com/old", Instant.parse("2025-07-01T12:00:00Z")),
    )

    @Test fun visitsStandByTheirDayInTheZoneOfThePhone() {
        val model = model(Store(few))
        assertFalse("nothing is said before the first read", model.state.value.isLoaded)
        model.load()
        val state = model.state.value
        assertEquals(listOf("2026-12-10: example.com/birds example.org", "2026-12-09: example.com/a%20b", "2025-07-01: example.com/old"), state.said())
        assertEquals(LocalDate.of(2026, 12, 10), state.today)
        assertEquals("a page without a title has its address", listOf("Birds", "example.org"), state.days[0].rows.map { it.title })
    }

    @Test fun theNextPageComesWithTheLastRowAndOnlyThen() {
        val page = FixedChoices.historyPageSize
        val store = Store(List(page + 5) { visit(1_000L - it, "https://example.com/$it", now - (it * 5).minutes) })
        val model = model(store)
        model.load()
        val first = model.state.value.days
        model.appeared(first[0].rows[0])
        assertEquals(listOf(" $page"), store.asked)
        model.appeared(first.last().rows.last())
        assertEquals(listOf(" $page", " ${page * 2}"), store.asked)
        val all = model.state.value.days
        assertEquals("as if read at once", HistoryDays.of(store.visits, zone), all)
        assertTrue("what was there is not made again", all[0] === first[0])
        model.appeared(all.last().rows.last())
        assertEquals("there is no more", 2, store.asked.size)
    }

    @Test fun aPageReadBesideNewVisitsIsGroupedAnew() {
        val days = HistoryDays.of(few.drop(1), zone)
        assertEquals(HistoryDays.of(few, zone), HistoryDays.of(few, zone, few.drop(1), days))
    }

    @Test fun aSearchAsksOnceForTheLastText() {
        val store = Store(few)
        val model = model(store)
        model.load()
        store.asked.clear()
        for (text in listOf("o", "or", " org ")) model.search(text)
        time.passes(FixedChoices.historySearchDelay - 1.milliseconds)
        assertEquals("the typing has not rested yet", emptyList<String>(), store.asked)
        time.passes(1.milliseconds)
        assertEquals(listOf("2026-12-10: example.org"), model.state.value.said())
        assertEquals(listOf("org ${FixedChoices.historyPageSize}"), store.asked)
    }

    @Test fun aSearchThatFindsNothingIsNoEmptyHistory() {
        val model = model(Store(few))
        model.load()
        model.search("dinosaurs")
        time.passes(FixedChoices.historySearchDelay)
        assertTrue(model.state.value.run { days.isEmpty() && !isEmptyHistory })
    }

    /** An answer to an older question never lands on a newer one. */
    @Test fun aLateAnswerIsDropped() {
        val store = Store(few)
        val slow = CompletableDeferred<Unit>()
        store.gate = slow
        val model = model(store)
        model.load()
        store.visits = few.take(1)
        model.load()
        slow.complete(Unit)
        assertEquals(listOf("2026-12-10: example.com/birds"), model.state.value.said())
    }

    @Test fun aDeletedPageGoesAtOnceWithAllItsVisits() {
        val again = visit(5, "https://example.org/", now)
        val store = Store(listOf(again) + few)
        val model = model(store)
        model.load()
        store.gate = CompletableDeferred()
        model.delete(model.state.value.days[0].rows[0])
        assertEquals(listOf("2026-12-10: example.com/birds", "2026-12-09: example.com/a%20b", "2025-07-01: example.com/old"), model.state.value.said())
        assertFalse(store.visits.any { it.url == again.url })
    }

    @Test fun aDeleteThatFailsSaysSoAndTheRowIsBack() {
        val store = Store(few)
        val model = model(store)
        model.load()
        val before = model.state.value.days
        store.fails = true
        val gate = CompletableDeferred<Unit>()
        store.gate = gate
        model.delete(before[0].rows[0])
        store.fails = false
        gate.complete(Unit)
        assertTrue(model.state.value.couldNotChange)
        assertEquals(before, model.state.value.days)
        model.told()
        assertFalse(model.state.value.couldNotChange)
    }

    @Test fun eachClearTakesItsOwnTimeAndNoMore() {
        val visits = few.take(1) + visit(5, "https://example.net/", now - 61.minutes) + few.drop(1)
        val left = mapOf(HistoryClearRange.LastHour to 4, HistoryClearRange.Today to 2, HistoryClearRange.All to 0)
        for ((range, count) in left) {
            val store = Store(visits)
            val model = model(store)
            cleared = 0
            model.load()
            model.clear(range)
            assertEquals("$range", count, store.visits.size)
            assertEquals("$range", count, model.state.value.days.sumOf { it.rows.size })
            assertEquals("$range", count == 0, model.state.value.isEmptyHistory)
            assertEquals(1, cleared)
        }
    }

    @Test fun aClearThatFailsFeelsLikeNoSuccess() {
        val store = Store(few)
        val model = model(store)
        model.load()
        store.fails = true
        model.clear(HistoryClearRange.All)
        assertTrue(model.state.value.couldNotChange)
        assertEquals(0, cleared)
    }

    /** Nobody is there to read it. The next screen says it, once. */
    @Test fun whatFailsAfterItsScreenHasGoneIsSaidInTheNextOne() {
        val store = Store(few).apply { clearing = CompletableDeferred() }
        val gone = model(store)
        gone.load()
        gone.clear(HistoryClearRange.All)
        gone.close()
        store.fails = true
        val asked = store.asked.size
        store.clearing!!.complete(Unit)
        assertEquals("no screen is there to read for", asked, store.asked.size)
        store.fails = false
        // Closed before anybody had read it, it is still to be said.
        repeat(2) {
            val next = model(store)
            next.load()
            assertTrue(next.state.value.couldNotChange)
            val other = model(store).apply { load() }
            assertFalse("not in two at once", other.state.value.couldNotChange)
            other.close()
            next.close()
        }
        val last = model(store)
        last.load()
        last.told()
        last.close()
        assertFalse(model(store).apply { load() }.state.value.couldNotChange)
    }

    /** Two windows of one profile: the second list was opened before the first one's clear failed. */
    @Test fun whatFailsAfterItsScreenHasGoneIsSaidInOneThatIsOpen() {
        val store = Store(few).apply { clearing = CompletableDeferred() }
        val gone = model(store)
        gone.load()
        gone.clear(HistoryClearRange.All)
        gone.close()
        val open = List(2) { model(store).apply { load() } }
        val elsewhere = HistoryModel(store, scope, { clock }, { zone }, time, HistoryFailure()).apply { load() }
        assertFalse(open.any { it.state.value.couldNotChange })
        store.fails = true
        store.clearing!!.complete(Unit)
        assertEquals("one of them alone", 1, open.count { it.state.value.couldNotChange })
        assertFalse("another profile's says nothing", elsewhere.state.value.couldNotChange)
        open.forEach { it.told() }
        // The same one hears of the next failure too.
        val later = model(store)
        later.load()
        later.clear(HistoryClearRange.All)
        later.close()
        assertEquals(1, open.count { it.state.value.couldNotChange })
    }

    @Test fun aFailureThatWasHandedOnIsNotSaidAgain() {
        val store = Store(few)
        val first = model(store)
        first.load()
        store.fails = true
        first.clear(HistoryClearRange.All)
        store.fails = false
        first.close()
        model(store).run { load(); assertTrue(state.value.couldNotChange); told(); close() }
        first.close()
        first.load()
        assertFalse(first.state.value.couldNotChange)
    }

    @Test fun aDeleteEndsAfterItsScreenHasGone() {
        // The list follows the store until it closes.
        val store = Store(few).apply { word = MutableSharedFlow(); deleting = CompletableDeferred() }
        val gone = model(store)
        gone.load()
        gone.delete(gone.state.value.days[0].rows[0])
        gone.close()
        assertEquals("still under way", few, store.visits)
        store.deleting!!.complete(Unit)
        assertEquals(few.drop(1), store.visits)
        val next = model(store).apply { load() }
        assertEquals("2026-12-10: example.org", next.state.value.said().first())
        assertFalse(next.state.value.couldNotChange)
    }

    /** The store's own work was cancelled, and not the screen's. */
    @Test fun aDeleteThatIsCancelledInsideHasFailed() {
        val store = Store(few).apply { word = MutableSharedFlow(); clearing = CompletableDeferred() }
        val model = model(store)
        model.load()
        model.clear(HistoryClearRange.All)
        store.clearing!!.cancel()
        assertTrue(model.state.value.couldNotChange)
        store.visits = few.take(1)
        runBlocking { store.word!!.emit(Unit) }
        assertEquals("it goes on reading", listOf("2026-12-10: example.com/birds"), model.state.value.said())
        model.told()
        store.clearing = null
        model.clear(HistoryClearRange.All)
        assertEquals("and deleting", emptyList<HistoryVisit>(), store.visits)
        assertTrue(model.state.value.run { isEmptyHistory && !couldNotChange })
        assertEquals(1, cleared)
    }

    /** The newer read has its rows already. */
    @Test fun aFailureOfAReplacedReadIsNotShown() {
        val first = CompletableDeferred<Unit>()
        val store = Store(few).apply { gate = first; stopping = CompletableDeferred() }
        val model = model(store)
        model.load()
        store.visits = few.take(1)
        model.load()
        val newer = listOf("2026-12-10: example.com/birds")
        assertEquals(newer, model.state.value.said())
        // The older read ends, whether it was stopped or not.
        first.complete(Unit)
        store.stopping!!.complete(Unit)
        assertFalse(model.state.value.hasFailed)
        assertEquals(newer, model.state.value.said())
    }

    @Test fun aFailedReadIsNoEmptyHistoryAndCanBeTriedAgain() {
        val store = Store(few).apply { fails = true }
        val model = model(store)
        model.load()
        assertTrue(model.state.value.run { hasFailed && isLoaded && !isEmptyHistory && days.isEmpty() })
        store.fails = false
        model.load()
        assertTrue(model.state.value.run { !hasFailed && days.size == 3 })
    }

    /** The day turns while the screen is open, or somebody lands in another zone. */
    @Test fun theDaysGoByTheClockAndItsZone() {
        val store = Store(few)
        val model = model(store)
        model.clockMoved()
        assertEquals("nothing is there to turn", emptyList<String>(), store.asked)
        model.load()
        clock = now + 8.hours + 59.minutes + 59.seconds
        model.clockMoved()
        assertEquals("the same day", 1, store.asked.size)
        clock = now + 9.hours
        model.clockMoved()
        assertEquals(LocalDate.of(2026, 12, 11), model.state.value.today)
        zone = ZoneId.of("Asia/Tokyo")
        clock = now
        model.clockMoved()
        assertEquals(LocalDate.of(2026, 12, 11) to zone, model.state.value.run { today to zone })
        assertEquals(listOf("2026-12-11: example.com/birds", "2026-12-10: example.org example.com/a%20b", "2025-07-01: example.com/old"), model.state.value.said())
    }

    /** Two windows of one profile. */
    @Test fun whatOneWindowDeletesGoesFromTheOtherWhichKeepsItsSearch() {
        val store = Store(few).apply { word = MutableSharedFlow() }
        val here = model(store)
        val there = model(store)
        here.load()
        there.load()
        there.search("com")
        time.passes(FixedChoices.historySearchDelay)
        assertEquals(listOf("2026-12-10: example.com/birds", "2026-12-09: example.com/a%20b", "2025-07-01: example.com/old"), there.state.value.said())
        here.delete(here.state.value.days[0].rows[0])
        assertEquals(listOf("2026-12-09: example.com/a%20b", "2025-07-01: example.com/old"), there.state.value.said())
        assertEquals("com ${FixedChoices.historyPageSize}", store.asked.last { it.startsWith("com") })
        here.clear(HistoryClearRange.All)
        assertTrue(there.state.value.run { days.isEmpty() && isEmptyHistory })
        there.close()
        val asked = store.asked.size
        runBlocking { store.word!!.emit(Unit) }
        assertEquals("only the open one reads", asked + 1, store.asked.size)
    }

    /** No read is cut short, or one that never ends would keep the list from coming; and none that began before the change is the last. */
    @Test fun aChangeDuringAReadBringsAnother() {
        val store = Store(few).apply { word = MutableSharedFlow() }
        val model = model(store)
        model.load()
        val slow = CompletableDeferred<Unit>()
        store.gate = slow
        model.load()
        store.visits = few.take(1)
        runBlocking { store.word!!.emit(Unit) }
        assertEquals("it still reads", 3, model.state.value.days.size)
        slow.complete(Unit)
        assertEquals(listOf("2026-12-10: example.com/birds"), model.state.value.said())
    }

    /** The row is gone at once, and another's change before the store has deleted it does not bring it back. */
    @Test fun aChangeDuringADeleteBringsNothingBack() {
        val store = Store(few).apply { word = MutableSharedFlow() }
        val model = model(store)
        model.load()
        val slow = CompletableDeferred<Unit>()
        store.deleting = slow
        model.delete(model.state.value.days[0].rows[0])
        runBlocking { store.word!!.emit(Unit) }
        assertEquals("2026-12-10: example.org", model.state.value.said().first())
        slow.complete(Unit)
        assertEquals("2026-12-10: example.org", model.state.value.said().first())
    }

    @Test fun theFirstOfTwoDeletesBringsNothingBack() {
        val store = Store(few)
        val model = model(store)
        model.load()
        val (birds, example) = model.state.value.days[0].rows
        val first = CompletableDeferred<Unit>()
        val second = CompletableDeferred<Unit>()
        store.deleting = first
        model.delete(birds)
        store.deleting = second
        model.delete(example)
        first.complete(Unit)
        val left = listOf("2026-12-09: example.com/a%20b", "2025-07-01: example.com/old")
        assertEquals(left, model.state.value.said())
        second.complete(Unit)
        assertEquals(left, model.state.value.said())
    }

    // --- The first moment that goes ---

    /** Which visits are left of three: a second before [border], at it and a second after. */
    private fun left(range: HistoryClearRange, border: Instant): List<Long?> {
        val store = Store(listOf(1L to 1.seconds, 0L to 0.seconds, -1L to (-1).seconds).map { (id, from) -> visit(id, "https://example.com/$id", border + from) })
        model(store).run { load(); clear(range) }
        return store.visits.map { it.id }
    }

    @Test fun theLastHourBeginsWithItsFirstSecond() = assertEquals(listOf(-1L), left(HistoryClearRange.LastHour, now - 1.hours))

    @Test fun todayBeginsWithItsFirstMoment() {
        assertEquals(listOf(-1L), left(HistoryClearRange.Today, Instant.parse("2026-12-10T05:00:00Z")))
        // Summer time ends at 2 in the night, and the day has 25 hours.
        clock = Instant.parse("2026-11-01T20:00:00Z")
        assertEquals(listOf(-1L), left(HistoryClearRange.Today, Instant.parse("2026-11-01T04:00:00Z")))
        // It begins at midnight, so the day's first moment is 1 o'clock.
        zone = ZoneId.of("America/Sao_Paulo")
        clock = Instant.parse("2018-11-04T20:00:00Z")
        assertEquals(listOf(-1L), left(HistoryClearRange.Today, Instant.parse("2018-11-04T03:00:00Z")))
    }
}
