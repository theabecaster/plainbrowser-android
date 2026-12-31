package com.plainbrowser.ui.designsystem.compose

import com.plainbrowser.core.browsercore.FixedChoices

/** How a row with a time has its three texts (`TimedRowLabel` in FeatureUI/Style.swift). */
internal enum class TimedRowShape {
    /** The time at the end, beside title and detail. */
    OneLine,
    /** A narrow list: the title has its whole line, and the time goes on the detail's. */
    TimeBesideDetail,
    /** The largest text: a line for each. */
    Stacked;

    companion object {
        /** @param width of the list, in dp */
        fun of(width: Float, isLargest: Boolean) = if (isLargest) Stacked else if (width < FixedChoices.timedRowOneLineWidth) TimeBesideDetail else OneLine
    }
}

/**
 * Whether a value may break inside its words, with a hyphen, at the largest text. Android breaks a whole text or none of it, where the iPhone goes word
 * by word: so only a text of words alone, one of them long. An address, a name or a number is never broken.
 */
internal object Hyphenation {
    /** Shorter words fit a line at every size. */
    private const val SHORTEST = 10

    fun mayBreak(text: String) = text.split(' ').run { all { it.all(Char::isLetter) } && any { it.length >= SHORTEST } }
}
