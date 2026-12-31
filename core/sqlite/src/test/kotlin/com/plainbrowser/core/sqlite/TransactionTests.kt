package com.plainbrowser.core.sqlite

import java.util.Collections
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/** iOS's `TransactionTests`: transactions, cancellation and transaction callbacks, on both writers. */
class TransactionTests {
    private fun with(kind: WriterKind, body: suspend CoroutineScope.(TestDatabase) -> Unit) =
        withDatabase(kind, "CREATE TABLE t (x)", prepare = {}, body)

    private fun log(): MutableList<String> = Collections.synchronizedList(mutableListOf<String>())

    // MARK: Transactions

    @ParameterizedTest
    @EnumSource
    fun writeCommitsAndAnErrorRollsBack(kind: WriterKind) = with(kind) { database ->
        assertTrue(
            database.writer.write { db ->
                db.execute("INSERT INTO t VALUES (1)")
                db.isInsideTransaction
            },
        )
        assertThrowsSuspending<DatabaseException> {
            database.writer.write { db ->
                db.execute("INSERT INTO t VALUES (2)")
                throw DatabaseException("abort")
            }
        }
        assertEquals(1, database.count())
    }

    @ParameterizedTest
    @EnumSource
    fun writeWithoutTransactionRunsInAutocommit(kind: WriterKind) = with(kind) { database ->
        assertFalse(
            database.writer.writeWithoutTransaction { db ->
                db.execute("INSERT INTO t VALUES (1)")
                db.isInsideTransaction
            },
        )
        assertEquals(1, database.count())
    }

    /** A block that leaves its own transaction open loses it, and hears why: its own error, if it had one. */
    @ParameterizedTest
    @EnumSource
    fun aTransactionLeftOpenIsRolledBack(kind: WriterKind) = with(kind) { database ->
        val open = "BEGIN; INSERT INTO t VALUES (1)"
        assertThrowsSuspending<IllegalStateException> { database.writer.writeWithoutTransaction { it.execute(open) } }
        assertThrowsSuspending<DatabaseException> { database.writer.writeWithoutTransaction { it.execute("$open; SELEC 1") } }
        assertEquals(0, database.count())
    }

    @ParameterizedTest
    @EnumSource
    fun readsCannotWrite(kind: WriterKind) = with(kind) { database ->
        val error = assertThrowsSuspending<DatabaseException> { database.writer.read { it.execute("INSERT INTO t VALUES (1)") } }
        assertEquals(DatabaseErrorKind.READ_ONLY, error.kind)
        // The in-memory read's query_only ends with the read.
        database.writer.write { it.execute("INSERT INTO t VALUES (1)") }
        assertEquals(1, database.count())
    }

    @Test
    fun poolReadsRunDuringAWriteAndSeeTheLastCommit() = with(WriterKind.POOL) { database ->
        database.writer.write { it.execute("INSERT INTO t VALUES (1)") }
        val started = Signal()
        val release = Signal()
        val writing = start {
            database.writer.write { db ->
                db.execute("INSERT INTO t VALUES (2)")
                started.fire()
                release.await()
            }
        }
        started.await()
        assertEquals(1, database.count())
        release.fire()
        writing.value()
        assertEquals(2, database.count())
    }

    // MARK: Cancellation

    @ParameterizedTest
    @EnumSource
    fun cancelledBeforeItsTurnNeverTouchesTheDatabase(kind: WriterKind) = with(kind) { database ->
        val started = Signal()
        val release = Signal()
        val blocker = start {
            database.writer.write {
                started.fire()
                release.await()
            }
        }
        started.await()
        val ran = Signal()
        val queued = start {
            database.writer.write { db ->
                ran.fire()
                db.execute("INSERT INTO t VALUES (1)")
            }
        }
        queued.cancel()
        release.fire()
        blocker.value()
        queued.assertCancelled()
        assertFalse(ran.isFired)
        assertEquals(0, database.count())
    }

