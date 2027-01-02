package com.plainbrowser.engine.web

/**
 * One page of a tab's back or forward list: a row of the long-press menu on Back or Forward.
 *
 * @property offset steps from the page on screen: -1 is the page Back opens, 1 the one Forward opens
 * @property entry the entry itself, made by one [PageHistory] and no other: so that a pick never opens another entry that came to sit in the same place, even one with
 * the same address, and none of another view of the same tab
 */
class HistoryStep internal constructor(val title: String, val address: String, val offset: Int, internal val entry: Any) {
    /** The same entry in the tab's own list, which outlives the view. Null where that list does not have it. */
    internal var mark: TabHistory.Mark? = null
}

/**
 * The entries of one page view's list, told apart. WebKit keeps one object for each entry; Android gives a copy of titles and addresses and nothing that stays the
 * same. So every entry gets an object here, and the list is read at each change: what may have been added since is new, and then a row that was read before opens nothing.
 *
 * The engine tells nothing of a frame's own steps. They go back no further than to the first entry of the page they are in, and what they add has that page's address.
 * So behind that entry, as far as its address goes, one may stand in another's place with nothing to see. Such entries are not offered.
 */
class PageHistory {
    data class Entry(val title: String, val address: String)

    private var entries = emptyList<Entry>()
    private var marks = emptyList<Any>()
    private var current = -1

    /** The marks of those at which the engine's own error page came. */
    private val failed = HashSet<Any>()

    /** The place in the list at the last word of the engine. A new entry has the next one, except in a full list. */
    private var told = -1

    /** The addresses of the list then. */
    private var toldList = emptyList<String>()

    /** The mark of the entry that is there, null without one. The same as long as the entry is, for all that can be told. */
    val here: Any? get() = marks.getOrNull(current)

    /** The list as it is now, with no word that it changed. */
    fun look(entries: List<Entry>, current: Int) {
        if (current != this.current || entries.map { it.address } != this.entries.map { it.address }) mark(entries, current) else this.entries = entries
    }

    /** The list as it was last read, with no title where the engine has only that of its error page. */
    val listed get() = entries.mapIndexed { place, entry -> if (marks[place] in failed) entry.copy(title = "") else entry }

    /** The engine has let go of all but the page that is there, which is the same one. */
    fun letGo() {
        entries = entries.slice(listOf(current))
        marks = marks.slice(listOf(current))
        current = 0
        told = 0
        toldList = entries.map { it.address }
    }

    /**
     * After a word of the engine that the list changed.
     *
     * @param isMove the change was a step within the list, and added nothing
     * @param isFailed the engine's own error page is there, and its title is none
     * @return whether another entry is there now. A page that rewrote its own (`history.replaceState`) has the same one; in a full list the two look alike, and it counts, unless a page before it
     * has moved up.
     */
    fun read(entries: List<Entry>, current: Int, isMove: Boolean = false, isFailed: Boolean = false): Boolean {
        mark(entries, current, isMove)
        failed.retainAll(marks.toSet())
        marks.getOrNull(current)?.let { if (isFailed) failed += it else failed -= it }
        // Not against what a look has seen since: that may have been this very change, before its word came.
        val list = entries.map { it.address }
        val isAnother = isMove || told != current || mayHaveMovedUp(toldList, list)
        told = current
        toldList = list
        return isAnother
    }

    /** A full list stands where it stood after a new entry too. The pages before the one that was there tell. */
    private fun mayHaveMovedUp(old: List<String>, new: List<String>): Boolean {
        if (new.size < MOST) return false
        if (old.size != new.size) return true
        var first = told
        while (first > 0 && old[first - 1] == old[told]) first--
        return first == 0 || (0 until first).any { old[it] != new[it] }
    }

    private fun mark(entries: List<Entry>, current: Int, isMove: Boolean = false) {
        val old = this.entries
        val first = firstOfPage()
        // A full list drops an entry for each new one. How many went is not told, but then the page before this one is not in its place any more.
        val mayHaveMovedUp = entries.size >= MOST && (first == 0 || (0 until first).any { old[it].address != entries[it].address })
        val stays = when {
            mayHaveMovedUp -> 0
            // Nothing was added, only the page there may have rewritten itself; or a frame went back.
            isMove || entries.size == old.size && current <= this.current -> entries.size
            else -> minOf(current, this.current + 1)
        }
        marks = entries.indices.map { place ->
            val isSame = place < stays && place < old.size && old[place].address == entries[place].address
            if (isSame && (place <= first || old[place].address != old[this.current].address)) marks[place] else Any()
        }
        this.entries = entries
        this.current = current
    }

    /** Of the entries around this one with its address. */
    private fun firstOfPage(): Int {
        var first = current
        while (first > 0 && entries[first - 1].address == entries[current].address) first--
        return first
    }

    /** Whether the entry at [place] is surely the one that it was at the last change. A new one after this page cuts off all that were ahead. */
    private fun isSure(place: Int): Boolean {
        if ((current..entries.lastIndex).any { entries[it].address != entries[current].address }) return true
        val first = firstOfPage()
        return if (entries.size >= MOST && first == 0) false else place <= first
    }

    /** Nearest first. */
    fun steps(forward: Boolean, limit: Int): List<HistoryStep> {
        val places = if (forward) current + 1..entries.lastIndex else current - 1 downTo 0
        return places.filter(::isSure).take(limit).map { HistoryStep(if (marks[it] in failed) "" else entries[it].title, entries[it].address, it - current, marks[it]) }
    }

    /** Whether the page that [step] names is still there, as many steps away as it was. */
    fun has(step: HistoryStep): Boolean {
        val place = current + step.offset
        return marks.getOrNull(place) === step.entry && entries[place].address == step.address && isSure(place)
    }

    private companion object {
        /** `content::kMaxSessionHistoryEntries` of Chromium. */
        const val MOST = 50
    }
}
