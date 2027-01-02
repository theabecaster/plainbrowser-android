package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.AppLinkRedirects
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.LoadFailure
import com.plainbrowser.core.browsercore.PageEntry
import com.plainbrowser.core.browsercore.PageFoot
import com.plainbrowser.core.browsercore.PageOrigin
import com.plainbrowser.core.browsercore.PageStorage
import com.plainbrowser.core.browsercore.PermissionSite
import com.plainbrowser.core.browsercore.Profile
import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.core.browsercore.RateLimiter
import com.plainbrowser.core.browsercore.SitePermission
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TabRestorationState
import com.plainbrowser.core.browsercore.crashReloadLimit
import com.plainbrowser.core.browsercore.crashWindow
import com.plainbrowser.core.browsercore.dialogLimit
import com.plainbrowser.core.browsercore.dialogWindow
import com.plainbrowser.core.browsercore.externalAppLimit
import com.plainbrowser.core.browsercore.externalAppWindow
import com.plainbrowser.core.browsercore.lostPermissionWait
import com.plainbrowser.core.browsercore.popupLimit
import com.plainbrowser.core.browsercore.popupWindow
import kotlin.coroutines.resume
import kotlin.time.Duration
import kotlin.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/** Main thread. */
interface TabVisits {
    /** Once for each page that the person came to, before the tab says that its load has ended. The title may be empty. */
    fun visited(address: String, title: String)

    /** The page at [address] has another title now, never an empty one. */
    fun named(address: String, title: String)

    /** Also when the tab has been closed since. */
    fun stopped(trackers: StoppedTrackers) {}
}

/**
 * One tab, as the engine has it: the state of its page and the person's commands. [EnginePool] makes it. It stays when its view goes; its address and title bring
 * the page back. Main thread.
 */
class EngineTab internal constructor(val id: TabID, private val pool: EnginePool, address: String?, title: String, isListed: Boolean, isKnown: Boolean = true, isAwaited: Boolean = false, internal val profile: ProfileID = Profile.defaultID, val isPrivate: Boolean = false, /** The tab whose page opened this one. */ val opener: TabID? = null, isByItself: Boolean = false, /** The site of that page, as it was then. */ openerSite: String? = null) {
    /**
     * Of the page that is there, `PageQuestion.siteOf`. Until the first one comes the window is empty, and the page that opened it can write into it. An address that is
     * only on its way, or that failed, says nothing: the page before it may be there still.
     */
    internal var site = openerSite
        private set
    private var isEmpty = true

    /** In whose name a page of this tab says something: of the frame at [site], else of the page around it. Null: nobody can tell. */
    fun speaker(site: String?): String? = site ?: this.site

    /** A document at [address] is there. */
    internal fun holds(address: String) {
        if (isEmpty && address == "about:blank") return
        isEmpty = false
        site = PageQuestion.siteOf(address)
    }

    /** Its pages, whether a view has them or not. */
    internal var history = TabHistory(
        // An address that a page made for itself brings nothing back. If its file says no more, the tab stands on a page that is gone.
        if (isAwaited && address != null && LocalAddress.isMadeByPage(address)) listOf(PageEntry(address, title.ifEmpty { null }, PageEntry.Kind.Local)) else emptyList(),
    )
        private set
    private val ownEntry = history.here?.address

    val file = TabFile(isAwaited)

    init { file.standing = address?.let { PageStep(PageStep.Way.Load, entry = TabHistory.Mark(it), address = it) } }

    /** What is on its way now, after something has come or ended. */
    internal fun isStillWanted() { file.ahead.let { if (it == null) { val _ = history.cameToNothing() } else history.isOnTheWayTo(it.entry) } }

    /** What its page told of itself, for the next view. */
    internal var kept: PageKept? = null
        // A tab without a view hears of no clear.
        get() {
            if (keptSince != pool.clearsOf(this)) field = field?.run { PageKept(address, scroll, storage = null, at) }
            return field
        }
        private set(value) {
            field = value
            keptSince = pool.clearsOf(this)
        }
    private var keptSince = 0

    /** Hears that [restoration] may have another answer now. Often: whoever writes waits for a rest. */
    var changes: (() -> Unit)? = null

