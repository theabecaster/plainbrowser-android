package com.plainbrowser.ui.tabgallery

import android.graphics.Bitmap
import com.plainbrowser.core.browsercore.HostDisplay
import com.plainbrowser.core.browsercore.TabID

/**
 * One tab as the gallery shows it. The gallery keeps the last list it read and compares the next one with it.
 *
 * @property url null: an empty tab
 * @property picture the number of its newest picture, null as long as it never had one
 */
data class GalleryTab(val id: TabID, val url: String?, val title: String, val isPrivate: Boolean, val picture: Int?) {
    /** Without `www.`, for the card and TalkBack. */
    val host: String? by lazy(LazyThreadSafetyMode.NONE) { url?.let(HostDisplay::host)?.removePrefix("www.") }
    val name: String? get() = title.trim().ifEmpty { host }

    // Android writes a data class's fields into a crash report.
    override fun toString() = "GalleryTab"
}

/** The next of them after [id] that is still there, and after the last one the one before it. */
internal fun List<GalleryTab>.nextOf(id: TabID, isThere: (TabID) -> Boolean): TabID? {
    val at = indexOfFirst { it.id == id }
    return (drop(at + 1) + take(at + 1).asReversed()).firstOrNull { isThere(it.id) }?.id
}

/** The tabs' pictures. Whoever gives them keeps them: the gallery never recycles one. */
interface GalleryPictures {
    /** From memory only, on the main thread. */
    fun cached(id: TabID): Bitmap?
    /** Read and decoded beside the main thread, from which it is called. Cancelled when the gallery goes: a load that others wait for too goes on for them. */
    suspend fun picture(id: TabID): Bitmap?
}

/**
 * What the gallery needs from the tabs. It owns none: it reads them here and sends every change back. An action changes [tabs] before it returns; a change from elsewhere comes with
 * [TabGalleryView.reload].
 */
interface TabGallerySource : GalleryPictures {
    /** The tabs of the list on show, in order. */
    val tabs: List<GalleryTab>
    /** The tab on screen. */
    val selected: TabID?
    val isPrivate: Boolean

    fun open(id: TabID)
    /** Leaves the gallery with nothing chosen. */
    fun returnToPage()
    fun newTab()
    fun close(id: TabID)
    /** Brings back what the last [close], [closeOthers] or [closeAll] closed, and says which tab that is. */
    fun reopen(): TabID?
    /** What Close All closes: a pinned tab stays. */
    val closable: List<TabID>
    /**
     * @param confirmed the [closable] of the moment when the person was asked: a tab that came since stays
     * @return whether they can come back by [reopen]
     */
    fun closeAll(confirmed: List<TabID>): Boolean
    /** What Close Other Tabs on the card of [id] closes. */
    fun others(id: TabID): List<TabID>
    /**
     * @param confirmed as for [closeAll]
     * @return how many of them [reopen] brings back
     */
    fun closeOthers(keeping: TabID, confirmed: List<TabID>): Int
    fun copyLink(address: String)
    fun share(address: String)
    /** There is a closed tab that [reopenLast] brings back, whoever closed it. */
    val canReopen: Boolean
    fun reopenLast(): TabID?
    /** The list is empty now. @param offersReopen the last tab can come back */
    fun lastClosed(offersReopen: Boolean)
}

/** The letter in the place of a site's icon: its name's first, "w" for en.wikipedia.org and "b" for bbc.co.uk, or the host's own where it has no such name. */
internal fun siteLetter(host: String?): String? = (siteName(host) ?: host)?.takeIf { it.isNotEmpty() }?.let { it.substring(0, it.offsetByCodePoints(0, 1)).uppercase() }

private fun siteName(host: String?): String? {
    val labels = host?.lowercase()?.split('.')?.filter { it.isNotEmpty() }?.toMutableList() ?: return null
    if (labels.size < 2) return null
    labels.removeAt(labels.lastIndex)
    if (labels.size > 1 && labels.last() in SECOND_LEVELS) labels.removeAt(labels.lastIndex)
    return labels.last().takeIf { it.codePointCount(0, it.length) > 1 }
}

private val SECOND_LEVELS = setOf("co", "com", "org", "net", "ac", "gov", "edu")
