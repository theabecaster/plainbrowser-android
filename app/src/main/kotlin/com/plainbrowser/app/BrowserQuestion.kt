package com.plainbrowser.app

import kotlin.time.TimeSource

/**
 * Whether Android really asked the person of one window to make Plain the default browser. Once they have ticked "Don't ask again" it answers no by itself, and
 * shows and says nothing of it ([QuestionWatch]).
 *
 * @param openList Android's list of default apps: nobody was asked, and only that is left. False: this phone has none
 */
internal class BrowserQuestion(private val clock: TimeSource, private val openList: () -> Boolean) {
    /** What comes before the person. */
    enum class Way { Question, List, Nowhere }

    private var watch: QuestionWatch? = null

    /** One is on its way, or before the person. */
    val isOpen get() = watch != null

    /** [launch] throws on a phone without this question, or one that keeps it from Plain. */
    fun ask(hasFocus: Boolean, launch: () -> Unit): Way {
        if (isOpen) return Way.Question
        watch = QuestionWatch(clock, hasFocus)
        try { launch() } catch (_: RuntimeException) {
            watch = null
            return if (openList()) Way.List else Way.Nowhere
        }
        return Way.Question
    }

    fun losesFocus() { watch?.losesFocus() }

    /** @return what came before the person, or comes now. Null: nobody was asked */
    fun answered(isYes: Boolean): Way? {
        val question = watch ?: return null
        watch = null
        return if (isYes || question.wasShown()) Way.Question else if (openList()) Way.List else Way.Nowhere
    }
}