    /** The number that goes with what a page keeps in this moment: another once website data was cleared. */
    var clears: () -> Long? = { null }

    /** Whether nothing was cleared since that number. */
    var isUncleared: (Long?) -> Boolean = { true }

    /** That of the `sessionStorage` in the last [restoration]. */
    val keptAt: Long? get() = kept?.at

    internal fun placed(place: PagePlace, origin: String, isAsked: Boolean) {
        val address = history.shown?.address ?: return
        // The next page may speak before the engine says that it is there.
        if (PageKept.originOf(address) != origin) return
        // Without a word of it, it is as it was. The same values are as old as they were: a clear in between counts for them.
        val before = kept?.takeIf { it.storage?.address == origin && (place.storage == null || place.storage == it.storage.values) }
        // Of the old profile, and the number that goes with it is the new one already.
        val storage = if (pool.isChanging(this)) null else if (before != null) before.storage else place.storage?.let { values -> PageStorage(origin, values).takeIf { values != NOTHING } }
        kept = PageKept(address, place.scroll, storage, if (before != null) before.at else clears())
        if (!isAsked) changes?.invoke()
    }

    /** What the page that is loaded at [address] gets back: only the one that the tab was on, and not one that somebody asks for anew. */
    internal fun keptFor(address: String): PageKept? {
        if (history.isNext || history.place != history.current || history.here?.address != address) return null
        val own = kept ?: return null
        return PageKept(address, own.scroll.takeIf { own.address == address }, own.storage?.takeIf { PageKept.originOf(address) == it.address && isUncleared(own.at) }, own.at).also { kept = it }
    }

    /** The return that was to get it came to nothing. A later load is one that somebody asked for. */
    internal fun keepsNothing() { kept = null }

    /** @param isBack it is the page that got back what is kept */
    internal fun hasAnotherPage(isBack: Boolean) {
        documents++
        if (!isBack || kept?.address != history.shown?.address) kept = null
        if (owed?.isOnItsWay == true) owed = null
    }

    /**
     * What brings the tab back: the page that it shows, and not one that is on its way, which might be a download or never come (iOS: `Slot.committed`). Null while there
     * is nothing but an address.
     */
    fun restoration(): TabRestorationState? {
        pool.tellList(this)
        val here = history.shown ?: return null
        val own = kept?.takeIf { here.kind == PageEntry.Kind.Page }
        return TabRestorationState(
            LocalAddress.stored(here.address), here.title, own?.scroll?.takeIf { own.address == here.address },
            history.entries.map { it.copy(address = LocalAddress.stored(it.address)) }, history.place,
            own?.storage?.takeIf { PageKept.originOf(it.address) == PageKept.originOf(here.address) },
        )
    }

    /** The address and the title that the stored tab gets: those of the page that it shows, as in [restoration]. Before its first page, what was asked for. */
    fun stored(): Pair<String?, String> {
        val now = page.value
        val shown = shownEntry() ?: return now.address?.let(LocalAddress::stored) to now.title
        return LocalAddress.stored(shown.address) to shown.title.orEmpty()
    }

    /** Null: [page] itself says more of it, or there was none yet. */
    private fun shownEntry() = page.value.let { now -> history.shown?.takeIf { now.isOnItsWay || it.address != now.address } }

    /** The page that it shows answered a form. */
    val isAtForm get() = history.shown?.kind == PageEntry.Kind.Form

    /** As [restoration], once the page that is there has told its place, or has not within [limit]. */
    suspend fun freshRestoration(limit: Duration): TabRestorationState? {
        val _ = withTimeoutOrNull(limit) { suspendCancellableCoroutine { wait -> pool.askPlace(this@EngineTab) { if (wait.isActive) wait.resume(Unit) } } }
        return restoration()
    }

    /** Its file takes long: its page may come by the address. */
    fun waitsNoLonger() {
        file.waitsNoLonger()
        pool.isBack(this)
    }

    /** As [comesBack]: its file is there, and does not open. */
    fun cannotRead(): Boolean {
        file.cannotBeRead()
        pool.isBack(this)
        return file.mayWrite && file.hasPage
    }

