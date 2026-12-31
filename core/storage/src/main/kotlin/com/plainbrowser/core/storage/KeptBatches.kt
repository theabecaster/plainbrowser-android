package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.signposts.WriteFailures
import com.plainbrowser.core.signposts.WriteSite
import com.plainbrowser.core.sqlite.DatabaseErrorKind
import com.plainbrowser.core.sqlite.DatabaseException
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Changes on their way into one database, in their order. [add] only puts a change into a buffer, so it may be called on the main thread. The
 * buffer goes to [write] elsewhere, [delay] after its first change or as soon as it holds [size], one batch after another.
 *
 * [write] is one transaction: it commits the whole batch, or throws and has written nothing. A batch whose [attempts] all failed is kept and
 * goes first in the next one, so nothing newer lands before it: with the next change, at [flush], or after `storeWriteRetryDelay`
 * (docs/plan/04, D15).
 *
 * Of the changes that [replaces] names, a newer one takes the place of every older one that is not written.
 */
internal class KeptBatches<C>(
    private val site: WriteSite,
    private val delay: Duration,
    private val size: Int = Int.MAX_VALUE,
    private val attempts: Int = 1,
    private val replaces: (C) -> Boolean = { false },
    /** Returns after that time. */
    private val pause: suspend (Duration) -> Unit = { delay(it) },
    /** Where the batches run. */
    context: CoroutineContext = Dispatchers.Default,
    private val write: suspend (List<C>) -> Unit,
) {
    private class Batch<C>(var changes: List<C>)

    /** No caller owns a write, so none can cut it short. */
    private val scope = CoroutineScope(context + SupervisorJob())

    /** Guards what follows. */
    private val lock = Any()
    private var buffer = ArrayList<C>()

    /** Every batch that waits for its turn or has it. */
    private val batches = ArrayList<Batch<C>>()

    /** What failed. The next batch takes it. */
    private var kept = emptyList<C>()
    private var timer: Job? = null
    private var retry: Job? = null

    /** The newest batch or operation. Each waits for the one before it. */
    private var last: Job? = null

    fun add(change: C) = add(listOf(change))

    /** One step: they are always in the same batch, however often it is tried, until a newer one replaces some of them. */
    fun add(changes: List<C>) = synchronized(lock) {
        if (changes.any(replaces)) buffer.removeAll(replaces)
        buffer += changes
        if (buffer.size >= size) startBatch() else if (timer == null) timer = later(delay)
    }

    /** A batch has failed and waits. Ask inside [after]: then it is about every batch that has begun. */
    val holdsFailed: Boolean get() = synchronized(lock) { kept.isNotEmpty() }

    /** Nothing waits, is on its way or has failed: the database holds all that was added. */
    val isEmpty: Boolean get() = synchronized(lock) { buffer.isEmpty() && batches.isEmpty() && kept.isEmpty() }

    /** Writes everything added so far. Returns when it is in the database, or failed and is kept. */
    suspend fun flush() {
        synchronized(lock) {
            startBatch()
            last
        }?.join()
    }

    /**
     * Runs [operation] after every batch that has begun and before every later one. What it throws is the caller's. For a delete, [removes] names
     * the same changes among those that wait or failed: they go in the same step in which the operation gets its place, so none comes back, and
     * what is added from then on stays. A change that is being written goes when its write fails; when it lands, the operation finds it.
     *
     * Never call this queue from inside [operation]: `flush` would wait for itself.
     */
    suspend fun <T> after(removes: (C) -> Boolean = { false }, operation: suspend () -> T): T = startAfter(removes, operation).await()

    /** The same, for a caller that has a lock of its own: when this returns the operation has its place. */
    fun <T> startAfter(removes: (C) -> Boolean, operation: suspend () -> T): Deferred<T> = synchronized(lock) {
        takeOut(removes)
        val previous = last
        scope.async {
            previous?.join()
            operation()
        }.also { last = it }
    }

    /** With the lock. A wait ends with the last change that it is for. */
    private fun takeOut(removes: (C) -> Boolean) {
        buffer.removeAll(removes)
        if (buffer.isEmpty()) endTimer()
        kept = kept.filterNot(removes)
        if (kept.isEmpty()) retry?.cancel()
        for (batch in batches) batch.changes = batch.changes.filterNot(removes)
    }

    /** Whoever cancels it holds the lock. So a wait that was over, and still came too late for the lock, starts nothing. */
    private fun later(wait: Duration) = scope.launch {
        pause(wait)
        synchronized(lock) { if (isActive) startBatch() }
    }

    /** With the lock. */
    private fun endTimer() {
        timer?.cancel()
        timer = null
    }

    /** With the lock. */
    private fun startBatch() {
        endTimer()
        if (buffer.isEmpty() && kept.isEmpty()) return
        retry?.cancel()
        val batch = Batch<C>(buffer).also(batches::add)
        buffer = ArrayList()
        val previous = last
        last = scope.launch {
            previous?.join()
            write(batch)
            synchronized(lock) { batches -= batch }
        }
    }

    private suspend fun write(batch: Batch<C>) {
        synchronized(lock) {
            val newer = batch.changes
            batch.changes = (if (newer.any(replaces)) kept.filterNot(replaces) else kept) + newer
            kept = emptyList()
        }
        for (attempt in 1..attempts) {
            val changes = synchronized(lock) { batch.changes }
            if (changes.isEmpty()) return
            try {
                return write(changes)
            } catch (error: Exception) {
                // Closed for good: it can land nowhere.
                val isLost = error.isClosedForGood
                if (attempt < attempts && !isLost) {
                    pause(FixedChoices.tabWriteRetryDelay)
                    continue
                }
                WriteFailures.note(site, error)
                if (!isLost) keep(batch)
                return
            }
        }
    }

    private fun keep(batch: Batch<C>) = synchronized(lock) {
        kept = batch.changes
        // A batch that waits behind this one takes them along.
        if (kept.isNotEmpty() && batches.last() === batch) retry = later(FixedChoices.storeWriteRetryDelay)
    }
}

/** The database is a deleted profile's, or the app's at its end, and never opens again. One that only rests opens for whoever comes. */
internal val Exception.isClosedForGood get() = this is DatabaseException && kind == DatabaseErrorKind.CLOSED
