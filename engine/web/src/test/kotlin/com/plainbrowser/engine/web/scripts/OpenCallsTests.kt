package com.plainbrowser.engine.web.scripts

import com.plainbrowser.engine.web.scripts.ScriptAnswer.Failed
import com.plainbrowser.engine.web.scripts.ScriptAnswer.Value
import com.plainbrowser.engine.web.scripts.ScriptAnswer.Why
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OpenCallsTests {
    private val calls = OpenCalls()
    private val asked = FrameDocument("https://example.com", true, 1)
    private val other = FrameDocument("https://example.com", true, 1)
    private val world = ScriptWorld.ENGINE

    @Test fun anAnswerCountsOnceAndOnlyFromWhoWasAsked() = runBlocking {
        var id = 0L
        val answer = async(start = CoroutineStart.UNDISPATCHED) { calls.ask(asked, world, 5.seconds) { id = it } }
        assertFalse(calls.answer(id, other, world, Value("1")), "another document")
        assertFalse(calls.answer(id, asked, ScriptWorld.PAGE, Value("2")), "another world")
        assertFalse(calls.answer(id + 1, asked, world, Value("3")), "a call that nobody made")
        assertTrue(calls.answer(id, asked, world, Value("4")))
        assertFalse(calls.answer(id, asked, world, Value("5")), "again")
        assertEquals(Value("4"), answer.await())
        assertFalse(calls.answer(id, asked, world, Value("6")), "a call that is over")
    }

    @Test fun twoCallsHaveTwoNumbers() = runBlocking {
        val ids = mutableListOf<Long>()
        val answers = List(2) { async(start = CoroutineStart.UNDISPATCHED) { calls.ask(asked, world, 5.seconds) { ids += it } } }
        calls.answer(ids[1], asked, world, Value("second"))
        calls.answer(ids[0], asked, world, Value("first"))
        assertEquals(listOf(Value("first"), Value("second")), answers.map { it.await() })
    }

    @Test fun aCallWithoutAnAnswerIsLate() = runBlocking {
        var id = 0L
        assertEquals(Failed(Why.LATE), calls.ask(asked, world, 20.milliseconds) { id = it })
        assertFalse(calls.answer(id, asked, world, Value("1")), "nobody waits for it any more")
    }

    @Test fun whoSentACallHearsThatItIsOver() = runBlocking {
        val over = mutableListOf<Long>()
        var id = 0L
        val answered = async(start = CoroutineStart.UNDISPATCHED) { calls.ask(asked, world, 5.seconds, { over += it }) { id = it } }
        assertEquals(emptyList<Long>(), over, "it is open")
        calls.answer(id, asked, world, Value("1"))
        answered.await()
        assertEquals(listOf(id), over)
        calls.ask(asked, world, 20.milliseconds, { over += it }) { id = it }
        assertEquals(id, over.last(), "a late one")
        assertEquals(2, over.size)
    }

    @Test fun aCallEndsWithItsDocumentAndNoOther() = runBlocking {
        var id = 0L
        val gone = async(start = CoroutineStart.UNDISPATCHED) { calls.ask(asked, world, null) {} }
        val stays = async(start = CoroutineStart.UNDISPATCHED) { calls.ask(other, world, 5.seconds) { id = it } }
        calls.end(asked)
        assertEquals(Failed(Why.GONE), gone.await())
        calls.answer(id, other, world, Value("1"))
        assertEquals(Value("1"), stays.await())
    }
}
