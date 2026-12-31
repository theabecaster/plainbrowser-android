package com.plainbrowser.app

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Test

class QuietEndTests {
    private inner class One(val name: String) : Owed {
        var answer = CompletableDeferred(true)
        var ask = { true }
        override val isDone get() = ask()
        override suspend fun write(): Boolean { said += name; return answer.await() }
    }

    private val said = mutableListOf<String>()
    private var isIdle = CompletableDeferred(Unit)
    private val work = WorkUnseen()
    private val first = One("first")
    private val second = One("second")
    private val end = QuietEnd(CoroutineScope(Job() + Dispatchers.Unconfined), { isIdle.await() }, listOf(first, work, second)) { said += "end" }

    @Test fun itEndsOnceEachIsWritten() {
        isIdle = CompletableDeferred()
        second.answer = CompletableDeferred()
        end.windowClosed()
        assertEquals(emptyList<String>(), said)
        isIdle.complete(Unit)
        assertEquals(listOf("first", "second"), said)
        second.answer.complete(true)
        assertEquals(listOf("first", "second", "end"), said)
    }

    /** Whichever it is, and whether it says no, fails or never answers. The next window that closes asks anew. */
    @Test fun oneThatIsNotWrittenKeepsTheProcess() {
        for (one in listOf(first, second)) for (why in listOf("no", "fails", "silent")) {
            said.clear()
            one.answer = CompletableDeferred()
            end.windowClosed()
            when (why) {
                "no" -> one.answer.complete(false)
                "fails" -> one.answer.completeExceptionally(IllegalStateException())
            }
            assertEquals("${one.name} $why", emptyList<String>(), said - setOf("first", "second"))
            one.answer = CompletableDeferred(true)
            end.windowClosed()
            assertEquals("${one.name} $why", listOf("end"), said - setOf("first", "second"))
        }
    }

    /** A window, a link or a visit that came while the others were being written. */
    @Test fun eachIsAskedOnceMoreAfterTheLastWrite() {
        for (one in listOf(first, second)) {
            said.clear()
            second.answer = CompletableDeferred()
            end.windowClosed()
            one.ask = { false }
            second.answer.complete(true)
            assertEquals(listOf("first", "second"), said)
            one.ask = { error("Android gives no answer") }
            end.windowClosed()
            assertEquals("a failure says no", listOf("first", "second", "first", "second"), said)
            one.ask = { true }
        }
    }

    /** Android may still list the tasks of windows that were closed one after the other, and a window can come back in the task of one. */
    @Test fun anyTaskThatNobodyClosedIsSomebody() {
        var open = listOf(10, 20)
        val tasks = ClosedTasks { open }
        tasks.closed(10)
        assertEquals(false, tasks.isDone)
        tasks.closed(20)
        assertEquals(true, tasks.isDone)
        tasks.isBack(10)
        assertEquals(false, tasks.isDone)
        open = listOf(20)
        assertEquals(true, tasks.isDone)
    }

    @Test fun whatRunsWithoutAWindowKeepsTheProcess() {
        val (one, other) = listOf(Any(), Any())
        work.begins(one)
        work.begins(other)
        work.ends(one)
        end.windowClosed()
        assertEquals(listOf("first", "second"), said)
        work.ends(other)
        end.windowClosed()
        assertEquals("end", said.last())
    }
}
