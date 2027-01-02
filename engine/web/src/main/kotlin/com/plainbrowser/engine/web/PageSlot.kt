package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.PressedElement
import com.plainbrowser.core.browsercore.SitePermission
import com.plainbrowser.core.browsercore.mediaStateGrace
import com.plainbrowser.engine.web.scripts.FrameDocument
import com.plainbrowser.engine.web.scripts.HeldPopup

/** One page view and what hangs on it. It is there only as long as the view. */
internal class PageSlot(factory: EngineFactory, profile: String, isPrivate: Boolean, private val later: Later, private val pool: EnginePool) : EngineViewEvents {
    /** Null for the warm one. */
    var tab: EngineTab? = null
        set(value) {
            field = value
            if (value != null) owner = value
        }

    /** [tab], also when the view has been closed. */
    private var owner: EngineTab? = null
    private val asks = PageAsks(pool.shell, { window?.isSeen == true }, ::shown)
    private val exits = PageExits(pool.clock, pool.shell, asks, ::shown)
    private val popups = HeldPopups(
        pool.clock, { tab?.ownPopups }, { pool.shell.popupSites.of(tab?.isPrivate == true) }, { shown() != null && window?.isSeen == true },
        { notice -> shown()?.let { pool.shell.heldBack(it, notice) } }, { address, isByItself -> pool.openHeld(this, address, isByItself) },
    )
    val page = factory.view(this, profile, isPrivate)

    /** The window in whose tree it stands. */
    var window: WindowEngines? = null
    var stand = Stand.Apart
        set(value) {
            val wasShown = field == Stand.Shown
            field = value
            if (wasShown != (value == Stand.Shown)) if (wasShown) {
                asks.disappeared()
                popups.disappeared()
            } else {
                isPictured = false
                asks.appeared()
            }
        }
    var pane = -1
    var isResting = false
    var isWaived = true
    var look = PageLook.Shown

    /** It has left the screen and still holds the keys, until this comes. */
    var leaving: Later.Cancel? = null
        set(value) {
            field?.cancel()
            field = value
        }
    val isLeaving get() = leaving != null
    var lastUse = 0L
    var lastShown = 0L

    private var use = PageUse()
    private var wasAsked = false
    private var isReturning = false
    var isLoading = false
        private set
    private var isOver = false

    /**
     * What ended a moment ago, each with its own time: a player is quiet between two songs, and must not lose its place for that. One of a kind, however often a page
     * begins and ends it: the script tells every change.
     */
    private val ended = HashMap<PageUse, Later.Cancel>()

    private fun does(what: (PageUse) -> Boolean) = what(use) || ended.keys.any(what)

    /** The page that opens this window, until the engine has put it into the view, and how many such windows this page has. Neither view may go before that: the engine still stands on both. */
    private var opening: PageSlot? = null
    private var windows = 0

    /** A window that a page opened has no address yet that could bring it back. */
    val isBusy get() = does { it.isBusy } || isLeaving || opening != null || windows > 0 || awaitsPage && tab?.opener != null || hasPicker || asks.holdsPage || isDownloading
    val hasPicker get() = asks.hasPicker
    val goesOnUnseen get() = does { it.goesOnUnseen }

    /** It may neither pause nor lose its process, and keeps the timers of the whole app while nobody sees a window. */
    val staysAwake get() = goesOnUnseen || tab?.let { pool.shell.isReadFrom(it.id) } == true

    /** A second try needs its tab as it is. */
    private val isDownloading get() = tab?.let { pool.shell.isDownloading(it.id) } == true

    /** The view has a page. Before its first one there is nothing to load again and nothing to look at. */
    var hasPage = false
        private set

    /** The address of the document that the view draws. Null: none, or the one that came last is not drawn yet. */
    var drawn: String? = null
        private set

    /** The last document that came, by its address and the number of its arrival. */
    private var came: Pair<String, Long>? = null

    /** Nothing says that it looks different since its last picture: no other document or address, no touch and no return to the screen. */
    var isPictured = false

