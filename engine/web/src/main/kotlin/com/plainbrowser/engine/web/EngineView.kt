package com.plainbrowser.engine.web
import android.content.Context
import android.view.View
import com.plainbrowser.core.browsercore.PageCookies
import com.plainbrowser.core.browsercore.PageFoot
import com.plainbrowser.core.browsercore.PressedElement
import com.plainbrowser.core.browsercore.SitePermission
import com.plainbrowser.core.http.ClientGroup
import com.plainbrowser.core.http.ReferrerPolicy
import com.plainbrowser.core.http.WebSource
import com.plainbrowser.engine.web.scripts.FrameDocument
import com.plainbrowser.engine.web.scripts.HeldPopup
import com.plainbrowser.engine.web.scripts.ScriptView
import kotlin.time.Duration
import kotlinx.coroutines.Deferred

/**
 * One page view, as [EnginePool] uses it. The engine's module has the one implementation. It is an interface so that no layer above sees a class of the
 * engine, and so that the pool's rules run on the JVM. Main thread only.
 */
interface EngineView {
    /** For the window's own layout ([PageParent]) and nobody else. */
    val view: View

    /** Whether something in the page, or the page itself, has the keys of a keyboard. */
    val holdsKeys: Boolean

    /** The page is to live in this window from here on. Null: in none, and it must not hold on to the last one. */
    fun hostIn(parent: PageParent?)

    fun stand(look: PageLook)

    /** Whether the engine keeps the page drawn while it is attached and out of sight. It costs memory. */
    fun keepDrawn(isOn: Boolean)

    /** A resting page is hidden to itself, and its video stops. Its scripts go on. */
    fun rest(isResting: Boolean)

    /** Whether the system may end the page's process before others. True until it is said. */
    fun waive(isWaived: Boolean)

    /** The keys of the page that left are this one's now. */
    fun takeKeys()

    /** [then], once the page as it is now has been drawn and the view's next frame shows it. It may never come. */
    fun whenDrawn(then: () -> Unit)

    fun drawAgain()

    /**
     * The choices of page appearance are others now: the page that is there takes its own at once, without a reload, and each that comes begins with them.
     *
     * @param drawn once the page shows it, for one that is seen. False: it cannot tell, or did not in time. Null: nobody sees it
     */
    fun appearancesChanged(drawn: ((Boolean) -> Unit)?) { drawn?.invoke(true) }

    /** @param isReturn the page of a tab that had it before: no new visit */
    fun load(address: String, isReturn: Boolean = false)

    /**
     * For a view that has had no page: its empty page goes to [address] itself. So the server hears that another site leads there, not which, and not that the person asked for it.
     */
    fun loadFromNobody(address: String)
    fun stop()
    /** @param maySendForm the person's own Reload: the form of the page goes out once more. Without it such a page stays as it is */
    fun reload(maySendForm: Boolean = true)

    /** The page that is there, asked for anew and seen from its top: [reload] goes to the place that the engine has kept. */
    fun reloadAtTop() = reload()
    fun goBack()
    fun goForward()

    /** Whether the engine goes to a page in that direction when it is told to. It passes by those that nobody touched. */
    fun canGo(forward: Boolean): Boolean

    /** A page that failed lies over the one before, which shows again. False: there is no such one. */
    fun leaveFailure(): Boolean = false

    /** While a load is to take the place of an error page that nobody was told of: as [stop], so that the list has that page. Else nothing. */
    fun settles() = Unit

    /** Says [EngineViewEvents.listed] now: the steps of a frame come without a word of the engine. */
    fun tellList()

    /** The engine keeps the page that is there, and no other entry. Says [EngineViewEvents.listed]. */
    fun letGoOfList()

    /** Before a [load]: what the page of that address gets back, and no other. It ends with that load. */
    fun givesBack(kept: PageKept)

    /** Says [EngineViewEvents.placed] once the page has answered, and [then]. Neither may ever come. */
    fun askPlace(then: () -> Unit)

    /** What the page has fixed in the lowest [covered] pixels of the view. [then] may never come. */
    fun askFoot(covered: Int, then: (PageFoot) -> Unit) {}

