package com.plainbrowser.engine.web

/**
 * Which pages of a view are visits (docs/plan/02, WE-011; iOS: `WebViewPool.Slot.reportVisit`): each entry of its list once, when its load ends, also when it was stopped
 * or broke off half way. Not a page that only moved to a place in itself, rewrote its entry, or was loaded again. Main thread.
 */
class PageVisits(private val visited: (address: String, title: String) -> Unit, private val named: (address: String, title: String) -> Unit) {
    /** The entry that is there, by its mark in [PageHistory], and the one that was told last. */
    private var here: Any? = null
    private var last: Any? = null
    private var address = ""
    private var title = ""
    private var isOwed = false
    private var hasFailed = false
    private var isReturn = false

    /** @param isReturn the page of a tab from before is brought back: history has it */
    fun asked(isReturn: Boolean) { this.isReturn = isReturn }

    /**
     * A navigation came to an entry.
     *
     * @param isAnother not the one that was there
     * @param isInside it stayed in the page that is there
     * @param isLoading that page is not all there yet
     * @param hasFailed the engine's own error page came
     */
    fun came(entry: Any?, address: String, isAnother: Boolean, isInside: Boolean = false, isLoading: Boolean = false, hasFailed: Boolean = false) {
        val before = this.address
        here = entry
        this.address = address
        if (!isInside) this.hasFailed = hasFailed
        if (isAnother) isOwed = entry !== last
        val isQuiet = when {
            isInside -> !isLoading && address.substringBefore('#') == before.substringBefore('#')
            else -> isReturn && !hasFailed
        }
        if (isQuiet) {
            isOwed = false
            if (!isInside) isReturn = false
        }
        if (!isOwed) last = entry
    }

    /**
     * What is there now.
     *
     * @param isLeaving another page is on its way
     */
    fun look(title: String, isLoading: Boolean, isLeaving: Boolean) {
        if (here == null || hasFailed) return
        if (isOwed) {
            if (isLoading) return
            isOwed = false
            last = here
            this.title = title
            return visited(address, title)
        }
        if (isLeaving || title.isEmpty() || title == this.title) return
        this.title = title
        named(address, title)
    }
}
