package com.plainbrowser.core.browsercore

import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import org.junit.jupiter.api.Test

/** Toasts behind a sheet: none lost, failures first, old news not replayed. */
class WaitingToastsTests {
    private val start = 7.hours

    @Test fun failuresFirstThenInOrder() {
        val waiting = WaitingToasts<String>()
        waiting.add("a.txt downloaded", now = start)
        waiting.add("b.txt didn't download", isFailure = true, now = start)
        waiting.add("c.txt downloaded", now = start)
        waiting.add("Not sent to Ben", isFailure = true, now = start)
        val shown = generateSequence { waiting.next(now = start) }.toList()
        expect(shown == listOf("b.txt didn't download", "Not sent to Ben", "a.txt downloaded", "c.txt downloaded"), "$shown")
    }

    @Test fun aboutTheSameThingTakesItsPlace() {
        val waiting = WaitingToasts<String>()
        waiting.add("Saving as PDF…", id = "pdf", now = start)
        waiting.add("a.txt downloaded", id = "a", now = start)
        waiting.add("Couldn't save the PDF", id = "pdf", isFailure = true, now = start)
        waiting.remove("a")
        expect(waiting.next(now = start) == "Couldn't save the PDF")
        expect(waiting.next(now = start) == null)
    }

    @Test fun oldNewsIsDroppedAndAnOldFailureIsNot() {
        val waiting = WaitingToasts<String>()
        waiting.add("downloaded", now = start)
        waiting.add("didn't download", isFailure = true, now = start)
        waiting.add("just now", now = start + 121.seconds)
        val later = start + 122.seconds
        expect(waiting.next(now = later) == "didn't download")
        expect(waiting.next(now = later) == "just now")
        expect(waiting.next(now = later) == null)
    }
}
