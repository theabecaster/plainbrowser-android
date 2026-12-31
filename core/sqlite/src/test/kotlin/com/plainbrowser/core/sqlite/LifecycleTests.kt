package com.plainbrowser.core.sqlite

import java.io.File
import java.util.Collections
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/** Opening, closing and the durable checkpoint, which suspend, and two writes that never mix (docs/plan/01, 2.3 and C2.2). */
class LifecycleTests {
    private val ignore: (Throwable) -> Unit = { throw AssertionError("a callback failed", it) }

    private fun inFolder(body: suspend CoroutineScope.(TestFolder) -> Unit) =
        TestFolder().use { folder -> onTestThreads { body(folder) } }

    @Test
    fun openingSuspendsAndSetsUp() = inFolder { folder ->
        val opening = Signal()
        val go = Signal()
        val opened = start {
            DatabasePool.open(folder.file("db.sqlite"), ignore) {
                opening.fire()
                go.await()
                it.add(DatabaseFunction("seven", 0) { 7 })
            }
        }
        // `start` came back while the database still opens: the caller's thread is free.
        opening.await()
        go.fire()
        val pool = opened.value()
        assertEquals(7, pool.read { it.long("SELECT seven()") })
        assertEquals("wal", pool.read { db -> db.fetchOne("PRAGMA journal_mode") { it.text(0) } })
        pool.close()
        val memory = InMemoryDatabase.open(ignore)
        assertEquals(1, memory.read { it.long("SELECT 1") })
        memory.close()
    }

    /** Nobody would close what opens for a caller who is gone. */
    @Test
    fun aCancelledOpenLeavesNothingOpen() = inFolder { folder ->
        val path = folder.file("db.sqlite")
        val opening = Signal()
        val go = Signal()
        val opened = start {
            DatabasePool.open(path, ignore) {
                opening.fire()
                go.await()
            }
        }
        opening.await()
        opened.cancel()
        go.fire()
        opened.assertCancelled()
        // The last connection takes the WAL away when it closes.
        assertFalse(File("$path-wal").exists())
    }

    @Test
    fun aFailedOpenTellsItsCaller() = inFolder { folder ->
        val error = assertThrowsSuspending<DatabaseException> { DatabasePool.open(folder.file("missing/db.sqlite"), ignore) }
        assertEquals(ResultCode.CANTOPEN, error.resultCode)
    }

    /** Whoever refuses a database in its setup finds it as it was: the last commits stay in the log, and a log that is not needed goes. */
    @Test
    fun aRefusedDatabaseKeepsItsFiles() = inFolder { folder ->
        val live = DatabasePool.open(folder.file("live.sqlite"), ignore)
        live.write { it.execute("CREATE TABLE t (x); INSERT INTO t VALUES (1)") }
        for (end in listOf("", "-wal")) File(folder.file("live.sqlite$end")).copyTo(File(folder.file("killed.sqlite$end")))
        live.close()
        for (name in listOf("live.sqlite", "killed.sqlite")) {
            fun files() = listOf("", "-wal").map { File(folder.file(name + it)) }.map { if (it.exists()) it.readBytes().toList() else null }
            val before = files()
            assertThrowsSuspending<IllegalStateException> {
                DatabasePool.open(folder.file(name), ignore) { db ->
                    assertEquals(1, db.long("SELECT count(*) FROM t"))
                    error("refused")
                }
            }
            assertEquals(before, files(), name)
        }
        val again = DatabasePool.open(folder.file("killed.sqlite"), ignore)
        assertEquals(1, again.read { it.long("SELECT x FROM t") })
        again.close()
    }

    /** iOS's fixed deadlock: one reader is lent and one read waits for it. */
    @Test
    fun closeWithALeasedAndAWaitingReader() = inFolder { folder ->
        val pool = DatabasePool.open(setup(folder.file("db.sqlite"), readerCount = 1))
        val reading = Signal()
        val release = Signal()
        val leased = start {
            pool.read {
                reading.fire()
                release.await()
                it.long("SELECT 1")
            }
        }
        reading.await()
        val waiting = start { pool.read { it.long("SELECT 2") } }
        assertEquals(1, pool.readers.snapshot.waiters)
        val closing = start { pool.close() }
        waiting.assertCancelled()
        assertEquals(1, pool.readers.snapshot.inUse)
        release.fire()
        assertEquals(1, leased.value())
        closing.value()
        assertEquals(ReaderPool.Snapshot(0, 0, 0, 0, 0), pool.readers.snapshot)
        assertThrowsSuspending<DatabaseException> { pool.read {} }
        assertThrowsSuspending<DatabaseException> { pool.write {} }
    }

