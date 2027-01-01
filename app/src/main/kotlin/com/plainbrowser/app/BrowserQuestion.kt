package com.plainbrowser.app

import kotlin.time.TimeSource

/**
 * Whether Android really asked the person of one window to make Plain the default browser. Once they have ticked "Don't ask again" it answers no by itself, and
 * shows and says nothing of it ([QuestionWatch]).
 *
 * @param openList Android's list of default apps: nobody was asked, and only that is left
 */
internal class BrowserQuestion(private val clock: TimeSource, private val openList: () -> Unit) {
    private var watch: QuestionWatch? = null

    /** One is on its way, or before the person. */
    val isOpen get() = watch != null

    /** [launch] throws on a phone without this question, or one that keeps it from Plain. */
    fun ask(hasFocus: Boolean, launch: () -> Unit) {
        if (isOpen) return
        watch = QuestionWatch(clock, hasFocus)
        try { launch() } catch (_: RuntimeException) {
            watch = null
            openList()
        }
    }

    fun losesFocus() { watch?.losesFocus() }

    fun answered(isYes: Boolean) {
        val question = watch ?: return
        watch = null
        if (!isYes && !question.wasShown()) openList()
    }
}
