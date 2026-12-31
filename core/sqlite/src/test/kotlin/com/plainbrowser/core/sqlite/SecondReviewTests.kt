package com.plainbrowser.core.sqlite

import java.util.Collections
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.ValueSource

/**
 * What the review of the layer found (docs/reviews/sqlite-r1-codex.md); the numbers are its points. Point 2 is in MigratorTests, 5 and
 * 9 are in ObserveTests, 8 is in RowCursorTests.
 */
@Timeout(20, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class SecondReviewTests {
    private val waited = "a database operation waited for itself"

    // MARK: 1. A function that reaches for the statement that runs it

    @ParameterizedTest
    @EnumSource
    fun aFunctionIsRefusedTheDatabase(kind: WriterKind) {
        lateinit var self: Database
        lateinit var statement: Statement
        val refused = mutableListOf<Boolean>()
        val touches = DatabaseFunction("touches", 0) {
            refused.clear()
            refused += listOf<() -> Any?>({ self.changesCount }, { statement.columnCount }).map { runCatching(it).isFailure }
            // These end the statement in the middle of its step: only where the harmless ones were refused.
            if (false !in refused) {
                refused += listOf<() -> Any?>({ statement.reset() }, { statement.close() }, { statement.fetchAll { it.long(0) } }, { self.execute("SELECT 1") })
                    .map { runCatching(it).isFailure }
            }
            refused.size
        }
        withDatabase(kind, prepare = { it.add(touches) }) { database ->
            database.writer.read { db ->
                self = db
                statement = db.makeStatement("SELECT touches()")
                assertEquals(6, statement.fetchOne { it.long(0) })
                assertEquals(List(6) { true }, refused)
                // The block has its database back.
                assertEquals(1, statement.columnCount)
                assertEquals(1, db.long("SELECT 1"))
            }
        }
    }

    /** What a function throws is turned into words while its statement still runs, and those words are the exception's own code. */
    @ParameterizedTest
    @EnumSource
    fun anExceptionOfAFunctionIsRefusedTheDatabase(kind: WriterKind) {
        lateinit var statement: Statement
        val refused = mutableListOf<Boolean>()
        class Probing : RuntimeException() {
            override fun toString(): String {
                refused += runCatching { statement.columnCount }.isFailure
                return "probed"
            }
        }
        class Failing : RuntimeException() {
            override fun toString(): String = "${statement.columnCount}"
        }
        val prepare = { db: Database ->
            db.add(DatabaseFunction("probes", 0) { throw Probing() })
            db.add(DatabaseFunction("fails", 0) { throw Failing() })
        }
        withDatabase(kind, prepare = prepare) { database ->
            database.writer.read { db ->
                statement = db.makeStatement("SELECT probes()")
                val probed = assertThrows<DatabaseException> { val _ = statement.fetchOne { it.long(0) } }
                assertEquals("probed", probed.detail)
                assertEquals(listOf(true), refused)
                // Without words of its own it still fails the statement, and only that.
                statement = db.makeStatement("SELECT fails()")
                val failed = assertThrows<DatabaseException> { val _ = statement.fetchOne { it.long(0) } }
                assertEquals(ResultCode.ERROR to Failing::class.java.name, failed.resultCode to failed.detail)
                assertEquals(1, db.long("SELECT 1"))
            }
        }
    }

    // MARK: 3. A blocking close of a resting database, inside a turn of its own

    /** Runs [then] where an unconfined caller goes on: in the turn of its operation. */
    private fun afterOne(database: DatabaseWriter, isRead: Boolean, then: () -> Unit): Throwable? {
        val gate = Signal()
        val seen = CompletableFuture<Throwable?>()
        CoroutineScope(Dispatchers.Unconfined).launch {
            if (isRead) database.read { gate.await() } else database.write { gate.await() }
            seen.complete(runCatching(then).exceptionOrNull())
        }
        gate.fire()
        // The limit is there for the failure: a refusal comes at once.
        return seen.get(10, TimeUnit.SECONDS)
    }

    private fun resting(folder: TestFolder, idle: suspend () -> Unit) =
        RestingDatabase(idle) { DatabasePool.open(setup(folder.file("db.sqlite"))) }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun aBlockingCallOfARestingDatabaseInItsOwnTurnIsRefused(isRead: Boolean) {
        val calls = listOf<(DatabaseWriter) -> Unit>({ it.bootstrapClose() }, { it.bootstrapWrite {} }, { it.bootstrapRead {} })
        for (call in calls) {
            TestFolder().use { folder ->
                val database = resting(folder) { CompletableDeferred<Unit>().await() }
                assertEquals(waited, afterOne(database, isRead) { call(database) }?.message)
                // The refusal changed nothing.
                assertTrue(database.isOpen)
                assertEquals(1, database.bootstrapWrite { it.long("SELECT 1") })
                database.bootstrapClose()
                assertFalse(database.isOpen)
            }
        }
    }

    /** The idle close has begun and waits for this turn, so whoever waits for that close here waits for itself. */
    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun aBlockingCallInATurnThatTheIdleCloseWaitsForIsRefused(isRead: Boolean) = TestFolder().use { folder ->
        val time = CompletableDeferred<Unit>()
        val database = resting(folder) { time.await() }
        val error = afterOne(database, isRead) {
            time.complete(Unit)
            until { !database.isOpen }
            database.bootstrapClose()
        }
        assertEquals(waited, error?.message)
        assertEquals(1, database.bootstrapWrite { it.long("SELECT 1") })
        database.bootstrapClose()
    }

    // MARK: 4. Whoever holds something of the database

    /** With one reader, the inner read would wait for the outer one. */
    @Test
    fun anOperationInsideAReadIsRefused() = TestFolder().use { folder ->
        DatabasePool.bootstrapOpen(setup(folder.file("db.sqlite"), readerCount = 1)).use2 { pool ->
            val calls = mapOf<String, suspend () -> Unit>(
                "read" to { pool.read {} },
                "write" to { pool.write {} },
                "writeWithoutTransaction" to { pool.writeWithoutTransaction {} },
                "addObserver" to { pool.addObserver(ChangeObserver(setOf("t")) {}) },
                "observe" to { val _ = pool.observe(setOf("t")) { 1 }.first() },
                "releaseMemory" to { pool.releaseMemory() },
                "makeDurable" to { pool.makeDurable() },
                "close" to { pool.close() },
                "bootstrapRead" to { pool.bootstrapRead {} },
                "bootstrapWrite" to { pool.bootstrapWrite {} },
            )
            onTestThreads {
                val messages = calls.mapValues { (_, call) ->
                    pool.read { runCatching { runBlocking { withTimeout(2_000) { call() } } }.exceptionOrNull()?.message }
                }
                assertEquals(calls.mapValues { waited }, messages)
                for (call in listOf(calls.getValue("read"), calls.getValue("observe"))) {
                    assertEquals(waited, pool.write { runCatching { runBlocking { call() } }.exceptionOrNull()?.message })
                }
                assertEquals(1, pool.read { it.long("SELECT 1") })
            }
        }
    }

    /** Behind a wrapper that knows nothing of turns, the pool refuses the observer. There is none to take away then. */
    @ParameterizedTest
    @EnumSource
    fun observingThroughAWrapperInsideAWriteIsRefused(kind: WriterKind) = withDatabase(kind) { database ->
        val wrapper = object : DatabaseWriter by database.writer {}
        val message = database.writer.write { runCatching { runBlocking { wrapper.observe(setOf("t")) { 1 }.first() } }.exceptionOrNull()?.message }
        assertEquals(waited, message)
        assertEquals(1, database.writer.write { it.long("SELECT 1") })
    }

    /** The setup of a reader is inside the pool's work too. */
    @Test
    fun aReadInsideTheSetupOfAReaderIsRefused() = TestFolder().use { folder ->
        var message: String? = null
        lateinit var pool: DatabasePool
        val opening = { message = runCatching { runBlocking { withTimeout(2_000) { pool.read {} } } }.exceptionOrNull()?.message }
        pool = DatabasePool.bootstrapOpen(setup(folder.file("db.sqlite"), readerCount = 1, beforeOpeningReader = opening))
        pool.use2 {
            assertEquals(1, pool.bootstrapRead { it.long("SELECT 1") })
            assertEquals(waited, message)
        }
    }

    // MARK: 6. An observer and what keeps the database open for it

    /** Taken away and registered again at once: it hears, and only while it is registered does the database stay open. */
    @Test
    fun anObserverAndItsLeaseChangeTogether() = TestFolder().use { folder ->
        onTestThreads {
            val time = CompletableDeferred<Unit>()
            val removal = CompletableDeferred<Unit>()
            val database = RestingDatabase({ time.await() }) {
                val pool = DatabasePool.open(setup(folder.file("db.sqlite")))
                object : DatabaseWriter by pool {
                    override suspend fun removeObserver(observer: ChangeObserver) {
                        removal.await()
                        pool.removeObserver(observer)
                    }
                }
            }
            database.write { it.execute("CREATE TABLE t (x)") }
            val heard = Collections.synchronizedList(mutableListOf<Long>())
            val observer = ChangeObserver(setOf("t")) { heard += it }
            database.addObserver(observer)
            val removing = start { database.removeObserver(observer) }
            val adding = start { database.addObserver(observer) }
            removal.complete(Unit)
            removing.value()
            adding.value()
            database.write { it.execute("INSERT INTO t VALUES (1)") }
            assertEquals(1, heard.size)
            assertTrue(database.isOpen)
            database.removeObserver(observer)
            time.complete(Unit)
            until { !database.isOpen }
            database.close()
        }
    }

    // MARK: 7. An interrupted thread that waits

    /** [call] on a thread of its own, for a test that interrupts it. */
    private class Waiting<T>(call: () -> T) {
        private val outcome = CompletableFuture<Pair<Result<T>, Boolean>>()
        val thread: Thread = thread(isDaemon = true) { outcome.complete(runCatching(call) to Thread.interrupted()) }
        val isDone get() = outcome.isDone

        /** Its result, and it must still be marked as interrupted. */
        fun value(): T {
            val (result, wasInterrupted) = outcome.get(10, TimeUnit.SECONDS)
            return result.getOrThrow().also { assertTrue(wasInterrupted, "the interruption was swallowed") }
        }

        fun interrupt() {
            until { thread.state == Thread.State.WAITING }
            thread.interrupt()
        }
    }

    @Test
    fun anInterruptedReadGivesItsReaderBack() = TestFolder().use { folder ->
        val pool = DatabasePool.bootstrapOpen(setup(folder.file("db.sqlite"), readerCount = 1))
        val reading = Signal()
        val release = Signal()
        val first = thread(isDaemon = true) {
            pool.bootstrapRead {
                reading.fire()
                release.await()
            }
        }
        reading.await()
        val second = Waiting { pool.bootstrapRead { it.long("SELECT 1") } }
        until { pool.readers.snapshot.waiters == 1 }
        second.interrupt()
        release.fire()
        assertEquals(1, second.value())
        first.join()
        until { pool.readers.snapshot.idle == 1 }
        pool.bootstrapClose()
    }

    @Test
    fun anInterruptedOpenGivesItsDatabase() = TestFolder().use { folder ->
        val isOpening = Signal()
        val release = Signal()
        val opening = Waiting {
            DatabasePool.bootstrapOpen(folder.file("db.sqlite")) {
                isOpening.fire()
                release.await()
            }
        }
        isOpening.await()
        opening.interrupt()
        release.fire()
        opening.value().bootstrapClose()
    }

    @Test
    fun anInterruptedCloseStillWaits() = TestFolder().use { folder ->
        val pool = DatabasePool.bootstrapOpen(setup(folder.file("db.sqlite")))
        val reading = Signal()
        val release = Signal()
        val read = thread(isDaemon = true) {
            pool.bootstrapRead {
                reading.fire()
                release.await()
            }
        }
        reading.await()
        val closing = Waiting { pool.bootstrapClose() }
        until { pool.readers.isClosedForTests }
        closing.interrupt()
        assertFalse(closing.isDone)
        release.fire()
        closing.value()
        assertEquals(0, pool.readers.snapshot.opened)
        read.join()
    }

    @Test
    fun anInterruptedCallerOfARestingDatabaseGetsItsResult() = TestFolder().use { folder ->
        val database = resting(folder) { CompletableDeferred<Unit>().await() }
        val calls = listOf(
            { database.bootstrapWrite { it.long("SELECT 1") } },
            { database.bootstrapRead { it.long("SELECT 1") } },
            { database.bootstrapClose().let { 1L } },
        )
        for (call in calls) {
            val waiting = Waiting {
                Thread.currentThread().interrupt()
                call()
            }
            assertEquals(1, waiting.value())
        }
        assertFalse(database.isOpen)
    }
}
