package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.pagesBackstopWait

/**
 * Asks the [PageRules] of a view's pages (docs/plan/02, 2.4): before a load of the app, at a link and at a redirect, at the first request of any other, and once more when
 * a page is there that came by a way nobody showed, as a form that was sent on. Main thread, but for [request] and [lineage].
 *
 * @param beside runs something away from the main thread, one after the other
 * @param main brings something back to it
 */
class PageDecisions(private val rules: PageRules, private val later: Later, private val beside: (() -> Unit) -> Unit, private val main: (() -> Unit) -> Unit, private val page: Page) {
    interface Page {
        /** Something plain over the page, or no longer. */
        fun cover(isOn: Boolean)
        fun stopLoading()

        /** The request of the page on its way is refused: what the page before holds goes to nobody. */
        fun sendsNothing()

        /** The page that is there may be seen: the rules let it stay or take too long, or the person wants no more of it. */
        fun allowed() {}

        /** Each page that comes: the rules let it stay, or refuse it. Null: they are asked, and it is told again. */
        fun judged(stays: Boolean?) {}

        /** Another navigation is on its way or asked for: what is said of the page that is there may not touch that one. */
        val isLeaving: Boolean

        /** A load from before is on its way, told of or not. */
        val mayStillCome: Boolean get() = false

        /** @param isThere its page has come, and stands behind the cover. Else the page before is still there, if there was one. */
        fun refused(address: String, isThere: Boolean)
    }

    val lineage = PageLineage()

    /** Counts pages, for an answer that comes after one. */
    private var number = 0

    /** Counts what the app and the person ask for. */
    private var command = 0
    private var wait: Later.Cancel? = null

    /** The page that is there was refused: its cover stays until another one comes. */
    var isRefused = false
        private set

    /** The rules have not answered yet for the page that is there. */
    var isAsking = false
        private set

    /** The page that is there was refused while another was on its way. It is told only if that one comes to nothing. */
    private var untold: String? = null

    fun load(address: String, go: () -> Unit) {
        command()
        if (!rules.hasAny) return begin(address, go)
        val mine = command
        beside {
            val stops = asks(address) == true
            main {
                if (command != mine) return@main
                if (!stops) return@main begin(address, go)
                // Its page would take the place of what is said of the stop. One that is there goes on loading.
                if (page.mayStillCome) page.stopLoading()
                page.refused(address, isThere = false)
            }
        }
    }

    /** A [load] that still waits for its answer is off, for something else has begun. */
    fun takesBack() { command++ }

    private fun begin(address: String, go: () -> Unit) {
        lineage.began(address)
        go()
    }

    /** As [PageLineage.moves]. */
    fun moves(address: String) = lineage.moves(address)

    /** A link or a redirect. True: it does not go there. */
    fun link(address: String, isRedirect: Boolean): Boolean {
        val stops = if (rules.hasAny) asks(address) else false
        // Without an answer the request that follows asks again, where it can wait.
        if (isRedirect) lineage.hop(address, isAsked = stops != null) else lineage.began(address, isAsked = stops != null)
        if (stops != true) return false
        lineage.ended()
        page.refused(address, isThere = false)
        return true
    }

    /** The first request for a page, on a thread of the engine. True: it gets an empty answer. */
    fun request(address: String, isForm: Boolean = false): Boolean {
        val navigation = lineage.requested(address, isForm) ?: return lineage.isRefused(address)
        if (!rules.hasAny || asks(address) != true) return false
        if (lineage.refused(address, navigation)) main { page.sendsNothing() }
        return true
    }

    /** @param isHistory one of the list. If it asked for nothing it was kept whole, and was asked about when it first came: it is asked again, since the rules may be others by now, but shows at once. @param hasFailed it is an error page */
    fun committed(address: String, isHistory: Boolean = false, hasFailed: Boolean = false) {
        val arrival = lineage.committed(address, isPage = !hasFailed)
        forget()
        isRefused = arrival == PageLineage.Arrival.Refused
        page.cover(isRefused)
        val isAsked = !isRefused && arrival != PageLineage.Arrival.Known && rules.hasAny
        page.judged(if (isAsked) null else !isRefused)
        if (isRefused) return refuse(address)
        if (!isAsked) return
        val asked = number
        isAsking = true
        if (!isHistory) {
            page.cover(true)
            wait = later.after(FixedChoices.pagesBackstopWait, ::uncover)
        }
        beside {
            val stops = asks(address) == true
            main {
                if (number != asked) return@main
                forget()
                isRefused = stops
                page.judged(!stops)
                if (!stops) return@main uncover()
                page.cover(true)
                refuse(address)
            }
        }
    }

    /** Not for a page that comes: its commit tells of it. */
    private fun uncover() {
        page.cover(false)
        page.allowed()
    }

    /** The page that is there, behind its cover. */
    private fun refuse(address: String) {
        untold = address
        if (page.isLeaving) return
        untold = null
        page.stopLoading()
        page.refused(address, isThere = true)
    }

    /** The page is there no more, and what stands in its place is none that the rules are asked about: a late word of theirs is for nobody. */
    fun pageHasGone() {
        forget()
        isRefused = false
    }

    /** A navigation came to nothing, or to a place in the page. If another one is on its way or waits for its answer, what is known belongs to that one. */
    fun ended() {
        if (page.isLeaving) return
        lineage.ended()
        untold?.let(::refuse)
    }

    /** The person wants something else: a load that waits for its answer is off. The page that is there may still wait for its own. */
    fun command() {
        command++
        lineage.ended()
    }

    /** The person wants no more of it. */
    fun stop() {
        command()
        val address = untold
        if (isAsking) page.judged(true)
        forget()
        if (!isRefused) uncover()
        if (address != null) page.refused(address, isThere = true)
    }

    fun close() {
        command()
        lineage.close()
        forget()
    }

    private fun forget() {
        number++
        isAsking = false
        untold = null
        wait?.cancel()
        wait = null
    }

    /** Rules that fail stop nothing, as on the iPhone when a list is missing. */
    private fun asks(address: String) = try { rules.stops(address) } catch (_: Exception) { false }
}