    /**
     * What its file said, or null if that says nothing. Without a page of its own the tab is now as the file has it, and its page comes, or what was asked for meanwhile. The
     * file counts for more than the address that the tab was made with, which says neither what kind of page that was nor which one of the list. The pages that the tab
     * has by now stay as they are: those of the file come before and behind them, and nothing loads again.
     *
     * @param at the number of [clears] as it was read
     * @return the tab has something that its file has not
     */
    fun comesBack(state: TabRestorationState?, at: Long? = clears()): Boolean {
        if (file.mayWrite) return false
        file.isRead()
        if (state != null && state.entries.isNotEmpty()) {
            if (!file.hasPage) isAsBefore(state, at) else {
                file.knows(history.comesInto(state.entries, state.current, file.standIn ?: ownEntry))
                isStillWanted()
            }
            tell(page.value.reaching())
        }
        pool.isBack(this)
        return file.hasPage
    }

    private fun isAsBefore(state: TabRestorationState, at: Long?) {
        history = TabHistory(state.entries, state.current)
        file.knows(history::markOf)
        val here = checkNotNull(history.here)
        if (state.scroll != null || state.storage != null) kept = PageKept(here.address, state.scroll, state.storage, at)
        last = PageState(here.address, here.title ?: state.title.orEmpty()).reaching()
        val coming = file.coming
        when {
            // Also when there was no room for its view yet: the page is then loaded once the tab shows.
            coming != null -> history.isOnTheWayTo(coming.entry)
            page.value.failure == null -> page.value = last
            // One that failed stays to be seen. Back leads to the pages of the file by now.
            file.failed?.entry?.let(history::failedAt) == true -> page.value = page.value.copy(address = history.here!!.address)
        }
    }

    private val page = MutableStateFlow(PageState(address, title))
    val state: StateFlow<PageState> = page.asStateFlow()

    /** A page that the tab has shown. [document] counts those that came since the tab was made. 0: it is from before. */
    internal class ShownPage(val address: String, val document: Int) {
        /** Neither loaded again nor under another address that it gave itself. */
        fun isOther(than: ShownPage) = address != than.address && (document == 0 || document != than.document)
    }
    private var documents = 0

    /** The one that the picture of the tab is of. Null: it has none. A stored tab may have one, of the page that it was left at. */
    internal var pictured: ShownPage? = address?.takeIf { isKnown && isListed }?.let { ShownPage(it, 0) }

    /** The page that the tab shows, as [stored] names it. */
    internal val shownPage get() = (shownEntry()?.address ?: page.value.address)?.let { ShownPage(it, documents) }

    private fun tell(next: PageState) {
        page.value = next
        val before = pictured ?: return
        val now = shownPage ?: return
        if (!before.isOther(now)) pictured = now
        else {
            pictured = null
            pool.losesPicture(this)
        }
    }

    // What its pages may do in a while. The tab's, as on the iPhone: a view that goes and comes back begins no new count.
    internal val dialogs = RateLimiter(FixedChoices.dialogLimit, FixedChoices.dialogWindow, pool.clock)
    internal val ownPopups = TabPopups(isByItself)
    internal val popups = RateLimiter(FixedChoices.popupLimit, FixedChoices.popupWindow, pool.clock)
    internal val outsideQuestions = RateLimiter(FixedChoices.externalAppLimit, FixedChoices.externalAppWindow, pool.clock)
    internal val crashes = RateLimiter(FixedChoices.crashReloadLimit, FixedChoices.crashWindow, pool.clock)

    private val level = MutableStateFlow(Tier.Discarded)
    val tier: StateFlow<Tier> = level.asStateFlow()

    private val part = MutableStateFlow(0.0)

    /** How much of its load is there, from 0 to 1. A flow of its own: it changes many times in a load, and [state] a few times. */
    val progress: StateFlow<Double> = part.asStateFlow()

    private val held = MutableStateFlow(0)

    /** So many pop-ups did the page that is there want to open without a tap. */
    val heldPopups: StateFlow<Int> = held.asStateFlow()

    internal fun holds(popups: Int) { held.value = popups }

    private val counted = MutableStateFlow<TrackersOfPage?>(null)

