package com.plainbrowser.core.browsercore

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Which sites come as their desktop page, for all tabs (`SiteContentModeStore` and its private layer in the iPhone's engine). A private session sees the stored choices,
 * also when they change later; what is chosen in it goes over them and is written nowhere. A site is a host without its `www.` and covers no other. Any thread.
 *
 * @param stored each site's choice
 * @param store null forgets the site
 */
class SiteModes(private val stored: () -> Map<String, ContentMode>, private val store: (site: String, mode: ContentMode?) -> Unit) {
    /** Null: the site is as nobody had ever chosen, whatever is stored for it. */
    private val privately = MutableStateFlow(emptyMap<String, ContentMode?>())

    /** What is chosen in the private session, for whoever shows a choice. The stored ones tell of themselves. */
    val private: StateFlow<Map<String, ContentMode?>> = privately.asStateFlow()

    /** Null for an address without a site. */
    fun wantsDesktop(address: String, isPrivate: Boolean): Boolean? {
        val site = SiteKey.site(PageOrigin.of(address).host) ?: return null
        val own = if (isPrivate) privately.value else emptyMap()
        return (if (site in own) own[site] else stored()[site]) == ContentMode.Desktop
    }

    /** The phone's page is what comes by itself, so choosing it forgets the site. Nothing for a page without a host. */
    fun choose(isDesktop: Boolean, host: String?, isPrivate: Boolean) {
        val site = SiteKey.site(host) ?: return
        val mode = if (isDesktop) ContentMode.Desktop else null
        if (isPrivate) synchronized(this) { privately.value += site to mode } else store(site, mode)
    }

    /** At the end of the private session, and as Clear History and Data takes the stored ones. */
    fun forgetPrivate() = synchronized(this) { privately.value = emptyMap() }
}
