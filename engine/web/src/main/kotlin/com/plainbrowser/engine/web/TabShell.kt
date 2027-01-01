package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.AppLinkRedirects
import com.plainbrowser.core.browsercore.AppLinkRules
import com.plainbrowser.core.browsercore.OutsideGate
import com.plainbrowser.core.browsercore.OutsideLinks
import com.plainbrowser.core.browsercore.PressedElement
import com.plainbrowser.core.browsercore.SearchEngine
import com.plainbrowser.core.browsercore.TabID
import kotlin.time.TimeSource

/** What a page asks the person, or tells them, outside of itself. The shell has the words. */
enum class PageWord {
    /** "Couldn't open this link" */
    NothingOpened,
    /** Those of [PageQuestion]. */
    AsksForAnotherApp,
    Says,
    Confirms,
    WantsText,
    SignIn,
    Allows,
    Files,
    /** "Camera is off for Plain": what [SitePermissions] tells. */
    IsOff,
}

/** What the shell does for the page of a tab that is on the screen. Main thread. */
interface TabShell {
    fun tell(tab: EngineTab, word: PageWord)

    /**
     * @param answer comes once, at once or later; more than one is nobody's
     * @return takes the question off the screen or out of the line. Its answer is not wanted any more
     */
    fun <A> ask(tab: EngineTab, question: PageQuestion<A>, answer: (A) -> Unit): () -> Unit

    /**
     * The page of [from] opened a window, by a tap or as an allowed site, or the person opened one that was held back. [tab] stands beside [from] from here on, and in front if that is in front.
     *
     * @return false: it has no place there, and is closed
     */
    fun opened(tab: EngineTab, from: EngineTab): Boolean

    /** [tab] is the one, or one of the two, that its window shows, or will show once it is there again. */
    fun isInFront(tab: EngineTab): Boolean

    /** The page of [tab] closes itself. Only one that a page opened may. */
    fun wantsToClose(tab: EngineTab)

    /** The person's: its pages of results stay in Plain, whatever app claims them. */
    val searchEngine: SearchEngine?

    /** Gives a link of the web to the app that owns it, if one does. Never to a browser. */
    fun openInApp(tab: EngineTab, address: String): Boolean

    /** Gives a link to the app that takes it, if one does. */
    fun openOutside(tab: EngineTab, address: String): Boolean

    /** A long press on a link or a picture: `LinkMenuRules` has the lines of the menu, [LinkMenu] does them. */
    fun pressed(tab: EngineTab, element: PressedElement)

    /** The sites that may open pop-ups by themselves. */
    val popupSites: SiteLists

    /** The private session is over, and with it what was chosen in it for the content blocker. */
    fun privateSessionEnded()

    /**
     * The page of [tab] wanted to open a window without a tap: says so, with Open and Allow.
     *
     * @return takes it off the screen. Null: it has no place there
     */
    fun heldBack(tab: EngineTab, notice: PopupNotice): (() -> Unit)?

    /** What pages may use of the phone. */
    val permissions: SitePermissions

    /** The page of [tab] led to a file, also while nobody sees it: for [Downloads.start]. */
    fun brings(tab: EngineTab, file: DownloadWish, mayAsk: Boolean)

    /** A file of that tab is on its way: [Downloads.isRunning]. Whoever answers says [EnginePool.downloadsChanged] when it is another answer. */
    fun isDownloading(tab: TabID): Boolean = false

    /** The page of that tab holds a file that is on its way: [Downloads.isReadFrom]. */
    fun isReadFrom(tab: TabID): Boolean = false

    /** The tab is closed for good, and nothing of it is asked for again. */
    fun hasClosed(tab: TabID) {}

    /** A link of Plain's own in a page, tapped. */
    fun followOwn(tab: EngineTab, address: String)
}

/** The links of one view's pages that lead out of Plain (docs/plan/02, WE-016). Main thread. */
internal class PageExits(clock: TimeSource, private val shell: TabShell, private val asks: PageAsks, private val shown: () -> EngineTab?) {
    private val gate = OutsideGate(clock)
    private var arrival = 0L