    /** The trackers that were stopped on the page that is there, whatever is on its way. In memory, and gone with the page. */
    val trackers: StateFlow<TrackersOfPage?> = counted.asStateFlow()

    internal fun counts(trackers: TrackersOfPage) { counted.value = trackers }

    internal fun stopped(trackers: StoppedTrackers) { if (isListed) visits?.stopped(trackers) }

    /** The process of its page ended on screen once more than Plain loads it again by itself. Until somebody does, it has no page. */
    private val dead = MutableStateFlow(false)
    val hasDied: StateFlow<Boolean> = dead.asStateFlow()

    /**
     * There was something to see in this tab once: a page, or what its opener wrote into the empty window. A window that was opened for a link out of Plain or for a file has
     * shown nothing, and closes. Its address says too little: `about:blank` may be written into, and a page that failed leaves its own.
     */
    var hasShown = isKnown && address != null
        internal set

    /** False for the page of the post viewer: it is in no list, and nothing of it is written down. */
    var isListed = isListed
        private set

    /** Open as Tab: from here on it is a tab like any other, and what it shows is a visit. */
    fun adopt() {
        if (isListed) return
        isListed = true
        unlisted?.let { (address, title) -> visits?.visited(address, title) }
        unlisted = null
    }

    /** Hears what history is to know. The page of a post is told once it is listed. */
    var visits: TabVisits? = null

    /** The page that [adopt] tells, with its title. */
    private var unlisted: Pair<String, String>? = null

    /** History has the page of its address, or need not have it: when the page is loaded anew for this tab, it is no visit. */
    internal var isKnown = isKnown

    /** The page that history has, also while another one was asked for that never came. */
    internal var lastVisited = address?.takeIf { isKnown }
        private set

    internal fun visited(address: String, title: String) {
        isKnown = true
        lastVisited = address
        if (isListed) visits?.visited(address, title) else unlisted = address to title
    }

    internal fun named(address: String, title: String) {
        if (isListed) visits?.named(address, title) else if (unlisted?.first == address) unlisted = address to title
    }

    /** For good: nothing brings it back, and a tab that is opened again with its [id] is another one. */
    internal var isClosed = false

    /** No person asked for its page, until that is there or they do. */
    internal var isNobodys = isByItself

    /** The redirects of the load that is under way, while they are offered to apps. */
    internal var redirects: AppLinkRedirects? = null

    /** The page that this tab was made for came from another app, and none has taken it: where its servers send it on to is offered too. Before its load. */
    fun offersRedirects() { redirects = state.value.address?.let { AppLinkRedirects(it, closesTab = true) } }

    /** The person wants something else. Its view may hear of it later, or another one. */
    private fun goesOn() {
        redirects = null
        scrolls?.pageLeaves()
    }

    fun load(address: String) {
        goesOn()
        isNobodys = false
        pool.load(this, address, isPersons = true)
    }
    internal fun source() = pool.viewOf(this)?.source()?.run { PageSource(address, userAgent, pool.cookiesOf(this@EngineTab, cookies)) }

    /** [EngineView.askFoot] of the page that is there. */
    fun askFoot(covered: Int, then: (PageFoot) -> Unit) { pool.viewOf(this)?.askFoot(covered, then) }

    /** Null: it has no page to search. */
    fun find(found: (Found?) -> Unit, ended: () -> Unit): PageFind? = pool.viewOf(this)?.find(found, ended)
    fun stop() {
        goesOn()
        pool.stop(this)
    }
    fun reload() = reload(isPersons = true)
    private fun reload(isPersons: Boolean) {
        goesOn()
        pool.reload(this, isPersons = isPersons)
    }

    /** For a pull: what stands at its top stays there. All that is no page of its own address goes the way of [reload]. */
    fun reloadAtTop() {
        goesOn()
        pool.reload(this, isAtTop = true)
    }

    internal val given = PageGrants()

    /** [site] may not have it any more. A form is not sent again for that, and its page stays unless it was given just this. */
    internal fun losesPermission(permission: SitePermission, site: String) {
        val one = site to permission
        given.loses(one)
        val isHere = state.value.address?.let { PermissionSite.of(it, it) } == site
        when {
            one in given && (file.wanted != null || !file.isLeaving && (isAtForm || !isHere || state.value.failure?.isOverPage == true)) -> goes(given.here)
            else -> {
                if (one in given) waits(given.here)
                if (isHere && !isAtForm && !file.isLeaving) reload(isPersons = false)
            }
        }
    }

