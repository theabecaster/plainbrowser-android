package com.plainbrowser.core.sqlite

import com.plainbrowser.core.signposts.MainThreadGuard
import java.util.concurrent.CompletableFuture
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resume
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * One connection and the serial view that owns it (docs/plan/01, 2.3). An operation holds the lease while its block runs
 * on the view; the block does not suspend, so it stays on one thread and nothing comes between its statements.
 *
 * The connection is touched on the view only.
 */
internal class SerialConnection private constructor() {
    private val view = Dispatchers.IO.limitedParallelism(1)
    private lateinit var connection: Connection

    /** The thread that runs a turn of the view now, up to the end of what goes on inside it. */
    @Volatile
    private var runner: Thread? = null

    /** Whether the caller is inside a turn of this view. Whoever blocks there for another turn waits for itself. */
    val isOnView: Boolean get() = runner === Thread.currentThread()

    /**
     * The thread that runs an operation's block now, to refuse a wait for oneself. A block that waits for a write of its own
     * on yet another thread is not found out, as on iOS: nothing ties that thread to this one.
     */
    @Volatile
    private var owner: Thread? = null

    /** Runs [block] in its turn. It must not throw. */
    fun dispatch(block: () -> Unit) = view.dispatch(EmptyCoroutineContext) {
        runner = Thread.currentThread()
        try {
            block()
        } finally {
            runner = null
        }
    }

    /**
     * Around the block only. An unconfined caller goes on in the same turn afterwards: there it may start the next operation,
     * which suspends it, but not block for one ([isOnView]).
     */
    private inline fun <T> owning(body: () -> T): T {
        owner = Thread.currentThread()
        try {
            return body()
        } finally {
            owner = null
        }
    }

    /** Whether the caller is inside an operation's block. */
    val isInBlock: Boolean get() = owner === Thread.currentThread()

    fun refuseWaitForOneself() = check(!isInBlock) { WAITED_FOR_ITSELF }

    /** The same for a caller that blocks: nowhere inside a turn, and never on the main thread. */
    fun refuseToBlock() {
        MainThreadGuard.check()
        check(!isOnView) { WAITED_FOR_ITSELF }
    }

    /**
     * Runs [body] as one operation. [after] runs on the view once it ended, before the caller goes on.
     *
     * A cancel interrupts the operation, and the caller goes on when the operation has ended, with its result: a write that
     * was committed before the cancel reached it is reported as done, not as cancelled.
     */
    suspend fun <T> run(kind: OperationKind, after: () -> Unit = {}, body: (Database) -> T): T {
        refuseWaitForOneself()
        val cancellation = OperationCancellation()
        val outcome = CompletableDeferred<Result<T>>()
        val context = currentCoroutineContext()
        try {
            suspendCancellableCoroutine<Unit> { waiting ->
                // Before the operation can begin: a cancel that finds it running must not find nobody to tell.
                waiting.invokeOnCancellation { cancellation.cancel() }
                outcome.invokeOnCompletion { waiting.resume(Unit) }
                dispatch {
                    val result = runCatching {
                        // Cancelled while it waited for its turn. `cancel` above may come a moment later.
                        context.ensureActive()
                        perform(kind, cancellation, body)
                    }
                    after()
                    outcome.complete(result)
                }
            }
        } catch (_: CancellationException) {
            return withContext(NonCancellable) { outcome.await() }.getOrThrow()
        }
        return outcome.await().getOrThrow()
    }

    /** The same for a caller that cannot suspend, which it blocks. Never cancelled. */
    fun <T> runBlocking(kind: OperationKind, after: () -> Unit = {}, body: (Database) -> T): T {
        refuseToBlock()
        val outcome = CompletableFuture<Result<T>>()
        dispatch {
            val result = runCatching { perform(kind, OperationCancellation(), body) }
            after()
            outcome.complete(result)
        }
        return outcome.getUninterruptibly().getOrThrow()
    }

    /** Work outside any operation, in its turn. */
    fun <T> onViewBlocking(body: (Connection) -> T): T {
        refuseToBlock()
        val outcome = CompletableFuture<Result<T>>()
        dispatch { outcome.complete(runCatching { owning { body(connection) } }) }
        return outcome.getUninterruptibly().getOrThrow()
    }

    suspend fun <T> onView(body: (Connection) -> T): T {
        refuseWaitForOneself()
        val outcome = CompletableDeferred<Result<T>>()
        dispatch { outcome.complete(runCatching { owning { body(connection) } }) }
        return withContext(NonCancellable) { outcome.await() }.getOrThrow()
    }

    /** On the view already. */
    fun onViewNow(body: (Connection) -> Unit) = body(connection)

    private fun <T> perform(kind: OperationKind, cancellation: OperationCancellation, body: (Database) -> T): T {
        if (connection.isClosed) throw DatabaseException.closed()
        cancellation.install(connection.handle)
        try {
            return owning { connection.perform(kind, cancellation, body) }
        } finally {
            cancellation.uninstall()
        }
    }

    companion object {
        const val WAITED_FOR_ITSELF = "a database operation waited for itself"

        /** Opens a connection on its own view and reports there. */
        fun open(open: () -> Connection, completion: (Result<SerialConnection>) -> Unit) {
            val serial = SerialConnection()
            serial.dispatch { completion(runCatching { serial.apply { connection = open() } }) }
        }

        /** Once begun, it opens: a cancel is the caller's to look at, who has something to close then. */
        suspend fun open(open: () -> Connection): SerialConnection {
            val outcome = CompletableDeferred<Result<SerialConnection>>()
            open(open) { outcome.complete(it) }
            return withContext(NonCancellable) { outcome.await() }.getOrThrow()
        }

        fun openBlocking(open: () -> Connection): SerialConnection {
            MainThreadGuard.check()
            val outcome = CompletableFuture<Result<SerialConnection>>()
            open(open, outcome::complete)
            return outcome.getUninterruptibly().getOrThrow()
        }
    }
}
