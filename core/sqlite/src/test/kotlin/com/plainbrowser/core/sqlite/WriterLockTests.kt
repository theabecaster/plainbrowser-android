package com.plainbrowser.core.sqlite

import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** iOS's `WriterLockTests`, and the checkpoints: what waits for a lock, how long, and what fails instead. */
class WriterLockTests {
    private fun withFiles(busyMilliseconds: Int = WRITER_BUSY_MILLISECONDS, body: suspend (DatabasePool, String) -> Unit) =
        TestFolder().use { folder ->
            val path = folder.file("db.sqlite")
            DatabasePool.bootstrapOpen(setup(path, writerBusyMilliseconds = busyMilliseconds)).use2 { pool ->
                pool.bootstrapWrite { it.execute("CREATE TABLE t (x)") }
                onTestThreads { body(pool, path) }
            }
        }

    private suspend fun DatabasePool.rows() = read { it.longs("SELECT x FROM t ORDER BY x") }

    private suspend fun DatabasePool.insert(value: Int) = write { it.execute("INSERT INTO t VALUES (?)", arguments(value)) }

    /** Runs [write] while another connection holds the WAL's write lock for its first 300 ms. */
    private suspend fun waits(path: String, write: suspend () -> Unit) = RawConnection(path).use { holder ->
        holder.execute("BEGIN IMMEDIATE TRANSACTION")
        val start = TimeSource.Monotonic.markNow()
        val released = CompletableFuture.runAsync(
            { holder.execute("COMMIT TRANSACTION") },
            CompletableFuture.delayedExecutor(300, TimeUnit.MILLISECONDS),
        )
        write()
        assertTrue(start.elapsedNow() >= 250.milliseconds, "the write did not wait for the lock")
        released.get()
    }

    @Test
    fun aWriteWaitsForALockHeldBriefly() = withFiles { pool, path ->
        waits(path) { pool.insert(1) }
        assertEquals(listOf(1L), pool.rows())
    }

    @Test
    fun anAutocommitWriteWaitsForALockHeldBriefly() = withFiles { pool, path ->
        waits(path) { pool.writeWithoutTransaction { it.execute("INSERT INTO t VALUES (2)") } }
        assertEquals(listOf(2L), pool.rows())
    }

    @Test
    fun aLockHeldPastTheLimitFailsTheWrite() = withFiles(busyMilliseconds = 200) { pool, path ->
        RawConnection(path).use { holder ->
            holder.execute("BEGIN IMMEDIATE TRANSACTION")
            val start = TimeSource.Monotonic.markNow()
            val error = assertThrowsSuspending<DatabaseException> { pool.insert(3) }
            assertEquals(DatabaseErrorKind.BUSY, error.kind)
            val waited = start.elapsedNow()
            assertTrue(waited >= 150.milliseconds && waited < 5.seconds, "waited $waited")
            holder.execute("COMMIT TRANSACTION")
        }
        assertEquals(emptyList<Long>(), pool.rows())
        pool.insert(4)
        assertEquals(listOf(4L), pool.rows())
    }

    /** A truncating checkpoint that a reader blocks answers at once, and the writer's own wait is back after it. */
    @Test
    fun aBlockedCheckpointDoesNotWait() = withFiles { pool, path ->
        pool.insert(5)
        RawConnection(path).use { reader ->
            reader.execute("BEGIN DEFERRED TRANSACTION")
            reader.execute("SELECT count(*) FROM t")
            pool.insert(6)
            val start = TimeSource.Monotonic.markNow()
            val error = assertThrowsSuspending<DatabaseException> {
                pool.writeWithoutTransaction { it.checkpoint(CheckpointMode.TRUNCATE) }
            }
            assertEquals(DatabaseErrorKind.BUSY, error.kind)
            // The routine one does what it can.
            pool.writeWithoutTransaction { it.checkpoint(CheckpointMode.PASSIVE) }
            assertTrue(start.elapsedNow() < 1.seconds, "a checkpoint waited for the reader")
            reader.execute("COMMIT TRANSACTION")
        }
        waits(path) { pool.insert(7) }
        assertEquals(listOf(5L, 6L, 7L), pool.rows())
    }

    /** `makeDurable` waits for a reader with an older view up to its limit, and then only this step is due again. */
    @Test
    fun aDurableCheckpointWaitsUpToItsLimit() = withFiles { pool, path ->
        pool.insert(1)
        RawConnection(path).use { reader ->
            reader.execute("BEGIN DEFERRED TRANSACTION")
            reader.execute("SELECT count(*) FROM t")
            pool.insert(2)
            val start = TimeSource.Monotonic.markNow()
            val error = assertThrowsSuspending<DatabaseException> { pool.writeWithoutTransaction { it.makeDurable(200.milliseconds) } }
            assertEquals(DatabaseErrorKind.BUSY, error.kind)
            val waited = start.elapsedNow()
            assertTrue(waited >= 150.milliseconds && waited < 5.seconds, "waited $waited")
            // The commit itself is not in doubt.
            assertEquals(listOf(1L, 2L), pool.rows())
            reader.execute("COMMIT TRANSACTION")
        }
        pool.makeDurable()
        // Everything is in the file itself: a copy of it alone has every row.
        val copy = File("$path.copy").also { File(path).copyTo(it) }
        DatabasePool.bootstrapOpen(copy.path).use2 { assertEquals(listOf(1L, 2L), it.rows()) }
    }
}
