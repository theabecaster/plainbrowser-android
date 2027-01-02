package com.plainbrowser.testing.webcontract

import android.os.Debug
import java.io.File
import java.lang.ref.WeakReference
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.delay

/**
 * What a tab had, after it was closed. `scripts/held-by.py` finds these objects in a memory dump, and says who holds what is still there. Made right before the
 * close. Values only: a reference to the tab, a function of it too, would be what holds it.
 */
class Closed(val name: String, parts: Map<String, Any>) {
    private val begin = TimeSource.Monotonic.markNow()
    private val names = parts.keys.toList()
    private val parts = parts.values.map { WeakReference(it) }

    /** The parts that are still there. */
    val held get() = names.filterIndexed { at, _ -> parts[at].get() != null }

    /** What is still there after [limit]. Ends as soon as nothing is. */
    suspend fun waitFor(limit: Duration): List<String> {
        val start = TimeSource.Monotonic.markNow()
        while (true) {
            // Before the collection, which holds up the main thread: what gets its turn meanwhile is not late yet.
            val isOver = start.elapsedNow() > limit
            Runtime.getRuntime().gc()
            val held = held
            if (held.isEmpty() || isOver) return held
            // The interval of a bounded wait: a collection tells nobody that it is over.
            delay(100.milliseconds)
        }
    }

    /** Null when nothing is left after [limit]. Else who is, with the memory of that moment in [folder], and whether it only came late: held for good is a leak. */
    suspend fun fault(limit: Duration, folder: File, longer: Duration = 60.seconds): String? {
        val late = waitFor(limit).ifEmpty { return null }
        val at = age
        val memory = dump(folder)
        val left = waitFor(longer)
        return "$name, $at after the close, still held: $late. $memory. " + if (left.isEmpty()) "All was free after $age" else "After $age still held: $left"
    }

    /** Since right before the close. */
    val age get() = begin.elapsedNow()

    /** Writes the memory of this test app into its own folder, for the script that ran the test to fetch. */
    fun dump(folder: File): String {
        val file = File(folder, FILE)
        Debug.dumpHprofData(file.path)
        return "The memory is in $FILE, ${file.length() / 1_000_000} MB, with $name"
    }

    companion object {
        const val FILE = "held.hprof"
    }
}
