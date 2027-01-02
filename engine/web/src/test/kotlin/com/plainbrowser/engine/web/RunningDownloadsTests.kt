package com.plainbrowser.engine.web

import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class RunningDownloadsTests {
    private fun file(name: String, bytes: Long, size: Long?, isPrivate: Boolean = false, state: Download.State = Download.State.Running) = Download(UUID.randomUUID(), name, null, isPrivate, state, bytes, size)
    private fun ids(vararg files: Download) = files.map { it.id }.toSet()

    @Test fun onlyWhatRunsCounts() {
        assertNull(RunningDownloads.of(Download.State.entries.filter { it != Download.State.Running }.map { file("a.zip", 5, 10, state = it) }))
        val a = file("a.zip", 5, 10)
        assertEquals(RunningDownloads("a.zip", ids(a), 5, 10), RunningDownloads.of(listOf(a, file("b.zip", 7, 7, state = Download.State.Finished))))
    }

    @Test fun aPrivateOneHasNeitherNameNorNumbers() {
        val secret = file("secret.zip", 5, 10, isPrivate = true)
        val one = RunningDownloads.of(listOf(secret))!!
        assertEquals(RunningDownloads(null, ids(secret), null, null), one)
        assertNull(one.percent)
        assertFalse("secret" in "$one")
        val a = file("a.zip", 5, 10)
        assertEquals(RunningDownloads(null, ids(a, secret), null, null), RunningDownloads.of(listOf(a, secret)), "nor can they be had from those of all")
    }

    /** The phone keeps Plain at work for it, and the notification says no more than that. */
    @Test fun aHiddenOneIsOnlyThere() {
        assertEquals(RunningDownloads(null, emptySet(), null, null), RunningDownloads.of(emptyList(), hasHidden = true))
        val a = file("a.zip", 5, 10)
        assertEquals(RunningDownloads.of(listOf(a)), RunningDownloads.of(listOf(a), hasHidden = true), "one beside it does not give it away")
    }

    @Test fun severalAreToldTogether() {
        val (a, b, c) = listOf(file("a.zip", 5, 10), file("b.zip", 10, 30), file("c.zip", 10, null))
        assertEquals(RunningDownloads(null, ids(a, b), 15, 40), RunningDownloads.of(listOf(a, b)))
        // Without the size of each there is no share of the whole.
        assertEquals(RunningDownloads(null, ids(a, c), 15, null), RunningDownloads.of(listOf(a, c)))
    }

    @Test fun theShareStaysWithinItsBounds() {
        assertEquals(listOf(null, null, 50, 100), listOf(null, 0L, 10L, 3L).map { RunningDownloads(null, emptySet(), 5, it).percent })
    }
}
