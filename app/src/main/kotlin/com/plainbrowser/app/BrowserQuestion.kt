package com.plainbrowser.app

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.browserQuestionShortest
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Whether Android really asked the person of one window to make Plain the default browser. Once they have ticked "Don't ask again" it answers no by itself, and
 * shows and says nothing of it. A question that was shown takes the window's focus; a silenced one never does.
 *
 * @param openList Android's list of default apps: nobody was asked, and only that is left
 */
internal class BrowserQuestion(private val clock: TimeSource, private val openList: () -> Unit) {
    private var asked: TimeMark? = null
    private var hadFocus = false
    private var hasLostFocus = false

    /** One is on its way, or before the person. */
    val isOpen get() = asked != null

    /** [launch] throws on a phone without this question, or one that keeps it from Plain. */
    fun ask(hasFocus: Boolean, launch: () -> Unit) {
        if (isOpen) return
        asked = clock.markNow()
        hadFocus = hasFocus
        hasLostFocus = false
        try { launch() } catch (_: RuntimeException) {
            asked = null
            openList()
        }
    }

    fun losesFocus() { hasLostFocus = true }

    fun answered(isYes: Boolean) {
        val since = asked ?: return
        asked = null
        if (!isYes && !hasLostFocus && (hadFocus || since.elapsedNow() < FixedChoices.browserQuestionShortest)) openList()
    }
}
