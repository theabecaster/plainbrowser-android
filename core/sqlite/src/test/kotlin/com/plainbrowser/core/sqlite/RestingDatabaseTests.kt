package com.plainbrowser.core.sqlite

import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn
import kotlin.coroutines.resume
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** A profile's database closes when nobody uses it, and the next use opens the same one again (docs/plan/04, D6). */
class RestingDatabaseTests {
    /** The database, with an idle time that ends when the test says so. */
    private class Resting(folder: TestFolder) {
        val path = folder.file("db.sqlite")
        val opened = AtomicInteger()

        /** Opened and not closed to the end. Never more than one. */
        private val inUse = AtomicInteger()
        val isFileInUse get() = inUse.get() > 0

        @Volatile
        private var time = CompletableDeferred<Unit>()
        val database = RestingDatabase(
            // Too late to cancel, as a timer can be, and [passTime] itself does what comes next.
            idle = {
                suspendCoroutineUninterceptedOrReturn { waiting ->
                    val _ = time.invokeOnCompletion { waiting.resume(Unit) }
                    COROUTINE_SUSPENDED
                }
            },
            open = {
                val _ = opened.incrementAndGet()
                assertEquals(1, inUse.incrementAndGet())
                val pool = DatabasePool.open(path, { throw AssertionError("a callback failed", it) }) { db ->
                    db.add(DatabaseFunction("seven", 0) { 7 })
                    db.execute("PRAGMA cache_size = -4321")
                }
                object : DatabaseWriter by pool {
                    override suspend fun close() {
                        pool.close()
                        val _ = inUse.decrementAndGet()
                    }
                }
            },
        )

        suspend fun count() = database.read { it.long("SELECT count(*) FROM t") }

        /** The time is over for whoever waits for it. */
        fun passTime() {
            val over = time
            time = CompletableDeferred()
            over.complete(Unit)
        }

        /** The time is over until the file is closed. */
        fun rest() {
            time.complete(Unit)
            until { !isFileInUse }
            time = CompletableDeferred()
        }
    }

    private fun with(body: suspend CoroutineScope.(Resting) -> Unit) = TestFolder().use { folder ->
        onTestThreads {
            val resting = Resting(folder)
            assertFalse(resting.database.isOpen)
            resting.database.write { it.execute("CREATE TABLE t (x)") }
            body(resting)
            resting.database.close()
            assertFalse(resting.isFileInUse)
        }
    }

    @Test
    fun itClosesWhenIdleAndOpensTheSameAgain() = with { resting ->
        assertTrue(resting.database.isOpen && resting.isFileInUse)
        resting.rest()
        assertFalse(resting.database.isOpen)
        // The same settings and functions, on the writer and on a reader.
        for (ask in listOf<suspend ((Database) -> List<Any?>) -> List<Any?>>({ resting.database.read(it) }, { resting.database.writeWithoutTransaction(it) })) {
            val answers = ask { db ->
                listOf("SELECT seven()", "PRAGMA cache_size", "PRAGMA foreign_keys", "PRAGMA journal_mode")
                    .map { sql -> db.fetchOne(sql) { row -> row.value(0) } }
            }
            assertEquals(
                listOf(DatabaseValue.Integer(7), DatabaseValue.Integer(-4321), DatabaseValue.Integer(1), DatabaseValue.Text("wal")), answers,
            )
        }
        assertEquals(2, resting.opened.get())
        // And the hooks: an observer hears.
        val heard = Collections.synchronizedList(mutableListOf<Long>())
        val observer = ChangeObserver(setOf("t")) { heard += it }
        resting.database.addObserver(observer)
        resting.database.write { it.execute("INSERT INTO t VALUES (1)") }
        assertEquals(1, heard.size)
        resting.database.removeObserver(observer)
    }

    /** The time that began before a use ends in the middle of it, and nothing closes. */
    @Test
    fun aUseStartsTheTimeAgain() = with { resting ->
        val reading = Signal()
        val release = Signal()
        val read = start {
            resting.database.read {
                reading.fire()
                release.await()
                it.long("SELECT count(*) FROM t")
            }
        }
        reading.await()
        resting.passTime()
        assertTrue(resting.database.isOpen)
        release.fire()
        assertEquals(0, read.value())
        assertEquals(1, resting.opened.get())
        resting.rest()
    }

    /** The write waits for its turn while the time passes: it counts as a use. */
    @Test
    fun aWaitingWriteKeepsItOpen() = with { resting ->
        val writing = Signal()
        val release = Signal()
        val first = start {
            resting.database.write {
                writing.fire()
                release.await()
                it.execute("INSERT INTO t VALUES (1)")
            }
        }
        writing.await()
        val second = start { resting.database.write { it.execute("INSERT INTO t VALUES (2)") } }
        resting.passTime()
        release.fire()
        first.value()
        second.value()
        assertEquals(2, resting.count())
        assertEquals(1, resting.opened.get())
    }

