package com.plainbrowser.core.sqlite

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.durableCheckpointWait
import kotlin.time.Duration
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * A database: one connection that writes and, for a file, readers beside it. Blocks run on a connection's own view, never
 * on the caller's thread, and must not suspend or keep the [Database] they receive.
 *
 * Errors are [DatabaseException], `CancellationException`, or what the block throws. A cancelled write either committed
 * whole and returns, or left nothing behind and throws.
 *
 * Whoever holds something of this database, the block of any of its operations, is refused before it waits for more of it.
 *
 * What is called `bootstrap…` blocks the caller. It is for the start of the app and for tests, never on the main thread. An
 * interruption does not cut it short; the thread stays marked as interrupted.
 */
interface DatabaseWriter {
    /** One consistent view of the last commit. For a file it runs beside writes. */
    suspend fun <T> read(body: (Database) -> T): T

    /** One transaction, from `BEGIN IMMEDIATE` to `COMMIT`; any error rolls it back. */
    suspend fun <T> write(body: (Database) -> T): T

    /**
     * The same, and once it has returned this and every commit before it survive a loss of power. It syncs the log, and is cheaper than [makeDurable]. A body
     * that changes nothing writes nothing, and then nothing is synced.
     */
    suspend fun <T> writeDurably(body: (Database) -> T): T

    /** On the writer, outside any transaction. */
    suspend fun <T> writeWithoutTransaction(body: (Database) -> T): T

    /** On the writer, outside any transaction. */
    fun <T> bootstrapWrite(body: (Database) -> T): T

    fun <T> bootstrapRead(body: (Database) -> T): T

    /**
     * Brings every commit into the database file, so that it survives a loss of power. New writes wait behind it, for
     * [FixedChoices.durableCheckpointWait] at most: a read with an older view that takes longer makes it fail as busy. The
     * commits are safe from a crash all the same, and only this step is due again.
     */
    suspend fun makeDurable()

    /** From when it returns, [observer] hears of every commit that changes one of its tables. */
    suspend fun addObserver(observer: ChangeObserver)

    suspend fun removeObserver(observer: ChangeObserver)

    /** Gives back what SQLite can spare, empties the caches of statements, and closes idle readers. */
    suspend fun releaseMemory()

    /**
     * Closes every connection and returns when all are closed: a read in progress ends first, and one that waits for a reader
     * gets a cancellation. Later operations fail. Never from inside a block. A cancel does not cut it short.
     */
    suspend fun close()

    fun bootstrapClose()
}

/** What the writers of this module know of the threads in their turns. Both throw. */
internal interface Turns {
    /** Inside the block of one of its operations: whoever waits there for more of it may wait for itself. */
    fun refuseWaitForOneself()

    /** For a caller that blocks: nowhere in a turn of one of its connections, and never on the main thread. */
    fun refuseToBlock()
}

/** To the thread's own handler, as any exception that nobody catches: on Android that ends the app. */
internal fun reportUncaught(error: Throwable) = Thread.currentThread().run { uncaughtExceptionHandler.uncaughtException(this, error) }

/** One that opened for a caller who is gone is closed again. */
private suspend fun <D : DatabaseWriter> D.unlessCancelled(): D = apply {
    val context = currentCoroutineContext()
    runCatching { context.ensureActive() }.onFailure {
        close()
        throw it
    }
}

/** A database file in WAL mode: one writer, and up to five readers opened when needed. */
class DatabasePool private constructor(private val setup: Setup, internal val writer: SerialConnection) : DatabaseWriter, Turns {
    /** How its connections are opened. The last four are for tests. */
    internal class Setup(
        private val path: String,
        private val onCallbackFailure: (Throwable) -> Unit,
        private val prepare: (Database) -> Unit,
        /** iOS's `databaseReaderCount`. */
        val readerCount: Int = 5,
        private val writerBusyMilliseconds: Int = WRITER_BUSY_MILLISECONDS,
        val durableWait: Duration = FixedChoices.durableCheckpointWait,
        private val beforeOpeningReader: () -> Unit = {},
    ) {
        fun openWriter() = Connection.open(path, ConnectionRole.WRITER, writerBusyMilliseconds, onCallbackFailure, prepare)

        fun openReader(): Connection {
            beforeOpeningReader()
            return Connection.open(path, ConnectionRole.READER, onCallbackFailure = onCallbackFailure, prepare = prepare)
        }
    }

    internal val readers = ReaderPool(setup.readerCount, setup::openReader)

    override fun refuseWaitForOneself() {
        writer.refuseWaitForOneself()
        readers.refuseWaitForOneself()
    }

    override fun refuseToBlock() {
        writer.refuseToBlock()
        readers.refuseToBlock()
    }

    /** Every wait for the writer comes through here. */
    private fun waitForWriter(): SerialConnection {
        refuseWaitForOneself()
        return writer
    }

    override suspend fun <T> read(body: (Database) -> T): T {
        refuseWaitForOneself()
        val reader = readers.acquire()
        return reader.run(OperationKind.READ, after = { readers.release(reader) }, body)
    }

    override suspend fun <T> write(body: (Database) -> T) = waitForWriter().run(OperationKind.WRITE, body = body)

    override suspend fun <T> writeDurably(body: (Database) -> T) = waitForWriter().run(OperationKind.WRITE_DURABLY, body = body)

