package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.SitePermission

/**
 * What the page of a tab has been given, and for which site. A document has it until it ends, since the engine takes nothing back, and one that the engine keeps for Back takes
 * it along. Main thread.
 */
internal class PageGrants {
    class Document {
        internal val has = HashSet<Pair<String, SitePermission>>()

        /** Taken from it since, and it has that still. */
        internal val lost = HashSet<Pair<String, SitePermission>>()
        val hasToGo get() = lost.isNotEmpty()

        /** Names the wait for the page that is to take its place. */
        internal var wait: Any? = null

        internal fun keeps(one: Pair<String, SitePermission>) {
            lost -= one
            if (!hasToGo) wait = null
        }
    }

    /** The one that is there. */
    var here = Document()
        private set

    /** As the engine names the page that is there. Null: it has not yet. */
    private var page: Any? = null

    /** Those that were left with something, by that name. The engine may bring them back as they were. */
    private val left = HashMap<Any, Document>()

    fun loses(one: Pair<String, SitePermission>) { for (document in left.values + here) if (one in document.has) document.lost += one }

    /** What is allowed again need not go. */
    fun mayKeep(one: Pair<String, SitePermission>) { for (document in left.values + here) document.keeps(one) }

    operator fun contains(one: Pair<String, SitePermission>) = one in here.has
    fun add(permission: SitePermission, site: String) {
        here.has += site to permission
        here.keeps(site to permission)
    }

    /** Another document takes its place. */
    fun leaves() {
        page?.let { if (here.has.isNotEmpty()) left[it] = here }
        page = null
        here = Document()
    }

    fun comes(page: Any?) {
        this.page = page
        left.remove(page)?.let { here = it }
    }

    /** The engine does not keep it any more. */
    fun gone(page: Any) { left -= page }

    /** The view has gone, and every document with it. */
    fun end() {
        here = Document()
        page = null
        left.clear()
    }
}
