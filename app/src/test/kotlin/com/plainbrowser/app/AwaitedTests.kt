package com.plainbrowser.app

import com.plainbrowser.app.Awaited.Answer
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Test

/** Whose answer it is that another app gave. */
class AwaitedTests {
    private val nobodys = mutableListOf<String>()
    private val awaited = Awaited<String> { nobodys += it }
    private val window = UUID.randomUUID()
    private val got = mutableListOf<String>()
    /** The keys, in the order in which something opened. */
    private val opened = mutableListOf<String>()

    private fun asks(name: String, of: UUID = window, ask: (String) -> Unit = { opened += it }): Job = CoroutineScope(Dispatchers.Unconfined).launch {
        got += "$name " + when (val answer = awaited.answer(of, ask)) { is Answer.Came -> answer.it; Answer.Nobody -> "nobody"; Answer.NoApp -> "no app" }
    }

    private fun comes(answer: String, to: Int = opened.lastIndex) = awaited.came(window, opened[to], answer)

    @Test fun anAnswerReachesWhoAsked() {
        asks("a")
        awaited.left(window)
        comes("x")
        awaited.back(window)
        asks("b")
        comes("y")
        assertEquals(listOf("a x", "b y"), got)
    }

    /** The page has gone, and its picker is still open. */
    @Test fun theAnswerToAWithdrawnRequestIsNobodys() {
        asks("a").cancel()
        asks("b")
        assertEquals(listOf("b nobody"), got)
        assertEquals("nothing opens over it", 1, opened.size)
        comes("x")
        asks("c")
        comes("y")
        assertEquals(listOf("b nobody", "c y"), got)
        assertEquals(listOf("x"), nobodys)
    }

    /** The window was in front again without one, and the next picker is open by then. */
    @Test fun aLateAnswerReachesNoOther() {
        asks("a")
        awaited.left(window)
        awaited.back(window)
        asks("b")
        comes("x", to = 0)
        assertEquals(listOf("a nobody"), got)
        assertEquals(listOf("x"), nobodys)
        comes("y")
        assertEquals(listOf("a nobody", "b y"), got)
        assertEquals(listOf("x"), nobodys)
    }

    /** The next Activity registers for what is still to come, also for what nobody waits for. */
    @Test fun aWindowKnowsWhatItStillHasToHear() {
        assertEquals(emptySet<String>(), awaited.open(window))
        asks("a")
        awaited.left(window)
        awaited.back(window)
        asks("b").cancel()
        asks("none", of = UUID.randomUUID()) { error("too much") }
        assertEquals(opened.toSet(), awaited.open(window))
        assertEquals("each has a key of its own", 2, opened.toSet().size)
        comes("x", to = 0)
        assertEquals(setOf(opened[1]), awaited.open(window))
        awaited.end(window)
        assertEquals(emptySet<String>(), awaited.open(window))
    }

    @Test fun aSecondRequestLeavesTheFirstItsAnswer() {
        asks("a")
        asks("b")
        asks("c", of = UUID.randomUUID())
        comes("x", to = 0)
        assertEquals(listOf("b nobody", "a x"), got)
        assertEquals(2, opened.size)
    }

    /** Else no page of the window could ever open one again. */
    @Test fun aPickerThatNeverAnswersFreesItsPlace() {
        asks("a")
        awaited.back(window)
        assertEquals("it has not opened yet", emptyList<String>(), got)
        awaited.left(window)
        awaited.back(window)
        assertEquals(listOf("a nobody"), got)
        asks("b").cancel()
        awaited.left(window)
        awaited.back(window)
        asks("c")
        comes("x")
        assertEquals(listOf("a nobody", "c x"), got)
    }

    @Test fun noAppIsAnotherThingThanNobody() {
        asks("a") { throw SecurityException() }
        asks("b") { error("too much") }
        asks("c")
        awaited.end(window)
        assertEquals(listOf("a no app", "b nobody", "c nobody"), got)
    }
}
