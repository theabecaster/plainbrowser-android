package com.plainbrowser.app

import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Test

class BehindLockTests {
    private var isLocked = true
    private val behind = BehindLock { isLocked }
    private val window = UUID.randomUUID()
    private val other = UUID.randomUUID()
    private val got = mutableListOf<String>()

    private fun comes(name: String, to: UUID = window) = CoroutineScope(Dispatchers.Unconfined).launch { got += "$name ${behind.mayPass(to)}" }

    @Test fun anOpenOnePassesAtOnce() {
        isLocked = false
        comes("a")
        assertEquals(listOf("a true"), got)
    }

    @Test fun allPassWhenItOpens() {
        comes("a")
        comes("b", other)
        assertEquals(emptyList<String>(), got)
        behind.opened()
        assertEquals(setOf("a true", "b true"), got.toSet())
    }

    @Test fun whoLeavesTakesTheirOwnBack() {
        comes("a")
        comes("b", other)
        behind.left(window)
        assertEquals(listOf("a false"), got)
        behind.opened()
        assertEquals(listOf("a false", "b true"), got)
    }

    /** The camera's right is still being taken back as the person leaves. */
    @Test fun whoLeavesMeanwhileTakesItBackToo() {
        val right = CompletableDeferred<Unit>()
        val _ = CoroutineScope(Dispatchers.Unconfined).launch { got += "a ${behind.mayPass(window) { right.await() }}" }
        behind.left(window)
        assertEquals("the right ends first", emptyList<String>(), got)
        val _ = right.complete(Unit)
        behind.opened()
        assertEquals(listOf("a false"), got)
    }

    /** The tab was closed meanwhile. */
    @Test fun whoDoesNotWaitAnyMoreHearsNothing() {
        comes("a").cancel()
        behind.left(window)
        behind.opened()
        assertEquals(emptyList<String>(), got)
    }
}
