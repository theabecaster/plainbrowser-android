package com.plainbrowser.ui.designsystem.compose

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** One question, one answer, after its sheet has gone (AccessibleQuestion.swift). */
class QuestionTurnsTests {
    private val said = mutableListOf<String>()
    private val question = Question("Delete Chat?", "It goes from this phone.", listOf(Question.Answer("Delete", isDestructive = true) { said += "delete" }), "Cancel") { said += "cancel" }
    private val turns = QuestionTurns(question) { said += "leave" }

    @Test fun anAnswerHappensOnceItsSheetHasGone() {
        turns.choose(question.answers[0])
        assertEquals(listOf("leave"), said)
        turns.gone()
        turns.gone()
        assertEquals(listOf("leave", "delete"), said)
    }

    @Test fun theFirstAnswerCounts() {
        turns.choose(question.answers[0])
        turns.cancel()
        turns.gone()
        assertEquals(listOf("leave", "delete"), said)
    }

    @Test fun aSheetThatIsPulledDownIsACancel() {
        turns.gone()
        assertEquals(listOf("cancel"), said)
    }

    @Test fun cancelLeavesFirstToo() {
        turns.cancel()
        assertEquals(listOf("leave"), said)
        turns.gone()
        assertEquals(listOf("leave", "cancel"), said)
    }

    @Test fun fromLargeTextOnAQuestionIsASheet() {
        assertFalse(Question.isSheet(1.49f))
        assertTrue(Question.isSheet(1.5f))
    }
}