    /** What a request of its page has with it. Null without a page. */
    fun source(): PageSource? = null

    /** Asks the server again for the page and everything on it, and leaves alone what is kept of other sites. */
    fun reloadFromOrigin()

    /** As [reloadFromOrigin], for a view that has no page yet. */
    fun loadFromOrigin(address: String, isReturn: Boolean = false)

    /** Nearest first. */
    fun historySteps(forward: Boolean, limit: Int): List<HistoryStep>

    /** Nothing, if the list has changed since [step] was read. */
    fun go(step: HistoryStep)

    /** Ends the page and lets go of everything of ours. Nothing is asked of this view afterwards. It has no parent by now. */
    fun close()

    /** Find on Page. Null: this view cannot. */
    fun find(found: (Found?) -> Unit, ended: () -> Unit): PageFind? = null
}

enum class PageLook {
    Shown,

    /** Still there for the keys that it holds, and not to be seen. A view that is invisible or gone would lose them on the spot. */
    Clear,
    Invisible,
}

/** What a page view tells. Main thread. Nothing comes any more once it was closed, but for [stopped]. */
interface EngineViewEvents {
    fun changed(state: PageState)

    /**
     * The view's own list of pages, before [changed] tells of the page that came. Titles are empty where there is none.
     *
     * @param isAnother a page came, whichever way, and not only another entry of the one that was there
     * @param isAsked what [EngineView.load] asked for came
     * @param isForm whether the page that came answered a form. Null: none came, or one of the list, or the same one loaded again
     * @param hasFailed the engine's own error page stands in its place
     * @param navigation the one of [begins] that it came with
     * @param document the engine's name of the page that came: the same one if it is brought back as it was
     */
    fun listed(list: List<PageHistory.Entry>, current: Int, isAnother: Boolean = false, isAsked: Boolean = false, isForm: Boolean? = null, hasFailed: Boolean = false, navigation: Any? = null, document: Any? = null) {}

    /**
     * How far the page that is there is scrolled, and what its site keeps.
     *
     * @param origin the engine's word for the site
     * @param isAsked the answer to [EngineView.askPlace]
     */
    fun placed(place: PagePlace, origin: String, isAsked: Boolean) {}

    /** From 0 to 1, and never back within one load. */
    fun progressed(value: Double)

    /** The page itself went [from] there to [offset] of its [height] and is [width] wide, in pixels as it is drawn. Once in a frame at most, and never for a box inside it. */
    fun scrolled(from: Int, offset: Int, height: Int, width: Int) {}

    /**
     * The page is at its top, and something would take it further up: a finger that nobody in the page has used, or the end of a flick. Once for each step.
     *
     * @param mayReload false: the page says that nothing happens beyond its edge (`overscroll-behavior: none`). Null: it is asked now.
     */
    fun pulled(mayReload: Boolean?) {}

    /** What the page that was asked says. It may never come. */
    fun pullAnswered(mayReload: Boolean) {}

    /** A command for another page, or for this one anew, or a navigation to another document begins or ends. Nothing that was asked before is answered after it. */
    fun pageLeaves() {}

    /** A reload that would send a form again was asked for, and nothing loads. */
    fun reloadsNothing() {}

    /**
     * The [PageRules] stopped the page at [address], and the state says so next.
     *
     * @param isThere it is the page of the view by now, under a plain cover. Else the page before is still there, if there was one.
     * @param by what led there: a navigation, [ASKED] or [LINK]. Null: nobody can tell
     */
    fun refused(address: String, isThere: Boolean, by: Any? = null) {}

    /** A page that history does not have: once for each, when its load has ended (docs/plan/02, WE-011). */
    fun visited(address: String, title: String) {}

    /** The page that is there has another title than it was told with. */
    fun named(address: String, title: String) {}

    /** The Privacy Report's count of the page that is there: with each page that comes, and when it has more. */
    fun trackers(of: TrackersOfPage) {}

    /** Trackers for the profile's record, each once for a page. What a page asked for last is judged when it has gone, and then the view may be closed. */
    fun stopped(trackers: StoppedTrackers) {}

