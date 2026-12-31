package com.plainbrowser.core.sqlite

import com.plainbrowser.core.signposts.MainThreadGuard
import java.util.concurrent.CompletableFuture
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.future.await
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * Up to [maximumCount] readers, opened when needed and lent to one read each.
 *
 * All state is under [lock]. A waiter is taken out of the state there and called outside it, so it hears exactly once.
 */
internal class ReaderPool(private val maximumCount: Int, private val open: () -> Connection) {
    private fun interface Waiter {
        fun resume(result: Result<SerialConnection>)
    }

    private val lock = Any()
    private val idle = ArrayDeque<SerialConnection>()
    private val inUse = HashSet<SerialConnection>()

    /** Out of [idle], with a close that waits for the end of their turn. */
    private val closing = HashSet<SerialConnection>()
    private val owesMemory = HashSet<SerialConnection>()
    private val waiters = ArrayDeque<Waiter>()
    private var opening = 0

    /** Threads inside the setup of a reader, which is in none of the sets yet. */
    private val openers = HashSet<Thread>()

    /** Every handle that is open, opening or closing. A close ends when there is none. */
    private var handles = 0
    private var isClosed = false
    private var closeError: Throwable? = null
    private val allClosed = CompletableFuture<Unit>()

    init {
        require(maximumCount > 0)
    }

    // MARK: Lending

    suspend fun acquire(): SerialConnection = suspendCancellableCoroutine { continuation ->
        val waiter = Waiter { result -> continuation.finish(result) }
        continuation.invokeOnCancellation { synchronized(lock) { waiters.remove(waiter) } }
        request(waiter)
        // The cancel may have come before the waiter was in line. Its turn would only pass a reader on, but it goes at once.
        if (continuation.isCancelled) synchronized(lock) { waiters.remove(waiter) }
    }

    private fun CancellableContinuation<SerialConnection>.finish(result: Result<SerialConnection>) = result.fold(
        // The one who asked is gone: the reader goes to the next.
        onSuccess = { resume(it) { _, reader, _ -> reader.dispatch { release(reader) } } },
        onFailure = { resumeWithException(it) },
    )

    /** For whoever blocks until a reader is free or closed: not inside a turn of one of them, and never on the main thread. */
    fun refuseToBlock() {
        MainThreadGuard.check()
        refuse(SerialConnection::isOnView)
    }

    /** For whoever waits for a reader, or for one to close: not inside the block of one of them. */
    fun refuseWaitForOneself() = refuse(SerialConnection::isInBlock)

    private inline fun refuse(isInTheWay: (SerialConnection) -> Boolean) {
        val refused = synchronized(lock) { listOf(inUse, idle, closing).any { it.any(isInTheWay) } || Thread.currentThread() in openers }
        check(!refused) { SerialConnection.WAITED_FOR_ITSELF }
    }

    fun acquireBlocking(): SerialConnection {
        refuseToBlock()
        val outcome = CompletableFuture<Result<SerialConnection>>()
        request(outcome::complete)
        return outcome.getUninterruptibly().getOrThrow()
    }

    private fun request(waiter: Waiter) {
        val lent: Result<SerialConnection>? = synchronized(lock) {
            when {
                isClosed -> Result.failure(DatabaseException.closed())
                // The one used last: its cache is the warmest.
                idle.isNotEmpty() -> Result.success(idle.removeLast().also { inUse += it })
                handles < maximumCount -> {
                    handles++
                    opening++
                    null
                }
                else -> {
                    waiters += waiter
                    return
                }
            }
        }
        if (lent != null) waiter.resume(lent) else startOpening(waiter)
    }

    private fun openNoted(): Connection {
        val thread = Thread.currentThread()
        synchronized(lock) { openers += thread }
        try {
            return open()
        } finally {
            synchronized(lock) { openers -= thread }
        }
    }

    private fun startOpening(waiter: Waiter): Unit = SerialConnection.open(::openNoted) { result ->
        result.onSuccess { reader ->
            val isLate = synchronized(lock) {
                opening--
                if (!isClosed) inUse += reader
                isClosed
            }
            if (isLate) {
                close(reader)
                waiter.resume(Result.failure(CancellationException("the database closed")))
            } else {
                waiter.resume(result)
            }
        }.onFailure {
            val next = synchronized(lock) {
                opening--
                didClose(null)
            }
            next?.let(::startOpening)
            waiter.resume(result)
        }
    }

    /** On the reader's view, after its operation ended. */
    fun release(reader: SerialConnection) {
        if (synchronized(lock) { owesMemory.remove(reader) }) reader.onViewNow(Connection::releaseMemory)
        val next = synchronized(lock) {
            if (isClosed) {
                inUse -= reader
                null
            } else {
                waiters.removeFirstOrNull() ?: run {
                    inUse -= reader
                    idle += reader
                    return
                }
            }
        }
        if (next != null) next.resume(Result.success(reader)) else close(reader)
    }

    // MARK: Memory and closing

    /** Closes idle readers. A reader in use gives its memory back when its read ends. */
    suspend fun releaseMemory() {
        val detached = synchronized(lock) {
            owesMemory += inUse
            detachIdle()
        }
        val closed = detached.map { reader ->
            CompletableDeferred<Unit>().also { done ->
                reader.dispatch {
                    close(reader)
                    done.complete(Unit)
                }
            }
        }
        withContext(NonCancellable) { closed.forEach { it.await() } }
    }

    /** Under the lock. */
    private fun detachIdle(): List<SerialConnection> = idle.toList().also {
        closing += it
        idle.clear()
    }

    /** On the reader's view, once nobody can get it. */
    private fun close(reader: SerialConnection) {
        val error = runCatching { reader.onViewNow(Connection::close) }.exceptionOrNull()
        val next = synchronized(lock) {
            closing -= reader
            didClose(error)
        }
        next?.let(::startOpening)
    }

    /** Under the lock: one handle less. Its place goes to the waiter this returns, for which the caller opens a reader. */
    private fun didClose(error: Throwable?): Waiter? {
        handles--
        if (closeError == null) closeError = error
        if (isClosed && handles == 0) allClosed.complete(Unit)
        return waiters.removeFirstOrNull()?.also {
            handles++
            opening++
        }
    }

    /**
     * Closes every reader and returns when all are closed: an idle one now, a lent one when its read ends, one that is
     * opening when it has opened. Whoever waits for a reader gets a cancellation. Refused from inside a read, which would
     * wait for itself.
     */
    suspend fun close() {
        refuseWaitForOneself()
        startClosing()
        withContext(NonCancellable) { allClosed.await() }
        throwCloseError()
    }

    fun closeBlocking() {
        refuseToBlock()
        startClosing()
        allClosed.getUninterruptibly()
        throwCloseError()
    }

    private fun startClosing() {
        val (detached, waiting) = synchronized(lock) {
            isClosed = true
            if (handles == 0) allClosed.complete(Unit)
            (detachIdle() to waiters.toList()).also { waiters.clear() }
        }
        waiting.forEach { it.resume(Result.failure(CancellationException("the database closed"))) }
        detached.forEach { reader -> reader.dispatch { close(reader) } }
    }

    private fun throwCloseError() = synchronized(lock) { closeError.also { closeError = null } }?.let { throw it }

    /** For tests. [opened] counts those that are open or closing. */
    data class Snapshot(val idle: Int, val inUse: Int, val opened: Int, val opening: Int, val waiters: Int)

    val isClosedForTests: Boolean get() = synchronized(lock) { isClosed }

    val snapshot: Snapshot
        get() = synchronized(lock) { Snapshot(idle.size, inUse.size, handles - opening, opening, waiters.size) }
}
