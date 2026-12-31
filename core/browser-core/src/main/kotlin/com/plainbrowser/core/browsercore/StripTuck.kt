package com.plainbrowser.core.browsercore


/**
 * The tab row's progress toward tucked under the bar's row (0 out, 1 tucked), from the address field's own collapse progress, so the field, the band
 * and the tab row move as one (ShellUI/TopChrome.swift).
 *
 * Once the field has fully collapsed with the page's top out of view the tab row is *latched*: the page moving on its own (a coast, the page's own
 * scroll) never brings it out mid-page; it comes out as the page's top comes back into view ([TopChromeGeometry.stripReveal], 1:1 with the page). The
 * reader's ask releases the latch and the tab row comes back with the bar: a move up the page, a tap on the band, the pointer on it, a drag arriving,
 * another tab shown.
 */
class StripTuck {
    /** The tab row stays tucked until the page's top is in view or the reader asks for it. */
    var isLatched = false
        private set

    /**
     * After a release with the bar part way collapsed: the tab row's progress is the field's times this (at least 1, at most 1 in all), so it starts
     * from where it is and arrives out with the bar, without a jump. 1 once the field is out.
     */
    private var lead = 1.0

    /** The field's progress last fed: the latch closes as the field *arrives* at collapsed, so a release there is not undone by the next frame. */
    private var lastCollapse = 0.0

    /** The page's share last fed: a collapsed bar whose page leaves its top latches too. */
    private var lastReveal = 1.0

    /** The reader asked for the tab row ([release]): it stays out mid-page until reading resumes or the page's top is back. */
    private var isAsked = false

    /**
     * While latched: the tab row's progress from the page alone (the field may hold it further under). When the page left its top without the field
     * it starts from where the tab row was and goes on with the page from there.
     */
    private var page = 0.0

    /** The progress last returned. */
    private var lastStrip = 0.0

    /**
     * Latched with the page already all the way off its top and the field still springing back out (a drag reversed and let go mid-page): the tab
     * row's and the field's progress then. The tab row finishes going under as the field comes out. [settleField] 0: nothing to finish.
     */
    private var settleStrip = 0.0
    private var settleField = 0.0

    /**
     * While a release brings the tab row out with the field already out (its own spring): the part of it still under, as that spring has it on screen
     * now. The tab row is never further out than this, so whatever starts during the release takes over from where it is drawn. 0 once it is out.
     */
    var releaseCarry = 0.0

    /**
     * While the reader's finger brings the tab row out mid-page ([follow]): the progress the finger has reached. The tab row is never further under
     * than the field. Null otherwise.
     */
    val fingerStrip: Double? get() = if (hasFinger) fingerAt else null

    /** [fingerStrip] for every frame's own use, which makes no garbage; not a number where there is none. */
    private var hasFinger = false
    private var fingerAt = 0.0

    /**
     * Feeds the field's [collapse] (0 to 1) and how much of the tab row the page's scroll position allows ([reveal], 1 at the page's top); returns
     * the tab row's progress.
     *
     * @param pageAlone no finger is on the page and the field rests expanded or is on its way there, so from here the page moves without the field
     */
    fun update(collapse: Double, reveal: Double, pageAlone: Boolean = false): Double {
        val p = share(collapse)
        val r = share(reveal)
        if (p <= 0) lead = 1.0
        val arrived = p >= 1 && (!hasFinger || fingerAt >= 1) && (lastCollapse < 1 || lastReveal >= 1 || lastStrip < 1)
        if (r >= 1) {
            isLatched = false
            isAsked = false
            page = 0.0
            settleField = 0.0
            hasFinger = false
        } else if (arrived) {
            // The field arrived collapsed, or a tab row the finger held out arrived tucked with it.
            isLatched = true
            isAsked = false
            lead = 1.0
            page = 1 - r
            settleField = 0.0
            hasFinger = false
        } else {
            if (pageAlone && !isLatched && !isAsked) {
                // The finger is off a page that is not at its top, and the field is out or springing back out. Nobody asked for the tab row there, so
                // from where it is it follows the page: under as the page leaves, out with the page's top.
                isLatched = true
                page = lastStrip
                if (r <= 0) {
                    settleStrip = lastStrip
                    settleField = p
                }
            }
            if (isLatched) followPage(p, r)
        }
        // Under the finger the tab row is where the finger has brought it, and comes out with the page's top like a latched one as that comes into
        // view.
        val unlatched = if (hasFinger) swiftMax(p, swiftMin(fingerAt, 1 - r)) else swiftMin(1.0, p * lead)
        val strip = swiftMax(if (isLatched) swiftMax(p, share(page)) else unlatched, share(releaseCarry))
        lastCollapse = p
        lastReveal = r
        lastStrip = strip
        return strip
    }

    private fun followPage(p: Double, r: Double) {
        if (r <= 0) {
            // All the way off its top: under, at once or with the field's way out.
            page = if (settleField > 0) 1 - (1 - settleStrip) * swiftMin(1.0, p / settleField) else 1.0
            if (p <= 0) settleField = 0.0
        } else {
            settleField = 0.0
            if (r < lastReveal && lastReveal > 0) {
                page = 1 - (1 - page) * r / lastReveal
            } else if (r > lastReveal && lastReveal < 1) {
                page *= (1 - r) / (1 - lastReveal)
            }
        }
    }

    /** The reader asked for the tabs, with the field at [collapse] and the tab row at [current]: it follows the field again from where it is. */
    fun release(current: Double, collapse: Double) {
        val p = share(collapse)
        ask()
        hasFinger = false
        lead = if (p > 0) swiftMax(1.0, share(current) / p) else 1.0
    }

    /**
     * The reader's finger, moving up the page, has brought the tab row to [finger] (0 out, 1 tucked): the latch is released and the tab row is where
     * the finger puts it until [endFinger].
     */
    fun follow(finger: Double) {
        ask()
        lead = 1.0
        hasFinger = true
        fingerAt = share(finger)
    }

    private fun ask() {
        isLatched = false
        isAsked = true
        settleField = 0.0
    }

    /** The finger lifted: the tab row follows the field again from where it is ([release]). */
    fun endFinger() {
        hasFinger = false
    }

    /** Forgets everything (the tab row went away). */
    fun reset() {
        isLatched = false
        lead = 1.0
        lastCollapse = 0.0
        lastReveal = 1.0
        isAsked = false
        page = 0.0
        lastStrip = 0.0
        settleStrip = 0.0
        settleField = 0.0
        releaseCarry = 0.0
        hasFinger = false
    }
}
