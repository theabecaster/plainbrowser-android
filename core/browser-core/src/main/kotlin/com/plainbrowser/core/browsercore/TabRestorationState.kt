package com.plainbrowser.core.browsercore

/** One entry of a tab's list of pages (docs/plan/02, 2.7). */
data class PageEntry(val address: String, val title: String?, val kind: Kind = Kind.Page) {
    override fun toString() = "PageEntry"

    /** The numbers stand in stored files. */
    enum class Kind(val number: Int) {
        /** May be loaded by its address. */
        Page(0),

        /** It answered a form. Its address alone would be another request. */
        Form(1),

        /** `blob:`, `data:` and whatever else no address brings back. */
        Local(2),
    }
}

/** How far a page was scrolled, and how high it was then. */
data class ScrollPlace(val x: Double, val y: Double, val contentHeight: Double)

/** What a page kept in its `sessionStorage`, as Plain's script gave it. [address] is that of the document it belongs to. */
data class PageStorage(val address: String, val values: String) {
    /** It holds what a page wrote. */
    override fun toString() = "PageStorage"
}

/** The engine's own state of a tab, form text included. [version] names the engine that made it; another may not take it. */
class EngineState(val version: String, val bytes: ByteArray) {
    override fun equals(other: Any?) = other is EngineState && version == other.version && bytes.contentEquals(other.bytes)
    override fun hashCode() = bytes.contentHashCode()
}

/**
 * What a tab without a view needs to come back (docs/plan/02, 2.7; iOS: `TabRestorationState`). [entries] is Plain's own list and brings a tab back by
 * itself; [current] is its place in it. The rest makes it better.
 */
data class TabRestorationState(
    val address: String?,
    val title: String?,
    val scroll: ScrollPlace? = null,
    val entries: List<PageEntry> = emptyList(),
    val current: Int = 0,
    val storage: PageStorage? = null,
    val engine: EngineState? = null,
) {
    override fun toString() = "TabRestorationState"

    /** Website data, which Clear History and Data takes. */
    val holdsSiteData: Boolean get() = storage != null || engine != null
    fun withoutSiteData(): TabRestorationState = copy(storage = null, engine = null)

    /** With a list of its own, that nobody else changes. */
    fun copied(): TabRestorationState = copy(entries = entries.toList())
}
