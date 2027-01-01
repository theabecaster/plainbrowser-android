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
            // The fourth may be long, and is copied once.
            val end = json.lastIndex
            val first = json.indexOf(',')
            val second = json.indexOf(',', first + 1)
            if (first < 0 || second < 0) return null
            val third = json.indexOf(',', second + 1)
            fun number(from: Int, to: Int) = json.substring(from, to).toDoubleOrNull()?.takeIf { it.isFinite() }
            val place = ScrollPlace(number(1, first) ?: return null, number(first + 1, second) ?: return null, number(second + 1, if (third < 0) end else third) ?: return null)
            return PagePlace(place, if (third < 0) null else json.substring(third + 1, end))
        }
    }
}
