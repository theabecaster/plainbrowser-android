package com.plainbrowser.app

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.androidQuestionShortest
import kotlin.time.TimeSource

/**
 * Whether a question of Android's came before the person of one window, or Android answered by itself and said nothing of it. A question takes the window's focus. On some
 * phones a silent answer takes it too, for a moment, so the time counts as well.
 */
internal class QuestionWatch(clock: TimeSource, private val hadFocus: Boolean) {
    private val asked = clock.markNow()
    private var hasLostFocus = false

    fun losesFocus() { hasLostFocus = true }

    /** As the answer comes. A window that had no focus to lose goes by the time alone. */
    fun wasShown() = (hasLostFocus || !hadFocus) && asked.elapsedNow() >= FixedChoices.androidQuestionShortest
}
