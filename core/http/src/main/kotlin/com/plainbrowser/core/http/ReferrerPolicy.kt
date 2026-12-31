package com.plainbrowser.core.http

import okhttp3.HttpUrl

/** What a page lets another address know about itself (W3C, Referrer Policy). The first is what a page without a policy of its own has. */
enum class ReferrerPolicy {
    STRICT_ORIGIN_WHEN_CROSS_ORIGIN, NO_REFERRER, NO_REFERRER_WHEN_DOWNGRADE, SAME_ORIGIN, ORIGIN, STRICT_ORIGIN, ORIGIN_WHEN_CROSS_ORIGIN, UNSAFE_URL;

    /** The `Referer` for a request to [to] from [page], or null for none. */
    internal fun referrer(page: HttpUrl, to: HttpUrl): String? {
        val origin = page.newBuilder().username("").password("").encodedPath("/").query(null).fragment(null).build().toString()
        // As every engine does: an address longer than this is the origin alone.
        val whole = page.newBuilder().username("").password("").fragment(null).build().toString().takeIf { it.length <= LONGEST } ?: origin
        val same = page.scheme == to.scheme && page.host == to.host && page.port == to.port
        val lessSecure = page.isHttps && !to.isHttps
        return when (this) {
            NO_REFERRER -> null
            NO_REFERRER_WHEN_DOWNGRADE -> if (lessSecure) null else whole
            SAME_ORIGIN -> if (same) whole else null
            ORIGIN -> origin
            STRICT_ORIGIN -> if (lessSecure) null else origin
            ORIGIN_WHEN_CROSS_ORIGIN -> if (same) whole else origin
            STRICT_ORIGIN_WHEN_CROSS_ORIGIN -> if (same) whole else if (lessSecure) null else origin
            UNSAFE_URL -> whole
        }
    }

    companion object {
        private const val LONGEST = 4096
        private val words = entries.associateBy { it.name.lowercase().replace('_', '-') }

        /** The policy that a page names, the last word of several that is known; null when there is none. */
        fun of(text: String): ReferrerPolicy? = text.split(',').mapNotNull { words[it.trim().lowercase()] }.lastOrNull()
    }
}
