package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.BlockedLoad
import com.plainbrowser.core.browsercore.BlockedTracker
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.PageOrigin
import com.plainbrowser.core.browsercore.PageTrackers
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Clock
import kotlin.time.Instant

/** What the Privacy Report counts on the page that is there. */
data class TrackersOfPage(val all: PageTrackers, val page: PageOrigin) {
    /** Those of the page that a screen names by [state]. Until a load has brought its page, and once it failed, these are of the page before, also within one site. */
    fun on(state: PageState): PageTrackers? = all.takeIf { !state.isOnItsWay && state.failure == null && state.address?.let { PageOrigin.of(it).address } == page.address }

    override fun toString() = "TrackersOfPage"
}

/**
 * For the profile's record: trackers that a page of [host] had not had before.
 *
 * @property trackers each with the time it was stopped last. Whoever clears the record after that has cleared it too.
 */
class StoppedTrackers(val trackers: Map<String, Instant>, val host: String)

/**
 * Counts the trackers of a view's pages [P]. A page is counted from nothing; one that comes back from the engine's cache goes on where it was. Main thread, but for [stopped].
 *
 * @param isPrivate the counting ends with the view. That of a regular tab goes on until all that was stopped is recorded
 * @param beside runs something away from the main thread, one after the other
 * @param main brings something back to it
 * @param judge names the tracker of each load that was stopped on a page, or null; runs [beside]
 * @param show the count of the page that is there
 * @param record each tracker of a page once, also when that page has gone meanwhile, or the view
 */
