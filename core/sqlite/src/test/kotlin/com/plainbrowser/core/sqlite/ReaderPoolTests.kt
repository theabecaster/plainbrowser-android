package com.plainbrowser.core.sqlite

import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * iOS's `ReaderPoolTests`: waiters, failed opens, close and memory release.
 *
 * Not ported: the four tests "between the phases". iOS asks for a reader in two steps, since a Swift continuation cannot
 * be cancelled before it exists; here it is one step under one lock. `racingReadsAndCancels` and
 * `closeCancelsAParkedWaiter` cover what remains. `oneQueueHopPerOperationTwoWhenAReaderOpens` counts dispatch queue hops.
 */
class ReaderPoolTests {
    private class Pool(folder: TestFolder, readerCount: Int, beforeOpening: () -> Unit) {
        val pool = DatabasePool.bootstrapOpen(setup(folder.file("db.sqlite"), readerCount, beforeOpeningReader = beforeOpening))
        val snapshot get() = pool.readers.snapshot

        init {
            pool.bootstrapWrite { it.execute("CREATE TABLE t (x); INSERT INTO t VALUES (1)") }
        }

        suspend fun count() = pool.read { it.long("SELECT count(*) FROM t") }

        /** A read that keeps its reader until [release]. Returns once it has one. */
        fun hold(scope: CoroutineScope, release: Signal): Operation<Long> {
            val started = Signal()
            return scope.start {
                pool.read { db ->
                    started.fire()
                    release.await()
                    db.long("SELECT count(*) FROM t")
                }
            }.also { started.await() }
        }

        /** Keeps an idle reader's own view busy until [gate], so that a close of it cannot get through. */
        fun blockIdleReader(gate: Signal) {
            val reader = pool.readers.acquireBlocking()
            val isBack = Signal()
            reader.dispatch {
                pool.readers.release(reader)
                isBack.fire()
                gate.await()
            }
            isBack.await()
        }
    }

    private fun withPool(readerCount: Int, beforeOpening: () -> Unit = {}, body: suspend CoroutineScope.(Pool) -> Unit) =
        TestFolder().use { folder ->
            val pool = Pool(folder, readerCount, beforeOpening)
            onTestThreads { body(pool) }
            pool.pool.bootstrapClose()
        }

    private fun snapshot(idle: Int = 0, inUse: Int = 0) = ReaderPool.Snapshot(idle, inUse, idle + inUse, 0, 0)

    /** A parked waiter that is cancelled leaves the line; the next release goes to the next one. */
    @Test
    fun cancellingAParkedWaiter() = withPool(1) { database ->
        val release = Signal()
        val first = database.hold(this, release)
        val cancelled = start { database.count() }
        val next = start { database.count() }
        assertEquals(2, database.snapshot.waiters)
        cancelled.cancel()
        cancelled.assertCancelled()
        assertEquals(1, database.snapshot.waiters)
        release.fire()
        assertEquals(1, first.value())
        assertEquals(1, next.value())
    }

    /**
     * A reader comes for a waiter that is cancelled before it goes on. The caller hears of the cancel at once; its reader is still
     * lent then, and goes back in the next turn of its own view.
     */
    @Test
    fun aReaderThatComesForACancelledReadGoesBack() = withPool(1) { database ->
        assertEquals(1, database.count())
        val reader = database.pool.readers.acquireBlocking()
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { oneThread ->
            val waiting = launch(oneThread) { database.count() }
            until { database.snapshot.waiters == 1 }
            val threadIsBusy = Signal()
            val thread = Signal()
            launch(oneThread) {
                threadIsBusy.fire()
                thread.await()
            }
            threadIsBusy.await()
            val isHandedOver = Signal()
            val view = Signal()
            reader.dispatch {
                database.pool.readers.release(reader)
                isHandedOver.fire()
                view.await()
            }
            isHandedOver.await()
            waiting.cancel()
            thread.fire()
            waiting.join()
            assertEquals(snapshot(inUse = 1), database.snapshot)
            view.fire()
            until { database.snapshot == snapshot(idle = 1) }
        }
        assertEquals(1, database.count())
    }

    /** A waiter hears of a close, once; the holder finishes, and its reader closes after it. */
    @Test
    fun closeCancelsAParkedWaiter() = withPool(1) { database ->
        val release = Signal()
        val holding = database.hold(this, release)
        val waiting = start { database.count() }
        val closing = thread { database.pool.readers.closeBlocking() }
        assertInstanceOf(CancellationException::class.java, waiting.result().exceptionOrNull())
        assertThrowsSuspending<DatabaseException> { database.count() }
        release.fire()
        assertEquals(1, holding.value())
        closing.join()
        assertEquals(snapshot(), database.snapshot)
    }

    /** Many reads on three readers, a third of them cancelled at once: every one ends, and every reader is back. */
    @Test
    fun racingReadsAndCancels() = withPool(3) { database ->
        List(3_000) { index ->
            launch {
                val reading = this@withPool.start { database.count() }
                if (index % 3 == 0) reading.cancel()
                val result = reading.result()
                if (index % 3 != 0) assertEquals(1, result.getOrThrow())
            }
        }.joinAll()
        until { database.snapshot.inUse == 0 }
        val end = database.snapshot
        assertTrue(end.opened in 1..3)
        assertEquals(snapshot(idle = end.opened), end)
        assertEquals(1, database.count())
    }