    /** The last picture that was asked for, until it is there or has come to nothing. */
    var coming: Any? = null

    /** How many came. An address that a page writes over its own is none. */
    var documents = 0
        private set

    private fun drawsNothing() {
        came = null
        drawn = null
        documents++
    }

    private fun came(address: String, arrival: Long) {
        val last = came
        if (last == address to arrival) return
        isPictured = false
        // The page has only given itself another address.
        if (last != null && arrival > 0 && last.second == arrival) {
            came = address to arrival
            if (drawn != null) drawn = address
            return
        }
        drawsNothing()
        came = address to arrival
        val mine = documents
        page.whenDrawn {
            if (mine != documents || isOver) return@whenDrawn
            drawn = came?.first
            window?.parent?.drawsAnew(page)
        }
    }

    /** Also while its state speaks only of the next one: that was asked for before the first page came. */
    val isOnPage get() = hasPage || tab?.history?.hasPage == true

    /** There is something to see. The document that a window begins with is a page, and white, whatever the mode. */
    val showsPage get() = hasPage && !isEmpty
    private var isEmpty = false

    /** The page that is there can be looked at. A load that failed leaves the engine's own white, which lies under Plain's words. */
    val hasSight get() = showsPage && !hasFailed
    private var hasFailed = false

    /** `PageFailure.number` */
    private var brokeOffBy = 0

    /**
     * What is in the view was drawn before the eyes, or shown without the engine's word for it, or is on its way over such a page, which stays until the next one is drawn.
     * Else the view shows its own white or black, or the engine's error page. Only [loses] takes it back.
     */
    var hasDrawn = false
        private set

    fun wasDrawn() { hasDrawn = true }

    /** The document that is in the view gave its place to an empty one or to the engine's error page, or failed before it was drawn. What was drawn, asked for and counted for it is void. */
    private fun loses(tab: EngineTab) {
        hasDrawn = false
        window?.lost(tab, page)
        pool.settle()
    }

    /** Its first page is on the way. */
    val awaitsPage get() = !hasPage && isLoading

    override fun tapped() {
        if (hasPage) tab?.redirects = null
        hasTap = true
        exits.tapped()
        popups.tapped()
    }
    override fun placed(place: PagePlace, origin: String, isAsked: Boolean) { if (!isOver) tab?.placed(place, origin, isAsked) }
    override fun visited(address: String, title: String) { if (!isOver) tab?.visited(address, title) }
    override fun named(address: String, title: String) { if (!isOver) tab?.named(address, title) }
    override fun trackers(of: TrackersOfPage) { if (!isOver) tab?.counts(of) }
    override fun stopped(trackers: StoppedTrackers) { owner?.stopped(trackers) }
    override fun followsLink(navigation: Any?) {
        exits.wentOn()
        if (isLinkTapped) tab?.file?.linked(navigation)
        isLinkTapped = false
    }
    override fun triesLink(navigation: Any?) { if (!isOver) tab?.file?.triesLink(navigation) }
    override fun goesOn(navigation: Any?): Boolean {
        val tab = tab?.takeIf { !isOver } ?: return true
        val entry = tab.file.stepOf(navigation)?.entry
        if (entry == null || tab.history.isToBeAsked(entry)) {
            tab.file.goesOn(navigation)
            return true
        }
        tab.file.ends(navigation)
        val _ = tab.history.stepTo(entry)
        pool.isBackWithoutPage(this)
        return false
    }

    /** The last tap in the page has led to nothing yet. */
    private var hasTap = false
    private val isTapped get() = hasTap && exits.isRealTap

    /** The engine says of a link for seconds after a touch that a person touched the page, also when a script follows it. */
    private var isLinkTapped = false

