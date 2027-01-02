package com.plainbrowser.engine.web

/** The sites for which a person switched one thing, as a tab has them. A site is a host in small letters without `www.` in front. */
interface SiteList {
    operator fun contains(site: String): Boolean
    fun set(site: String, isIn: Boolean)
}

/** Such a list for all tabs. A private tab begins with the [stored] one. What is chosen in it goes over that, holds for all private tabs, and is written nowhere. Main thread. */
class SiteLists(private val stored: SiteList) {
    private val chosen = HashMap<String, Boolean>()
    private val private = object : SiteList {
        override fun contains(site: String) = chosen[site] ?: (site in stored)
        override fun set(site: String, isIn: Boolean) { chosen[site] = isIn }
    }

    fun of(isPrivate: Boolean): SiteList = if (isPrivate) private else stored
    fun privateSessionEnded() = chosen.clear()

    /** Clear History and Data, for a private session that goes on. */
    fun forgetPrivate() = chosen.clear()
}