    /** The operation is handed over inside `suspendCancellableCoroutine`, whose block must run for a cancelled caller too: else it waits for ever. */
    @Test
    @Timeout(20)
    fun aCallerThatIsCancelledAlreadyEndsAndGivesTheTurnBack() = onTestThreads {
        val serial = SerialConnection.open { Connection.open(":memory:", ConnectionRole.MEMORY, onCallbackFailure = { throw it }, prepare = {}) }
        val turns = log()
        val cancelled = start {
            currentCoroutineContext().cancel()
            serial.run(OperationKind.WRITE, after = { turns += "after" }) { turns += "body" }
        }
        cancelled.assertCancelled()
        assertEquals(listOf("after"), turns)
        assertEquals(1L, serial.run(OperationKind.WRITE, after = { turns += "next" }) { it.long("SELECT 1") })
        assertEquals(listOf("after", "next"), turns)
        serial.onView(Connection::close)
    }

    @ParameterizedTest
    @EnumSource
    fun cancelledDuringAStatementReadThrows(kind: WriterKind) {
        val started = Signal()
        withDatabase(kind, "CREATE TABLE t (x)", prepare = { it.addStarted(started) }) { database ->
            val reading = start { database.writer.read { it.long(ENDLESS_COUNT) } }
            started.await()
            reading.cancel()
            reading.assertCancelled()
            // The connection still works.
            assertEquals(0, database.count())
        }
    }

    @ParameterizedTest
    @EnumSource
    fun cancelledDuringAStatementWriteRollsBack(kind: WriterKind) {
        val started = Signal()
        withDatabase(kind, "CREATE TABLE t (x)", prepare = { it.addStarted(started) }) { database ->
            val writing = start {
                database.writer.write { db ->
                    db.execute("INSERT INTO t VALUES (0)")
                    db.execute("INSERT INTO t $ENDLESS_COUNT")
                }
            }
            started.await()
            writing.cancel()
            writing.assertCancelled()
            assertEquals(0, database.count())
        }
    }

    @ParameterizedTest
    @EnumSource
    fun cancelledBetweenStatementsThrowsAtTheNextOne(kind: WriterKind) = with(kind) { database ->
        val started = Signal()
        val proceed = Signal()
        val reachedSecond = Signal()
        val writing = start {
            database.writer.write { db ->
                db.execute("INSERT INTO t VALUES (1)")
                started.fire()
                proceed.await()
                reachedSecond.fire()
                db.execute("INSERT INTO t VALUES (2)")
            }
        }
        started.await()
        writing.cancel()
        proceed.fire()
        writing.assertCancelled()
        assertTrue(reachedSecond.isFired)
        assertEquals(0, database.count())
    }

    /** A write's COMMIT is not exempt: cancelled after its last statement, it throws and rolls back. */
    @ParameterizedTest
    @EnumSource
    fun cancelledAtCommitWriteRollsBack(kind: WriterKind) = with(kind) { database ->
        val started = Signal()
        val proceed = Signal()
        val writing = start {
            database.writer.write { db ->
                db.execute("INSERT INTO t VALUES (1)")
                started.fire()
                proceed.await()
            }
        }
        started.await()
        writing.cancel()
        proceed.fire()
        writing.assertCancelled()
        assertEquals(0, database.count())
    }

    /** A read's COMMIT is exempt: cancelled after its last statement, it returns its value. */
    @ParameterizedTest
    @EnumSource
    fun cancelledAtCommitReadReturns(kind: WriterKind) = with(kind) { database ->
        val started = Signal()
        val proceed = Signal()
        val reading = start {
            database.writer.read { db ->
                val value = db.long("SELECT 7")
                started.fire()
                proceed.await()
                value
            }
        }
        started.await()
        reading.cancel()
        proceed.fire()
        assertEquals(7, reading.value())
    }

