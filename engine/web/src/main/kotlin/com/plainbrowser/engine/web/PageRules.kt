package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.PageOrigin

/** What stops pages and their loads: the content blocker (docs/plan/02, 2.4). Any thread. */
interface PageRules {
    /** While it is false nothing is asked, and no load waits for a thread. */
    val hasAny: Boolean

    /** The page at [address] does not open. Null: nobody can say it yet. Only the main thread hears that; every other one waits for the answer. */
    fun stops(address: String): Boolean?

    /** The same for any other load. @param source where the page is that wants it. Null: a worker, and only [headers] may say where that is */
    fun stopsLoad(address: String, method: String, headers: Map<String, String>, source: PageOrigin?): Boolean = false

    object None : PageRules {
        override val hasAny get() = false
        override fun stops(address: String) = false
    }
}
