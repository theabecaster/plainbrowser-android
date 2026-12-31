package com.plainbrowser.core.browsercore

/** The list without [id], everywhere it stands: a damaged session may list a tab twice. The same list when it is not in it. */
internal fun List<TabID>.without(id: TabID): List<TabID> = if (id in this) filterTo(ArrayList(size)) { it != id } else this

internal fun <T> List<T>.inserting(at: Int, item: T): List<T> = ArrayList<T>(size + 1).also {
    it.addAll(this)
    it.add(at, item)
}

internal fun <T> List<T>.replacing(at: Int, item: T): List<T> = ArrayList(this).also { it[at] = item }

/** Each tab's first place in the list. */
internal fun List<TabID>.places(): Map<TabID, Int> {
    val places = HashMap<TabID, Int>(size * 2)
    forEachIndexed { at, id -> places.putIfAbsent(id, at) }
    return places
}

/**
 * One window while `TabStore` closes many of its tabs: its tabs as linked lists, one for each profile and one for the private tabs, so taking a
 * tab out and finding the next or previous one costs the same however many tabs there are. The window's own lists are written once, at the end.
 */
internal class BatchWindow private constructor(
    /** The window as it is so far, but for its lists and splits, which still hold the closed tabs. */
    var window: TabWindow,
    private val nodes: Array<TabID?>,
    private val previous: IntArray,
    private val next: IntArray,
    private val nodeOfTab: HashMap<TabID, Int>,
) {
    /** The split each tab is in, of the splits that are still whole. */
    val splitOfTab = HashMap<TabID, TabSplit>()

    /**
     * Tabs of a split whose halves do not sit together in the list (a child tab opened between them, a half moved). While none of them
     * comes on screen the lists need no new order; when one would, the window goes on tab by tab.
     */
    val unseated = HashSet<TabID>()
    val closed = HashSet<TabID>()
    var goesTabByTab = false

    /** The tabs beside the one taken out last. */
    private var before = NONE
    private var after = NONE

    fun forget(split: TabSplit) = split.tabs.forEach { splitOfTab.remove(it) }

    fun remember(split: TabSplit) = split.tabs.forEach { splitOfTab[it] = split }

    /** Finds a tab's neighbours without taking it out. */
    fun lookAt(id: TabID) {
        val node = nodeOfTab[id]
        before = if (node == null) NONE else previous[node]
        after = if (node == null) NONE else next[node]
    }

    fun takeOut(id: TabID) {
        lookAt(id)
        nodeOfTab.remove(id) ?: return
        if (before != NONE) next[before] = after
        if (after != NONE) previous[after] = before
    }

    /**
     * The tab a pane shows after [closing], the tab looked at last, goes away: its opener, else the next tab, else the previous one. Asked only
     * where no other pane shows a tab, so none of them is on screen. The same choice as `TabStore.replacement`.
     */
    fun replacement(closing: TabEntry, tabs: Map<TabID, TabEntry>): TabID? {
        val opener = closing.openerID
        if (FixedChoices.closingChildSelectsOpener && opener != null && opener in nodeOfTab) {
            val entry = tabs[opener]
            if (entry != null && entry.isPrivate == closing.isPrivate && (closing.isPrivate || entry.profileID == closing.profileID)) return opener
        }
        return if (after != NONE) nodes[after] else if (before != NONE) nodes[before] else null
    }

    companion object {
        private const val NONE = -1

        /** Null when the window lists a tab twice, or one that is another window's: closing goes tab by tab then. */
        fun of(window: TabWindow, tabs: Map<TabID, TabEntry>, windowOfTab: Map<TabID, WindowID>): BatchWindow? {
            val total = window.tabIDs.size + window.privateTabIDs.size
            val nodes = arrayOfNulls<TabID>(total)
            val previous = IntArray(total) { NONE }
            val next = IntArray(total) { NONE }
            val nodeOfTab = HashMap<TabID, Int>(total * 2)
            val lastOfProfile = HashMap<ProfileID, Int>()
            var lastPrivate = NONE
            var count = 0
            for (at in 0 until total) {
                val isPrivate = at >= window.tabIDs.size
                val id = if (isPrivate) window.privateTabIDs[at - window.tabIDs.size] else window.tabIDs[at]
                if (id in nodeOfTab || windowOfTab[id] != window.id) return null
                val profile = (tabs[id] ?: continue).profileID
                val node = count++
                val last = if (isPrivate) lastPrivate else lastOfProfile[profile] ?: NONE
                nodes[node] = id
                previous[node] = last
                if (last != NONE) next[last] = node
                if (isPrivate) lastPrivate = node else lastOfProfile[profile] = node
                nodeOfTab[id] = node
            }
            return BatchWindow(window, nodes, previous, next, nodeOfTab)
        }
    }
}
