package com.plainbrowser.core.browsercore

/**
 * How a page's host maps to an entry of a person's site choices for Content Blocking, Open Anyway and Cookie Banner Blocking: `SiteKey` of the
 * iPhone (ContentBlocking/SiteAllowList.swift). An entry is a host without a leading `www.`. It covers that host and its subdomains.
 * Zoom, Desktop Site and the like have another key (docs/plan/02, section 4).
 */
object SiteKey {
    /** The entry for [host], or null when there is none (about:blank). */
    fun site(host: String?): String? = host?.lowercase()?.removeSuffix(".")?.removePrefix("www.")?.takeIf { it.isNotEmpty() }

    /** Whether [host] belongs to one of [sites]: it is an entry or a subdomain of one. */
    fun isIn(host: String?, sites: Set<String>): Boolean {
        if (sites.isEmpty()) return false
        var candidate = site(host) ?: return false
        while (candidate !in sites) {
            val dot = candidate.indexOf('.')
            if (dot < 0) return false
            candidate = candidate.substring(dot + 1)
        }
        return true
    }
}

/**
 * Where a page is: what the rules of the content blocker and the site choices may know of it. A page can write into its own address what it
 * likes and as much as it likes; none of that is in here. Made once for a page, not for each of its loads.
 */
class PageOrigin private constructor(
    /** "https://www.example.com:8080/": scheme, host in its ASCII form and port. Empty when nobody knows the page. */
    val address: String,
    /** The host alone, an IPv6 address without its brackets. Null when nobody knows the page. */
    val host: String?,
) {
    companion object {
        val unknown = PageOrigin("", null)

        /** [unknown] for an address without a site (about:blank, data:) and for one that is none. */
        fun of(address: String): PageOrigin {
            val page = WebAddress.of(address)?.takeIf { it.isWeb } ?: return unknown
            val host = page.encodedHost?.takeIf { it.isNotEmpty() } ?: return unknown
            return PageOrigin(page.origin(), host.removeSurrounding("[", "]"))
        }
    }
}