    /** The cancelled operation has ended before the time starts, so its interrupt reaches no connection that closes. */
    @Test
    fun aLateCancelAndTheClosing() = with { resting ->
        repeat(50) {
            val started = Signal()
            val endless = start {
                resting.database.read { db ->
                    db.addStarted(started)
                    db.long(ENDLESS_COUNT)
                }
            }
            started.await()
            endless.cancel()
            endless.assertCancelled()
            endless.cancel()
            resting.rest()
            resting.database.write { it.execute("INSERT INTO t VALUES (1)") }
        }
        assertEquals(50, resting.count())
    }

    @Test
    fun aLiveObserverKeepsItOpen() = with { resting ->
        val heard = AtomicInteger()
        val observer = ChangeObserver(setOf("t")) { val _ = heard.incrementAndGet() }
        // Twice is once, and one removal ends it.
        repeat(2) { resting.database.addObserver(observer) }
        resting.passTime()
        resting.database.write { it.execute("INSERT INTO t VALUES (1)") }
        assertEquals(1, resting.opened.get())
        assertEquals(1, heard.get())
        resting.database.removeObserver(observer)
        resting.rest()
    }

    /** The idle time ends no flow, and closing for good ends it without an error. */
    @Test
    fun aCollectorKeepsItOpenUntilItClosesForGood() = with { resting ->
        val counts = Collections.synchronizedList(mutableListOf<Long>())
        val collecting = start { resting.database.observe(setOf("t")) { it.long("SELECT count(*) FROM t") }.collect { counts += it } }
        until { counts.toList() == listOf(0L) }
        resting.passTime()
        resting.database.write { it.execute("INSERT INTO t VALUES (1)") }
        until { counts.toList() == listOf(0L, 1L) }
        assertEquals(1, resting.opened.get())
        resting.database.close()
        withTimeout(10_000) { collecting.value() }
    }

    @Test
    fun aPassKeepsItOpenBetweenItsOperations() = with { resting ->
        resting.database.keepOpen {
            resting.database.write { it.execute("INSERT INTO t VALUES (1)") }
            resting.passTime()
            assertTrue(resting.database.isOpen)
            assertEquals(1, resting.count())
        }
        assertEquals(1, resting.opened.get())
        resting.rest()
    }

    /** Uses that come while it closes wait, and find one new database. */
    @Test
    fun usesWhileItClosesOpenItOnce() = with { resting ->
        repeat(100) { round ->
            resting.passTime()
            val uses = List(4) { start { resting.database.write { it.execute("INSERT INTO t VALUES (1)") } } }
            uses.forEach { it.value() }
            assertEquals(4L * (round + 1), resting.count())
        }
        assertTrue(resting.opened.get() <= 101)
    }

    @Test
    fun releasingMemoryDoesNotOpenIt() = with { resting ->
        resting.rest()
        resting.database.releaseMemory()
        assertEquals(1, resting.opened.get())
        resting.database.makeDurable()
        assertEquals(2, resting.opened.get())
        resting.database.releaseMemory()
    }

    @Test
    fun aFailedOpenIsTriedAgainByTheNextUse() = TestFolder().use { folder ->
        onTestThreads {
            val attempts = AtomicInteger()
            val database = RestingDatabase(idle = {}, open = {
                if (attempts.incrementAndGet() == 1) throw DatabaseException(ResultCode.CANTOPEN)
                DatabasePool.open(folder.file("db.sqlite"))
            })
            assertThrowsSuspending<DatabaseException> { database.read {} }
            assertEquals(1, database.read { it.long("SELECT 1") })
            database.close()
        }
    }

    @Test
    fun whoDoesNotCountOpensNothing() = with { resting ->
        resting.rest()
        resting.database.whileOpen { throw AssertionError("it rests") }
        assertEquals(1, resting.opened.get())
        assertFalse(resting.database.isOpen)
    }

    /** Each idle time has a signal of its own, and its end runs the close itself, on the thread of the test. None is ever cancelled in time. */
    private class Periods {
        val ends = List(3) { CompletableDeferred<Unit>() }
        private val begun = List(3) { CompletableDeferred<Unit>() }
        private val number = AtomicInteger()
        val count get() = number.get()
        suspend fun hasBegun(period: Int) = withTimeout(10_000) { begun[period].await() }

        suspend fun idle() {
            val mine = number.getAndIncrement()
            suspendCoroutineUninterceptedOrReturn<Unit> { waiting ->
                val _ = ends[mine].invokeOnCompletion { waiting.resume(Unit) }
                begun[mine].complete(Unit)
                COROUTINE_SUSPENDED
            }
        }
    }

    /** The idle time ends while somebody is there who does not count: the file stays open under him, and closes behind him. */
    @Test
    fun whoDoesNotCountHoldsTheFileAndNotItsRest() = TestFolder().use { folder ->
        onTestThreads {
            val periods = Periods()
            val database = RestingDatabase(periods::idle) { DatabasePool.open(folder.file("db.sqlite")) }
            database.write { it.execute("CREATE TABLE t (x)") }
            periods.hasBegun(0)
            database.whileOpen { file ->
                periods.ends[0].complete(Unit)
                assertTrue(database.isOpen)
                file.write { it.execute("INSERT INTO t VALUES (1)") }
            }
            until { !database.isOpen }
            assertEquals(1, periods.count)
            assertEquals(1, database.read { it.long("SELECT count(*) FROM t") })
            database.close()
        }
    }