    /** The one who closes may be cancelled; the connections are closed all the same, and `close` says when. */
    @Test
    fun aCancelDoesNotCutAClosingShort() = inFolder { folder ->
        val pool = DatabasePool.open(folder.file("db.sqlite"), ignore)
        val reading = Signal()
        val release = Signal()
        val leased = start {
            pool.read {
                reading.fire()
                release.await()
            }
        }
        reading.await()
        val closing = start { pool.close() }
        closing.cancel()
        until { pool.readers.isClosedForTests }
        assertEquals(1, pool.readers.snapshot.inUse)
        release.fire()
        leased.value()
        closing.value()
        assertEquals(0, pool.readers.snapshot.opened)
    }

    @ParameterizedTest
    @EnumSource(WriterKind::class)
    fun closeFromInsideABlockIsRefused(kind: WriterKind) = withDatabase(kind, "CREATE TABLE t (x)") { database ->
        val writer = database.writer
        for (attempt in listOf<suspend ((Database) -> Unit) -> Unit>({ writer.write(it) }, { writer.read(it) })) {
            assertThrowsSuspending<IllegalStateException> { attempt { runBlocking { writer.close() } } }
        }
        writer.write { it.execute("INSERT INTO t VALUES (1)") }
        assertEquals(1, database.count())
    }

    /** `synchronous` is FULL (2) for that one transaction, set outside it, and NORMAL (1) again after it, also when its body or its commit fails. */
    @Test
    fun writeDurablySyncsItsCommitAndNoOther() = withDatabase(WriterKind.POOL, "CREATE TABLE p (id INTEGER PRIMARY KEY); CREATE TABLE t (x REFERENCES p DEFERRABLE INITIALLY DEFERRED)") { database ->
        val writer = database.writer
        fun level(db: Database) = db.long("PRAGMA synchronous")
        val statements = Collections.synchronizedList(ArrayList<String>())
        writer.writeWithoutTransaction { db ->
            db.execute("PRAGMA foreign_keys = ON")
            db.trace { statements += it.sql }
        }
        assertEquals(2, writer.writeDurably { it.execute("INSERT INTO p VALUES (1)"); level(it) })
        assertEquals(1, writer.write(::level))
        assertEquals("PRAGMA synchronous = FULL", statements.first())
        assertEquals(listOf("COMMIT", "PRAGMA synchronous = NORMAL"), statements.dropWhile { !it.startsWith("COMMIT") }.take(2).map { it.substringBefore(" TRANSACTION") })
        val _ = assertThrowsSuspending<IllegalStateException> { writer.writeDurably { error("the body fails") } }
        assertEquals(1, writer.write(::level))
        val failed = assertThrowsSuspending<DatabaseException> { writer.writeDurably { it.execute("INSERT INTO t VALUES (7)") } }
        assertEquals(DatabaseErrorKind.CONSTRAINT, failed.kind)
        assertEquals(1, writer.write(::level))
        assertEquals(0, database.count())
        writer.writeWithoutTransaction { it.trace(null) }
    }

    /** It gives up within its bound and says that it was busy, the next write goes through, and later the step succeeds. */
    @Test
    fun makeDurableDuringALongRead() = inFolder { folder ->
        val bound = 200.milliseconds
        val pool = DatabasePool.open(setup(folder.file("db.sqlite"), durableWait = bound))
        pool.write { it.execute("CREATE TABLE t (x); INSERT INTO t VALUES (1)") }
        val reading = Signal()
        val release = Signal()
        val long = start {
            pool.read {
                val before = it.long("SELECT count(*) FROM t")
                reading.fire()
                release.await()
                before
            }
        }
        reading.await()
        pool.write { it.execute("INSERT INTO t VALUES (2)") }
        val start = TimeSource.Monotonic.markNow()
        val durable = start { pool.makeDurable() }
        val write = start { pool.write { it.execute("INSERT INTO t VALUES (3)") } }
        val error = durable.result().exceptionOrNull() as DatabaseException
        assertEquals(DatabaseErrorKind.BUSY, error.kind)
        assertTrue(start.elapsedNow() in bound..2.seconds, "${start.elapsedNow()}")
        write.value()
        assertEquals(3, pool.read { it.long("SELECT count(*) FROM t") })
        release.fire()
        assertEquals(1, long.value())
        pool.makeDurable()
        pool.close()
    }