    /** A finger or a key opened something in the page, perhaps. */
    fun tapped() {}

    /** A tapped link leads to another page of the web. @param navigation that of [begins], if it has told of it already */
    fun followsLink(navigation: Any? = null) {}

    /** That link, or one that a script follows, is tried over https first: the next word of [begins] with `isAgain` is the same step, and this the end of [navigation]. */
    fun triesLink(navigation: Any? = null) {}

    /**
     * The load of [navigation] has failed over https, and is tried as it was asked for: the next word of [begins] that is no other command's is the same step.
     *
     * @return false: nobody asks for that address again, and it has ended
     */
    fun goesOn(navigation: Any?): Boolean = true

    /**
     * The view is on the way to an entry, a new one or one of its list.
     *
     * @param isByPage not by a command of Plain, or what that led to
     * @param isInside the page that is there stays
     * @param isStep to another entry of the list
     * @param isAgain the load or the link of before, tried in another way: over https, or back from that
     * @param navigation it ends once: with [listed], [triesLink], [goesOn] or [cameToNothing], which name it by this
     */
    fun begins(isByPage: Boolean, isInside: Boolean = false, isReload: Boolean = false, isStep: Boolean = false, isAgain: Boolean = false, navigation: Any? = null) {}

    /** The engine has let go of the page that [listed] named so. */
    fun documentHasGone(document: Any) {}

    /** The load of [navigation] has failed and left what was there: the state says so next. Before [cameToNothing]. */
    fun failed(navigation: Any?) {}

    /** The [navigation] has led to no page. Null: what was to go on does not. */
    fun cameToNothing(navigation: Any? = null) {}

    /**
     * The page is about to go to another one of the web. The engine waits for the answer.
     *
     * @param isRedirect a server sends a load of this view on, or Plain asks for a tapped link in another way, over https first
     * @param isSameLoad this redirect belongs to the load that the last link or [load] began. Of a link it says nothing
     * @return an app of the phone has taken the link: the page stays
     */
    fun appTakes(address: String, hasGesture: Boolean, isRedirect: Boolean, isSameLoad: Boolean): Boolean = false

    /** A long press on a link or a picture. The page itself does nothing with it. */
    fun pressed(element: PressedElement) {}

    /** A link that no page view can open: the page stays. @param hasGesture the engine says that a person touched the page before this */
    fun leavesPlain(address: String, hasGesture: Boolean, isMainFrame: Boolean) {}

    /** @param answer is called once. Until then the page stands still, and the others in its process too */
    fun <A> asks(question: PageQuestion<A>, answer: (A) -> Unit) = answer(question.unasked)

    /**
     * The page, or a frame in it, wants to use something of the phone.
     *
     * @param permissions in the order in which it named them
     * @param site `PermissionSite.of`
     * @param answer is called once
     * @return for the engine, when it does not want the answer any more: the page gets a no
     */
    fun wants(permissions: List<SitePermission>, site: String, answer: (Boolean) -> Unit): () -> Unit {
        answer(false)
        return {}
    }

    /**
     * Another document is in the view, told in the turn in which it came, before anything else of it, and also when nothing else is: a load may go on over the error page of its
     * first try. What the one before asked is nobody's question any more, and what it was given is not needed.
     *
     * @param isErrorPage it is the engine's own
     */
    fun pageHasGone(isErrorPage: Boolean = false) {}

    /** A tap in the page opens a window. A view that has had no page, for it alone; null: there is no window. */
    fun opensWindow(): EngineView? = null

    /** The engine refused a window that the page, or a frame in it, wanted to open without a tap. */
    fun heldBack(document: FrameDocument, popup: HeldPopup) {}

    /** A document is there, as [com.plainbrowser.engine.web.scripts.ScriptMessages] has it. */
    fun began(document: FrameDocument) {}
    fun ended(document: FrameDocument) {}

    /** The engine has a file and shows none. */
    fun brings(file: PageFile) {}

    /** `window.close()`, not within a call of the engine. */
    fun closesWindow() {}

