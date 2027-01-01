package com.plainbrowser.app

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.androidQuestionShortest
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuestionWatchTests {
    private val clock = TestTimeSource()

    @Test fun aQuestionTakesTheFocus() {
        val watch = QuestionWatch(clock, hadFocus = true)
        clock += 1.hours
        assertFalse("however long it took", watch.wasShown())
        watch.losesFocus()
        assertTrue(watch.wasShown())
    }

    /** As on Android 15: its window for the question comes, and ends before it has drawn. */
    @Test fun aSilentAnswerMayTakeTheFocusForAMoment() {
        val watch = QuestionWatch(clock, hadFocus = true)
        watch.losesFocus()
        clock += 73.milliseconds
        assertFalse(watch.wasShown())
    }

    @Test fun withoutTheFocusTheTimeTells() {
        val watch = QuestionWatch(clock, hadFocus = false)
        clock += FixedChoices.androidQuestionShortest - 1.milliseconds
        assertFalse(watch.wasShown())
        clock += 1.milliseconds
        assertTrue(watch.wasShown())
    }
}
