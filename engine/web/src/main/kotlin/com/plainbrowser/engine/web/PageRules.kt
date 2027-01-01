package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.BlockedLoad
import com.plainbrowser.core.browsercore.BlockedTracker
import com.plainbrowser.core.browsercore.PageOrigin

/** What stops pages and their loads: the content blocker (docs/plan/02, 2.4). Any thread. */
interface PageRules {
    /** While it is false nothing is asked, and no load waits for a thread. */
    val hasAny: Boolean

    /** The page at [address] does not open. Null: nobody can say it yet. Only the main thread hears that; every other one waits for the answer. */
    fun stops(address: String): Boolean?

    /**
     * The same for any other load.
     *
     * @param source where the page is that wants it. Null: a worker, and only [headers] may say where that is
     * @param counts hears of one that is stopped and that the Privacy Report may count
     */
    fun stopsLoad(address: String, method: String, headers: Map<String, String>, source: PageOrigin?, counts: (BlockedLoad) -> Unit = {}): Boolean = false

    /** Whether the person chose something for the site of [page] that lets more through. */
    fun hasException(page: PageOrigin): Boolean = false

    /** The trackers among [loads] that were stopped on [page]. Not on the main thread. */
    fun trackers(loads: List<BlockedLoad>, page: PageOrigin): List<BlockedTracker?> = loads.map { null }

    /** What the document at [address] hides, for the page at [source]. Waits, so never on the main thread. Null: nothing. */
    fun hides(address: String, source: PageOrigin): PageHiding? = null

    object None : PageRules {
        override val hasAny get() = false
        override fun stops(address: String) = false
    }
}

/** What one document hides. Never on the main thread. */
interface PageHiding {
    val selectors: List<String>

    /** Whether [named] may have more. */
    val asksForNames: Boolean

    /** More selectors, for classes and ids that are on the page. */
    fun named(classes: List<String>, ids: List<String>): List<String>
}
