package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.AppLinkRedirects
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.PageEntry
import com.plainbrowser.core.browsercore.Profile
import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.core.browsercore.RateLimiter
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.dialogLimit
import com.plainbrowser.core.browsercore.dialogWindow
import com.plainbrowser.core.browsercore.externalAppLimit
import com.plainbrowser.core.browsercore.externalAppWindow
import com.plainbrowser.core.browsercore.popupLimit
import com.plainbrowser.core.browsercore.popupWindow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Main thread. */
interface TabVisits {
    /** Once for each page that the person came to, before the tab says that its load has ended. The title may be empty. */
    fun visited(address: String, title: String)

    /** The page at [address] has another title now, never an empty one. */
    fun named(address: String, title: String)
}

/**
 * One tab, as the engine has it: the state of its page and the person's commands. [EnginePool] makes it. It stays when its view goes; its address and title bring
 * the page back. Main thread.
 */
class EngineTab internal constructor(val id: TabID, private val pool: EnginePool, address: String?, title: String, isListed: Boolean, isKnown: Boolean = true, internal val profile: ProfileID = Profile.defaultID, val isPrivate: Boolean = false, /** The tab whose page opened this one. */ val opener: TabID? = null, isByItself: Boolean = false) {
    /** Its pages, whether a view has them or not. */
    internal val history = TabHistory()
    private val page = MutableStateFlow(PageState(address, title))
    val state: StateFlow<PageState> = page.asStateFlow()

    // What its pages may do in a while. The tab's, as on the iPhone: a view that goes and comes back begins no new count.
    internal val dialogs = RateLimiter(FixedChoices.dialogLimit, FixedChoices.dialogWindow, pool.clock)
    internal val ownPopups = TabPopups(isByItself)
    internal val popups = RateLimiter(FixedChoices.popupLimit, FixedChoices.popupWindow, pool.clock)
    internal val outsideQuestions = RateLimiter(FixedChoices.externalAppLimit, FixedChoices.externalAppWindow, pool.clock)

    private val level = MutableStateFlow(Tier.Discarded)
    val tier: StateFlow<Tier> = level.asStateFlow()

    private val part = MutableStateFlow(0.0)

    /** How much of its load is there, from 0 to 1. A flow of its own: it changes many times in a load, and [state] a few times. */
    val progress: StateFlow<Double> = part.asStateFlow()

    /** Its page's process ended while it was on screen. Until it is loaded again nothing shows but the ground. */
    private val dead = MutableStateFlow(false)
    val hasDied: StateFlow<Boolean> = dead.asStateFlow()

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

    internal fun visited(address: String, title: String) {
        isKnown = true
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

    /** The person wants something else. */
    private fun goesOn() { redirects = null }

    fun load(address: String) {
        goesOn()
        isNobodys = false
        pool.load(this, address)
    }
    internal fun source() = pool.viewOf(this)?.source()
    fun stop() {
        goesOn()
        pool.stop(this)
    }
    fun reload() {
        goesOn()
        pool.reload(this)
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
        val own = pool.viewOf(this)?.historySteps(forward, limit).orEmpty().takeIf { history.isEngines }.orEmpty()
        return own + history.beyond(forward, limit - own.size)
    }

    /** Goes to a pick from that list. Nothing when the list has changed since it was read: the row named one page, and a different one must never open. */
    fun go(step: HistoryStep) {
        if (step.entry !is PageEntry) command { it.go(step) } else if (history.has(step)) step(step.offset)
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
        page.value = next.copy(canGoBack = state.canGoBack || history.canGoBack, canGoForward = history.canGoForward)
    }

    private fun PageState.reaching() = copy(canGoBack = history.canGoBack, canGoForward = history.canGoForward)

    internal fun goingTo(address: String) {
        if (!page.value.isLoading) {
            last = page.value
            part.value = 0.0
        }
        page.value = page.value.copy(address = address, title = "", isLoading = true, isOnItsWay = true, security = PageSecurity.None, ground = null, isExpired = false).reaching()
    }

    /** Nothing brings back the page that the tab has come to. */
    internal fun expired() {
        val entry = history.here ?: return
        // No number of a view, so that it counts as another page than any of them.
        page.value = PageState(entry.address, entry.title.orEmpty(), isExpired = true, arrival = -1 - maxOf(page.value.arrival, 0)).reaching()
        last = page.value
        part.value = 0.0
    }

    /** Its page is on its way, and nobody knows its address yet. */
    internal fun opens() { page.value = page.value.copy(isLoading = true) }

    /** @param hadBegun a load that never went out leaves the tab as it was */
    internal fun stopped(hadBegun: Boolean) { page.value = if (hadBegun) page.value.copy(isLoading = false, isOnItsWay = false) else last }

    internal fun progressed(value: Double) { part.value = value }

    internal fun put(tier: Tier) {
        level.value = tier
        if (tier != Tier.Discarded) return
        // A page that was on its way ends with the view: the tab is on the one that it showed.
        val shown = history.here?.takeIf { !history.isNext }
        if (!page.value.isExpired) page.value = PageState(shown?.address ?: page.value.address, if (shown == null || shown.address == page.value.address) page.value.title else shown.title.orEmpty()).reaching()
        part.value = 0.0
        last = page.value
    }

    internal fun died(isDead: Boolean) { dead.value = isDead }
}