    /** The next page may not come. One wait for each document, from the first thing that it lost. */
    private fun waits(document: PageGrants.Document) {
        if (document.wait != null) return
        val mine = Any()
        document.wait = mine
        pool.after(FixedChoices.lostPermissionWait) {
            if (document.wait !== mine) return@after
            document.wait = null
            goes(document)
        }
    }

    /** What Plain has asked for since is asked for once more. */
    private fun goes(document: PageGrants.Document) {
        if (given.here !== document || !document.hasToGo) return
        if (file.wanted != null) pool.endsUnder(this) else pool.ends(this)
    }

    /** Nothing takes the place of the page that is there, and it has something still that was taken from it: it goes now. */
    internal fun endsIfLost() {
        val document = given.here
        // Not in the middle of the engine's word that the load has ended, or that the page came back.
        if (document.hasToGo) pool.afterFrame { if (!file.isLeaving) goes(document) else if (given.here === document && document.hasToGo) waits(document) }
    }

    private class Owed(val site: PageOrigin) {
        /** A load that began after the choice: its page has it. One that comes to nothing leaves the page without it. */
        var isOnItsWay = false
        /** The reload was asked for during that load. */
        var isDue = false
    }
    private var owed: Owed? = null

    /** The person chose something for [site] that the page on screen does not have yet. Any page that begins to load now has it. */
    fun owesReload(site: PageOrigin) { owed = Owed(site) }

    /** Once, by whichever window comes first; behind the lock of the private tabs not at all, and the window that shows the page after that asks again. A stopped page loads anew, as by Open Anyway: a form is not sent again, and a reload of its entry would do nothing. */
    fun reloadOwed() {
        val owed = owed ?: return
        if (pool.isLocked(this)) return
        owed.isDue = owed.isOnItsWay
        if (owed.isDue) return
        val now = state.value
        if (PageOrigin.of(now.address.orEmpty()).address != owed.site.address) return run { this.owed = null }
        owed.isOnItsWay = true
        // The page that is there would take the place of the one on its way.
        if (now.isOnItsWay) return pool.loadComingAgain(this)
        // One that was stopped before its page was there is repeated as what it was. Neither way the person goes on to another page.
        now.failure?.takeIf { it.reason == LoadFailure.BlockedByPlain && file.failed == null }?.let { pool.load(this, it.address) } ?: reload(isPersons = false)
    }

    fun goBack() = step(-1)
    fun goForward() = step(1)

    private fun step(by: Int) {
        goesOn()
        pool.step(this, by)
    }

    private fun command(act: (EngineView) -> Unit) {
        goesOn()
        pool.command(this, act)
    }

    /** Reload Without Cache. */
    fun reloadFromOrigin() {
        goesOn()
        pool.reload(this, isFromOrigin = true)
    }

    /** The pages Back (or Forward) can reach, nearest first: what a long press on the button lists. */
    fun historySteps(forward: Boolean, limit: Int = FixedChoices.historyMenuLimit): List<HistoryStep> {
        val own = pool.viewOf(this)?.historySteps(forward, limit).orEmpty().take(history.engines(forward))
        for (step in own) step.mark = history.mark(step.offset)?.takeIf { it.address == step.address }
        return own + history.beyond(forward, limit - own.size)
    }

    /** Goes to a pick from that list. Nothing when the list has changed since it was read: the row named one page, and a different one must never open. */
    fun go(step: HistoryStep) {
        // A view that ended since has taken its list along: the row is then one of ours.
        val isOurs = step.entry !is PageEntry && !history.isInEngine(step.offset) && step.mark?.let(history::stepsTo) == step.offset
        if (step.entry !is PageEntry && !isOurs && !history.isUnanswered(step.offset)) command {
            file.moves(history.mark(step.offset))
            it.go(step)
        } else if (isOurs || history.has(step)) {
            // The list may get an error page by that, and the row's page is one step further.
            val entry = history.mark(step.offset)
            pool.settles(this)
            entry?.let(history::stepsTo)?.let(::step)
        }
    }