    /** A finger or a key did something in the page a moment ago, and nothing has come of it yet. */
    val isRealTap get() = gate.isRealTap
    fun tapped() = gate.tapped()
    fun wentOn() = gate.wentOn()
    fun handTapOn(to: PageExits) = gate.handOn(to.gate)

    /** @param tab also while nobody sees it */
    fun changed(state: PageState, tab: EngineTab?) {
        if (state.arrival == arrival) return
        arrival = state.arrival
        gate.committed()
        tab?.redirects = null
    }

    /**
     * A page of the web that an app of the phone may own (docs/plan/02, WE-041): from a tap at once and without a question, as on the iPhone. Android says in the call
     * itself whether one took it.
     *
     * @param page the page that is there, null in a new window
     * @param isSameLoad see [EngineViewEvents.appTakes]
     */
    fun appTakes(address: String, page: String?, hasGesture: Boolean, isRedirect: Boolean, isSameLoad: Boolean): Boolean {
        val tab = shown() ?: return false
        if (isRedirect) {
            // The engine reports none of a form that stays one.
            if (tab.redirects?.hop(address, "GET", isSameLoad) != AppLinkRedirects.Hop.Ask) return false
            return AppLinkRules.asksForTapped(address, page, isPersons = true, shell.searchEngine) && takes(tab, address)
        }
        val isPersons = hasGesture && gate.isRealTap
        // What a tapped link leads on to belongs to the tap.
        tab.redirects = if (isPersons) AppLinkRedirects(address, closesTab = false) else null
        // One tap, one link, also one that stays in Plain: no script opens an app with it afterwards.
        if (isPersons) gate.spend()
        return AppLinkRules.asksForTapped(address, page, isPersons, shell.searchEngine) && takes(tab, address)
    }

    /** What the page does after that has nothing to do with this load. */
    private fun takes(tab: EngineTab, address: String): Boolean {
        if (!shell.openInApp(tab, address)) return false
        tab.redirects = null
        return true
    }

    /** @param settled the link is dealt with, and no page came of it */
    fun link(address: String, hasGesture: Boolean, isMainFrame: Boolean, settled: () -> Unit) {
        val tab = shown() ?: return settled()
        // The engine's word is true for seconds after a touch, also for a script. A finger or a key a moment ago has to go with it.
        when (val action = OutsideLinks.action(address, isTapped = hasGesture, isRealTap = hasGesture && gate.isRealTap, isMainFrame)) {
            OutsideLinks.Action.Ignore -> settled()
            OutsideLinks.Action.Own -> {
                gate.spend()
                shell.followOwn(tab, address)
                settled()
            }
            OutsideLinks.Action.Open -> {
                gate.spend()
                open(tab, address, null, settled)
            }
            is OutsideLinks.Action.Ask -> {
                gate.spend()
                val asked = arrival
                if (!gate.mayAsk(hasGesture, tab.outsideQuestions)) return fallBack(tab, action.fallback, settled)
                asks.ask(PageQuestion.LeavesPlain()) { isYes ->
                    // Nobody answers any more. A window that was opened for this link alone closes.
                    if (isYes == null) return@ask settled()
                    // The page that asked is gone, and the person is somewhere else.
                    if (shown() !== tab || arrival != asked) return@ask
                    if (isYes) return@ask open(tab, address, action.fallback, settled)
                    fallBack(tab, action.fallback, settled)
                    // After the load, which the person did not ask for by a word: the page that comes may not ask at once either.
                    gate.declined()
                }
            }
        }
    }

    private fun open(tab: EngineTab, address: String, fallback: String?, settled: () -> Unit) {
        if (shell.openOutside(tab, address)) return settled()
        if (fallback == null && gate.tellsFailure()) shell.tell(tab, PageWord.NothingOpened)
        fallBack(tab, fallback, settled)
    }

    private fun fallBack(tab: EngineTab, address: String?, settled: () -> Unit) = if (address != null) tab.load(address) else settled()
}