    override fun begins(isByPage: Boolean, isInside: Boolean, isReload: Boolean, isStep: Boolean, isAgain: Boolean, navigation: Any?) {
        if (isOver) return
        // One inside the page is no other page, and the tap may still lead to one.
        if (isInside) return if (isByPage) Unit else tab?.file?.beginsInside(navigation, isStep) ?: Unit
        tab?.file?.begins(navigation, isByPage, isReload, isStep, isAgain, isTapped, tab?.history?.shown?.address)
        hasTap = false
        isLinkTapped = false
    }
    override fun documentHasGone(document: Any) { tab?.given?.gone(document) }
    override fun failed(navigation: Any?) { if (!isOver) tab?.file?.fails(navigation) }
    override fun cameToNothing(navigation: Any?) {
        val tab = tab?.takeIf { !isOver } ?: return
        tab.file.ends(navigation)
        tab.isStillWanted()
    }
    override fun leavesPlain(address: String, hasGesture: Boolean, isMainFrame: Boolean) {
        val tab = tab
        val isAllOfIt = tab?.hasShown == false && tab.opener != null
        exits.link(address, hasGesture, isMainFrame) { if (isAllOfIt) closeEmpty(tab) }
    }

    override fun appTakes(address: String, hasGesture: Boolean, isRedirect: Boolean, isSameLoad: Boolean): Boolean {
        if (!isRedirect) isLinkTapped = hasGesture && isTapped
        val tab = tab ?: return false
        val closesTab = isRedirect && tab.redirects?.closesTab == true
        if (!exits.appTakes(address, tab.state.value.address.takeIf { hasPage }, hasGesture, isRedirect, isSameLoad)) return false
        isLinkTapped = false
        // Nothing of this tab was ever there: it was made for the link.
        if (!tab.hasShown && (closesTab || tab.opener != null)) closeEmpty(tab)
        return true
    }

    /** A window for a link that led out of Plain: the iPhone opens none. Later, since the engine still stands on the view. */
    private fun closeEmpty(tab: EngineTab) {
        val _ = later.afterFrame { if (!isOver && !tab.hasShown) pool.shell.wantsToClose(tab) }
    }

    /** The file is there that this window was opened for. */
    fun fileCame() { tab?.takeIf { it.opener != null }?.let(::closeEmpty) }

    private fun shown() = tab?.takeIf { !isOver && stand == Stand.Shown }

    override fun <A> asks(question: PageQuestion<A>, answer: (A) -> Unit) = if (isOver) answer(question.unasked) else asks.ask(question, answer)
    override fun wants(permissions: List<SitePermission>, site: String, answer: (Boolean) -> Unit) = if (isOver) ({}).also { answer(false) } else asks.want(permissions, site, answer)
    /** Each document has a word of its own. The engine's error page is none to look at, also when the load goes on over it and no failure is told. */
    override fun pageHasGone(isErrorPage: Boolean) {
        asks.pageHasGone()
        val tab = tab?.takeIf { !isOver } ?: return
        tab.given.leaves()
        window?.another(tab)
        if (!isErrorPage) return
        hasFailed = true
        drawsNothing()
        // A page that was not drawn lies under such a cover already.
        if (hasDrawn) loses(tab)
    }
    fun asksNoMore() = asks.takeBack()
    fun endMessages() = asks.endMessages()

    /** Its window is made anew: what the page asks waits for the next one. */
    fun holdsQuestions() = asks.hold()
    val isHeld get() = asks.isHeld
    fun letsGo() = asks.letGo()
    override fun pressed(element: PressedElement) { shown()?.let { pool.shell.pressed(it, element) } }
    override fun opensWindow(): EngineView? = if (isOver || tab?.popups?.allows() != true) null else pool.openChild(this)
    override fun heldBack(document: FrameDocument, popup: HeldPopup) { if (!isOver) popups.heldBack(document, popup).also { countPopups() } }
    override fun began(document: FrameDocument) { if (!isOver) popups.began(document).also { countPopups() } }
    override fun ended(document: FrameDocument) = popups.ended(document).also { countPopups() }
    private fun countPopups() { tab?.holds(popups.held) }

    /** An address that was kept with its tab may answer with a file by now. Nobody asked for that. */
    override fun brings(file: PageFile) {
        val tab = tab ?: return
        if (isOver || isReturning && !hasPage) return
        pool.shell.brings(tab, file.wish(pool.groupOf(tab), pool.cookiesOf(tab, file.cookies)), file.mayAsk)
    }

