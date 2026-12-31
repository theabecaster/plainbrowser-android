package com.plainbrowser.core.browsercore

import kotlin.time.Duration

/**
 * The pop-ups that one page load tried to open without a tap, and what Plain does with each. The engine of a tab keeps one per page load: a new
 * document starts a new one. The times are readings of the clock that counts since the phone started, its sleep too.
 *
 * On a site that the person allowed, a pop-up of the site itself opens, up to `popupsOpenedPerPage` for a page load. Any other is held back. The
 * first of a page load is told (the notice). After that the notice comes back only once the person has tapped the page again: they may be waiting
 * for something that was held back. It never comes back by itself.
 */
class PagePopups {
    sealed interface Outcome {
        /** Open it now as the opener's child tab: the site is allowed and under the cap. */
        data object Open : Outcome

        /** Held back: say so, with how many this page load held back so far. */
        data class Tell(val count: Int) : Outcome

        /** Held back without a word: the notice already went up for this page load. */
        data class Hold(val count: Int) : Outcome

        /** Past `popupsCountedPerPage`: dropped unread. */
        data object Drop : Outcome
    }

    /** Pop-ups held back this page load. */
    var held = 0
        private set

    /** Pop-ups that an allowed site opened by itself this page load. */
    var opened = 0
        private set

    /** Whether the notice went up for this page load. */
    var isTold = false
        private set

    /** The last tap on the page after the notice went up. */
    private var tapAfterTold: Duration? = null

    /**
     * A pop-up was refused because nobody tapped. [siteAllows]: the person allowed pop-ups for the site of this page, and this one came from the site
     * itself, not from a frame of another.
     */
    fun refused(siteAllows: Boolean, now: Duration): Outcome {
        if (siteAllows && opened < FixedChoices.popupsOpenedPerPage) {
            opened++
            return Outcome.Open
        }
        if (held >= FixedChoices.popupsCountedPerPage) return Outcome.Drop
        held++
        val isAfterTap = tapAfterTold?.let { now - it <= FixedChoices.popupRetellAfterTap } ?: false
        return if (!isTold || isAfterTap) Outcome.Tell(held) else Outcome.Hold(held)
    }

    /** The notice was on the screen. */
    fun didTell() {
        isTold = true
        tapAfterTold = null
    }

    /** A real tap on the page. */
    fun userTapped(now: Duration) {
        if (isTold) tapAfterTold = now
    }

    companion object {
        /** The notice's line. */
        fun notice(count: Int): Localized = if (count <= 1) Localized("Pop-up blocked") else Localized("%lld pop-ups blocked", count)

        /**
         * Whether Site Settings shows Pop-ups for the page: while the site is allowed, so that it can be taken back, or once the page held one back. A
         * site that never tried has no row, as a permission that it never asked for has none.
         */
        fun showsSiteSetting(isAllowed: Boolean, heldOnPage: Int): Boolean = isAllowed || heldOnPage > 0
    }
}
