package com.plainbrowser.ui.designsystem

import org.junit.Assert.assertEquals
import org.junit.Test

class DialogRulesTests {
    private val heard = mutableListOf<String>()
    private val turn = DialogTurn()

    private fun says(what: String) = turn.answers({ heard += what }) { heard += "goes" }

    @Test fun theFirstAnswerCountsAndIsSaidBeforeTheCardGoes() {
        says("yes")
        says("no")
        turn.goes { heard += "back" }
        assertEquals(listOf("yes", "goes"), heard)
    }

    @Test fun anAnswerThatBringsAnotherIsStillOne() {
        turn.answers({ heard += "yes"; says("no") }) { heard += "goes" }
        assertEquals(listOf("yes", "goes"), heard)
    }

    /** "Leave" closes the tab, and with it the card. */
    @Test fun anAnswerThatTakesTheCardAwayLeavesNothingToGo() {
        turn.answers({ heard += "yes"; turn.ends() }) { heard += "goes" }
        assertEquals(listOf("yes"), heard)
    }

    @Test fun afterBackNothingIsSaid() {
        turn.goes { heard += "back" }
        says("yes")
        assertEquals(listOf("back"), heard)
    }

    @Test fun whatWasTakenAwaySaysNothing() {
        turn.ends()
        says("yes")
        turn.goes { heard += "back" }
        assertEquals(emptyList<String>(), heard)
    }

    private fun shares(room: Int, title: Int, message: Int) = DialogRoom.title(room, title, message).let { it to DialogRoom.message(room, it, message) }

    @Test fun bothAreWholeWhereTheyFit() = assertEquals(40 to 60, shares(100, 40, 60))

    @Test fun aShortSiteStaysWholeOverLongWords() = assertEquals(40 to 60, shares(100, 40, 900))

    @Test fun aLongSiteHasHalfAtLeastAndMoreWhereTheWordsAreShort() {
        assertEquals(50 to 50, shares(100, 900, 900))
        assertEquals(80 to 20, shares(100, 900, 20))
    }

    private fun scrolls(room: Int, title: Int, message: Int, isOneWhole: Boolean = false) = DialogRoom.scrolls(room, title, message, least = 40, isOneWhole)

    @Test fun aWarningIsNeverHiddenInAPartOfItsOwn() = assertEquals(listOf(false, true), listOf(scrolls(100, 40, 60, isOneWhole = true), scrolls(99, 40, 60, isOneWhole = true)))

    @Test fun otherWordsScrollAloneUntilTooLittleOfThemIsSeen() {
        assertEquals(listOf(false, false, true), listOf(80, 50, 49).map { scrolls(it, if (it == 80) 900 else 10, 900) })
        assertEquals("nothing is left", true, scrolls(-20, 40, 60))
        assertEquals("they fit", false, scrolls(30, 10, 20))
    }

    @Test fun noRoomIsNotLessThanNothing() = assertEquals(0 to 0, shares(-10, 40, 60))

    private fun answers(most: Int, words: Int, answers: Int) = DialogRoom.answers(most, words, answers, spare = 12)

    /** From the iPhone's pictures: a sign-in over the keyboard, on its side and at the largest text. */
    @Test fun inALowWindowTheAnswersStayAsOnTheIPhone() {
        assertEquals("two beside each other", 68, answers(most = 170, words = 224, answers = 80))
        assertEquals("two large ones have half", 85, answers(most = 170, words = 690, answers = 291))
        assertEquals("upright too", 208, answers(most = 416, words = 690, answers = 291))
    }

    @Test fun whereThereIsRoomTheAnswersHaveAllOfTheirs() {
        assertEquals("everything fits", 80, answers(most = 400, words = 224, answers = 80))
        assertEquals("the words need less than half", 130, answers(most = 170, words = 40, answers = 291))
    }

    @Test fun overAKeyboardTheAnswersAreWholeAndWhoAsksHasALine() {
        fun answers(most: Int, answers: Int) = DialogRoom.answers(most, words = 690, answers, spare = 12, least = 48)
        assertEquals("more than half", 124, answers(most = 200, answers = 136))
        assertEquals("the line stays", 112, answers(most = 160, answers = 136))
        assertEquals("with less than a line both have half", 20, answers(most = 40, answers = 136))
    }

    @Test fun aCardThatIsTooLowBeginsAtItsWarning() {
        assertEquals("all of it is seen", 0, DialogRoom.start(warning = 48, all = 200, room = 200))
        assertEquals("it rolls no further than it can", 20, DialogRoom.start(warning = 48, all = 220, room = 200))
        assertEquals(48, DialogRoom.start(warning = 48, all = 220, room = 80))
    }
}