    /**
     * What it was before the load that is under way: the page of the time before, or nothing. It is what stays when the load comes to nothing in a view that never had a
     * page (iOS: `TabWebViewHandler`, `didFailProvisionalNavigation`, lines 340 to 345; `WebViewPool+Stop`, lines 83 to 86).
     */
    private var last = page.value

    /** @param wasAsked the view was told to load something. One that was not, as the warm one, says nothing about the tab. */
    internal fun follow(state: PageState, wasAsked: Boolean) {
        val next = when {
            // A window that a page opened loads before it has an address.
            state.address == null -> if (wasAsked && (!state.isLoading || opener != null)) state.copy(address = last.address, title = last.title) else return
            // The title that the tab had when it was left, until its page has one.
            state.isOnItsWay && state.address == page.value.address -> state.copy(title = page.value.title)
            else -> state
        }
        owed?.run {
            if (next.isLoading != page.value.isLoading) isOnItsWay = next.isLoading
            // Not in the middle of the engine's word that the load has ended.
            if (isDue && !isOnItsWay) pool.afterFrame { if (owed === this && isDue && !isOnItsWay) reloadOwed() }
        }
        // Under a failure without an entry lies the page before, if there was one.
        val isAlone = state.failure?.isOverPage == true && !hasShown
        tell(next.copy(canGoBack = state.canGoBack && !isAlone || history.canGoBack, canGoForward = history.canGoForward))
        endsIfLost()
        changes?.invoke()
    }

    private fun PageState.reaching() = copy(canGoBack = history.canGoBack, canGoForward = history.canGoForward)

    internal fun goingTo(address: String) {
        owed?.isOnItsWay = true
        if (!page.value.isLoading) {
            // A failure goes as soon as something else is wanted.
            if (page.value.failure == null) last = page.value
            part.value = 0.0
        }
        tell(page.value.copy(address = address, title = "", isLoading = true, isOnItsWay = true, security = PageSecurity.None, ground = null, isExpired = false).reaching())
    }

    /** Nothing brings back the page that the tab has come to. */
    internal fun expired() {
        val entry = history.here ?: return
        documents++
        // No number of a view, so that it counts as another page than any of them.
        tell(PageState(entry.address, entry.title.orEmpty(), isExpired = true, arrival = -1 - maxOf(page.value.arrival, 0)).reaching())
        last = page.value
        part.value = 0.0
        changes?.invoke()
    }

    /** Its page is on its way, and nobody knows its address yet. */
    internal fun opens() { tell(page.value.copy(isLoading = true)) }

    /** @param hadBegun a load that never went out leaves the tab as it was */
    internal fun stopped(hadBegun: Boolean) {
        file.stopped()
        // Whoever stops a load wants no other one now.
        owed?.run { isOnItsWay = false; isDue = false }
        tell(if (hadBegun) page.value.copy(isLoading = false, isOnItsWay = false) else last)
        endsIfLost()
    }

    internal fun progressed(value: Double) { part.value = value }

    /** Hears how its page is scrolled, while it is on the screen. */
    var scrolls: PageScrolls? = null

    /** Goes up with every load that begins, whoever sees the page. A move inside a document is none. */
    var loadsBegun = 0
        internal set

    internal fun put(tier: Tier) {
        level.value = tier
        if (tier != Tier.Discarded) return
        counted.value = null
        given.end()
        owed = null
        // A page that was on its way ends with the view: the tab is on the one that it showed.
        val shown = history.shown?.takeIf { !history.isNext }
        if (!page.value.isExpired) tell(PageState(shown?.address ?: (file.coming ?: file.standing)?.address ?: page.value.address, if (shown == null || shown.address == page.value.address) page.value.title else shown.title.orEmpty()).reaching())
        part.value = 0.0
        last = page.value
    }

    internal fun died(isDead: Boolean) { dead.value = isDead }

    /** The process of its page ended on screen. It loads again by itself, after the frame or as soon as somebody sees it ([EnginePool.comeAgain]). */
    internal var comesAgain = false

    private companion object {
        /** An empty `sessionStorage`. */
        const val NOTHING = "[]"
    }
}
