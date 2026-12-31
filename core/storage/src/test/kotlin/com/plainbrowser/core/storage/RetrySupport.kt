package com.plainbrowser.core.storage

import com.plainbrowser.core.signposts.ReadFailures
import com.plainbrowser.core.signposts.WriteFailures
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Assertions.assertTrue

/**
 * The waits of what is tested. Each ends when the test says so, and none takes time. A wait that is not [cancellable] stands for one whose time
 * was over just before somebody cancelled it: it goes on, late ([endLate]).
 */
internal class Pauses(private val cancellable: Boolean = true) {
    private class Pause(val length: Duration, val job: Job) {
        val end = CompletableDeferred<Unit>()
        val isOpen get() = !end.isCompleted && job.isActive
    }

    private val pauses = Collections.synchronizedList(ArrayList<Pause>())

    /** Every wait that began, in order. */
    val lengths: List<Duration> get() = synchronized(pauses) { pauses.map(Pause::length) }

    /** Those that nobody ended or cancelled. */
    val open: List<Duration> get() = synchronized(pauses) { pauses.filter(Pause::isOpen).map(Pause::length) }

    suspend fun wait(length: Duration) {
        val pause = Pause(length, currentCoroutineContext().job)
        pauses += pause
        happened()
        if (!cancellable) return suspendCoroutine { late -> val _ = pause.end.invokeOnCompletion { late.resume(Unit) } }
        try {
            pause.end.await()
        } finally {
            happened()
        }
    }

    /** Lets every cancelled wait go on, and returns when whoever waited has ended. */
    suspend fun endLate() {
        val late = synchronized(pauses) { pauses.filter { !it.end.isCompleted && !it.job.isActive } }
        assertTrue(late.isNotEmpty(), "nobody is late")
        for (pause in late) {
            pause.end.complete(Unit)
            pause.job.join()
        }
    }

    /** Ends a wait of this length, as soon as there is one. */
    suspend fun end(length: Duration) {
        until { length in open }
        synchronized(pauses) { pauses.first { it.isOpen && it.length == length } }.end.complete(Unit)
    }
}

/** Counts, and says so. */
internal class Count {
    private val count = AtomicInteger()

    fun get() = count.get()

    fun incrementAndGet() = count.incrementAndGet().also { happened() }
}

private val happenings = MutableStateFlow(0)

/** Something changed that a test waits for with [until]. */
internal fun happened() = happenings.update { it + 1 }

/** 10 s. The mutant runs set less, or each mutant that stops something takes that long. */
internal val limit = (System.getProperty("plain.waitSeconds")?.toInt() ?: 10).seconds

/**
 * Waits for what another coroutine does, and looks each time something [happened]. What did not happen within [limit] never will: the test fails
 * and does not hang.
 */
internal suspend fun until(condition: suspend () -> Boolean) =
    assertTrue(withTimeoutOrNull(limit) { happenings.first { condition() } } != null, "it never happened")

/** Runs [body] and returns what it left in the log of failed reads and writes. */
internal suspend fun logged(body: suspend () -> Unit): List<String> {
    val lines = Collections.synchronizedList(ArrayList<String>())
    WriteFailures.install { line, _ -> lines += line }
    ReadFailures.install { line, _ -> lines += line }
    try {
        body()
    } finally {
        WriteFailures.install { _, _ -> }
        ReadFailures.install { _, _ -> }
    }
    return lines.toList()
}
