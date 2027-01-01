package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.signposts.ReadSites
import com.plainbrowser.core.signposts.WriteSites
import com.plainbrowser.core.sqlite.DatabaseException
import com.plainbrowser.core.sqlite.ResultCode
import com.plainbrowser.core.sqlite.arguments
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** iOS's `LaunchReadTests`, as far as they are about the read itself. Those of each store come with the store (docs/plan/04, E5). */
class LaunchReadTests {
    /** A read that is tested, and its waits. */
    private class Reading(val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default), val pauses: Pauses = Pauses()) {
        val read = LaunchRead(ReadSites.pageZooms, scope) { pauses.wait(rest) }
        val tries = Count()

        companion object {
            val rest = 5.seconds
        }
    }

    private fun with(body: suspend CoroutineScope.(Reading) -> Unit) = runBlocking(Dispatchers.Default) {
        val reading = Reading()
        try {
            body(reading)
        } finally {
            reading.scope.cancel()
        }
    }

    /**
     * A store of a person's choices in its smallest form, as every one of them is built (D15): what was chosen before the read worked wins over
     * what is stored, and nobody hears of an empty list meanwhile.
     */
    private class Zooms(private val database: AppDatabase, val reading: Reading) {
        private val lock = Any()
        private var zooms = emptyMap<String, Double>()
        private var isLoaded = false

        /** The next reads fail, and the table can be written all the same. */
        val failures = AtomicInteger()
        val writes = KeptBatches<Pair<String, Double>>(WriteSites.historyBatch, Duration.ZERO, pause = reading.pauses::wait) { batch ->
            database.writer.write { db ->
                for ((site, zoom) in batch) db.execute("INSERT OR REPLACE INTO sitePageZoom VALUES (?, ?)", arguments(site, zoom))
            }
        }

        operator fun get(site: String) = synchronized(lock) { zooms[site] }

        operator fun set(site: String, zoom: Double) {
            synchronized(lock) { zooms = zooms + (site to zoom) }
            writes.add(site to zoom)
        }

        suspend fun load() = reading.read.run {
            if (failures.getAndUpdate { maxOf(0, it - 1) } > 0) throw DatabaseException(ResultCode.IOERR)
            val stored = database.writer.read { db -> db.fetchAll("SELECT site, zoom FROM sitePageZoom") { it.text(0)!! to it.double(1) }.toMap() }
            synchronized(lock) {
                if (!isLoaded) zooms = stored + zooms
                isLoaded = true
            }
            happened()
        }
    }

    private suspend fun AppDatabase.zooms() = writer.read { it.texts("SELECT site || ' ' || zoom FROM sitePageZoom ORDER BY site") }

    /**
     * What is stored is as it was until the read works, though the table could be written all the time. The only statements that write are the
     * person's own two choices, one key each.
     */
    @Test
    fun aFailedReadNeverLeadsToAWrite() = withDatabase { database ->
        with { reading ->
            database.writer.write { it.execute("INSERT INTO sitePageZoom VALUES ('a.example', 1.25), ('b.example', 1.5)") }
            val statements = Collections.synchronizedList(ArrayList<String>())
            database.writer.writeWithoutTransaction { db -> db.trace { statements += it.sql } }
            val writes = { statements.filter { sql -> writing.any { it in sql.uppercase() } } }
            val zooms = Zooms(database, reading)
            zooms.failures.set(3)
            repeat(3) {
                assertFalse(zooms.load())
                assertNull(zooms["a.example"], "not read yet")
            }
            zooms.writes.flush()
            assertEquals(emptyList<String>(), writes())
            assertEquals(listOf("a.example 1.25", "b.example 1.5"), database.zooms())

            zooms["b.example"] = 2.0
            zooms["c.example"] = 0.5
            zooms.writes.flush()
            assertEquals(listOf("a.example 1.25", "b.example 2.0", "c.example 0.5"), database.zooms())
            reading.pauses.end(Reading.rest)
            until { zooms["a.example"] == 1.25 }
            zooms.writes.flush()
            assertEquals(2.0, zooms["b.example"], "what was chosen meanwhile wins over what was stored")
            assertEquals(List(2) { "INSERT OR REPLACE INTO sitePageZoom VALUES (?, ?)" }, writes())
            assertEquals(listOf("a.example 1.25", "b.example 2.0", "c.example 0.5"), database.zooms())
            database.writer.writeWithoutTransaction { it.trace(null) }
        }
    }

    /** A store that would replace a whole state must know it: also whoever waited for another's read, and when the store is gone. */
    @Test
    fun theCallerHearsWhetherTheReadWorked() = with { reading ->
        for (works in listOf(false, true)) {
            val gate = CompletableDeferred<Unit>()
            val loads = List(3) {
                async(start = CoroutineStart.UNDISPATCHED) {
                    reading.read.run {
                        gate.await()
                        if (!works) throw full()
                    }
                }
            }
            gate.complete(Unit)
            assertEquals(List(3) { works }, loads.awaitAll())
        }
        reading.scope.cancel()
        assertFalse(reading.read.run {})
    }

    /** Its rest was over just before a load of the store's took its place. That read worked, so nothing reads again. */
    @Test
    fun aRetryThatIsLateReadsNothing() = with { _ ->
        val reading = Reading(pauses = Pauses(cancellable = false))
        try {
            val read: suspend () -> Unit = { if (reading.tries.incrementAndGet() == 1) throw full() }
            reading.read.run(read)
            until { reading.pauses.open.size == 1 }
            reading.read.run(read)
            reading.pauses.endLate()
            reading.scope.coroutineContext.job.children.toList().forEach { it.join() }
            assertEquals(2, reading.tries.get())
        } finally {
            reading.scope.cancel()
        }
    }

    /** A deleted profile's, while its store is still there: nothing will ever come from it. */
    @Test
    fun aDatabaseThatIsClosedForGoodIsNotReadAgain() = withDatabase { database ->
        with { reading ->
            database.close()
            val log = logged { assertFalse(reading.read.run { val _ = database.writer.read { it.long("SELECT 1") } }) }
            assertEquals(1, log.size)
            assertEquals(emptyList<Job>(), reading.scope.coroutineContext.job.children.toList(), "no retry waits")
        }
    }

    /** One that only rests opens for the read. */
    @Test
    fun aDatabaseThatRestsIsRead() = withFolder { folder ->
        with { reading ->
            val opened = AtomicInteger()
            val database = AppDatabase.resting({ awaitCancellation() }) { flags ->
                val _ = opened.incrementAndGet()
                AppDatabase.openWriter(folder.resolve("plain.sqlite"), flags)
            }
            assertTrue(reading.read.run { val _ = database.writer.read { it.long("SELECT 1") } })
            assertEquals(1, opened.get())
            database.close()
        }
    }

    /** The retry comes on its own after a rest, with no later load, and until it works. */
    @Test
    fun aFailedReadGoesAgainOnItsOwn() = with { reading ->
        val done = CompletableDeferred<Unit>()
        reading.read.run { if (reading.tries.incrementAndGet() < 4) throw full() else done.complete(Unit) }
        assertEquals(1, reading.tries.get(), "the store may go on: the first read ended")
        for (tries in 2..4) {
            until { reading.pauses.open.size == 1 }
            assertEquals(tries - 1, reading.tries.get())
            reading.pauses.end(Reading.rest)
            until { reading.tries.get() == tries }
        }
        done.await()
        reading.scope.coroutineContext.job.children.toList().forEach { it.join() }
        assertEquals(3, reading.pauses.lengths.size, "it worked, so nothing is due")
    }

    @Test
    fun aLoadWhileTheReadRunsWaitsForItAndReadsNothingItself() = with { reading ->
        val gate = CompletableDeferred<Unit>()
        val read: suspend () -> Unit = {
            val _ = reading.tries.incrementAndGet()
            gate.await()
        }
        val loads = List(5) { async(start = CoroutineStart.UNDISPATCHED) { reading.read.run(read) } }
        until { reading.tries.get() > 0 }
        assertTrue(loads.none { it.isCompleted }, "each waits for the read")
        gate.complete(Unit)
        val _ = loads.awaitAll()
        assertEquals(1, reading.tries.get())
    }

    /** The store's next load reads at once, and the retry that was due does not read a second time. */
    @Test
    fun theNextLoadTakesThePlaceOfTheRetry() = with { reading ->
        val read: suspend () -> Unit = { if (reading.tries.incrementAndGet() == 1) throw full() }
        reading.read.run(read)
        until { reading.pauses.open.size == 1 }
        reading.read.run(read)
        assertEquals(2, reading.tries.get())
        assertEquals(emptyList<Duration>(), reading.pauses.open)
    }

    /** A database that closes while a read waits for a reader ends that read with a cancellation. The store is as unread as before. */
    @Test
    fun aReadThatWasCancelledHasFailed() = with { reading ->
        val log = logged {
            reading.read.run { if (reading.tries.incrementAndGet() == 1) throw CancellationException("the database closed") }
            reading.pauses.end(Reading.rest)
            until { reading.tries.get() == 2 }
        }
        assertEquals(listOf("read failed at siteChoices.readZooms: other 0"), log)
    }

    /** Whoever asked for it is gone. The store still needs what it reads. */
    @Test
    fun aCallerThatIsCancelledDoesNotEndTheRead() = with { reading ->
        val gate = CompletableDeferred<Unit>()
        val done = Count()
        val caller = launch {
            reading.read.run {
                val _ = reading.tries.incrementAndGet()
                gate.await()
                val _ = done.incrementAndGet()
            }
        }
        until { reading.tries.get() == 1 }
        caller.cancelAndJoin()
        gate.complete(Unit)
        until { done.get() == 1 }
    }

    @Test
    fun withItsStoreGoneNothingReadsAgain() = with { reading ->
        val log = logged {
            reading.read.run {
                val _ = reading.tries.incrementAndGet()
                throw full()
            }
            until { reading.pauses.open.size == 1 }
            reading.scope.cancel()
            reading.read.run { val _ = reading.tries.incrementAndGet() }
        }
        assertEquals(1, reading.tries.get())
        assertEquals(1, log.size)
    }

    /** That is no failure, and nobody hears of it. */
    @Test
    fun aReadThatEndsWithItsStoreIsNotLogged() = with { reading ->
        val log = logged {
            launch(start = CoroutineStart.UNDISPATCHED) {
                reading.read.run {
                    val _ = reading.tries.incrementAndGet()
                    awaitCancellation()
                }
            }
            until { reading.tries.get() == 1 }
            reading.scope.cancel()
            reading.scope.coroutineContext.job.join()
        }
        assertEquals(emptyList<String>(), log)
        assertEquals(emptyList<Duration>(), reading.pauses.lengths)
    }

    /** What the store does with the rows, it does where it lives. On the phone that is the main thread, and the read may end in the call. */
    @Test
    fun aReadRunsWhereItsStoreLives() {
        lateinit var home: Thread
        val executor = Executors.newSingleThreadExecutor { body -> Thread(body).also { home = it } }
        try {
            for (dispatcher in listOf(executor.asCoroutineDispatcher(), Dispatchers.Unconfined)) runBlocking {
                val reading = Reading(CoroutineScope(SupervisorJob() + dispatcher))
                var place: Thread? = null
                val read: suspend () -> Unit = {
                    place = Thread.currentThread()
                    if (reading.tries.incrementAndGet() == 1) throw full()
                }
                reading.read.run(read)
                assertEquals(if (dispatcher == Dispatchers.Unconfined) Thread.currentThread() else home, place)
                reading.read.run(read)
                assertEquals(2, reading.tries.get())
                reading.scope.cancel()
            }
        } finally {
            executor.shutdown()
        }
    }

    /** SQLite's words, the statement and the address in it stay out. */
    @Test
    fun theLogNamesTheStoreAndTheCode() = withDatabase { database ->
        with { reading ->
            val log = logged {
                reading.read.run { database.writer.read { it.long("SELECT x FROM \"https://person.example/secret\"") }.let { } }
            }
            assertEquals(listOf("read failed at siteChoices.readZooms: SQLite 1"), log)
        }
    }

    /** The rest is iOS's. */
    @Test
    fun theRestIsFiveSeconds() {
        assertEquals(5_000.milliseconds, FixedChoices.storeReadRetryDelay)
    }

    private fun full() = DatabaseException(ResultCode.FULL)

    private companion object {
        val writing = listOf("INSERT", "UPDATE", "DELETE", "REPLACE", "DROP", "ALTER", "CREATE")
    }
}