    // MARK: Failed open, close, memory release

    @Test
    fun aFailedOpenThrowsAndTheNextOpenWorks() {
        val fails = AtomicBoolean(true)
        withPool(2, { if (fails.get()) throw DatabaseException(ResultCode.CANTOPEN) }) { database ->
            assertThrowsSuspending<DatabaseException> { database.count() }
            assertEquals(snapshot(), database.snapshot)
            fails.set(false)
            assertEquals(1, database.count())
        }
    }

    /** A failed open frees its place for the first waiter, which opens a reader of its own. */
    @Test
    fun aFailedOpenServesTheNextWaiter() {
        val attempts = AtomicInteger()
        val opening = Signal()
        val fail = Signal()
        withPool(1, {
            if (attempts.incrementAndGet() == 1) {
                opening.fire()
                fail.await()
                throw DatabaseException("open failed")
            }
        }) { database ->
            val first = start { database.count() }
            opening.await()
            val waiting = start { database.count() }
            assertEquals(1, database.snapshot.waiters)
            fail.fire()
            assertInstanceOf(DatabaseException::class.java, first.result().exceptionOrNull())
            assertEquals(1, waiting.value())
        }
    }

    /** Runs `close` on a thread of its own and waits until the pool refuses new reads. */
    private fun startClosing(database: Pool): Thread {
        val closing = thread { database.pool.bootstrapClose() }
        until { database.pool.readers.isClosedForTests }
        return closing
    }

    private fun assertStillClosing(vararg closing: Thread) {
        // It can only be shown that it did not return for a while.
        closing.forEach { it.join(50) }
        closing.forEach { assertTrue(it.isAlive, "a close returned while a reader was open") }
    }

    /** The pool counts a handle until `sqlite3_close` returned. */
    private fun assertClosed(database: Pool) = assertEquals(snapshot(), database.snapshot)

    @Test
    fun closeWaitsForReadersInUseAndIsIdempotent() = withPool(2) { database ->
        val release = Signal()
        val holding = database.hold(this, release)
        val closing = startClosing(database)
        assertStillClosing(closing)
        release.fire()
        assertEquals(1, holding.value())
        closing.join()
        assertClosed(database)
        database.pool.close()
        assertThrowsSuspending<DatabaseException> { database.count() }
        assertThrowsSuspending<DatabaseException> { database.pool.write {} }
    }

    @Test
    fun concurrentClosesWaitForEachOthersReaders() = withPool(2) { database ->
        val gate = Signal()
        database.blockIdleReader(gate)
        val first = startClosing(database)
        val second = startClosing(database)
        assertStillClosing(first, second)
        gate.fire()
        first.join()
        second.join()
        assertClosed(database)
    }

    @Test
    fun closeWaitsForAMemoryReleaseInProgress() = withPool(2) { database ->
        val gate = Signal()
        database.blockIdleReader(gate)
        val releasing = start { database.pool.releaseMemory() }
        until { database.snapshot.idle == 0 }
        val closing = startClosing(database)
        assertStillClosing(closing)
        gate.fire()
        releasing.value()
        closing.join()
        assertClosed(database)
    }

    /** A close that blocks the only thread on which a memory release could go on: it must not need that thread. */
    @Test
    fun closeOnTheThreadAMemoryReleaseNeedsReturns() = withPool(2) { database ->
        val gate = Signal()
        database.blockIdleReader(gate)
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { oneThread ->
            val releasing = launch(oneThread) { database.pool.releaseMemory() }
            until { database.snapshot.idle == 0 }
            val closing = launch(oneThread) { database.pool.bootstrapClose() }
            until { database.pool.readers.isClosedForTests }
            gate.fire()
            joinAll(releasing, closing)
        }
        assertClosed(database)
    }

    /** A reader that finishes opening after the close: close waits until it is closed too. */
    @Test
    fun closeWaitsForALateOpenerToCloseItsHandle() {
        val opening = Signal()
        val open = Signal()
        withPool(1, {
            opening.fire()
            open.await()
        }) { database ->
            val reading = start { database.count() }
            opening.await()
            val closing = startClosing(database)
            assertStillClosing(closing)
            open.fire()
            closing.join()
            reading.assertCancelled()
            assertClosed(database)
        }
    }

    /** Memory release closes idle readers and takes the memory of those in use later. Both kinds work afterwards. */
    @Test
    fun memoryReleaseThenReuse() = withPool(3) { database ->
        val release = Signal()
        val holding = database.hold(this, release)
        assertEquals(1, database.count())
        assertEquals(snapshot(idle = 1, inUse = 1), database.snapshot)
        database.pool.releaseMemory()
        assertEquals(snapshot(inUse = 1), database.snapshot)
        release.fire()
        assertEquals(1, holding.value())
        assertEquals(snapshot(idle = 1), database.snapshot)
        database.pool.write { it.execute("INSERT INTO t VALUES (2)") }
        assertEquals(2, database.count())
        assertEquals(2, database.pool.read { db -> db.cachedStatement("SELECT count(*) FROM t").fetchOne { it.long(0) } })
    }
}
