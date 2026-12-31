package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.PageEntry
import com.plainbrowser.core.browsercore.PageEntry.Kind

/**
 * The one list of a tab: Plain's, with the engine's own as a window in it (docs/plan/02, 2.7). Inside the window the engine moves; past it Plain loads the page by its
 * address, where an address brings it back. It stays whole when a view goes, a page's process dies or Plain ends. Main thread.
 */
class TabHistory(stored: List<PageEntry> = emptyList(), current: Int = 0) {
    /** What a move of the person asks for. */
    sealed interface Step {
        /** The engine's own call. */
        data class Engine(val by: Int) : Step
        data class Load(val address: String) : Step {
            override fun toString() = "Load"
        }

        /** The page answered a form. Nothing is loaded, since its address alone would be another request. */
        data object Form : Step

        /** Nothing brings the page back, and nothing is loaded. */
        data object Gone : Step
    }

    var entries = stored.toList()
        private set
    var current = current.coerceAtMost(stored.lastIndex)
        private set

    /** Where the engine's first entry sits. Null while the engine's list has nothing to do with this one. */
    private var window: Int? = if (stored.isEmpty()) 0 else null
    private var size = 0
    private var hasLanded = false

    /** The page that is on its way is none of these: it comes after the one that stands there. */
    var isNext = false
        private set

    /** Where the tab was before a step whose page is not there yet. */
    private var before: Place? = null
    private class Place(val current: Int, val window: Int?, val size: Int)

    /** The engine has the page that stands there. */
    val isEngines get() = window != null
    val here get() = entries.getOrNull(current)

    val canGoBack get() = current > 0
    val canGoForward get() = current < entries.lastIndex

    /** The engine's whole list, as it is now. */
    fun engineHas(list: List<PageHistory.Entry>, index: Int) {
        if (list.isEmpty()) return
        val from = window ?: return lands(list)
        val held = entries.subList(from, from + size)
        val old = held.map { it.address }
        val new = list.map { it.address }
        // A full list of the engine's drops its first entry for a new one. It stays in this list.
        val dropped = if (new.size == MOST_OF_THE_ENGINE && old.size == new.size && old != new && old.drop(1) == new.dropLast(1)) 1 else 0
        val merged = list.mapIndexed { place, entry -> known(entry, held.getOrNull(place + dropped)) }
        // The same pages, or the last one has rewritten its entry: nobody went on from there.
        val isStill = dropped == 0 && old.size == new.size && old.dropLast(1) == new.dropLast(1)
        val ahead = if (isStill) entries.drop(from + size) else emptyList()
        entries = entries.take(from + dropped) + merged + ahead
        window = from + dropped
        size = list.size
        current = from + dropped + index
        val surplus = entries.size - MOST
        if (surplus > 0) cut(surplus)
    }

    private fun cut(surplus: Int) {
        entries = entries.drop(surplus)
        current -= surplus
        val from = checkNotNull(window) - surplus
        size += minOf(from, 0)
        window = maxOf(from, 0)
    }

    /** The engine has to let go of all but the page that was loaded by its address. */
    private fun lands(list: List<PageHistory.Entry>) {
        if (!hasLanded || list.size != 1) return
        entries = if (isNext) entries.take(current + 1) + known(list[0], null) else entries.toMutableList().also { it[current] = known(list[0], it[current]) }
        if (isNext) current++
        window = current
        size = 1
        hasLanded = false
        isNext = false
        before = null
        if (entries.size > MOST) cut(entries.size - MOST)
    }

    private fun known(told: PageHistory.Entry, before: PageEntry?): PageEntry {
        val same = before?.takeIf { it.address == told.address }
        // A page that failed has no title of its own.
        return PageEntry(told.address, told.title.ifEmpty { same?.title }, same?.kind ?: if (LocalAddress.isMadeByPage(told.address)) Kind.Local else Kind.Page)
    }

    /** The page that is there, at [address], answered a form. */
    fun isForm(address: String) {
        val entry = entries.getOrNull(current)?.takeIf { it.address == address } ?: return
        entries = entries.toMutableList().also { it[current] = entry.copy(kind = Kind.Form) }
    }

    /** Back, Forward and picks. 0 is the page itself, for a view that is new. Null: there is no such entry. */
    fun step(by: Int): Step? {
        val to = current + by
        val entry = entries.getOrNull(to) ?: return null
        window?.let { if (to in it until it + size) return Step.Engine(by) }
        return goTo(to, entry)
    }

    /** Back, where the engine will not go: its view passes by the pages that nobody touched, and there are no others. As on the iPhone, to the first of them. */
    fun toFirstOfTheEngine(): Step? = window?.takeIf { it < current }?.let { goTo(it, entries[it]) }

    private fun goTo(to: Int, entry: PageEntry): Step {
        if (before == null) before = Place(current, window, size)
        current = to
        window = null
        hasLanded = false
        isNext = false
        return when (entry.kind) {
            Kind.Form -> Step.Form.also { before = null }
            Kind.Local -> Step.Gone.also { before = null }
            Kind.Page -> Step.Load(entry.address)
        }
    }

    /** The load of the last step ended without a page, or is not wanted any more: the tab is where it was. True: it was on its way. */
    fun cameToNothing(): Boolean {
        val place = before ?: return false
        if (hasLanded) return false
        current = place.current
        window = place.window
        size = place.size
        before = null
        return true
    }

    /** The page of [Step.Load], or of [goesOn], is there. True: the engine's list has to be emptied but for it. */
    fun landed(): Boolean {
        if (window != null || before == null && !isNext) return false
        hasLanded = true
        return true
    }

    /** Another page is wanted. While the engine has none of these, the new one has to be put behind the one that stands there. */
    fun goesOn() {
        val _ = cameToNothing()
        if (window == null) isNext = true
    }

    /** The view is gone, and its list with it. */
    fun engineHasGone() {
        val _ = cameToNothing()
        if (entries.isEmpty()) return
        window = null
        before = null
        hasLanded = false
    }

    /** The pages that the engine does not have, nearest first. */
    internal fun beyond(forward: Boolean, limit: Int): List<HistoryStep> {
        val first = window
        val places = when {
            forward -> (if (first == null) current + 1 else first + size)..entries.lastIndex
            else -> (if (first == null) current - 1 else first - 1) downTo 0
        }
        return places.take(limit).map { HistoryStep(entries[it].title.orEmpty(), entries[it].address, it - current, entries[it]) }
    }

    internal fun has(step: HistoryStep) = entries.getOrNull(current + step.offset) === step.entry

    private companion object {
        /** `content::kMaxSessionHistoryEntries` of Chromium. */
        const val MOST_OF_THE_ENGINE = 50

        /** As on the iPhone: `DefaultCapacity` of WebKit's `WebBackForwardList`. */
        const val MOST = 100
    }
}
