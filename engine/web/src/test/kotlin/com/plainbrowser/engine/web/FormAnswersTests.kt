package com.plainbrowser.engine.web

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FormAnswersTests {
    private val answers = FormAnswers<String>()

    @Test fun theAnswerToAFormIsOne() {
        answers.started("n1", "https://a/send#form")
        assertFalse(answers.isAnswer("n1"))
        answers.sent("https://a/send")
        assertTrue(answers.isAnswer("n1"))
        assertFalse(answers.isAnswer("n0"))
    }

    @Test fun aPageThatTheServerSendsOnToIsNone() {
        answers.started("n1", "https://a/send")
        answers.sent("https://a/send")
        answers.sentOn()
        assertFalse(answers.isAnswer("n1"))
    }

    @Test fun theWordOfAFormOfBeforeCountsForNothing() {
        answers.sent("https://a/send")
        answers.started("n1", "https://a/send")
        answers.sent("https://a/send")
        answers.started("n2", "https://a/other")
        answers.sent("https://a/send")
        assertFalse(answers.isAnswer("n2"))
        assertFalse(answers.isAnswer("n1"))
    }
}
