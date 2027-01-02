package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.HttpsFirst
import com.plainbrowser.core.browsercore.PageEntry
import com.plainbrowser.core.browsercore.PageEntry.Kind
import kotlin.math.abs

/**
 * The one list of a tab: Plain's, with the engine's own as a window in it (docs/plan/02, 2.7). Inside the window the engine moves; past it Plain loads the page by its
 * address, where an address brings it back. Such a step is a wish until its own page is there: whatever else comes before that goes to the list as it stands. The list stays
 * whole when a view goes, a page's process dies or Plain ends. Main thread.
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

    /**
     * @property number no other entry of this list ever has it
     * @property lacksAnswer a form of which the engine has a page that is not the answer. Nobody asks for it again. True: the engine's entry is the form's own, and has an
     *   error page there, so that the answer may come back with it. False: it came by the address alone
     */
    private class Item(val entry: PageEntry, val number: Int, val lacksAnswer: Boolean? = null) {
        fun of(entry: PageEntry = this.entry, lacksAnswer: Boolean? = this.lacksAnswer) = Item(entry, number, lacksAnswer.takeIf { entry.kind == Kind.Form })
    }

    /** One entry of a list, for as long as it is there. While that list is not known it has only the address, and leads to none: [TabFile.knows] settles which one it is, once. */
    internal class Mark(val address: String, val of: TabHistory? = null, val number: Int = 0)

    private var count = 0
    private fun item(entry: PageEntry) = Item(entry, count++)

    private var items = stored.map(::item)
        set(value) {
            field = value
            entries = value.map { it.entry }
        }
    var entries = stored.toList()
        private set

    /** The place of the page that the tab shows. */
    var place = current.coerceIn(minOf(0, stored.lastIndex), stored.lastIndex)
        private set

    /** The place of the page that Plain loads for a step. */
    private var target: Int? = null

    /** From here Back and Forward count. */
    val current get() = target ?: place

    /** Where the first of the engine's entries sits that are in this list. Null while it has none of them. */
    private var window: Int? = if (stored.isEmpty()) 0 else null
    private var size = 0

    /** So many of the engine's entries lie before those and are not meant: Plain has loaded a page by its address, and the engine has not let go of them. */
    private var skipped = 0

    /** The page that is on its way is none of these: it comes after the one that stands there. */
    var isNext = false
        private set

    /** Where the first page came from, whatever address it has written over that since. [NOWHERE] once another one took its place. */
    private var cameAs: String? = null

    /** The engine has the page that stands there, and Back and Forward are its own. */
    val isEngines get() = window != null && target == null

    /** The engine has a page of this list. */
    internal val hasPage get() = window != null && size > 0
    val here get() = entries.getOrNull(current)
    val shown get() = entries.getOrNull(place)

    val canGoBack get() = current > 0
    val canGoForward get() = current < entries.lastIndex

    /** That of a step from [current]. Null: there is no such entry. */
    internal fun mark(by: Int) = markAt(current + by)
    /** So many steps from [current] to that one. Null: it is there no more. */
    internal fun stepsTo(mark: Mark) = placeOf(mark)?.minus(current)
    private fun markAt(place: Int) = items.getOrNull(place)?.let { Mark(it.entry.address, this, it.number) }
    private fun placeOf(mark: Mark): Int? = items.indexOfFirst { mark.of === this && it.number == mark.number }.takeIf { it >= 0 }

    /** That of the page that the tab shows. */
    internal val markOfShown get() = markAt(place)
    /** That of the nearest entry with this [address]. */
    internal fun markOf(address: String) = entries.nearest(address, place)?.let(::markAt)

    /** Its address may be asked for. Not that of a form: what the entry is may have come to be known only since. */
    internal fun isToBeAsked(mark: Mark) = placeOf(mark)?.let { items[it].entry.kind == Kind.Page } != false

    /** The engine's whole list, as it is now. */
    fun engineHas(list: List<PageHistory.Entry>, index: Int) {
        if (list.isEmpty()) return
        if (skipped > 0 && !isStillAt(list, index)) return
        val from = window ?: return
        engineHas(list.drop(skipped), index - skipped, from, isFull = list.size == MOST_OF_THE_ENGINE)
    }

    /** While the engine has more than is meant. False: it went to one of those, and that is all there is to say. */
    private fun isStillAt(list: List<PageHistory.Entry>, index: Int): Boolean {
        when {
            // It has let go of all but the page that is there.
            list.size == 1 -> {
                window = place
                size = 1
                skipped = 0
            }
            index < skipped -> {
                // What that was nobody knows any more, so it counts as a form's.
                put(list, index, entries.nearest(list[index].address, place))
                items = items.with(place) { it.of(it.entry.copy(kind = if (it.entry.kind == Kind.Page) Kind.Form else it.entry.kind)) }
                return false
            }
            // Full, it has dropped its first one.
            list.size == MOST_OF_THE_ENGINE && size + skipped == list.size && shown?.address.let { it == list[skipped - 1].address && it != list[skipped].address } -> skipped--
        }
        return true
    }

    private fun engineHas(list: List<PageHistory.Entry>, index: Int, from: Int, isFull: Boolean) {
        val goal = target?.let(::markAt)
        val held = items.subList(from, from + size)
        val old = held.map { it.entry.address }
        val new = list.map { it.address }
        // A full list of the engine's drops its first entry for a new one. It stays in this list.
        val dropped = if (isFull && old.size == new.size && old != new && old.drop(1) == new.dropLast(1)) 1 else 0
        // A page may write another address over its own. It is the same page: a form's answer stays one.
        val isInPlace = dropped == 0 && old.size == new.size && from + index == place
        val merged = list.mapIndexed { place, entry -> known(entry, held.getOrNull(place + dropped), isSame = isInPlace && place == index) }.toMutableList()
        // With one address in all its places a full list looks the same after a drop. Then a form may stand where it stood, or one place before.
        if (isFull && old == new && index == new.lastIndex && new.all { it == new[0] }) {
            for (place in 0 until index) if (held[place + 1].entry.kind == Kind.Form) merged[place] = merged[place].run { of(entry.copy(kind = Kind.Form)) }
        }
        // The same pages, or the last one has rewritten its entry: nobody went on from there.
        val isStill = dropped == 0 && old.size == new.size && old.dropLast(1) == new.dropLast(1)
        val ahead = if (isStill) items.drop(from + size) else emptyList()
        items = items.take(from + dropped) + merged + ahead
        window = from + dropped
        size = list.size
        place = from + dropped + index
        cut()
        // Another page may have cut it off.
        target = goal?.let(::placeOf)
    }

    private fun cut() {
        val surplus = items.size - MOST
        if (surplus <= 0) return
        items = items.drop(surplus)
        place -= surplus
        val from = checkNotNull(window) - surplus
        size += minOf(from, 0)
        window = maxOf(from, 0)
    }

    /**
     * The page that the engine is on came by its address: it takes the place [to], or comes after the one that the tab shows. Of the engine's list only that one is meant.
     *
     * @param asked what was asked for: the entry may have another address by now
     */
    private fun put(list: List<PageHistory.Entry>, index: Int, to: Int?, asked: String? = null) {
        val goal = target?.let(::markAt)
        items = if (to == null) items.take(place + 1) + known(list[index], null) else items.with(to) { known(list[index], it, isSame = isOf(asked ?: it.entry.address, list[index].address)).of(lacksAnswer = false) }
        place = to ?: items.lastIndex
        window = place
        size = 1
        skipped = index
        isNext = false
        cut()
        target = goal?.let(::placeOf)?.takeIf { it != place }
    }

    private inline fun List<Item>.with(place: Int, change: (Item) -> Item) = mapIndexed { at, item -> if (at == place) change(item) else item }

    private fun known(told: PageHistory.Entry, before: Item?, isSame: Boolean = false): Item {
        val same = before?.entry?.takeIf { it.address == told.address }
        val kind = same?.kind ?: if (isSame && before?.entry?.kind == Kind.Form) Kind.Form else kindOf(told.address)
        // A page that failed has no title of its own.
        val entry = PageEntry(told.address, told.title.ifEmpty { same?.title }, kind)
        return if (before != null && (same != null || isSame)) before.of(entry) else item(entry)
    }

    private fun kindOf(address: String) = if (LocalAddress.isMadeByPage(address)) Kind.Local else Kind.Page

    /**
     * The page at [address] has come.
     *
     * @param isForm whether it answers a form. The engine may put an ordinary page in the place of a form's, with the same address. Null: it is the one that the entry stands
     *   for, loaded again or come back to, and what that is stays
     * @param hasFailed the engine's error page is there instead
     */
    fun cameIn(address: String, isForm: Boolean?, hasFailed: Boolean = false) {
        if (window == null || shown?.address != address) return
        if (isForm != null && place == 0) cameAs = if (cameAs == null) address else NOWHERE
        if (place == 0 && cameAs == null) cameAs = address
        items = items.with(place) {
            val item = if (isForm == null) it else it.of(it.entry.copy(kind = if (isForm) Kind.Form else kindOf(address)), lacksAnswer = null)
            item.of(lacksAnswer = if (hasFailed) item.lacksAnswer ?: true else item.lacksAnswer.takeIf { lacks -> lacks == false })
        }
    }

    /** The engine has a page there, and it is not the answer of the form that the entry stands for. */
    fun isUnanswered(by: Int) = isEngines && lacksAnswer(place + by)
    /** The engine's own list reaches so far. */
    internal fun isInEngine(by: Int) = window?.let { place + by in it until it + size } == true
    private fun lacksAnswer(place: Int) = items.getOrNull(place)?.lacksAnswer != null

    /** Back, Forward and picks. 0 is the page itself, for a view that is new. Null: there is no such entry. */
    fun step(by: Int): Step? {
        val to = current + by
        val entry = entries.getOrNull(to) ?: return null
        window?.let { if (target == null && to in it until it + size && !lacksAnswer(to)) return Step.Engine(by) }
        return goTo(to, entry)
    }

    /** Back, where the engine will not go: its view passes by the pages that nobody touched, and there are no others. As on the iPhone, to the first of them. */
    fun toFirstOfTheEngine(): Step? = window?.takeIf { it < place }?.let { goTo(it, entries[it]) }

    private fun goTo(to: Int, entry: PageEntry): Step {
        isNext = false
        target = to
        if (entry.kind == Kind.Page) return Step.Load(entry.address)
        // Nothing is loaded for it: the tab is there.
        place = to
        target = null
        window = null
        skipped = 0
        return if (entry.kind == Kind.Form) Step.Form else Step.Gone
    }

    /** To the page of [mark], wherever the engine is. Null: there is none. */
    internal fun stepTo(mark: Mark): Step? = placeOf(mark)?.let { goTo(it, entries[it]) }

    /** The page itself went back or forward, and that failed: nobody has told to which entry. */
    internal fun stepTo(address: String): Step? = markOf(address)?.let(::stepTo)

    /** What was on its way ended without a page, or is not wanted any more: the tab is where it was. True: something was. */
    fun cameToNothing(): Boolean {
        val wasComing = target != null || isNext
        target = null
        isNext = false
        return wasComing
    }

    /** What is on its way now: a load that leads to the entry of [mark], or to a page that comes after the one that stands there. */
    internal fun isOnTheWayTo(mark: Mark?) {
        target = mark?.let(::placeOf)
        isNext = target == null && window == null
    }

    /** Another page is wanted. While the engine has none of these, the new one has to be put behind the one that stands there. */
    fun goesOn() = isOnTheWayTo(null)

    /** The engine has more in its list than is meant, and the page that Plain loaded is all that is. */
    val isLanding get() = skipped > 0 && size == 1

    /**
     * The page that was asked for last is there, whoever asked.
     *
     * @return as [lands]
     */
    fun landed(list: List<PageHistory.Entry>, index: Int): Boolean {
        if (list.isEmpty() || target == null && !isNext) return false
        put(list, index, target)
        return true
    }

    /**
     * A load has brought a page by its address: that of [entry], or a new one if there is none any more. What else is on its way stays that.
     *
     * @return the engine's list has to be emptied but for it. False: the page goes on from those that the engine has
     */
    internal fun lands(entry: Mark?, list: List<PageHistory.Entry>, index: Int): Boolean {
        val to = entry?.let(::placeOf)
        if (list.isEmpty() || window != null && to == null) return false
        put(list, index, to, entry?.address)
        return true
    }

    /** Plain has loaded that one again, and the engine still has it among those that are not meant. It is the page of [entry]. @return as [lands] */
    internal fun returns(entry: Mark?, list: List<PageHistory.Entry>, index: Int) = entry != null && index < skipped && lands(entry, list, index)

    /** The view is gone, and its list with it. */
    fun engineHasGone() {
        val _ = cameToNothing()
        items = items.map { it.of(lacksAnswer = null) }
        if (items.isEmpty()) return
        window = null
        skipped = 0
    }

    /** The place of [address] that is the nearest to [at]. */
    private fun List<PageEntry>.nearest(address: String, at: Int) = indices.filter { this[it].address == address }.minByOrNull { abs(it - at) }

    /** The load of the page of [mark] has failed, and that is what the tab shows: it stands there. False: there is none, or the engine has the page before. */
    internal fun failedAt(mark: Mark): Boolean {
        if (window != null) return false
        place = placeOf(mark) ?: return false
        val _ = cameToNothing()
        return true
    }

    /**
     * The list of before is known only now. The pages that are there stay, and the page that stood at [at] with what lay behind it comes before them.
     *
     * @param standIn the first of them came by this address alone: it is the entry that [stored] has of it, and as long as it is the only one, nobody went on from there.
     *   An address that it has written over its own since changes nothing. Where a server sent it on, or another one came in its place, it is another page
     * @return which entry an address meant that was asked for before
     */
    internal fun comesInto(stored: List<PageEntry>, at: Int, standIn: String?): (String) -> Mark? {
        val place = standIn?.let { stored.nearest(it, at) }
        val behind = stored.take(place ?: (at + 1))
        val same = place?.let(stored::get)?.takeIf { isOf(it.address, cameAs ?: entries[0].address) }
        // It was loaded by its address, once. It is still not to be asked for by itself.
        val own = if (same?.kind == Kind.Form) items.with(0) { it.of(it.entry.copy(kind = Kind.Form), lacksAnswer = it.lacksAnswer ?: false) } else items
        val ahead = if (place != null && own.size == 1) stored.drop(place + 1) else emptyList()
        val all = behind.map(::item) + own + ahead.map(::item)
        val dropped = maxOf(all.size - MOST, 0)
        val moved = behind.size - dropped
        items = all.takeLast(MOST)
        this.place += moved
        window = window?.plus(moved)
        target = target?.plus(moved)
        val rest = if (place == null) behind.size else if (own.size == 1) stored.size else place + 1
        return { address -> stored.nearest(address, at)?.takeIf { it < rest }?.let { markAt(it - dropped) } }
    }

    /** So many at most of the pages that lie that way in the engine's own list are meant. */
    internal fun engines(forward: Boolean) = if (!isEngines) 0 else if (forward || skipped == 0) Int.MAX_VALUE else size - 1

    /** The pages that the engine does not have, nearest first. */
    internal fun beyond(forward: Boolean, limit: Int): List<HistoryStep> {
        val first = window.takeIf { isEngines }
        val places = when {
            forward -> (if (first == null) current + 1 else first + size)..entries.lastIndex
            else -> (if (first == null) current - 1 else first - 1) downTo 0
        }
        return places.take(limit).map { HistoryStep(entries[it].title.orEmpty(), entries[it].address, it - current, entries[it]) }
    }

    /** A row of the engine's own, which has another mark, is named by its address. */
    internal fun has(step: HistoryStep) = entries.getOrNull(current + step.offset).let { it === step.entry || step.entry !is PageEntry && it?.address == step.address }

    internal companion object {
        /** [came] is what [asked] brings by itself: over https too, which is tried first. */
        fun isOf(asked: String, came: String) = came == asked || came == HttpsFirst.of(asked)

        private const val NOWHERE = ""

        /** `content::kMaxSessionHistoryEntries` of Chromium. */
        private const val MOST_OF_THE_ENGINE = 50

        /** As on the iPhone: `DefaultCapacity` of WebKit's `WebBackForwardList`. */
        private const val MOST = 100
    }
}