    override suspend fun <T> writeWithoutTransaction(body: (Database) -> T) =
        waitForWriter().run(OperationKind.WRITE_WITHOUT_TRANSACTION, body = body)

    override fun <T> bootstrapWrite(body: (Database) -> T): T {
        refuseToBlock()
        return writer.runBlocking(OperationKind.WRITE_WITHOUT_TRANSACTION, body = body)
    }

    override fun <T> bootstrapRead(body: (Database) -> T): T {
        refuseToBlock()
        val reader = readers.acquireBlocking()
        return reader.runBlocking(OperationKind.READ, after = { readers.release(reader) }, body)
    }

    override suspend fun makeDurable() = writeWithoutTransaction { it.makeDurable(setup.durableWait) }

    override suspend fun addObserver(observer: ChangeObserver) = waitForWriter().onView { it.observe(observer) }

    override suspend fun removeObserver(observer: ChangeObserver) = waitForWriter().onView { it.stopObserving(observer) }

    override suspend fun releaseMemory() {
        waitForWriter().onView(Connection::releaseMemory)
        readers.releaseMemory()
    }

    override suspend fun close() {
        // Before anything closes: a refusal changes nothing.
        refuseWaitForOneself()
        try {
            writer.onView(Connection::close)
        } finally {
            readers.close()
        }
    }

    override fun bootstrapClose() {
        refuseToBlock()
        try {
            writer.onViewBlocking(Connection::close)
        } finally {
            readers.closeBlocking()
        }
    }

    companion object {
        /**
         * [prepare] runs on every connection before any other statement: functions and pragmas belong there.
         * [onCallbackFailure] gets what an observer, a transaction's callback or a trace throws or leaves open. The write is done
         * by then, and returns. It must not use the database. Its default ends the app, as a trap in such a callback does on iOS.
         */
        suspend fun open(path: String, onCallbackFailure: (Throwable) -> Unit = ::reportUncaught, prepare: (Database) -> Unit = {}) =
            open(Setup(path, onCallbackFailure, prepare))

        fun bootstrapOpen(path: String, onCallbackFailure: (Throwable) -> Unit = ::reportUncaught, prepare: (Database) -> Unit = {}) =
            bootstrapOpen(Setup(path, onCallbackFailure, prepare))

        internal suspend fun open(setup: Setup): DatabasePool {
            currentCoroutineContext().ensureActive()
            return DatabasePool(setup, SerialConnection.open(setup::openWriter)).unlessCancelled()
        }

        internal fun bootstrapOpen(setup: Setup) = DatabasePool(setup, SerialConnection.openBlocking(setup::openWriter))
    }
}

/** A private database in memory on one connection, for tests. Reads run on it too, with `PRAGMA query_only`. */
class InMemoryDatabase private constructor(internal val writer: SerialConnection) : DatabaseWriter, Turns {
    override fun refuseWaitForOneself() = writer.refuseWaitForOneself()

    override fun refuseToBlock() = writer.refuseToBlock()

    override suspend fun <T> read(body: (Database) -> T) = writer.run(OperationKind.READ_IN_MEMORY, body = body)

    override suspend fun <T> write(body: (Database) -> T) = writer.run(OperationKind.WRITE, body = body)

    override suspend fun <T> writeDurably(body: (Database) -> T) = write(body)

    override suspend fun <T> writeWithoutTransaction(body: (Database) -> T) =
        writer.run(OperationKind.WRITE_WITHOUT_TRANSACTION, body = body)

    override fun <T> bootstrapWrite(body: (Database) -> T) = writer.runBlocking(OperationKind.WRITE_WITHOUT_TRANSACTION, body = body)

    override fun <T> bootstrapRead(body: (Database) -> T) = writer.runBlocking(OperationKind.READ_IN_MEMORY, body = body)

    /** There is no file. */
    override suspend fun makeDurable() = Unit

    override suspend fun addObserver(observer: ChangeObserver) = writer.onView { it.observe(observer) }

    override suspend fun removeObserver(observer: ChangeObserver) = writer.onView { it.stopObserving(observer) }

    override suspend fun releaseMemory() = writer.onView(Connection::releaseMemory)

    override suspend fun close() = writer.onView(Connection::close)

    override fun bootstrapClose() = writer.onViewBlocking(Connection::close)

    /** The parameters are those of [DatabasePool]. */
    companion object {
        suspend fun open(onCallbackFailure: (Throwable) -> Unit = ::reportUncaught, prepare: (Database) -> Unit = {}): InMemoryDatabase {
            currentCoroutineContext().ensureActive()
            return InMemoryDatabase(SerialConnection.open { connection(onCallbackFailure, prepare) }).unlessCancelled()
        }

        fun bootstrapOpen(onCallbackFailure: (Throwable) -> Unit = ::reportUncaught, prepare: (Database) -> Unit = {}) =
            InMemoryDatabase(SerialConnection.openBlocking { connection(onCallbackFailure, prepare) })

        private fun connection(onCallbackFailure: (Throwable) -> Unit, prepare: (Database) -> Unit) =
            Connection.open(":memory:", ConnectionRole.MEMORY, onCallbackFailure = onCallbackFailure, prepare = prepare)
    }
}
