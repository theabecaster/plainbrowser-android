package com.plainbrowser.app

import android.content.ActivityNotFoundException
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class BrowserQuestionTests {
    private val clock = TestTimeSource()
    private var lists = 0
    private var launches = 0
    private var hasList = true
    private val question = BrowserQuestion(clock) { lists++; hasList }

    private fun asks(hasFocus: Boolean = true) = question.ask(hasFocus) { launches++ }

    @Test fun aQuestionThatWasRefusedEndsThere() {
        asks()
        question.losesFocus()
        clock += 2.seconds
        question.answered(isYes = false)
        assertEquals(0, lists)
    }

    /** However long a slow phone takes for it. */
    @Test fun aSilencedOneLeadsToTheList() {
        asks()
        clock += 2.seconds
        question.answered(isYes = false)
        assertEquals(1, lists)
    }

    @Test fun aYesLeadsNowhere() {
        asks()
        question.answered(isYes = true)
        assertEquals(0, lists)
    }

    /** It was shown, and the window may have had no focus when it was asked for. */
    @Test fun aQuickNoIsANo() {
        for (hasFocus in listOf(true, false)) {
            asks(hasFocus)
            question.losesFocus()
            clock += 300.milliseconds
            question.answered(isYes = false)
        }
        assertEquals(0, lists)
    }

    /** A window of Plain's own may have the focus: then only the time tells. */
    @Test fun aWindowWithoutTheFocusHasNoneToLose() {
        asks(hasFocus = false)
        clock += 300.milliseconds
        question.answered(isYes = false)
        assertEquals(0, lists)
        asks(hasFocus = false)
        clock += 299.milliseconds
        question.answered(isYes = false)
        assertEquals(1, lists)
    }

    /** The reminder ends its ask by this. */
    @Test fun itSaysWhatComesBeforeThePerson() {
        assertNull(question.answered(isYes = true))
        assertEquals(BrowserQuestion.Way.Question, question.ask(true) {})
        assertEquals(BrowserQuestion.Way.Question, question.answered(isYes = true))
        question.ask(true) {}
        assertEquals(BrowserQuestion.Way.List, question.answered(isYes = false))
        assertEquals(BrowserQuestion.Way.List, question.ask(true) { throw ActivityNotFoundException() })
        hasList = false
        assertEquals(BrowserQuestion.Way.Nowhere, question.ask(true) { throw ActivityNotFoundException() })
        question.ask(true) {}
        assertEquals(BrowserQuestion.Way.Nowhere, question.answered(isYes = false))
        question.ask(true) {}
        question.losesFocus()
        clock += 1.seconds
        assertEquals("a no that was given", BrowserQuestion.Way.Question, question.answered(isYes = false))
    }

    /** However late the phone says so, and whatever had the focus. */
    @Test fun aPhoneWithoutTheQuestionOpensTheList() {
        for (hasFocus in listOf(true, false)) question.ask(hasFocus) {
            clock += 1.seconds
            throw ActivityNotFoundException()
        }
        assertEquals(2, lists)
        assertFalse(question.isOpen)
    }

    @Test fun oneAtATime() {
        asks()
        question.losesFocus()
        asks()
        clock += 2.seconds
        question.answered(isYes = false)
        assertEquals("the second tap asked again", 1, launches)
        assertEquals("the second tap changed the first question", 0, lists)
        asks()
        clock += 2.seconds
        question.answered(isYes = false)
        assertEquals("the focus of the one before", 1, lists)
    }

    /** Plain's process ended meanwhile: the answer comes to a window that asked nothing. */
    @Test fun anAnswerThatNobodyAskedForOpensNothing() {
        question.answered(isYes = false)
        assertEquals(0, lists)
    }
}
