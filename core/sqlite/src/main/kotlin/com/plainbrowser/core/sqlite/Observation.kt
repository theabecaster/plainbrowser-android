package com.plainbrowser.core.sqlite

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.observerRetryWait
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext

/**
 * What [fetch] reads: once at the start, then again after every commit that changed one of [tables], in their order. Commits that come
 * while a value is read or handed over share the next one, so the last value is always the newest. The same value may come twice
 * (`distinctUntilChanged` takes that out).
 *
 * Each collector observes on its own, until it ends. A read that fails for a passing reason is tried again, and nothing is
 * handed over in its place; any other error ends the flow with it. When the database closes, the flow ends without an error.
 */
fun <T> DatabaseWriter.observe(tables: Set<String>, fetch: (Database) -> T): Flow<T> =
    observe(tables, { delay(FixedChoices.observerRetryWait) }, fetch)

internal fun <T> DatabaseWriter.observe(tables: Set<String>, pause: suspend () -> Unit, fetch: (Database) -> T): Flow<T> = flow {
    val changed = Channel<Unit>(Channel.CONFLATED)
    val observer = ChangeObserver(tables, onClose = { val _ = changed.close() }) { val _ = changed.trySend(Unit) }
    try {
        addObserver(observer)
    } catch (error: DatabaseException) {
        if (error.kind == DatabaseErrorKind.CLOSED) return@flow
        throw error
    }
    // Only from here on is there an observer to take away. The removal goes elsewhere: inside a block, which is refused the observer, it
    // would wait there for the block that waits for it here.
    try {
        while (true) {
            // What the fetch throws is its own, also when it says that a database closed: another one.
            var isOfFetch = false
            // The mark is taken away before the read begins, so a commit that comes later sets it again.
            val value = try {
                read { db ->
                    // There a read runs in its turn among the writes: every earlier commit is in the value, and no later one can be.
                    if (this@observe is InMemoryDatabase) {
                        val _ = changed.tryReceive()
                    }
                    try {
                        fetch(db)
                    } catch (error: Throwable) {
                        isOfFetch = true
                        throw error
                    }
                }
            } catch (error: DatabaseException) {
                if (error.kind == DatabaseErrorKind.CLOSED && !isOfFetch) return@flow
                if (!error.canPass) throw error
                pause()
                continue
            } catch (error: CancellationException) {
                // The collector was cancelled, or the database closed while the read waited for a reader.
                currentCoroutineContext().ensureActive()
                if (isOfFetch) throw error
                return@flow
            }
            emit(value)
            if (withContext(outside) { changed.receiveCatching() }.isClosed) return@flow
        }
    } finally {
        withContext(NonCancellable + outside) { removeObserver(observer) }
    }
}

/**
 * Where a collector is woken. An unconfined one goes on in the thread that wakes or cancels it, and that thread may be inside an
 * operation of this database, which would refuse the next read or the removal.
 */
private val outside = Dispatchers.Default

private val DatabaseException.canPass: Boolean
    get() = when (kind) {
        DatabaseErrorKind.BUSY, DatabaseErrorKind.DISK_FULL, DatabaseErrorKind.INPUT_OUTPUT, DatabaseErrorKind.OUT_OF_MEMORY -> true
        else -> false
    }
