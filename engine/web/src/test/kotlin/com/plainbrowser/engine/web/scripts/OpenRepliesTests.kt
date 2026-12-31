package com.plainbrowser.engine.web.scripts

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OpenRepliesTests {
    private val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
    private val replies = OpenReplies(scope)
    private val asked = FrameDocument("https://example.com", true, 1)
    private val other = FrameDocument("https://example.com", false, 1)
    private val said = mutableListOf<String>()

    @AfterEach fun end() = scope.cancel()

    @Test fun anAnswerIsHeardOnce() {
        val answer = CompletableDeferred<String>()
        replies.start(asked, { answer.await() }) { said += "$it" }
        assertEquals(emptyList<String>(), said)
        answer.complete("1")
        replies.end(asked)
        assertEquals(listOf("1"), said)
    }

    @Test fun aFailureIsNoAnswerAndHurtsNoOther() {
        val answer = CompletableDeferred<String>()
        replies.start(asked, { answer.await() }) { said += "first $it" }
        replies.start(asked, { throw IllegalStateException("no") }) { said += "second $it" }
        answer.complete("1")
        assertEquals(listOf("second null", "first 1"), said)
        assertTrue(scope.coroutineContext[Job]!!.isActive)
    }

    @Test fun aDocumentTakesItsAnswersAlongAndNoOthers() {
        val answer = CompletableDeferred<String>()
        var isStopped = false
        replies.start(asked, { try { awaitCancellation() } finally { isStopped = true } }) { said += "asked $it" }
        replies.start(other, { answer.await() }) { said += "other $it" }
        replies.end(asked)
        assertTrue(isStopped, "the work goes on for nobody")
        answer.complete("1")
        assertEquals(listOf("asked null", "other 1"), said)
        assertEquals(1, scope.coroutineContext[Job]!!.children.count(), "what is left of the document that went")
    }

    @Test fun theFirstStepsOfALateMessageAreDone() {
        replies.begin(asked) {
            said += "saved"
            awaitCancellation()
        }
        assertEquals(listOf("saved"), said)
        assertEquals(0, scope.coroutineContext[Job]!!.children.count())
    }
}
