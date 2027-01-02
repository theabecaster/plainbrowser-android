package com.plainbrowser.app

import com.plainbrowser.core.browsercore.WindowID
import com.plainbrowser.platform.android.AccessState
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Test

class NoticesQuestionTests {
    private val up = WindowsUp()
    private val one = UUID.randomUUID()
    private val two = UUID.randomUUID()
    private val asked = mutableListOf<WindowID>()
    private var state: AccessState? = AccessState.NEVER_ASKED
    private var answer = CompletableDeferred<AccessState>()
    private val question = NoticesQuestion(CoroutineScope(Dispatchers.Unconfined), up, { state }) {
        asked += it
        state = answer.await()
    }

    @Test fun twoFilesInTwoWindowsAskOnce() {
        up.came(one)
        up.came(two)
        question.wantedIn(one)
        question.wantedIn(two)
        assertEquals(listOf(one), asked)
        answer.complete(AccessState.DENIED)
        question.wantedIn(two)
        assertEquals("not after a no", listOf(one), asked)
    }

    /** The window may be rebuilt meanwhile: it is the same one. */
    @Test fun itWaitsForItsWindow() {
        question.wantedIn(one)
        assertEquals(emptyList<WindowID>(), asked)
        up.came(two)
        assertEquals(emptyList<WindowID>(), asked)
        up.came(one)
        assertEquals(listOf(one), asked)
    }

    @Test fun aWindowThatNeverComesBackHoldsNobodyUp() {
        question.wantedIn(one)
        up.came(two)
        question.wantedIn(two)
        assertEquals(listOf(two), asked)
        up.came(one)
        assertEquals(listOf(two), asked)
    }

    @Test fun nobodyIsAskedForAFileThatIsThere() {
        question.wantedIn(one)
        question.doneIn(one)
        up.came(one)
        assertEquals(emptyList<WindowID>(), asked)
    }

    /** The other window's file is another one. */
    @Test fun eachWindowAsksForItsOwnFiles() {
        question.wantedIn(one)
        question.wantedIn(two)
        question.doneIn(two)
        up.came(two)
        assertEquals(emptyList<WindowID>(), asked)
        up.came(one)
        assertEquals(listOf(one), asked)
    }

    @Test fun theAnswerCountsThoughTheFileIsThere() {
        up.came(one)
        question.wantedIn(one)
        question.doneIn(one)
        answer.complete(AccessState.DENIED)
        assertEquals(AccessState.DENIED, state)
    }

    /** A fold or a turn makes the window anew, and nobody can say meanwhile whether it was asked. */
    @Test fun itWaitsForAWindowThatIsMadeAnew() {
        state = null
        question.wantedIn(one)
        state = AccessState.NEVER_ASKED
        up.came(one)
        assertEquals(listOf(one), asked)
    }

    @Test fun aWindowThatIsClosedAsksNothing() {
        question.wantedIn(one)
        up.end(one)
        assertEquals(emptyList<WindowID>(), asked)
    }

    @Test fun onlyWhoWasNeverAskedIs() {
        up.came(one)
        for (known in AccessState.entries - AccessState.NEVER_ASKED + null) {
            state = known
            question.wantedIn(one)
        }
        assertEquals(emptyList<WindowID>(), asked)
    }
}