    override fun closesWindow() { tab?.takeIf { !isOver && it.opener != null }?.let(pool.shell::wantsToClose) }

    /** The view is for a window that the page of [opener] opens. */
    fun opens(child: EngineTab, opener: PageSlot) {
        tab = child
        opening = opener
        opener.windows++
        opener.exits.handTapOn(exits)
        wasAsked = true
        isLoading = true
        child.opens()
    }

    /** The person does something with the tab, in Plain and not in its page. */
    fun commanded() {
        tab?.let(pool::wanted)
        asks.takeBack()
        exits.wentOn()
        hasTap = false
        isLinkTapped = false
    }

    fun stops() {
        asks.takeBack()
        hasTap = false
        page.stop()
    }

    fun load(address: String, isFromOrigin: Boolean, isReturn: Boolean, step: PageStep) {
        wasAsked = true
        isReturning = isReturn
        commanded()
        tab?.file?.loads(step)
        // It was for the load that this one takes the place of.
        if (givesBack) tab?.keepsNothing()
        val kept = if (hasPage) null else tab?.keptFor(address)
        givesBack = kept != null
        kept?.let(page::givesBack)
        when {
            tab?.isNobodys == true -> page.loadFromNobody(address)
            isFromOrigin -> page.loadFromOrigin(address, isReturn)
            else -> page.load(address, isReturn)
        }
    }

    /** The first word of its view. */
    private fun hasOpened() {
        opening?.windows--
        opening = null
    }

    /** The page that is on its way gets back what its tab kept of it. */
    private var givesBack = false

    override fun listed(list: List<PageHistory.Entry>, current: Int, isAnother: Boolean, isAsked: Boolean, isForm: Boolean?, hasFailed: Boolean, navigation: Any?, document: Any?) {
        val tab = tab?.takeIf { !isOver } ?: return
        val history = tab.history
        val before = history.shown?.address to history.place
        fun hasMoved() = before != history.shown?.address to history.place
        val step = if (isAnother || navigation != null) tab.file.stepOf(navigation) else null
        val isLanding = when {
            // To a place inside the page, for an entry that the engine has not.
            !isAnother -> history.run { step?.entry?.let { lands(it, list, current) } == true }
            step == null -> isAsked && history.landed(list, current)
            step.way == PageStep.Way.Reload -> history.returns(step.entry, list, current)
            else -> step.way == PageStep.Way.Load && history.lands(step.entry, list, current)
        }
        if (!isLanding) history.engineHas(list, current)
        if (isAnother) {
            val isIt = when {
                // What the entry is the list knows, unless its server sent it on.
                isLanding && step?.entry.let { it != null && TabHistory.isOf(it.address, list[current].address) } -> null
                // Loaded again, and its server sent it on: that is another page.
                step?.way == PageStep.Way.Reload && step.address != history.shown?.address -> isForm == true
                else -> isForm
            }
            list.getOrNull(current)?.let { history.cameIn(it.address, isIt, hasFailed) }
            tab.given.comes(document)
            // No answer to it was ever there. So the Reload of this failure asks for the address, as after one that left the page before.
            if (hasFailed && isForm == true && step?.way != PageStep.Way.Reload) tab.file.fails(navigation)
        }
        if (isLanding) page.letGoOfList()
        if (!isAnother) {
            if (step != null) tab.file.ends(navigation)
            return
        }
        val isFirst = !tab.file.hasPage
        tab.file.came(navigation, isAnother = isForm == true && step?.way != PageStep.Way.Reload || hasMoved())
        // What else is on its way for what it stands in for leads to it.
        if (isFirst && tab.file.standIn != null) {
            tab.file.knows { history.markOfShown }
            tab.isStillWanted()
        }
        // A finger on the page of before says nothing about this one.
        hasTap = false
        tab.hasAnotherPage(isBack = givesBack && !hasFailed)
        givesBack = false
    }