    /** The process of the page is gone, and this view with it: it can only be closed. Others may have shared the process; each tells for itself. */
    fun died()

    companion object {
        /** What Plain asked for, before the engine has begun with it. */
        val ASKED = Any()

        /** The link of [followsLink], before that. */
        val LINK = Any()

        /** One whose end was told, and whose page has come all the same. */
        val LATE = Any()
    }
}

class PageSource(val address: String, val userAgent: String, val cookies: PageCookies)

/**
 * A file that a page led to. The engine has let its answer go.
 *
 * @property type what the server called it. @property page the page that led to it, null when the person or Plain asked. @property referrer and [isForeign] as in [WebSource], [isInFrame] too. @property languages as in a request. @property mayAsk false: a form may have brought it, and a GET would bring another one
 * @property inPage for a `blob:` address. @property linkName and [isOfALink] as in [DownloadWish]
 */
class PageFile(
    val address: String, val type: String? = null, val name: String? = null, val mayAsk: Boolean = true, val page: String? = null, val userAgent: String = "", val languages: String? = null,
    val referrer: String? = null, val isForeign: Boolean = false, val isInFrame: Boolean = false, val inPage: PagePieces? = null, val cookies: PageCookies = PageCookies { _, _ -> null },
    val linkName: Deferred<String?>? = null, val isOfALink: Deferred<Boolean?>? = null,
) {
    /** @param cookies for a session that may end */
    fun wish(group: ClientGroup, cookies: PageCookies = this.cookies): DownloadWish {
        // Nobody knows what the page lets another site hear of it. Its own hears the origin.
        val referrer = referrer ?: if (WebSource.siteOf(page.orEmpty()) == WebSource.siteOf(address)) null else ""
        val policy = if (referrer == null) ReferrerPolicy.STRICT_ORIGIN else ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN
        return DownloadWish(address, group, WebSource(page, userAgent, policy, languages, referrer, isForeign, isInFrame, setsCookies = true, cookies), name, type, wasSeen = true, inPage = inPage, linkName = linkName, isOfALink = isOfALink)
    }

    override fun toString() = "PageFile"
}

data class PageState(
    val address: String? = null,
    val title: String = "",
    val isLoading: Boolean = false,
    /** [address] was asked for and its page is not there yet: [title] says nothing, and what is drawn is the page before, if there was one. */
    val isOnItsWay: Boolean = false,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val use: PageUse = PageUse(),
    /** That of [address]. */
    val security: PageSecurity = PageSecurity.None,
    /**
     * The colour that lies under the page, opaque (0xFFrrggbb): its background, not what a picture or a layer over it shows. Null while a page is on its way, and until
     * it has told its own: whoever draws by this colour keeps the look it has until then. Otherwise it would blink at every load.
     */
    val ground: Int? = null,
    /**
     * Goes up with every navigation that came to an entry: a load, a reload, Back and Forward, and one inside the page, also to the same address. Not when a page only
     * rewrites its entry. It never goes down while the view lives, and says nothing of another view of the tab.
     */
    val arrival: Long = 0,
    /**
     * Why there is no page. While it stands, what the view draws is not to be seen: the engine's own error page, or the page of before under another address. It has the
     * address that failed, which is [address] unless another load is on its way.
     */
    val failure: PageFailure? = null,
    /** The page came from a form, or was made by another page, and nothing brings it back: there is none, and none is on its way. */
    val isExpired: Boolean = false,
    /** What is there is the document that a window of a page begins with, and nobody has written into it yet. */
    val isEmpty: Boolean = false,
    /** The page is there, and lies under a cover of its own view until Plain's rules let it be seen. */
    val isCovered: Boolean = false,
    /** [address] came as the desktop page of its site, or was asked for as one. */
    val isDesktop: Boolean = false,
    /** Of the page that is there. */
    val shade: PageShade = PageShade(),
)

