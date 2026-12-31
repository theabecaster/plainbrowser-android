package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.signposts.ReadFailures
import com.plainbrowser.core.signposts.ReadSite
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * A store's read, at launch, of what the person keeps (their per-site choices, the settings, the Downloads list). A read that fails never
 * stands for "nothing there": the store stays unloaded, answers from what this launch did, keeps that for when the read works, and writes
 * nothing for what it could not read. The read goes again after `storeReadRetryDelay`, or at the store's next load, until it works. Every
 * store that reads at launch goes through one of these.
 *
 * What the person chooses before the read worked may be written key by key: such a write touches nothing else that is stored. A store that
 * writes its whole state, or deletes what it does not have, must wait until [run] said that a read worked.
 *
 * [scope] is the store's own, and says where it lives: the read runs there, and none comes after the scope's end, or once the database is closed
 * for good.
 */
class LaunchRead internal constructor(private val site: ReadSite, private val scope: CoroutineScope, private val pause: suspend () -> Unit) {
    constructor(site: ReadSite, scope: CoroutineScope) : this(site, scope, { delay(FixedChoices.storeReadRetryDelay) })

    /** Guards what follows. */
    private val lock = Any()
    private var reading: Attempt? = null
    private var retry: Job? = null

    private class Attempt {
        lateinit var job: Job
        @Volatile var worked = false
    }

    /**
     * Runs [read], the store's read and what it does with what it read, and returns when it ended: true if it worked. While one is on its way it
     * waits for that one. [read] throws when it failed, and must then leave the store unloaded.
     */
    @IgnorableReturnValue
    suspend fun run(read: suspend () -> Unit): Boolean {
        val attempt = synchronized(lock) { claim(read) }
        // It starts outside the lock: where the store lives it may run to its end at once.
        val _ = attempt.job.start()
        attempt.job.join()
        return attempt.worked
    }

    /** With the lock: the read that is on its way, or a new one that its caller starts. */
    private fun claim(read: suspend () -> Unit): Attempt {
        retry?.cancel()
        return reading ?: Attempt().also {
            it.job = scope.launch(start = CoroutineStart.LAZY) { attempt(it, read) }
            reading = it
        }
    }

    private suspend fun attempt(attempt: Attempt, read: suspend () -> Unit) {
        val failure = try {
            read()
            null
        } catch (error: Exception) {
            // A cancellation of its own (the database closed while the read waited) is a failure like any other.
            currentCoroutineContext().ensureActive()
            error
        }
        if (failure != null) ReadFailures.note(site, failure)
        synchronized(lock) {
            reading = null
            attempt.worked = failure == null
            if (failure != null && !failure.isClosedForGood) retry = scope.launch {
                pause()
                // Whoever cancels it holds the lock: a rest that was over just before a load took its place reads nothing.
                val next = synchronized(lock) { if (isActive) claim(read) else null }
                val _ = next?.job?.start()
            }
        }
    }
}