    override fun changed(state: PageState) {
        if (isOver) return
        exits.changed(state, tab)
        val tab = tab ?: return
        tab.file.shows(state.failure?.number)
        if (tab.file.failed?.entry?.let(tab.history::failedAt) == true) tab.isStillWanted()
        val wasBusy = isBusy
        val wasOpening = opening != null
        val hadSight = hasSight
        if (state.address != null && !state.isOnItsWay) {
            if (state.failure == null) tab.holds(state.address)
            hasPage = true
            tab.isNobodys = false
            hasFailed = false
            when (state.failure?.isOverPage) {
                // The document that a window begins with is no page.
                null -> if (state.isEmpty) drawsNothing() else came(state.address, state.arrival)
                // The engine's own error page is nobody's picture.
                false -> drawsNothing()
                // The page before is in the view still, whatever address failed.
                true -> Unit
            }
        } else if (state.address == null && !state.isLoading) {
            // A failure was all that it had, and that is over.
            hasPage = false
        }
        if (wasAsked && !state.isLoading && !state.isOnItsWay) {
            if (givesBack) tab.keepsNothing()
            givesBack = false
            if (tab.history.isLanding) page.letGoOfList()
            val _ = tab.history.cameToNothing()
            if (!hasPage) pool.isBackWithoutPage(this)
        }
        hasOpened()
        val wentOn = goesOnUnseen
        val wasAwake = staysAwake
        for (over in use.endedIn(state.use)) {
            ended.remove(over)?.cancel()
            ended[over] = later.after(FixedChoices.mediaStateGrace) {
                ended -= over
                pool.settle()
            }
        }
        use = state.use
        val hasTurned = isLoading != state.isLoading
        isLoading = state.isLoading
        // Also while the next one is on its way already.
        if (state.failure != null) hasFailed = true
        // The page broke off: nobody is left who could use an answer. Once, for what the next one asks is not its.
        state.failure?.takeIf { !it.isOverPage && it.number != brokeOffBy }?.let {
            brokeOffBy = it.number
            asks.takeBack()
        }
        isEmpty = state.isEmpty
        if (showsPage && !state.isCovered && state.failure == null) tab.hasShown = true
        tab.follow(state, wasAsked)
        if (hasTurned) {
            if (isLoading) tab.loadsBegun++
            shown()?.scrolls?.loads(isLoading)
        }
        if (if (hasDrawn) isEmpty || state.failure?.isOverPage == false else hadSight && !hasSight) loses(tab)
        if (hasSight || hasDrawn) window?.came(tab, isLoading) else if (!isLoading && (wasAsked || hasPage)) window?.cameToNothing(tab, page)
        // However it began: asked for by Plain, again, a step in the list, or by the page itself.
        if (isLoading) window?.loads(tab)
        if (wasOpening || wasBusy != isBusy || wentOn != goesOnUnseen || wasAwake != staysAwake) pool.settle()
    }

    override fun refused(address: String, isThere: Boolean, by: Any?) {
        if (isOver) return
        if (!isThere) tab?.file?.refused(by)
        if (hasPage && !isThere) return
        givesBack = false
        tab?.keepsNothing()
    }

    override fun progressed(value: Double) {
        if (!isOver) tab?.progressed(value)
    }

    override fun scrolled(from: Int, offset: Int, height: Int, width: Int) { shown()?.scrolls?.scrolled(from, offset, height, width) }
    override fun pulled(mayReload: Boolean?) { shown()?.scrolls?.pulled(mayReload) }
    override fun pullAnswered(mayReload: Boolean) { shown()?.scrolls?.pullAnswered(mayReload) }
    override fun pageLeaves() { shown()?.scrolls?.pageLeaves() }
    override fun reloadsNothing() { shown()?.scrolls?.loads(false) }

    override fun died() {
        if (!isOver) pool.died(this)
    }

    /** Only from [EnginePool]: it takes the view out of its window first. */
    fun close() {
        asks.pageHasGone()
        // Its load went with it.
        tab?.redirects = null
        isOver = true
        hasOpened()
        ended.values.forEach { it.cancel() }
        leaving = null
        page.close()
    }
}
