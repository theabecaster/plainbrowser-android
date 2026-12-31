package com.plainbrowser.app

import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * One start for however many ask at once. It belongs to [scope], the process, and not to a caller: one that is cancelled stops only its own wait.
 * A start that failed is forgotten, so the next caller tries again, and nobody ever gets something half-built.
 */
class SharedStart<T>(private val scope: CoroutineScope, private val build: suspend () -> T) {
    private val lock = Any()
    private var start: Deferred<T>? = null

    suspend fun get(): T = synchronized(lock) { start ?: begin() }.also { it.start() }.await()

    private fun begin(): Deferred<T> = scope.async(start = CoroutineStart.LAZY) {
        try {
            build()
        } catch (error: CancellationException) {
            // A time limit inside the start. As a cancellation it would look like the caller's own.
            throw IllegalStateException("the start was given up", error)
        }
    }.also { mine ->
        start = mine
        // Before anybody who waits hears of it, and also when nobody waits any more.
        mine.invokeOnCompletion { error -> if (error != null) synchronized(lock) { if (start === mine) start = null } }
    }
}

/**
 * Asks for [start] where nobody waits for it. One that fails is tried once more after [pause], while Android still lets the process run: nobody else in it
 * may ever ask.
 */
internal fun CoroutineScope.launchStart(start: SharedStart<*>, pause: Duration = 1.seconds) = launch {
    try { start.get() } catch (error: CancellationException) { throw error } catch (_: Exception) {
        delay(pause)
        launchBeside { start.get() }
    }
}

/** For work that nobody waits for and that the next start does again. Its failure must stay in here: out of a `launch` it would end the process, at every start. */
internal fun CoroutineScope.launchBeside(work: suspend () -> Unit) = launch {
    try { work() } catch (error: CancellationException) { throw error } catch (_: Exception) { }
}
