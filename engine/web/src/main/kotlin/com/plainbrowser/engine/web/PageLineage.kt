package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.PageOrigin

/**
 * Which page a view's loads belong to, and which addresses of the navigation on its way were asked of the [PageRules]. For an engine that tells the two apart in no
 * call. Any thread.
 */
class PageLineage {
    private var onScreen = PageOrigin.unknown
    private var onItsWay: PageOrigin? = null

    /** The engine told of the one on its way, and so it tells of its redirects. Of a form's it does not: the page that comes may be of any site. */
    private var isTold = true
    private val asked = HashSet<String>()

    /** Counts navigations, for the word of the engine's thread about one that is over by then. */
    private var number = 0

    /** What the first request of the one on its way was refused with. The empty answer becomes a page, and only then it is over. */
    private var refused: String? = null

    /** A navigation begins with [address]. The one before it is over. @param isAsked the rules have answered, or do now */
    @Synchronized fun began(address: String, isAsked: Boolean = true) {
        ended()
        isTold = true
        hop(address, isAsked)
    }

    /** A redirect goes to [address]. */
    @Synchronized fun hop(address: String, isAsked: Boolean = true) {
        onItsWay = PageOrigin.of(address)
        if (isAsked) asked += address
    }

    /** The request for a page goes out. A number: nobody told of it, as of a posted form, so this navigation begins here and [address] is to be asked now. */
    @Synchronized fun requested(address: String): Int? {
        if (address in asked) return null
        began(address)
        isTold = false
        return number
    }

    /** The answer about [requested]. It may have taken a while, and then it says nothing of the navigation that came since: false. */
    @Synchronized fun refused(address: String, navigation: Int): Boolean {
        if (navigation != number) return false
        refused = address
        return true
    }

    /** [New]: no callback showed this address, so it is to be asked now. */
    enum class Arrival { Known, New, Refused }

    /** The page at [address] is there. */
    @Synchronized fun committed(address: String): Arrival {
        val arrival = when (address) {
            refused -> Arrival.Refused
            !in asked -> Arrival.New
            else -> Arrival.Known
        }
        ended()
        onScreen = PageOrigin.of(address)
        return arrival
    }

    /** Refused, failed, stopped, or another took its place. */
    @Synchronized fun ended() {
        number++
        refused = null
        onItsWay = null
        asked.clear()
    }

    /**
     * The page on screen, while no other is on its way: also for what a frame of another site loads in it. WebView tells of a commit a moment after the page has begun to
     * load things, so until then a load has to name one of the two pages. Else it is nobody's: it may be of the next one, and must not have what is allowed on the page before.
     * One that names nobody is theirs where both are of one site, and sure to be.
     */
    fun sourceOf(headers: Map<String, String>): PageOrigin {
        val (onScreen, onItsWay, isTold) = synchronized(this) { Triple(onScreen, onItsWay, isTold) }
        val next = onItsWay ?: return onScreen
        val names = headers.filterKeys { it.equals("Referer", ignoreCase = true) || it.equals("Origin", ignoreCase = true) }.values.mapTo(HashSet()) { PageOrigin.of(it).address }
        listOf(next, onScreen).firstOrNull { it.host != null && it.address in names }?.let { return it }
        return if (names.isEmpty() && isTold && next.address == onScreen.address) onScreen else PageOrigin.unknown
    }
}
