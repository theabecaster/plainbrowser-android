package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.PageOrigin
import com.plainbrowser.core.browsercore.PageStorage
import com.plainbrowser.core.browsercore.ScrollPlace

/**
 * What a page has beside its address, and gets back in another view of its tab.
 *
 * @property at [EngineTab.clears] when the page told [storage]
 */
class PageKept(val address: String, val scroll: ScrollPlace?, val storage: PageStorage?, val at: Long? = null) {
    override fun toString() = "PageKept"

    /** The one site that may have it, as `scheme://host:port`. Null for a page without a site. */
    val origin get() = originOf(address)

    /** For `kept.js`. */
    fun script() = mapOf("address" to address, "scroll" to scroll?.let { listOf(it.x, it.y) }, "storage" to storage?.takeIf { originOf(it.address) == origin }?.values)

    companion object {
        fun originOf(address: String): String? = PageOrigin.of(address).address.removeSuffix("/").ifEmpty { null }
    }
}

/**
 * What `place.js` says: `[x, y, height]`, with the `sessionStorage` as a fourth or without a word of it.
 *
 * @property storage still JSON, as the page's process wrote it. Up to 1 MB: nobody reads it here
 */
class PagePlace(val scroll: ScrollPlace, val storage: String?) {
    override fun toString() = "PagePlace"

    companion object {
        /** Null for anything else. */
        fun of(json: String): PagePlace? {
            if (!json.startsWith('[') || !json.endsWith(']')) return null
            val parts = json.substring(1, json.length - 1).split(',', limit = 4)
            if (parts.size < 3) return null
            val (x, y, height) = parts.take(3).map { part -> part.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return null }
            return PagePlace(ScrollPlace(x, y, height), parts.getOrNull(3))
        }
    }
}