    /** A COMMIT that fails throws SQLite's error, rolls back, reports that, and leaves the connection usable. */
    @ParameterizedTest
    @EnumSource
    fun aFailedCommitRollsBackAndReportsTheRollback(kind: WriterKind) = with(kind) { database ->
        database.writer.bootstrapWrite { db ->
            db.execute(
                """
                CREATE TABLE parent (id INTEGER PRIMARY KEY);
                CREATE TABLE child (parentID INTEGER REFERENCES parent(id) DEFERRABLE INITIALLY DEFERRED)
                """,
            )
        }
        val events = log()
        val failure = assertThrowsSuspending<DatabaseException> {
            database.writer.write { db ->
                db.afterNextTransaction({ events += "commit" }, { events += "rollback" })
                db.execute("INSERT INTO t VALUES (1)")
                // No parent: this fails only at COMMIT.
                db.execute("INSERT INTO child VALUES (42)")
            }
        }
        assertEquals(DatabaseErrorKind.CONSTRAINT to 787, failure.kind to failure.extendedResultCode)
        assertEquals(listOf("rollback"), events)
        assertEquals(0, database.count())
        assertTrue(
            database.writer.write { db ->
                db.execute("INSERT INTO t VALUES (2)")
                db.isInsideTransaction
            },
        )
        assertEquals(1, database.count())
    }

    // MARK: afterNextTransaction

    @ParameterizedTest
    @EnumSource
    fun callbacksRunOnCommitOrRollback(kind: WriterKind) = with(kind) { database ->
        val events = log()
        database.writer.write { db ->
            db.afterNextTransaction({ events += "commit" }, { events += "rollback" })
            db.execute("INSERT INTO t VALUES (1)")
        }
        assertThrowsSuspending<DatabaseException> {
            database.writer.write { db ->
                db.afterNextTransaction({ events += "commit 2" }, { events += "rollback 2" })
                db.execute("INSERT INTO t VALUES (2)")
                throw DatabaseException("abort")
            }
        }
        assertEquals(listOf("commit", "rollback 2"), events)
    }

    @ParameterizedTest
    @EnumSource
    fun callbacksRunInOrderBeforeTheNextOperation(kind: WriterKind) = with(kind) { database ->
        val events = log()
        database.writer.write { db ->
            for (name in listOf("first", "second", "third")) db.afterNextTransaction({ events += name })
            db.execute("INSERT INTO t VALUES (1)")
            events += "body"
        }
        assertEquals(listOf("body", "first", "second", "third"), database.writer.write { events.toList() })
    }

    /** An empty explicit COMMIT still calls onCommit. */
    @ParameterizedTest
    @EnumSource
    fun emptyCommitsDeliverOnCommit(kind: WriterKind) = with(kind) { database ->
        val events = log()
        database.writer.write { it.afterNextTransaction({ events += "empty write" }) }
        database.writer.writeWithoutTransaction { db ->
            db.afterNextTransaction({ events += "BEGIN; COMMIT" })
            db.execute("BEGIN DEFERRED TRANSACTION")
            db.execute("COMMIT TRANSACTION")
        }
        assertEquals(listOf("empty write", "BEGIN; COMMIT"), events)
    }

    @ParameterizedTest
    @EnumSource
    fun callbacksCanRunSQL(kind: WriterKind) = with(kind) { database ->
        database.writer.write { db ->
            db.afterNextTransaction({ it.execute("INSERT INTO t VALUES ('from callback')") })
            db.execute("INSERT INTO t VALUES (1)")
        }
        assertEquals(2, database.count())
    }

    /** A cancel during a callback's SQL neither interrupts nor fails it; the committed data stays. */
    @ParameterizedTest
    @EnumSource
    fun cancelInsideACallbackIsSuppressed(kind: WriterKind) = with(kind) { database ->
        val inCallback = Signal()
        val proceed = Signal()
        var callbackError: Throwable? = AssertionError("not run")
        val writing = start {
            database.writer.write { db ->
                db.afterNextTransaction({
                    inCallback.fire()
                    proceed.await()
                    callbackError = runCatching { it.execute("INSERT INTO t VALUES ('callback')") }.exceptionOrNull()
                })
                db.execute("INSERT INTO t VALUES (1)")
            }
        }
        inCallback.await()
        writing.cancel()
        proceed.fire()
        // The write was committed before the cancel, so it is reported as done.
        writing.value()
        assertNull(callbackError)
        assertEquals(2, database.count())
    }
}
