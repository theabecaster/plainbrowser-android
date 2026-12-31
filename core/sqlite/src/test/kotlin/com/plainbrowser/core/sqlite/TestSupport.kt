package com.plainbrowser.core.sqlite

import com.plainbrowser.core.sqlitenative.SQLiteNative
import java.nio.file.Path
import java.util.Collections
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.assertThrows

/** The two writers the contract serves. */
enum class WriterKind { MEMORY, POOL }

@OptIn(kotlin.io.path.ExperimentalPathApi::class)
class TestFolder : AutoCloseable {
    val path: Path = createTempDirectory("plain-sqlite-tests")

    fun file(name: String) = path.resolve(name).toString()

    override fun close() = path.deleteRecursively()
}

/** A writer, and the folder of its file. */
class TestDatabase(val kind: WriterKind, prepare: (Database) -> Unit = {}) : AutoCloseable {
    /** What observers and callbacks threw. A test that expects some takes them out: the rest fails it at the end. */
    val callbackFailures: MutableList<Throwable> = Collections.synchronizedList(mutableListOf<Throwable>())
    private val folder = TestFolder()
    val path = folder.file("db.sqlite")
    val writer: DatabaseWriter = if (kind == WriterKind.MEMORY) InMemoryDatabase.bootstrapOpen(callbackFailures::add, prepare)
        else DatabasePool.bootstrapOpen(path, callbackFailures::add, prepare)

    /** `SELECT count(*) FROM t`. */
    suspend fun count(): Long = writer.read { db -> db.long("SELECT count(*) FROM t") }

    override fun close() {
        writer.bootstrapClose()
        folder.close()
        callbackFailures.firstOrNull()?.let { throw AssertionError("a callback failed", it) }
    }
}

/** A pool with a setup of the test's own. A callback that fails ends the test. */
internal fun setup(
    path: String,
    readerCount: Int = 5,
    writerBusyMilliseconds: Int = WRITER_BUSY_MILLISECONDS,
    durableWait: Duration = 2.seconds,
    beforeOpeningReader: () -> Unit = {},
) = DatabasePool.Setup(path, ::fail, {}, readerCount, writerBusyMilliseconds, durableWait, beforeOpeningReader)

private fun fail(error: Throwable): Unit = throw AssertionError("a callback failed", error)

/** `use` for a pool, which is not `AutoCloseable`. */
inline fun <T> DatabasePool.use2(body: (DatabasePool) -> T): T = try {
    body(this)
} finally {
    bootstrapClose()
}

/** Runs [body] off the test's thread with a database that has the schema [sql]. */
fun withDatabase(
    kind: WriterKind,
    sql: String = "",
    prepare: (Database) -> Unit = {},
    body: suspend CoroutineScope.(TestDatabase) -> Unit,
) = TestDatabase(kind, prepare).use { database ->
    if (sql.isNotEmpty()) database.writer.bootstrapWrite { it.execute(sql) }
    onTestThreads { body(database) }
}

/** Runs [body] with room for tasks that fail on their own. */
fun onTestThreads(body: suspend CoroutineScope.() -> Unit) = runBlocking(Dispatchers.Default) { supervisorScope(body) }

/** An operation that a test starts, cancels and asks for its result. A cancelled coroutine would hide the result. */
class Operation<T>(private val job: Job, private val outcome: CompletableFuture<Result<T>>) {
    /** Returns once the operation heard of it. */
    fun cancel() = job.cancel()

    suspend fun result(): Result<T> {
        job.join()
        return outcome.getNow(Result.failure(CancellationException("it never started")))
    }

    suspend fun value(): T = result().getOrThrow()

    suspend fun assertCancelled() = assertInstanceOf(CancellationException::class.java, result().exceptionOrNull())
}

/** Runs [body] at once up to its first suspension: on return its database operation is in line. */
fun <T> CoroutineScope.start(body: suspend () -> T): Operation<T> {
    val outcome = CompletableFuture<Result<T>>()
    val job = launch(start = CoroutineStart.UNDISPATCHED) { outcome.complete(runCatching { body() }) }
    return Operation(job, outcome)
}

fun Database.long(sql: String, vararg values: Any?): Long = fetchOne(sql, arguments(*values)) { it.long(0) }!!

fun Database.longs(sql: String): List<Long> = fetchAll(sql) { it.long(0) }

/** A signal from a block to the test, or back. Waiting ends after 30 s, so that a lost one fails and does not hang. */
class Signal {
    private val latch = CountDownLatch(1)

    val isFired: Boolean get() = latch.count == 0L

    fun fire() = latch.countDown()

    fun await() = assertTrue(latch.await(30, TimeUnit.SECONDS), "the signal never came")
}

/** Registers `started()`, which fires [signal] from inside a running statement. */
fun Database.addStarted(signal: Signal) = add(
    DatabaseFunction("started", 0) {
        signal.fire()
        1
    },
)

/** Runs for a minute or so unless it is interrupted, and calls `started()` in its first row. */
const val ENDLESS_COUNT =
    "WITH RECURSIVE c(x) AS (SELECT started() UNION ALL SELECT x + 1 FROM c LIMIT 3000000000) SELECT count(*) FROM c"

suspend inline fun <reified T : Throwable> assertThrowsSuspending(crossinline body: suspend () -> Unit): T {
    val result = runCatching { body() }
    return assertThrows<T> { result.getOrThrow() }
}

/** A second connection to the same file, with none of the layer's rules. It waits for no lock. */
class RawConnection(path: String) : AutoCloseable {
    private val handle = LongArray(1).also { check(SQLiteNative.open(path, 2, false, it) == ResultCode.OK) }[0]

    fun execute(sql: String) {
        val out = LongArray(3)
        check(SQLiteNative.prepare(handle, sql.encodeToByteArray(), 0, false, out) == ResultCode.OK) { SQLiteNative.errorMessage(handle) }
        var code: Int
        do code = SQLiteNative.step(handle, out[0]) and 0xFFFF while (code == ResultCode.ROW)
        SQLiteNative.finalizeStatement(out[0])
        check(code == ResultCode.DONE) { SQLiteNative.errorMessage(handle) }
    }

    override fun close() {
        check(SQLiteNative.close(handle) == ResultCode.OK)
    }
}

/** Waits for a state that sends no signal. */
fun until(condition: () -> Boolean) {
    val deadline = System.nanoTime() + 30_000_000_000
    while (!condition()) {
        check(System.nanoTime() < deadline) { "the state was never reached" }
        Thread.sleep(1)
    }
}