/** What a page does that a person would miss. */
data class PageUse(
    val isPlaying: Boolean = false,
    /** Playing, and to be heard. */
    val isAudible: Boolean = false,
    /** Camera or microphone: a call. */
    val isCapturing: Boolean = false,
    val isInPictureInPicture: Boolean = false,
    val isFullscreen: Boolean = false,
) {
    /** Never discarded. */
    val isBusy get() = this != PageUse()

    /** It goes on behind another tab. A page that rests, or that is in no window, has its video stopped by the engine. */
    val goesOnUnseen get() = isAudible || isCapturing || isInPictureInPicture

    /** What is over when the page goes on to [next], each by itself. */
    internal fun endedIn(next: PageUse) = listOf(
        PageUse(isPlaying = isPlaying && !next.isPlaying), PageUse(isAudible = isAudible && !next.isAudible), PageUse(isCapturing = isCapturing && !next.isCapturing),
        PageUse(isInPictureInPicture = isInPictureInPicture && !next.isInPictureInPicture), PageUse(isFullscreen = isFullscreen && !next.isFullscreen),
    ).filter { it.isBusy }
}

/** Makes page views, and starts the engine. Main thread. */
interface EngineFactory {
    /** The part of the start that belongs to the main thread. After the first frame. May be asked again. [done] hears why this phone's engine cannot be used, null if it can. */
    fun prepare(done: (EngineTrouble?) -> Unit)

    /**
     * [prepare] is over, and the engine is usable.
     *
     * @param profile the engine's name for it, from [ProfileGate]. The view has it before anything else is done with it
     */
    fun view(events: EngineViewEvents, profile: String, isPrivate: Boolean = false): EngineView

    /**
     * As [view], for a page that is no tab's.
     *
     * @param kind any but a tab's
     * @param isPrivate whether [profile] is that of the private session. Its name does not say it
     * @param died its process is gone: it can only be closed
     */
    fun auxiliary(kind: ScriptView, profile: String, isPrivate: Boolean, died: () -> Unit): AuxiliaryView

    /** The timers of every page in the process: there is no such call for one page. */
    fun pauseTimers(isPaused: Boolean)
}

/** Why no page can be shown on this phone (docs/plan/02, 2.2). */
sealed interface EngineTrouble {
    /** @param provider the app that brings the engine, whose update helps */
    data class TooOld(val provider: String?) : EngineTrouble

    /** Being updated, switched off or broken. Only a new process may help: Chromium can keep the first failure for as long as one lives. */
    data object DoesNotStart : EngineTrouble
}

/** The one place in a window where all its panes put their pages. A page that went from one parent to another would show nothing for a moment. */
interface PageParent {
    /** The window's own, with the look of its mode. */
    val windowContext: Context

    /** [page] fills [pane]. On top of the pages that are there, unless it is [below] them. */
    fun add(page: EngineView, pane: Int, below: Boolean)
    fun move(page: EngineView, pane: Int)
    fun remove(page: EngineView)

    /**
     * Something of ours over [pane] while the page under it has drawn nothing: its picture, or the ground that the page had. Never white at night.
     * It is [tab]'s, and goes with it: asked again with another pane, it moves there. For a moment two tabs may each have one over the same pane.
     *
     * @param comes a page is on its way. Without one a picture would stay, and be taken for a page that answers to no finger.
     * @param isDrawn the person has seen the page under it, and types on. One that was never drawn gets no key
     */
    fun cover(pane: Int, tab: EngineTab, comes: Boolean, isDrawn: Boolean)
    fun uncover(tab: EngineTab)

    /** From the next frame on [page] shows something else than before: another document, or itself again. */
    fun drawsAnew(page: EngineView)

    /** The window has shown a private page, so no copy of it is ever a regular tab's picture: its last frame may be that page whatever stands in it now. */
    val mayHoldPrivate: Boolean

    /** What a copy of the window has of [page] now. */
    fun showing(page: EngineView): PageShown
}

/** Runs something later on the main thread. */
interface Later {
    fun after(wait: Duration, act: () -> Unit): Cancel

    /** After the frame that is being made. */
    fun afterFrame(act: () -> Unit): Cancel

    /** When the main thread has nothing else to do. */
    fun whenIdle(act: () -> Unit): Cancel

    fun interface Cancel { fun cancel() }
}