    /** The first write pauses in the middle of its transaction; the second one's statements all come after its commit. */
    @ParameterizedTest
    @EnumSource(WriterKind::class)
    fun twoWritesNeverMix(kind: WriterKind) = withDatabase(kind, "CREATE TABLE t (x)") { database ->
        val steps = Collections.synchronizedList(mutableListOf<String>())
        val isInside = Signal()
        val go = Signal()
        val first = start {
            database.writer.write { db ->
                db.execute("INSERT INTO t VALUES (1)")
                steps += "first, one"
                isInside.fire()
                go.await()
                db.execute("INSERT INTO t VALUES (2)")
                steps += "first, two"
            }
        }
        isInside.await()
        val second = start { database.writer.write { db -> steps += "second sees ${db.long("SELECT count(*) FROM t")}" } }
        go.fire()
        first.value()
        second.value()
        assertEquals(listOf("first, one", "first, two", "second sees 2"), steps)
    }

    /** After five cancelled reads the pool can still lend five readers at once. */
    @Test
    fun aCancelledReadGivesItsReaderBack() = inFolder { folder ->
        val opened = AtomicInteger()
        val pool = DatabasePool.open(setup(folder.file("db.sqlite"), beforeOpeningReader = { val _ = opened.incrementAndGet() }))
        val started = List(5) { Signal() }
        val endless = started.map { signal ->
            start {
                pool.read { db ->
                    db.addStarted(signal)
                    db.long(ENDLESS_COUNT)
                }
            }
        }
        started.forEach(Signal::await)
        endless.forEach { it.cancel() }
        endless.forEach { it.assertCancelled() }
        assertEquals(ReaderPool.Snapshot(idle = 5, inUse = 0, opened = 5, opening = 0, waiters = 0), pool.readers.snapshot)
        val together = CyclicBarrier(5)
        val reads = List(5) {
            async {
                pool.read { db ->
                    val _ = together.await(30, TimeUnit.SECONDS)
                    db.long("SELECT 1")
                }
            }
        }
        assertEquals(List(5) { 1L }, reads.awaitAll())
        assertEquals(5, opened.get())
        pool.close()
    }

    @ParameterizedTest
    @EnumSource(WriterKind::class)
    fun tableExistsSeesAttachedSchemas(kind: WriterKind) = inFolder { folder ->
        withDatabase(kind) { database ->
            database.writer.writeWithoutTransaction { db ->
                assertFalse(db.tableExists("elsewhere"))
                db.execute("ATTACH DATABASE ? AS other", arguments(folder.file("other.sqlite")))
                db.execute("CREATE TABLE other.elsewhere (x); CREATE TEMP TABLE scratch (x)")
                assertTrue(db.tableExists("Elsewhere"))
                assertTrue(db.tableExists("scratch"))
                db.execute("DETACH DATABASE other")
                assertFalse(db.tableExists("elsewhere"))
            }
        }
    }

    /** A caller that goes on in the turn of its own operation may close: it suspends, and the turn ends. Only blocking is refused. */
    @ParameterizedTest
    @EnumSource(WriterKind::class)
    fun aCloseThatSuspendsInOnesOwnTurnWorks(kind: WriterKind) = inFolder { folder ->
        for (isRead in listOf(true, false)) {
            val writer = if (kind == WriterKind.MEMORY) InMemoryDatabase.open(ignore) else DatabasePool.open(folder.file("$isRead"), ignore)
            val gate = Signal()
            val closing = async(Dispatchers.Unconfined) {
                if (isRead) writer.read { gate.await() } else writer.write { gate.await() }
                writer.close()
            }
            gate.fire()
            closing.await()
            assertThrowsSuspending<DatabaseException> { writer.write {} }
        }
    }
}
