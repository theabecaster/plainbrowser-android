package com.plainbrowser.core.storage

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** iOS's `DatabaseMemoryReleaseTests`, its first test. The others, of the databases themselves, are in [DatabasesTests]. */
class MemoryReleaseTests {
    @Test
    fun eachEventReleasesAndABurstFoldsIntoOneMore() = runBlocking {
        val count = AtomicInteger()
        var gate = CompletableDeferred(Unit)
        val release = MemoryRelease {
            // One too many ends it, so that a release without an end fails below.
            if (count.incrementAndGet() > 4) throw CancellationException("one too many")
            gate.await()
        }
        for (expected in 1..2) {
            release.request()
            release.current?.join()
            assertEquals(expected, count.get())
        }
        // Three events while one release runs: that one, then one more.
        gate = CompletableDeferred()
        repeat(4) { release.request() }
        val running = release.current!!
        gate.complete(Unit)
        running.join()
        assertEquals(4, count.get())
        assertNull(release.current)
    }

    /** It must not end all later ones. */
    @Test
    fun aReleaseThatFailedDoesNotStopTheNext() = runBlocking {
        val count = AtomicInteger()
        val release = MemoryRelease { if (count.incrementAndGet() == 1) throw CancellationException("closed") }
        repeat(2) {
            release.request()
            release.current?.join()
        }
        assertEquals(2, count.get())
        assertNull(release.current)
    }
}
