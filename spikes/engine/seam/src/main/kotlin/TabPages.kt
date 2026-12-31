package com.plainbrowser.spike.engine

import com.plainbrowser.core.browsercore.PageOrigin

/**
 * Which page a tab's loads belong to, and which addresses of the navigation on its way were asked of the pages' rules. For WebView, which tells
 * the two apart in no call. Any thread.
 */
class TabPages {
    private var onScreen = PageOrigin.unknown
    private var onItsWay: PageOrigin? = null
    private val asked = HashSet<String>()
    private var number = 0

    /** A navigation begins with [address], which is asked now. The one before it is over. Its number is for [isCurrent]. */
    @Synchronized fun began(address: String): Int {
        ended()
        onItsWay = PageOrigin.of(address)
        asked += address
        return number
    }

    /** A redirect goes to [address], which is asked now. */
    @Synchronized fun hop(address: String) {
        onItsWay = PageOrigin.of(address)
        asked += address
    }

    /** The request for a page goes out, and [address] is asked now. One that nobody told of begins here: a posted form. */
    @Synchronized fun requested(address: String) {
        if (address !in asked) began(address)
    }

    /** The page at [address] is there. True: no callback showed this address, so it has to be asked now. */
    @Synchronized fun committed(address: String): Boolean {
        val isNew = address !in asked
        ended()
        onScreen = PageOrigin.of(address)
        return isNew
    }

    /** Blocked, failed, stopped, or another took its place. */
    @Synchronized fun ended() {
        number++
        onItsWay = null
        asked.clear()
    }

    @Synchronized fun isCurrent(navigation: Int) = navigation == number

    /**
     * The page on screen, unless the load itself says that it comes from the one on its way: WebView tells of a commit a moment after the page
     * has begun to load things. One that says nothing in that moment is judged by the choices of the page before.
     */
    @Synchronized fun sourceOf(headers: Map<String, String>): PageOrigin {
        val next = onItsWay ?: return onScreen
        val names = headers.filterKeys { it.equals("Referer", ignoreCase = true) || it.equals("Origin", ignoreCase = true) }.values
        return if (next.host != null && names.any { PageOrigin.of(it).address == next.address }) next else onScreen
    }
}