class PageTrackerCount<P : Any>(
    private val lineage: PageLineage, private val isPrivate: Boolean, private val later: Later, private val beside: (() -> Unit) -> Unit, private val main: (() -> Unit) -> Unit,
    private val judge: (List<BlockedLoad>, PageOrigin) -> List<BlockedTracker?>, private val now: () -> Instant = Clock.System::now,
    private val show: (TrackersOfPage) -> Unit, private val record: (StoppedTrackers) -> Unit,
) {
    private class Stop(val load: BlockedLoad, val at: Instant)

    private class Document(val origin: PageOrigin) {
        val seen = HashSet<String>()
        var waiting = emptyList<Stop>()
        var trackers = PageTrackers()

        /** False: the rules refuse the page. Null: they have not said it yet, and what is stopped on it waits. */
        var stays: Boolean? = null

        fun add(stop: Stop): Boolean {
            if (stays == false || seen.size >= FixedChoices.blockedLoadsPerPage || !seen.add(stop.load.address)) return false
            waiting = waiting + stop
            return true
        }
    }

    /** What another thread was given to do. That holds only this, and this nothing once the counting is over. */
    private class Errand(work: () -> Unit) {
        private val work = AtomicReference<(() -> Unit)?>(work)
        fun run() { work.getAndSet(null)?.invoke() }
        fun letGo() = work.set(null)
    }

    private var current = Document(PageOrigin.unknown)

    /** The page on its way has begun to load things before the engine says that it is there. */
    private class Next(val page: PageLineage.Loader) { val document = Document(page.origin) }
    private var next: Next? = null

    /** Also those that are asleep in the engine's cache for Back, the last one used at the end. */
    private val pages = LinkedHashMap<P, Document>()
    private val errands = HashSet<Errand>()
    private var wait: Later.Cancel? = null
    private var isOver = false

    init { lineage.moved = ::moved }

    /** Any thread. */
    fun stopped(load: BlockedLoad, headers: Map<String, String>) {
        val at = now()
        lineage.pageOf(headers)?.let { stopped(load, at, it) }
    }

    /** What this thread knows of the page may be over by now. */
    internal fun stopped(load: BlockedLoad, at: Instant, of: PageLineage.Loader) {
        val isNew = synchronized(this) {
            // In the lock with what follows: a stop that came after the last ones were taken would wait for ever.
            if (isOver) return
            val document = documentOf(of)
            document.origin.address == of.origin.address && document.add(Stop(load, at))
        }
        if (isNew) send(main, ::waits)
    }

    private fun documentOf(of: PageLineage.Loader): Document {
        settle()
        if (!of.isSame(lineage.coming)) return current
        return (next ?: Next(of).also { next = it }).document
    }

    /** Before the lineage hears of it. [judged] shows its count. @param page the engine's own, and null where it has none */
    fun committed(address: String, page: P?) {
        val origin = PageOrigin.of(address)
        val before = synchronized(this) {
            settle()
            val before = current
            val kept = page?.let(pages::remove)
            val came = next?.document?.takeIf { kept == null && it.origin.address == origin.address }
            if (came == null) giveBack()
            next = null
            current = kept ?: came ?: Document(origin)
            if (page != null) pages[page] = current
            if (pages.size > FixedChoices.trackerPagesKept) pages -= pages.keys.first()
            before
        }
        // Nobody may ever come back to it.
        judgeWaiting(before)
    }

    /** [PageDecisions.Page.judged]. A page that is refused has no count, and nothing of it is recorded. */
    fun judged(stays: Boolean?) {
        synchronized(this) {
            current.stays = stays
            if (stays == false) {
                current.waiting = emptyList()
                current.trackers = PageTrackers()
            }
        }
        show(TrackersOfPage(if (stays == true) current.trackers else PageTrackers(), current.origin))
        waits()
    }

    /** Another page is on its way, or none. Any thread. */
    private fun moved() {
        val hasMore = synchronized(this) { next != null && run { settle(); current.waiting.isNotEmpty() } }
        if (hasMore) send(main, ::waits)
    }

    /** It will not come back. */
    fun gone(page: P) { synchronized(this) { pages -= page } }

    /** What was stopped before this is recorded, and what is stopped after it is nobody's. Of a private tab nothing is, and nobody holds its page any more. */
    fun close() {
        wait?.cancel()
        synchronized(this) {
            isOver = true
            giveBack()
            if (isPrivate) errands.forEach { it.letGo() }
        }
        judgeWaiting(current)
    }

    /** [next] is the page on its way, or nothing. */
    private fun settle() { if (next?.page?.isSame(lineage.coming) == false) giveBack() }

    /** What was taken for the next page's was of the one that is there, if the next one never came. */
    private fun giveBack() {
        val over = next?.document ?: return
        next = null
        if (over.origin.address == current.origin.address) over.waiting.forEach { val _ = current.add(it) }
    }

    /** They are judged together: a page asks for its trackers in a burst. */
    private fun waits() {
        if (isOver || wait != null || synchronized(this) { current.stays != true || current.waiting.isEmpty() }) return
        wait = later.after(FixedChoices.blockedLoadBatchDelay) {
            wait = null
            judgeWaiting(current)
        }
    }

    private fun judgeWaiting(document: Document) {
        val stops = synchronized(this) { if (document.stays == true) document.waiting.also { document.waiting = emptyList() } else emptyList() }
        if (stops.isEmpty()) return
        send(beside) {
            val blocked = judge(stops.map { it.load }, document.origin).zip(stops) { tracker, stop -> tracker?.let { it to stop.at } }.filterNotNull()
            if (blocked.isNotEmpty()) send(main) { count(blocked, document) }
        }
    }

    private fun send(by: (() -> Unit) -> Unit, work: () -> Unit) {
        lateinit var errand: Errand
        errand = Errand work@{
            synchronized(this) {
                errands -= errand
                // The end came after this thread had taken the work.
                if (isOver && isPrivate) return@work
            }
            work()
        }
        synchronized(this) {
            // Together with the next line, or the end comes between them and lets go of all but this one.
            if (isOver && isPrivate) return
            errands += errand
        }
        by(errand::run)
    }

    private fun count(blocked: List<Pair<BlockedTracker, Instant>>, document: Document) {
        // Refused meanwhile.
        if (document.stays == false) return
        val trackers = blocked.map { it.first }
        val new = document.trackers.newIn(trackers).associateWith { name -> blocked.filter { it.first.tracker == name }.maxOf { it.second } }
        document.trackers += trackers
        if (new.isNotEmpty()) record(StoppedTrackers(new, document.origin.host.orEmpty()))
        if (!isOver && document === current && document.stays == true) show(TrackersOfPage(document.trackers, document.origin))
    }
}
