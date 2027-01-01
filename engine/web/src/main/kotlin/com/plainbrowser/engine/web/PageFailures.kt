package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.LoadFailure

/**
 * A main frame that did not load.
 *
 * @property isOverPage the page before, if there was one, is still in the view: no entry was made. Else the engine's own error page is there, or what came of a page that
 * broke off
 * @property number counts the failures of the view: tried again, the same one may come out
 */
data class PageFailure(val address: String, val reason: LoadFailure, val isOverPage: Boolean, val number: Int)

/** Tells which navigation [N] of a view has failed (docs/plan/02, WE-021 and WE-023). Main thread. */
class PageFailures<N : Any> {
    var shown: PageFailure? = null
        private set

    /** The page that is there failed or was stopped. So it stays until another one comes, also while the failure of a later load is [shown] over it. */
    var isOfPage = false
        private set

    private var open: N? = null
    private var number = 0

    /** Where the page is that is there and does not have everything yet. */
    private var unread: String? = null

    /**
     * What is said of a stop stands, and no start of a load takes it away: the engine may tell of the stopped one only now, and nobody can tell it from one that the page
     * sends out by itself. Who leads somewhere takes it away at once ([leave]); else it goes once a page is there, or a load has failed.
     */
    val isQuiet get() = shown?.reason == LoadFailure.BlockedByPlain

    /** Those with a bad certificate while [open] was on its way. */
    private val certificates = HashSet<String>()
    private val errors = HashMap<String, LoadFailure>()

    fun started(navigation: N) {
        command()
        open = navigation
        // The page before is seen again while the next one comes, as on the iPhone. The engine's error page never is.
        if (!isQuiet) { val _ = leave() }
    }

    /** A certificate at [address] is bad. WebView does not say who asked: the page on its way, or a picture of the page that is there. */
    fun certificate(address: String) { if (open != null) certificates += address }

    /**
     * The engine's reason for the main frame at [address]: before the end of the navigation, or after it, for a page that breaks off half way.
     *
     * @return the page that is there has failed now
     */
    fun error(address: String, reason: LoadFailure): Boolean {
        if (open != null) errors[address] = reason
        if (open != null || unread != address) return false
        unread = null
        shown = failure(address, reason, isOverPage = false)
        isOfPage = true
        return true
    }

    /** The [PageRules] stopped the page at [address]. @param isThere it has an entry, and lies under a cover */
    fun refused(address: String, isThere: Boolean) {
        // Its own end may still be told, and is no news.
        command()
        unread = null
        shown = failure(address, LoadFailure.BlockedByPlain, isOverPage = !isThere)
        if (isThere) isOfPage = true
    }

    /** The page has everything on it. */
    fun read() { unread = null }

    /** Something else is wanted: what is on its way does not fail any more, it was stopped. */
    fun command() {
        open = null
        certificates.clear()
        errors.clear()
    }

    /**
     * @param status 0 if nobody has answered
     * @return it has failed, and the page before is still there
     */
    @IgnorableReturnValue
    fun ended(navigation: N, address: String, status: Int, didCommit: Boolean, isErrorPage: Boolean): Boolean {
        val isOpen = navigation === open
        val before = number
        when {
            didCommit -> {
                // The engine gives no reason when a server says "404" or "500" and sends no page.
                val reason = errors[address] ?: if (!isErrorPage) null else if (status >= 400) LoadFailure.BadResponse else LoadFailure.Other
                shown = reason?.let { failure(address, it, isOverPage = false) }
                isOfPage = reason != null
                unread = address.takeIf { reason == null }
            }
            // A refused certificate ends as a stop does. A 204 and a file have an answer, and a redirect to a bad certificate has the one of the redirect.
            // Over what is said of a stop only its own counts: the page that is there may still load a picture.
            isOpen && (if (isQuiet) address in certificates else certificates.isNotEmpty()) && (status == 0 || status in 300..399) ->
                shown = failure(address, if (address in certificates) LoadFailure.NotPrivate else LoadFailure.Other, isOverPage = true)
        }
        if (isOpen) command()
        return !didCommit && number != before
    }

    private fun failure(address: String, reason: LoadFailure, isOverPage: Boolean) = PageFailure(address, reason, isOverPage, ++number)

    /** Under it is the engine's error page, which never shows: nobody can leave it for that one. */
    fun standsForEntry() {
        shown = shown?.copy(isOverPage = false) ?: return
        isOfPage = true
    }

    /** @return the page before shows again. Else there is an entry to go back from, or nothing */
    fun leave(): Boolean {
        if (shown?.isOverPage != true) return false
        shown = null
        return true
    }
}
