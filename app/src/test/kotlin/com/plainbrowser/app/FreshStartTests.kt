package com.plainbrowser.app

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Test

class FreshStartTests {
    private val said = mutableListOf<String>()
    private var seen = 1
    private var isWritten = CompletableDeferred(true)
    private val start = FreshStart(
        CoroutineScope(Job() + Dispatchers.Unconfined), isAnySeen = { seen > 0 }, cover = { said += "cover" }, uncover = { said += "uncover" },
        write = {
            said += "write"
            isWritten.await()
        }, end = { said += "end" },
    )

    @Test fun itEndsOnceEverythingIsWritten() {
        isWritten = CompletableDeferred()
        start.begin()
        seen = 0
        start.left()
        assertEquals(listOf("cover", "write"), said)
        isWritten.complete(true)
        assertEquals(listOf("cover", "write", "end"), said)
    }

    @Test fun aSecondTapEndsItOnce() {
        isWritten = CompletableDeferred()
        start.begin()
        start.begin()
        seen = 0
        start.left()
        start.left()
        isWritten.complete(true)
        assertEquals(listOf("cover", "write", "write", "end"), said)
    }

    @Test fun whatCannotBeWrittenEndsNothingAndTheButtonWorksAgain() {
        isWritten = CompletableDeferred(false)
        start.begin()
        seen = 0
        start.left()
        assertEquals(listOf("cover", "write", "uncover"), said)
        // The disk takes it now.
        isWritten = CompletableDeferred(true)
        seen = 1
        start.begin()
        seen = 0
        start.left()
        assertEquals(listOf("cover", "write", "uncover", "cover", "write", "end"), said)
    }

    @Test fun afterACoverThatWentTheButtonWorksAgain() {
        start.begin()
        start.cameBack()
        start.begin()
        assertEquals(listOf("cover", "cover"), said)
    }

    @Test fun aWindowThatIsLeftWithoutATapEndsNothing() {
        seen = 0
        start.left()
        assertEquals(emptyList<String>(), said)
    }

    @Test fun ofTwoWindowsTheLastOneCounts() {
        seen = 2
        start.begin()
        seen = 1
        start.left()
        assertEquals(listOf("cover"), said)
        seen = 0
        start.left()
        assertEquals(listOf("cover", "write", "end"), said)
    }

    @Test fun whoComesBackKeepsTheProcess() {
        isWritten = CompletableDeferred()
        start.begin()
        seen = 0
        start.left()
        seen = 1
        start.cameBack()
        isWritten.complete(true)
        seen = 0
        start.left()
        assertEquals(listOf("cover", "write"), said)
    }
}
