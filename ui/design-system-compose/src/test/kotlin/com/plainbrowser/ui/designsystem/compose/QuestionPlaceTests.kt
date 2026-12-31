package com.plainbrowser.ui.designsystem.compose

import org.junit.Assert.assertEquals
import org.junit.Test

/** The words of a question over its answers, in a room of any height. */
class QuestionPlaceTests {
    @Test fun withRoomBothAreWhole() {
        assertEquals(200 to 300, QuestionPlace.heights(200, 300, 500))
        assertEquals(200 to 300, QuestionPlace.heights(200, 300, null))
    }

    @Test fun firstTheWordsScroll() = assertEquals(200 to 300, QuestionPlace.heights(900, 300, 500))

    @Test fun thenTheAnswersTooAndAPartOfTheWordsStays() {
        assertEquals(200 to 400, QuestionPlace.heights(900, 800, 600))
        assertEquals("words that need less get no more", 50 to 550, QuestionPlace.heights(50, 800, 600))
    }
}
