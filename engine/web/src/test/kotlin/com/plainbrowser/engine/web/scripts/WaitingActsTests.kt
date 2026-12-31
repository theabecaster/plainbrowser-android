package com.plainbrowser.engine.web.scripts

import com.plainbrowser.engine.web.scripts.ScriptAnswer.Failed
import com.plainbrowser.engine.web.scripts.ScriptAnswer.Value
import com.plainbrowser.engine.web.scripts.ScriptAnswer.Why
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WaitingActsTests {
    private val acts = WaitingActs<String>()
    private val done = mutableListOf<String>()

    private fun add(place: String, name: String, call: Long? = null) = acts.add(place, call) { done += name }

    @Test fun eachRunsOnceWhenItsPlaceIsThere() {
        assertTrue(add("a", "1"))
        assertFalse(add("a", "2"))
        assertTrue(add("b", "3"))
        acts.run("a")
        acts.run("a")
        assertEquals(listOf("1", "2"), done)
        assertEquals(1, acts.size)
    }

    @Test fun aPlaceThatWentTakesAlongWhatWaited() {
        add("a", "1")
        add("b", "2")
        acts.end("a")
        acts.run("a")
        assertEquals(emptyList<String>(), done)
        assertEquals(1, acts.size)
    }

    @Test fun aCallThatEndsAsAnotherActRunsDoesNotRun() {
        acts.add("a") { acts.over(7) }
        add("a", "1", call = 7)
        acts.run("a")
        assertEquals(emptyList<String>(), done)
    }

    // As the host uses it.
    private val calls = OpenCalls()
    private val document = FrameDocument("https://example.com", true, 1)
    private fun CoroutineScope.ask(name: String, within: Duration?) = async(start = CoroutineStart.UNDISPATCHED) {
        calls.ask(document, ScriptWorld.READER, within, over = acts::over) { id ->
            acts.add("a", id) {
                done += name
                calls.answer(id, document, ScriptWorld.READER, Value(name))
            }
        }
    }

    @Test fun aCallThatWasGivenUpNeverRuns() = runBlocking {
        val cancelled = ask("cancelled", null)
        val late = ask("late", 20.milliseconds)
        val stays = ask("stays", 5.seconds)
        cancelled.cancel()
        assertEquals(Failed(Why.LATE), late.await())
        assertEquals(1, acts.size)
        acts.run("a")
        assertEquals(Value("stays"), stays.await())
        assertEquals(listOf("stays"), done)
    }
}
