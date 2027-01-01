package com.plainbrowser.core.browsercore

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * How a page's host maps to an entry of a person's site choices for Content Blocking, Open Anyway and Cookie Banner Blocking: `SiteKey` of the
 * iPhone (ContentBlocking/SiteAllowList.swift). An entry is a host without a leading `www.`. It covers that host and its subdomains.
 * Zoom, Desktop Site and the like have another key (docs/plan/02, section 4).
 */
object SiteKey {
    /** The entry for [host], or null when there is none (about:blank). */
    fun site(host: String?): String? = host?.lowercase()?.removeSuffix(".")?.removePrefix("www.")?.takeIf { it.isNotEmpty() }

    /** Whether [host] belongs to one of [sites]: it is an entry or a subdomain of one. */
    fun isIn(host: String?, sites: Set<String>): Boolean = sites.isNotEmpty() && isIn(host) { it in sites }

    internal inline fun isIn(host: String?, isEntry: (String) -> Boolean): Boolean {
        var candidate = site(host) ?: return false
        while (!isEntry(candidate)) {
            val dot = candidate.indexOf('.')
            if (dot < 0) return false
            candidate = candidate.substring(dot + 1)
        }
        return true
    }

    /** Every entry that covers [site], itself first: `m.example.com`, `example.com`, `com`. */
    fun covering(site: String): List<String> = generateSequence(site) { it.substringAfter('.', "").ifEmpty { null } }.toList()
}

/**
 * The sites for which one switch of the blocker is turned, for all tabs. An entry covers its subdomains, so taking a site out takes out every entry
 * that covers it. A private session sees the stored entries, also when they change later, and what is chosen in it goes over them and is written
 * nowhere. Any thread.
 */
class SiteOverlay(private val stored: () -> Set<String>, private val store: (site: String, isIn: Boolean) -> Unit) {
    private val privately = MutableStateFlow(emptyMap<String, Boolean>())
    private var chosen
        get() = privately.value
        set(value) { privately.value = value }

    /** What is chosen in the private session, for whoever shows a choice. The stored ones tell of themselves. */
    val private: StateFlow<Map<String, Boolean>> = privately.asStateFlow()

    /** Both sets are read once: one that changes meanwhile must not answer for a parent when the other has answered for the child. */
    fun contains(host: String?, isPrivate: Boolean): Boolean {
        val isEntry = entries(isPrivate)
        return SiteKey.isIn(host) { isEntry(it) }
    }

    fun hasAny(isPrivate: Boolean) = stored().isNotEmpty() || isPrivate && chosen.isNotEmpty()

    internal fun isEntry(site: String, isPrivate: Boolean): Boolean = entries(isPrivate)(site)

    private fun entries(isPrivate: Boolean): (String) -> Boolean {
        val own = if (isPrivate) chosen else emptyMap()
        val all = stored()
        return { own[it] ?: (it in all) }
    }

    /** Nothing for a page without a host. */
    fun set(host: String?, isIn: Boolean, isPrivate: Boolean) {
        val site = SiteKey.site(host) ?: return
        val entries = if (isIn) listOf(site) else SiteKey.covering(site)
        if (isPrivate) synchronized(this) { chosen += entries.associateWith { isIn } } else entries.forEach { store(it, isIn) }
    }

    /** At the end of the private session, and with Clear History and Data. */
    fun forgetPrivate() = synchronized(this) { chosen = emptyMap() }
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
