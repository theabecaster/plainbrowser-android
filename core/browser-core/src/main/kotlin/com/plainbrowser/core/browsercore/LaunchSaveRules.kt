package com.plainbrowser.core.browsercore

/**
 * What a window remembers for the next launch when the app leaves: a picture is taken only of a page that has painted. Otherwise the last
 * good picture and its hint stay when they are of the same tab and address (only the time away moves on); for another tab or address
 * nothing pictures the page yet, so the hint stays without a picture and the next launch shows the paper, never a white page or the wrong
 * one. A page that is white and painted is a fine picture: the paint decides, not the colour.
 */
object LaunchSaveRules {
    enum class Choice {
        /** Picture the page and remember it. */
        Snapshot,
        /** Keep the remembered picture and hint; only the time away moves on. */
        Keep,
        /** Remember this tab and address with no picture: the paper at the next launch. */
        HintOnly,
        /** Remember nothing: the next launch opens to search (a private page, a split, the reader, no page). */
        Clear,
    }

    /**
     * @param shows the window shows one remembered page (not private, not a split or the reader, a tab with a page)
     * @param painted that page's current document has painted
     * @param holdUp a remembered picture still stands over it (eased or not)
     * @param sameAsRemembered the remembered hint is of this tab and address
     */
    fun choose(shows: Boolean, painted: Boolean, holdUp: Boolean, sameAsRemembered: Boolean): Choice = when {
        !shows -> Choice.Clear
        // The picture over the page is the remembered one (never the pale version): it stays.
        painted && !holdUp -> Choice.Snapshot
        sameAsRemembered -> Choice.Keep
        else -> Choice.HintOnly
    }
}