    /** The first idle time ends late, when a use has already begun the second one. Only the second one closes the file. */
    @Test
    fun anEarlierIdleTimeClosesNothing() = TestFolder().use { folder ->
        onTestThreads {
            val periods = Periods()
            val database = RestingDatabase(periods::idle) { DatabasePool.open(folder.file("db.sqlite")) }
            database.write { it.execute("CREATE TABLE t (x)") }
            periods.hasBegun(0)
            database.read {}
            periods.hasBegun(1)
            periods.ends[0].complete(Unit)
            assertTrue(database.isOpen)
            periods.ends[1].complete(Unit)
            assertFalse(database.isOpen)
            database.close()
        }
    }

    /** Whoever hears of an opening and looks finds it open. */
    @Test
    fun anOpeningIsToldWhenTheFileIsThere() = TestFolder().use { folder ->
        onTestThreads {
            lateinit var database: RestingDatabase
            val seen = Collections.synchronizedList(mutableListOf<Boolean>())
            database = RestingDatabase({ awaitCancellation() }, onOpened = { seen += database.isOpen }) { DatabasePool.open(folder.file("db.sqlite")) }
            repeat(2) { database.read {} }
            assertEquals(listOf(true), seen.toList())
            database.close()
        }
    }

    @Test
    fun closedForGood() = with { resting ->
        assertThrowsSuspending<IllegalStateException> {
            resting.database.write { runBlocking { resting.database.close() } }
        }
        assertEquals(0, resting.count())
        repeat(2) { resting.database.close() }
        assertEquals(ResultCode.MISUSE, assertThrowsSuspending<DatabaseException> { resting.database.read {} }.resultCode)
        assertThrowsSuspending<DatabaseException> { resting.database.addObserver(ChangeObserver(setOf("t")) {}) }
        assertEquals(1, resting.opened.get())
    }

    /**
     * The file closes in the very moment between a look and a use: [whenAsked] runs where the release asks whether it may wait.
     * Nothing opens again only to give memory back.
     */
    private class Hooked(private val pool: DatabaseWriter, private val whenAsked: () -> Unit, private val whenReleasing: suspend () -> Unit) :
        DatabaseWriter by pool, Turns {
        override fun refuseWaitForOneself() = whenAsked()
        override fun refuseToBlock() = Unit
        override suspend fun releaseMemory() {
            whenReleasing()
            pool.releaseMemory()
        }
    }

    @Test
    fun aReleaseOfMemoryNeverOpensWhatClosesMeanwhile() = TestFolder().use { folder ->
        onTestThreads {
            val opened = AtomicInteger()
            val time = CompletableDeferred<Unit>()
            var whenAsked = {}
            val database = RestingDatabase({ time.await() }) {
                val _ = opened.incrementAndGet()
                Hooked(DatabasePool.open(folder.file("db.sqlite")), { whenAsked() }) {}
            }
            database.write { it.execute("CREATE TABLE t (x)") }
            whenAsked = {
                whenAsked = {}
                time.complete(Unit)
                until { !database.isOpen }
            }
            database.releaseMemory()
            assertEquals(1, opened.get())
            assertFalse(database.isOpen)
            database.close()
        }
    }

    /** The other order: a release that has begun is a use, and the file stays open until it ends. */
    @Test
    fun aDatabaseDoesNotCloseUnderAReleaseOfMemory() = TestFolder().use { folder ->
        onTestThreads {
            val opened = AtomicInteger()
            var time = CompletableDeferred<Unit>()
            val releasing = CompletableDeferred<Unit>()
            val goOn = CompletableDeferred<Unit>()
            val isIdle = CompletableDeferred<Unit>()
            // The end of the idle time runs the close itself, on the thread of this test, up to where it waits.
            val idle: suspend () -> Unit = {
                suspendCoroutineUninterceptedOrReturn { waiting ->
                    val _ = time.invokeOnCompletion { waiting.resume(Unit) }
                    isIdle.complete(Unit)
                    COROUTINE_SUSPENDED
                }
            }
            val database = RestingDatabase(idle) {
                val _ = opened.incrementAndGet()
                Hooked(DatabasePool.open(folder.file("db.sqlite")), {}) {
                    releasing.complete(Unit)
                    goOn.await()
                }
            }
            database.write { it.execute("CREATE TABLE t (x)") }
            isIdle.await()
            val release = start { database.releaseMemory() }
            releasing.await()
            time.complete(Unit)
            assertTrue(database.isOpen)
            time = CompletableDeferred()
            goOn.complete(Unit)
            release.value()
            assertEquals(1, opened.get())
            database.close()
        }
    }
}
