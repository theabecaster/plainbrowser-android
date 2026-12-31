package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.messagesOwedWriteBackoff
import com.plainbrowser.core.signposts.WriteFailures
import com.plainbrowser.core.signposts.WriteSites
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.DatabaseErrorKind
import com.plainbrowser.core.sqlite.DatabaseException
import kotlin.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * What a person or the server gave and the disk refused, because it is full, broken for a moment or taken: a draft, a receipt, a name that is still to be
 * told (docs/plan/05, MS-622). It is kept in memory and written again after [FixedChoices.messagesOwedWriteBackoff], whose last wait repeats, at each
 * connect and when Plain comes to the front ([tryAgain]). While the session lasts, only a fault of Plain's is given up: a statement or a row that is wrong is wrong at each
 * try. It leaves a trace without content ([WriteFailures]) and ends nothing. All of it ends with [scope], the session's.
 *
 * Every write has a [key], and of one key the newest alone counts, whatever the order in which they reach the disk.
 */
class OwedWrites(private val scope: CoroutineScope, private val store: AccountStore, private val sleep: suspend (Duration) -> Unit = ::delay) {
    private class Owed(val number: Long, val write: (Database) -> Unit)

    /** What is known of one key, for as long as a write of it is owed or under way: only such a write could still come too late. */
    private class Line {
        var underWay = 0
        var newest = 0L
        /** Up to this number the key's writes were taken by one that landed ([take]). */
        var taken = 0L
        var owed: Owed? = null

        fun counts(number: Long) = newest == number && number > taken
    }

    /** Guards what follows. The numbers are read on the writer's thread too. A write gets its number in the same step in which its key's line learns of it ([using]). */
    private val lock = Any()
    private var last = 0L
    private val lines = LinkedHashMap<String, Line>()
    private var tries = 0
    private var next: Job? = null

    /** One pass at a time. */
    private val pass = Mutex()

    /** How many keys are remembered, for a test. */
    internal val keys get() = synchronized(lock) { lines.size }

    val isEmpty get() = synchronized(lock) { lines.values.none { it.owed != null } }

    /**
     * Writes it, or keeps it if the disk refuses. True: it is stored, or a newer one has taken its place. A cancel of the caller does not lose it.
     *
     * @throws StoreRetired the session is over, and nothing is kept
     */
    suspend fun write(key: String, write: (Database) -> Unit): Boolean = withContext(NonCancellable) {
        using(key, { line, number -> Owed(number, write).also { line.newest = number } }) { line, each -> store(line, each) }
    }

    /**
     * A write that uses up what was given for [key], as a send uses up the draft. If it lands, nothing of the key that was given before it comes back. If it
     * fails, it throws, and what was owed stays owed.
     */
    suspend fun <T> take(key: String, kind: Write = Write.LASTING, body: (Database) -> T): T = using(key, { _, number -> number }) { line, number ->
        store.write(kind) { db ->
            // With the commit itself, before the writer's next turn.
            db.afterNextTransaction(onCommit = {
                synchronized(lock) {
                    line.taken = maxOf(number, line.taken)
                    if ((line.owed?.number ?: Long.MAX_VALUE) < number) line.owed = null
                }
            })
            body(db)
        }
    }

    /** At a connect, and when Plain comes to the front: at once, and the waits go on as they were. */
    suspend fun tryAgain() = pass.withLock {
        for ((key, each) in synchronized(lock) { lines.mapNotNull { (key, line) -> line.owed?.let { key to it } } }) {
            // One that was stored or taken meanwhile has nothing left to write, and [Line.counts] says so.
            using(key, { _, _ -> }) { line, _ -> if (synchronized(lock) { line.owed === each }) { val _ = store(line, each) } }
        }
    }

    /**
     * The line of [key] stays while [work] goes on, and goes with the last work if nothing is owed. With the last debt the waits are over.
     *
     * The number, the line and that work is under way are one step. Else a later write could begin and end between them, its line would go, and this one would be the newest again.
     */
    private inline fun <B, T> using(key: String, begin: (Line, number: Long) -> B, work: (Line, B) -> T): T {
        val (line, begun) = synchronized(lock) { lines.getOrPut(key, ::Line).let { it.underWay++; it to begin(it, ++last) } }
        try {
            return work(line, begun)
        } finally {
            synchronized(lock) {
                if (--line.underWay == 0 && line.owed == null) { val _ = lines.remove(key) }
                if (lines.values.none { it.owed != null }) {
                    tries = 0
                    next?.cancel()
                    next = null
                }
            }
        }
    }

    private suspend fun store(line: Line, each: Owed): Boolean {
        // Null: it is stored. False: no try will ever store it.
        val isRefused = try {
            store.write { db -> if (synchronized(lock) { line.counts(each.number) }) each.write(db) }
            null
        } catch (error: StoreRetired) {
            // Nothing that is owed will ever be stored, and nobody waits for it.
            synchronized(lock) {
                for (each in lines.values) each.owed = null
                val _ = lines.values.removeAll { it.underWay == 0 }
            }
            throw error
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            mayPass(error).also { if (!it) WriteFailures.note(WriteSites.messagesOwed, error) }
        }
        synchronized(lock) {
            if (isRefused == true && line.counts(each.number)) {
                line.owed = each
                later()
            } else if ((line.owed?.number ?: Long.MAX_VALUE) <= each.number) line.owed = null
        }
        return isRefused == null
    }

    /** With the lock held. One timer at a time. */
    private fun later() {
        if (next != null) return
        val waits = FixedChoices.messagesOwedWriteBackoff
        val wait = waits[minOf(tries++, waits.size - 1)]
        next = scope.launch {
            sleep(wait)
            val me = coroutineContext.job
            // One that was called off while its sleep ended must not take the place of the one after it.
            if (!synchronized(lock) { (next === me).also { if (it) next = null } }) return@launch
            try { tryAgain() } catch (_: StoreRetired) { /* The session is over, and with it what it owed. */ }
        }
    }

    private companion object {
        /** What the disk or the phone may allow later. Damage is one: the store counts it on its own ([StoreDamage]), and what is owed waits for the end of the session. */
        fun mayPass(error: Exception) = error is DatabaseException && when (error.kind) {
            DatabaseErrorKind.BUSY, DatabaseErrorKind.DISK_FULL, DatabaseErrorKind.CORRUPT, DatabaseErrorKind.INPUT_OUTPUT, DatabaseErrorKind.OUT_OF_MEMORY -> true
            DatabaseErrorKind.CONSTRAINT, DatabaseErrorKind.READ_ONLY, DatabaseErrorKind.CLOSED, DatabaseErrorKind.INVALID -> false
        }
    }
}
