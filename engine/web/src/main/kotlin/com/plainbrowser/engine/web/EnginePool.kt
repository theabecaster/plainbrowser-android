package com.plainbrowser.engine.web

import android.graphics.Bitmap
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.LoadFailure
import com.plainbrowser.core.browsercore.PageCookies
import com.plainbrowser.core.browsercore.PageEntry
import com.plainbrowser.core.browsercore.Profile
import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.engineStartLimit
import com.plainbrowser.core.browsercore.maxKeptPages
import com.plainbrowser.core.browsercore.maxPages
import com.plainbrowser.core.browsercore.privateTidyLimit
import com.plainbrowser.core.browsercore.privateTidyTurn
import com.plainbrowser.core.browsercore.profileTidyDelay
import com.plainbrowser.core.browsercore.profileTidyRest
import com.plainbrowser.core.browsercore.profileWaitLimit
import com.plainbrowser.core.browsercore.rewarmRetry
import com.plainbrowser.core.http.ClientGroup
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.engine.web.scripts.ScriptView
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield

/**
 * Owns every page view of the process: the twin of the iPhone's `WebViewPool`, which there is one for each window. The shell says which tabs each window shows
 * ([WindowEngines.show]); which tabs keep a view, and where it stands meanwhile, is decided here, over all windows. Main thread only.
 *
 * @param profiles settled before any view is there, a warm one or a page's own window too
 * @param mostKept none on a phone with little memory
 */
class EnginePool(
    private val factory: EngineFactory, private val later: Later, internal val shell: TabShell, private val profiles: ProfileGate, private val mostPages: Int = FixedChoices.maxPages, private val mostKept: Int = FixedChoices.maxKeptPages,
    internal val clock: TimeSource = TimeSource.Monotonic, private val camera: TabCamera = TabCamera.None,
    /** What was asked beside the engine for its tabs ends or is forgotten. */
    private val privateSessionEnded: (ClientGroup) -> Unit = {},
) {
    private val slots = LinkedHashMap<TabID, PageSlot>()
    private val windows = mutableListOf<WindowEngines>()
    private val timers = PageTimers(factory::pauseTimers)
    private val warm = WarmPage(later, isFront = { windows.any { it.isSeen } }, isMoving = { moves(FixedChoices.rewarmRetry) }) { PageSlot(factory, names.getValue(Profile.defaultID), isPrivate = false, later, this) }
    private var isReady = false

    /** What Plain itself would ask a private page's site for waits until they are open. */
    var privateTabsAreLocked: () -> Boolean = { false }
    internal fun isLocked(tab: EngineTab) = tab.isPrivate && privateTabsAreLocked()

    /** The engine's name for each regular profile. */
    private var names = emptyMap<ProfileID, String>()
    private val privates = PrivateSession(profiles, over = { privateSessionEnded(ClientGroup.Private(it)) }, ::settle)

    /** Private tabs have no page, until the last of them is closed and a new one asks again. Regular ones go on. */
    val hasNoPrivateProfile get() = privates.hasNone

    /** Private tabs work again in the next process. It stays when the last of them is closed. */
    val needsNewStart get() = privates.needsNewStart

    /** For whoever ends the process by itself: the engine writes a cookie up to half a minute after it came. False: not in time. */
    suspend fun write(): Boolean = profiles.write(names.values)
    private val found = MutableStateFlow<EngineTrouble?>(null)

    /** Not null: no tab gets a view, and the shell says so. It can go again: an engine that did not answer in time may still come ([awaits]). */
    val trouble: StateFlow<EngineTrouble?> = found.asStateFlow()

    /** Loads that were asked for before the engine was there. */
    private val waiting = LinkedHashMap<TabID, Waiting>()

    private class Waiting(val address: String, val isFromOrigin: Boolean, val isReturn: Boolean, val step: PageStep)

    /** Tabs without a view that were told to load. */
    private val asked = LinkedHashSet<EngineTab>()
    private var uses = 0L
    private var isSettling = false
    private var isUnsettled = false

    val pageCount get() = slots.size

    init {
        check(isTaken.compareAndSet(false, true)) { "there is one EnginePool in the process" }
    }

    /** For tests, which make one after the other. */
    internal fun end() {
        slots.values.toList().forEach(::remove)
        auxiliary.keys.toList().forEach(::release)
        warm.drop()
        isTaken.set(false)
    }

    private var isAsked = false
    private val whenReady = mutableListOf<() -> Unit>()

    /** Done once the regular profiles are in their places, or with false once they cannot be. */
    private val hasSettled = CompletableDeferred<Boolean>()

    /**
     * After the first frame, and once: whoever asks again waits for the same answer. What was asked for before happens once the engine is there, and [then] after it, if the engine is usable.
     *
     * @param beforePages the profiles are there, and no page loads until it calls what it is given. Of the first call alone
     */
    fun prepare(beforePages: (() -> Unit) -> Unit = { it() }, then: () -> Unit = {}) {
        if (isReady) return then()
        whenReady += then
        if (isAsked) return
        isAsked = true
        awaits(FixedChoices.engineStartLimit)
        profiles.open {
            factory.prepare { trouble ->
                silence?.cancel()
                if (trouble != null) begin(trouble).also { val _ = hasSettled.complete(false) }
                else profiles.settle(listOf(Profile.defaultID)) { settled ->
                    names = settled.orEmpty()
                    // A page in a profile that is not known to be the person's could show somebody else's sign-ins, or lose theirs.
                    val _ = hasSettled.complete(settled != null)
                    if (settled == null) return@settle begin(EngineTrouble.DoesNotStart)
                    awaits(FixedChoices.engineStartLimit)
                    beforePages { begin(null) }
                }
            }
        }
    }

    private var silence: Later.Cancel? = null

    /**
     * An engine that never answers would leave every tab loading for good. This only says so: what waits for the engine goes on waiting, and a late answer counts like any other. Second by second, and only
     * those in which Plain is seen: Android may stop a process that nobody sees, and a main thread that is held up holds this up as well.
     */
    private fun awaits(left: Duration) {
        silence = later.after(1.seconds) {
            val rest = if (windows.any { it.isSeen }) left - 1.seconds else left
            if (rest > Duration.ZERO) awaits(rest) else found.value = EngineTrouble.DoesNotStart
        }
    }

    private fun begin(trouble: EngineTrouble?) {
        silence?.cancel()
        found.value = trouble
        isReady = trouble == null
        settle()
        if (!isReady) return whenReady.clear()
        whenReady.toList().also { whenReady.clear() }.forEach { it() }
        began = clock.markNow()
        tidyLater()
    }

    private var lastFrame: TimeMark? = null

    /** A window of ours draws a frame. Whatever moves in it asks for frames: the shell, the keyboard's way through it, a page that scrolls. */
    internal fun draws() { lastFrame = clock.markNow() }

    /** A finger is on a window, also one that rests, or a frame was drawn less than [rest] ago. */
    private fun moves(rest: Duration) = windows.any { it.hasFinger } || lastFrame?.let { it.elapsedNow() < rest } == true

    private var lastSeen: TimeMark? = null

    /** A window is seen no more. Perhaps for a moment only: Android makes the Activity anew when the phone is turned. */
    internal fun goes() { lastSeen = clock.markNow() }

    /**
     * Each old profile that goes holds the main thread, so it goes only when nobody sees it: nobody waits for a page, its picture or a profile, and nothing has moved and no window has gone for a
     * while.
     */
    private val isQuiet get() = !profiles.isBusy && windows.none { it.isSeen && it.isAwaited } && !moves(FixedChoices.profileTidyRest) && lastSeen?.let { it.elapsedNow() < FixedChoices.profileTidyRest } != true

    /** They go one after the other, each in an idle turn of its own and without a rest: each is done within a frame, and one that has to be emptied first waits beside the main thread. */
    private fun deletePrivate(isFirst: Boolean) {
        val _ = profiles.deleteNext()
        tidyOnceFree(isFirst)
    }

    private fun tidyOnceFree(isFirst: Boolean) = profiles.whenFree { tidyLater(if (profiles.hasOldPrivate) Duration.ZERO else FixedChoices.profileTidyRest, isFirst) }

    private var began = clock.markNow()

    /** What a private session of before left waits for a quiet moment as well, but not for long. */
    private val isPressing get() = !profiles.isBusy && began.elapsedNow() >= FixedChoices.privateTidyLimit && profiles.hasOldPrivate

    /** Not later than the moment from which on it is [isPressing]. */
    private fun soonEnough(wait: Duration) = if (profiles.hasOldPrivate) minOf(wait, (FixedChoices.privateTidyLimit - began.elapsedNow()).coerceAtLeast(Duration.ZERO)) else wait

    /** In an idle turn. What a private session of before left waits for one until it is [isPressing], and then only for a moment. */
    private fun whenIdle(act: () -> Unit) {
        var late: Later.Cancel? = null
        val idle = later.whenIdle { late?.cancel(); act() }
        if (profiles.hasOldPrivate) late = later.after((FixedChoices.privateTidyLimit - began.elapsedNow()).coerceAtLeast(Duration.ZERO) + FixedChoices.privateTidyTurn) { idle.cancel(); act() }
    }

    /** It was not quiet. Past the limit only somebody who is at work with the profiles is in the way. */
    private fun tidyAgain(isFirst: Boolean) {
        val wait = soonEnough(FixedChoices.profileTidyDelay)
        if (wait > Duration.ZERO) tidyLater(wait, isFirst) else tidyOnceFree(isFirst)
    }

    /** The marks first, then one old profile at a time. Each has an idle turn of its own and asks anew: between two frames of a scroll the main thread is idle as well. */
    private fun tidyLater(wait: Duration = FixedChoices.profileTidyDelay, isFirst: Boolean = true) {
        val _ = later.after(wait) {
            if (!isQuiet && !isPressing) return@after tidyAgain(isFirst)
            whenIdle {
                if (!isQuiet) return@whenIdle if (isPressing) deletePrivate(isFirst) else tidyAgain(isFirst)
                if (!isFirst && profiles.hasOldPrivate) return@whenIdle deletePrivate(isFirst)
                if (isFirst) { val _ = profiles.renewMarks() }
                if (isFirst || profiles.deleteNext()) tidyLater(soonEnough(if (windows.any { it.isSeen }) FixedChoices.profileTidyRest else Duration.ZERO), isFirst = false)
            }
        }
    }

    /** Makes the next new tab's view ahead. */
    fun warmUp() {
        if (isReady) warm.warmUp()
    }

    // --- Tabs and windows ---

    /**
     * A tab, without a view until it is shown or loads something.
     *
     * @param address the page comes when the tab is first shown
     * @param isAwaited its file is being read: nothing loads before [EngineTab.comesBack]
     * @param isNew nobody has seen that page yet: it is a visit when it comes. Not that of a tab from before
     */
    fun makeTab(id: TabID = UUID.randomUUID(), address: String? = null, title: String = "", isPrivate: Boolean = false, profile: ProfileID = Profile.defaultID, isListed: Boolean = true, isNew: Boolean = false, isAwaited: Boolean = false): EngineTab {
        require(profile == Profile.defaultID) { "other profiles come with their own step" }
        return EngineTab(id, this, address, title, isListed, isKnown = !isNew, isAwaited, profile, isPrivate)
    }

    /**
     * Clear History and Data, for all that websites keep in the profiles [ids]. Returns those that are not clear: then say so, and ask again.
     *
     * A view cannot leave its profile, and one that runs writes on. So each profile makes way for a new one, and only then, with no view in it any more, it is emptied. The pages on the screen load again at
     * once and the others when they are shown, each by its address: one that answered a form has expired. Private tabs stay as they are. If there is no new profile, no page is touched.
     *
     * @param end a clear that began then has failed, and is finished now: a profile that was made since stays
     * @param raise makes old what pages have kept until now. What a page tells from then on, until its view has gone, is not kept. False: it could not, and no page is touched
     */
    suspend fun clearWebsites(ids: Set<ProfileID>, end: Instant? = null, raise: suspend () -> Boolean = { true }): Set<ProfileID> {
        if (withTimeoutOrNull(FixedChoices.profileWaitLimit) { hasSettled.await() } != true) return ids
        // Of any other the engine has nothing.
        val its = ids.filterTo(LinkedHashSet()) { it in names }
        val failed = HashSet<ProfileID>()
        for (id in its) {
            if (end != null && profiles.isMadeSince(id, end.toEpochMilliseconds())) continue
            changing += id
            try {
                // First: once the note has a new profile, a later finish leaves that one and the number alone.
                val name = if (raise()) profiles.turn(id) else null
                if (name == null) failed += id else turns(id, name)
            } finally { changing -= id }
        }
        // What a view writes after the wipe would stay.
        withTimeoutOrNull(FixedChoices.profileWaitLimit) { leaving.toList().joinAll() } ?: return its
        // The wipe is never in the turn in which the last view went.
        repeat(2) { yield() }
        return if (profiles.wipeOver()) failed else ids
    }

    /** In one turn of the main thread: whoever looks sees one profile or the other. */
    private fun turns(id: ProfileID, name: String) {
        clears[id] = (clears[id] ?: 0) + 1
        names = names + (id to name)
        warm.drop()
        auxiliary.keys.filter { it !in ofPrivate }.forEach { slot ->
            val ends = ends.remove(slot)
            release(slot)
            ends?.invoke()
        }
        val tabs = slots.values.mapNotNull { slot -> slot.tab?.takeIf { !it.isPrivate && it.profile == id } }
        // What Plain has asked for, and not got yet, it asks for anew. What has failed only where somebody sees it.
        val wanted = tabs.mapNotNull { tab -> tab.file.wanted?.takeIf { tab.file.coming != null || slotOf(tab)?.stand == Stand.Shown }?.let { tab to it } }
        for (tab in tabs) {
            tellList(tab)
            slotOf(tab)?.let(::remove)
            tab.changes?.invoke()
        }
        wanted.forEach { (tab, step) -> repeat(tab, step, isFromOrigin = false) }
        settle()
    }

    /** The app has no private tab any more. Whatever the session left goes, and nobody waits for it. */
    fun endPrivateSession() {
        slots.values.filter { it.tab?.isPrivate == true }.forEach(::remove)
        ofPrivate.toList().forEach(::release)
        privates.end(fading.toList())
        camera.endPrivateSession()
        fading.clear()
        shell.permissions.privateSessionEnded()
        shell.popupSites.privateSessionEnded()
        shell.privateSessionEnded()
    }

    /** A page has the file picker or the camera open: another app's window, which gives back to this process alone. */
    val hasPicker get() = slots.values.any { it.hasPicker }

    /** The view of a window that the page of [from] opens. Null: the shell has no place for it. */
    internal fun openChild(from: PageSlot): EngineView? {
        val opener = from.tab ?: return null
        val child = EngineTab(UUID.randomUUID(), this, address = null, title = "", isListed = true, isKnown = false, profile = opener.profile, isPrivate = opener.isPrivate, opener = opener.id, openerSite = opener.site)
        val slot = slotFor(child) ?: return null
        slot.opens(child, from)
        slot.lastUse = ++uses
        slots[child.id] = slot
        if (!shell.opened(child, opener)) close(child)
        settle()
        return slot.page.takeUnless { child.isClosed }
    }

    /**
     * A pop-up of the page of [from] that the engine refused: a new tab beside it, whose page has nothing of that one.
     *
     * @param isByItself its site is allowed, and nobody was asked
     */
    internal fun openHeld(from: PageSlot, address: String, isByItself: Boolean) {
        val opener = from.tab ?: return
        val child = EngineTab(UUID.randomUUID(), this, address = null, title = "", isListed = true, isKnown = false, profile = opener.profile, isPrivate = opener.isPrivate, opener = opener.id, isByItself = isByItself)
        if (!shell.opened(child, opener)) return close(child)
        // Now that somebody hears where it goes.
        load(child, address)
    }

    fun window(parent: PageParent): WindowEngines = WindowEngines(this, parent, later).also { windows += it }

    /** The tab is closed for good. */
    fun close(tab: EngineTab) {
        if (tab.isClosed) return
        tab.isClosed = true
        windows.forEach { it.take(tab) }
        waiting -= tab.id
        asked -= tab
        slotOf(tab)?.let(::remove)
        shell.hasClosed(tab.id)
        camera.closed(tab.id)
        settle()
    }

    /** The picture of a tab that stays on the screen. */
    fun takePicture(tab: EngineTab) { slotOf(tab)?.takeIf { it.stand == Stand.Shown }?.let { takePicture(it) } }

    /** As [WindowEngines.takePictures]. */
    internal fun takePictures(window: WindowEngines) = slots.values.filter { it.stand == Stand.Shown && it.window === window }.forEach { takePicture(it) }

    /** As [WindowEngines.pauses] and [WindowEngines.leaves]. */
    internal fun takeChangedPictures(window: WindowEngines, moment: PictureMoment) =
        slots.values.filter { it.stand == Stand.Shown && it.window === window && it.hasDrawn && (!it.isPictured || moment == PictureMoment.WindowStops && it.coming != null) }.forEach { takePicture(it, moment) }

    /** The pages of [window] are seen again, and draw on. */
    internal fun drawOn(window: WindowEngines) = slots.values.filter { it.window === window }.forEach { it.isPictured = false }

    /** As [WindowEngines.touched]. */
    internal fun touched(tab: EngineTab) {
        slotOf(tab)?.isPictured = false
        wanted(tab)
    }

    /**
     * The page of [tab] as it is on the screen, at most [width] pixels wide and without what lies over it, for the caller alone. Null: none is there, it is a private one, it has drawn nothing
     * but one flat colour, the window has not shown it yet, the tab has gone on, or the window does not answer in time. It begins before this returns to the main thread's queue, so the page may leave in the same turn.
     */
    suspend fun capture(tab: EngineTab, width: Int): Bitmap? {
        val slot = slotOf(tab)?.takeIf { it.stand == Stand.Shown && it.isDrawn } ?: return null
        val window = slot.window ?: return null
        if (tab.isPrivate || tab.state.value.failure != null || window.hidesPage(tab)) return null
        val document = slot.documents
        return camera.capture(slot.page, window.parent, width)?.takeIf { slotOf(tab) === slot && slot.documents == document && slot.isDrawn }
    }

    /** [tab] has gone on from the page that its picture shows. */
    internal fun losesPicture(tab: EngineTab) = camera.showsNone(tab.id)

    /** What its view draws is the page that the tab names. Not while another is on its way, and for a moment after it came. */
    private val PageSlot.isDrawn get() = hasPage && drawn != null && drawn == tab?.state?.value?.address

    /**
     * A tab that is left before its view has drawn anything has none, not even the one of before: its card shows the site. While a page that was drawn makes way for the next one, or lies
     * under the failure of that, it is the one that the tab shows.
     */
    private fun takePicture(slot: PageSlot, moment: PictureMoment = PictureMoment.PageLeaves) {
        val tab = slot.tab ?: return
        val window = slot.window ?: return
        val shown = tab.shownPage ?: return
        // A page that did not come has none, and takes none away: a stored tab keeps that of the page that it was left at.
        if (tab.isListed && !slot.hasDrawn && tab.state.value.failure == null) return camera.showsNone(tab.id)
        if (!tab.isListed || !slot.hasPage || slot.drawn != shown.address || window.hidesPage(tab)) return
        tab.pictured = shown
        slot.isPictured = true
        val picture = Any()
        slot.coming = picture
        camera.take(tab.id, tab.isPrivate, shown.address, slot.page, window.parent, moment) { isTaken ->
            if (!isTaken) slot.isPictured = false
            if (slot.coming === picture) slot.coming = null
        }
    }

    // --- Pages that are no tab's ---

    private val auxiliary = HashMap<AuxiliarySlot, AuxiliaryView>()
    internal val auxiliaryCount get() = auxiliary.size

    /** How often the websites of each profile were cleared. */
    private val clears = HashMap<ProfileID, Int>()

    /** Their number is raised, and their views have not gone yet. */
    private val changing = HashSet<ProfileID>()
    internal fun isChanging(tab: EngineTab) = !tab.isPrivate && tab.profile in changing
    internal fun clearsOf(tab: EngineTab) = if (tab.isPrivate) 0 else clears[tab.profile] ?: 0

    /** The regular views that no tab has, and that the engine still holds: one may fade out. */
    private val leaving = HashSet<Job>()

    /** Who hears that the view of a regular page has gone. */
    private val ends = HashMap<AuxiliarySlot, () -> Unit>()

    /** Those that show a page of the private session. */
    private val ofPrivate = HashSet<AuxiliarySlot>()

    /** Those of them that were let go of and are still there, for as long as the pane has them on the screen. A page's view is gone when it is closed. */
    private val fading = HashSet<Job>()

    /**
     * A new view in [slot]; the one that the slot held is released. Null while the engine is not there. They do not count among the pages: the reader stands over its tab.
     *
     * @param died its process is gone, or its profile, and the slot is empty
     */
    fun auxiliaryView(slot: AuxiliarySlot, kind: ScriptView, isPrivate: Boolean = false, profile: ProfileID = Profile.defaultID, died: () -> Unit = {}): AuxiliaryView? {
        require(profile == Profile.defaultID) { "other profiles come with their own step" }
        release(slot)
        if (!isReady) return null
        val name = (if (isPrivate) privates.name else names.getValue(profile)) ?: return null
        lateinit var view: AuxiliaryView
        view = factory.auxiliary(kind, name, isPrivate) {
            // One that was let go of may still fade out.
            if (auxiliary[slot] === view) {
                release(slot)
                died()
            }
        }
        auxiliary[slot] = view
        if (isPrivate) ofPrivate += slot else ends[slot] = died
        return view
    }

    /** Taking it off the screen is the pane's. Nothing when the slot is empty. */
    fun release(slot: AuxiliarySlot) {
        val isPrivate = ofPrivate.remove(slot)
        ends -= slot
        val view = auxiliary.remove(slot) ?: return
        val end = Job()
        val going = if (isPrivate) fading else leaving
        going += end
        view.close {
            going -= end
            end.complete()
        }
    }

    /** Memory is short: every tab that nobody sees and that does nothing gives its view back, and the warm one goes. */
    fun giveBackMemory() {
        warm.drop()
        camera.giveBackMemory()
        slots.values.filter { !isShown(it) && !it.isBusy }.sortedBy { it.stand != Stand.Kept }.forEach(::discard)
        settle()
    }

    /**
     * The choices of page appearance are others now.
     *
     * @param then once every page that is seen shows them. False: one of them cannot tell
     */
    fun appearancesChanged(then: (Boolean) -> Unit = {}) {
        warm.page?.appearancesChanged(null)
        val (seen, others) = slots.values.toList().partition { it.stand == Stand.Shown && it.window?.isSeen == true }
        others.forEach { it.page.appearancesChanged(null) }
        var open = seen.size
        var isSure = true
        if (open == 0) return then(true)
        for (slot in seen) slot.page.appearancesChanged { isDrawn ->
            isSure = isSure && isDrawn
            if (--open == 0) then(isSure)
        }
    }

    // --- From the tab ---

    /** For what is asked beside the engine: with the tabs of the same cookies, and with no others. */
    fun groupOf(tab: EngineTab): ClientGroup = if (tab.isPrivate) ClientGroup.Private(checkNotNull(privates.name)) else ClientGroup.Profile(Profile.defaultID.toString())

    /** The [cookies] of the tab's profile, for what may be asked after its tab has closed. */
    internal fun cookiesOf(tab: EngineTab, cookies: PageCookies): PageCookies = if (tab.isPrivate) privates.cookies.of(cookies) else cookies

    /** A download of the tab has ended well. A window that was opened for it alone closes. */
    fun fileCame(id: TabID) { slots[id]?.fileCame() }

    /** [TabShell.isDownloading] or [TabShell.isReadFrom] has another answer for some tab. */
    fun downloadsChanged() = settle()

    internal fun afterFrame(act: () -> Unit) { val _ = later.afterFrame(act) }
    internal fun after(wait: Duration, act: () -> Unit) { val _ = later.after(wait, act) }

    /** That of another tab with the same id is not this one's. */
    private fun slotOf(tab: EngineTab) = slots[tab.id]?.takeIf { it.tab === tab }

    /** @param isPersons whether the person goes to another page with it, and [entry] the one of the list that it leads to, as in [PageStep] */
    internal fun load(tab: EngineTab, address: String, isFromOrigin: Boolean = false, isReturn: Boolean = false, isPersons: Boolean = false, entry: TabHistory.Mark? = null) {
        if (tab.isClosed || LocalAddress.isNoPage(address)) return
        tab.history.goesOn()
        bring(tab, address, isFromOrigin, isReturn, PageStep(PageStep.Way.Load, isPersons, entry, address))
    }

    private fun bring(tab: EngineTab, address: String, isFromOrigin: Boolean, isReturn: Boolean, step: PageStep) {
        tab.file.asks(step)
        tab.comesAgain = false
        tab.died(false)
        tab.goingTo(address)
        if (!isReturn) tab.isKnown = false
        waiting[tab.id] = Waiting(address, isFromOrigin, isReturn, step)
        if (slotOf(tab) == null) asked += tab
        settle()
    }

    internal fun stop(tab: EngineTab) {
        if (tab.isClosed) return
        asked -= tab
        val hadBegun = waiting.remove(tab.id) == null
        val wasLoading = tab.state.value.isLoading
        slotOf(tab)?.run {
            stops()
        }
        if (!hadBegun) { val _ = tab.history.cameToNothing() }
        tab.stopped(hadBegun)
        if (wasLoading) tab.progressed(1.0)
    }

    /** @param isPersons the Reload itself, which sends a form again. What else wants the page anew leaves that of a form as it is */
    internal fun reload(tab: EngineTab, isFromOrigin: Boolean = false, isPersons: Boolean = true, isAtTop: Boolean = false) {
        // One that is awaited loads its page anyway.
        if (tab.isClosed || !tab.file.mayLoad) return tab.scrolls?.loads(false) ?: Unit
        val slot = slotOf(tab)
        slot?.commanded()
        // Only a failure may be all that the view has.
        val page = slot?.page.takeIf { tab.history.hasPage }
        page?.settles()
        val state = tab.state.value
        val failed = tab.file.failed
        // One that the rules refused is asked for by its address, whoever wants it.
        if (!isPersons && tab.isAtForm && state.failure?.run { !isOverPage && reason != LoadFailure.BlockedByPlain } == true) return
        // The page before is there still, and it is the one that was loaded again. What is to be done with it is asked anew.
        val isAgain = failed?.way == PageStep.Way.Reload
        if (isAgain && (isPersons || !tab.isAtForm)) { val _ = page?.leaveFailure() }
        // It is the page that is there, and not the one that a step was to bring.
        if (page != null && failed == null) { val _ = tab.history.cameToNothing() }
        val next = failed.takeUnless { isAgain } ?: tab.file.coming.takeIf { page == null }
        when {
            next != null -> repeat(tab, next, isFromOrigin)
            (page == null || (isAgain || state.failure?.isOverPage != true) && tab.history.isUnanswered(0)) && tab.history.here != null -> goTo(tab, tab.history.step(0), isFromOrigin, isPersons = false)
            page == null -> tab.file.standing?.let { repeat(tab, it, isFromOrigin) } ?: startsEmpty(tab)
            !isPersons && tab.isAtForm -> Unit
            else -> {
                tab.file.moves(tab.history.mark(0), isReload = true)
                when {
                    isFromOrigin -> page.reloadFromOrigin()
                    isAtTop && !tab.isAtForm -> page.reloadAtTop()
                    else -> page.reload(maySendForm = isPersons)
                }
            }
        }
    }

    /** It had no page and no address that can be loaded: what stopped gives way to an empty window. */
    private fun startsEmpty(tab: EngineTab) {
        tab.comesAgain = false
        tab.died(false)
        settle()
    }

    /** What did not come is asked for once more, as what it was. */
    private fun repeat(tab: EngineTab, step: PageStep, isFromOrigin: Boolean) {
        val address = (step.address ?: tab.state.value.address)?.takeUnless(LocalAddress::isNoPage) ?: return startsEmpty(tab)
        val entry = step.entry
        val to = if (entry != null) tab.history.stepTo(entry) else if (step.way == PageStep.Way.Move) tab.history.stepTo(address) else null
        if (to != null) goTo(tab, to, isFromOrigin, step.isPersons) else load(tab, address, isFromOrigin, isReturn = tab.isKnown && !step.isPersons, step.isPersons, step.entry)
    }

    /** What is on its way, from its beginning. */
    internal fun loadComingAgain(tab: EngineTab) {
        val step = tab.file.coming
        if (step != null) return repeat(tab, step, isFromOrigin = true)
        tab.state.value.address?.let { load(tab, it, isFromOrigin = true, isPersons = true) }
    }

    /** As [EngineView.settles], over a page. */
    internal fun settles(tab: EngineTab) { slotOf(tab)?.takeIf { it.isOnPage }?.page?.settles() }

    /** Back and Forward, and a pick of a page that the engine does not have. */
    internal fun step(tab: EngineTab, by: Int) {
        if (tab.isClosed) return
        val slot = slotOf(tab)
        slot?.commanded()
        val page = slot?.takeIf { it.isOnPage }?.page
        settles(tab)
        page?.tellList()
        if (by == -1 && tab.hasShown && page?.leaveFailure() == true) return
        val step = tab.history.step(by)
        if (step !is TabHistory.Step.Engine) return goTo(tab, step)
        if (page == null) return
        if (by == -1 && !page.canGo(forward = false)) return goTo(tab, tab.history.toFirstOfTheEngine())
        tab.file.moves(tab.history.mark(by))
        if (by < 0) page.goBack() else page.goForward()
    }

    private fun goTo(tab: EngineTab, step: TabHistory.Step?, isFromOrigin: Boolean = false, isPersons: Boolean = true) {
        when (step) {
            is TabHistory.Step.Load -> bring(tab, step.address, isFromOrigin, isReturn = true, PageStep(PageStep.Way.Load, isPersons, entry = tab.history.mark(0), step.address))
            TabHistory.Step.Form, TabHistory.Step.Gone -> expires(tab)
            is TabHistory.Step.Engine, null -> Unit
        }
    }

    /** The page that is there has to go, now and with its view: what is loaded in its place may be slow, or nothing. That of a form has expired. */
    internal fun ends(tab: EngineTab) {
        if (tab.isClosed) return
        slotOf(tab)?.let(::remove)
        goTo(tab, tab.history.step(0), isPersons = false)
    }

    /** As [ends], under a load that Plain has asked for: that one is asked for once more, in another view. */
    internal fun endsUnder(tab: EngineTab) {
        val step = tab.file.wanted ?: return
        slotOf(tab)?.let(::remove)
        repeat(tab, step, isFromOrigin = false)
    }

    /** The tab has come to a page that nothing brings back. It has no view: what the last one showed or played is another page. */
    private fun expires(tab: EngineTab) {
        tab.comesAgain = false
        tab.died(false)
        waiting -= tab.id
        asked -= tab
        tab.expired()
        tab.file.stopped()
        // A pull may have asked for it.
        tab.scrolls?.loads(false)
        slotOf(tab)?.let(::remove)
        settle()
    }

    /** A load was stopped in a view that never had a page, or the tab stands elsewhere than that. After its word: the view goes. */
    internal fun isBackWithoutPage(slot: PageSlot) {
        val _ = later.afterFrame {
            val tab = slot.tab ?: return@afterFrame
            if (tab.history.hasPage || slot.hasPage && tab.file.coming != null || slot.awaitsPage || tab.history.here?.kind.let { it == null || it == PageEntry.Kind.Page }) return@afterFrame
            expires(tab)
        }
    }

    /** The tab's file has been read, or is waited for no longer. */
    internal fun isBack(tab: EngineTab) {
        // It stopped before its file said that nothing brings it back.
        if (isLost(tab)) tab.died(false)
        settle()
        // A load of before came to nothing, and the page that the tab is on now may be one that nothing brings back.
        slotOf(tab)?.takeIf { !it.isOnPage && !it.awaitsPage && tab.id !in waiting }?.let(::isBackWithoutPage)
    }

    /** The title of a page may have come after its commit. */
    internal fun tellList(tab: EngineTab) { slotOf(tab)?.takeIf { it.hasPage }?.page?.tellList() }

    internal fun askPlace(tab: EngineTab, then: () -> Unit) { slotOf(tab)?.takeIf { it.hasPage }?.page?.askPlace(then) ?: then() }

    internal fun viewOf(tab: EngineTab) = slotOf(tab)?.page

    internal fun command(tab: EngineTab, act: (EngineView) -> Unit) {
        val slot = slotOf(tab) ?: return
        slot.commanded()
        act(slot.page)
    }

    // --- From the window ---

    /**
     * The person wants the page of [tab]. All pages of a profile share one process, and an open `alert()` or `confirm()` of one lets none of them go on: one that is in another
     * window, or in none just now, ends as if the person had left it.
     */
    internal fun wanted(tab: EngineTab) {
        val window = windows.firstOrNull { tab in it.panes } ?: return
        slots.values.filter { it.tab!!.let { other -> other !in window.panes && other.profile == tab.profile && other.isPrivate == tab.isPrivate } }.forEach { it.endMessages() }
    }

    internal fun shown(window: WindowEngines, new: List<EngineTab>, isFirst: Boolean) {
        new.forEach { tab ->
            // Not in a window that is made anew: there it stood before.
            if (!isFirst) wanted(tab)
            windows.forEach { if (it !== window) it.take(tab) }
        }
        comeAgain()
    }

    internal fun releaseKeys(window: WindowEngines) {
        val leaving = slots.values.filter { it.isLeaving && it.window === window }
        if (leaving.isEmpty()) return
        leaving.forEach(::handOn)
        settle()
    }

    /** The page that left gives the keys to the one in its place, unless somebody has taken them. Only then may it go out of sight, which would drop them. */
    private fun handOn(slot: PageSlot) {
        slot.leaving = null
        if (slot.page.holdsKeys) slots.values.firstOrNull { it.stand == Stand.Shown && it.window === slot.window && it.pane == slot.pane }?.page?.takeKeys()
    }

    internal fun left(window: WindowEngines, isForGood: Boolean) {
        windows -= window
        val its = slots.values.filter { it.window === window }
        its.forEach { if (isForGood) it.asksNoMore() else it.holdsQuestions() }
        its.forEach(::takeOut)
        settle()
    }

    // --- From the page ---

    /**
     * Whoever ended the process, a hidden tab loads when it is shown, and one on screen by itself. After the frame: the other pages of that process are told one after the other, and none may begin
     * anew among them.
     */
    internal fun died(slot: PageSlot) {
        Signposter.event(Signposts.tabCrash)
        if (warm.isOf(slot)) return warm.drop()
        val tab = slot.tab ?: return
        if (isShown(slot)) {
            // Before its tab says anything: who hears that may look for its page at once.
            tab.comesAgain = true
            dying++
            afterFrame {
                dying--
                comeAgain()
            }
        }
        remove(slot)
        // A pull may have asked it, or wait for its load. The next view says its own.
        tab.scrolls?.run {
            pageLeaves()
            loads(false)
        }
        if (isLost(tab)) tab.comesAgain = false
        settle()
    }

    /** Ends of pages on screen whose frame is not over. The engine may still tell others, in any window. */
    private var dying = 0

    /** So often in a while. One more, and the tab says that its page stopped, until somebody loads it. */
    internal fun comeAgain() {
        // Whoever hears that one stopped may end, load, show or hide another: each is looked for anew.
        while (dying == 0) {
            val tab = windows.filter { it.isSeen }.flatMap { it.panes }.firstOrNull { it?.comesAgain == true } ?: break
            tab.comesAgain = false
            // Its file may have come meanwhile, and says that it expired.
            if (!isLost(tab) && !tab.crashes.allows()) tab.died(true)
        }
        settle()
    }

    /** Nothing brings back the page that the tab is on, and nothing else is on its way. */
    private fun isLost(tab: EngineTab) = tab.file.coming == null && tab.history.here.let { it != null && it.kind != PageEntry.Kind.Page }

    // --- Everything into its place ---

    private fun isShown(slot: PageSlot) = windows.any { window -> window.panes.any { it != null && it === slot.tab } }

    /** Once more, if something changed meanwhile: a view that is moved may say something at once. */
    internal fun settle() {
        isUnsettled = true
        if (isSettling) return
        isSettling = true
        try {
            while (isUnsettled) {
                isUnsettled = false
                slots.values.filter { it.isHeld && !shell.isInFront(it.tab!!) }.forEach { it.letsGo() }
                timers()
                if (isReady) arrange()
            }
        } finally {
            isSettling = false
        }
        shell.permissions.sightChanged()
    }

    private fun timers() {
        if (isReady) timers.update(isSeen = windows.any { it.isSeen }, areNeeded = slots.values.any { it.staysAwake })
    }

    private fun arrange() {
        val places = windows.flatMap { window -> window.panes.mapIndexedNotNull { pane, tab -> tab?.let { Place(it, window, pane) } } }
        for (place in places) {
            val slot = slots[place.tab.id] ?: (if (place.tab.comesAgain || place.tab.hasDied.value || place.tab.state.value.isExpired) null else open(place.tab)) ?: continue
            if (slot.stand != Stand.Shown || slot.window !== place.window) slot.lastUse = ++uses
            slot.lastShown = ++uses
        }
        // As many as there may be pages, the newest. The others keep their address, and load when they are shown.
        // A private one waits for its profile.
        val new = asked.filter { slots[it.id] == null && isThereFor(it) }
        if (privates.hasNone.value) asked.filter { it.isPrivate }.forEach {
            asked -= it
            waiting -= it.id
            // With its address: the field keeps what the person asked for.
            it.put(Tier.Discarded)
        }
        asked.removeAll { slots[it.id] != null || it in new }
        val room = mostPages - slots.values.count { isShown(it) || it.isBusy }
        new.dropLast(maxOf(room, 0)).forEach {
            waiting -= it.id
            it.put(Tier.Discarded)
        }
        new.takeLast(maxOf(room, 0)).forEach { val _ = open(it) }

        val byTab = places.associateBy { it.tab.id }
        // While they are on the screen, and nothing has come over them.
        slots.values.filter { it.stand == Stand.Shown && it.tab?.id !in byTab }.forEach { takePicture(it) }
        fun pages() = slots.map { (id, slot) ->
            val home = slot.window ?: windows.firstOrNull { id in it.neighbours }
            Tiers.Page(
                id, id in byTab, slot.lastUse, slot.lastShown, isBusy = slot.isBusy || id in waiting, slot.goesOnUnseen,
                hasWindow = home != null, isNeighbour = home != null && id in home.neighbours,
            )
        }
        Tiers.discarded(pages(), mostPages).forEach { discard(slots.getValue(it)) }

        val stands = Tiers.stands(pages(), mostKept)
        // The new page first: the old one is still there while it comes.
        for ((id, place) in byTab) slots[id]?.let { bring(it, place) }
        slots.values.filter { stands[it.tab?.id] != Stand.Shown }.forEach { putAway(it, stands.getValue(it.tab!!.id)) }
        for (slot in slots.values) {
            slot.tab?.put(if (slot.stand == Stand.Shown) Tier.Live else Tier.Hidden)
            waive(slot, slot.stand != Stand.Shown && !slot.staysAwake && !slot.isLeaving)
        }

        val loads = waiting.filterKeys { it in slots }
        waiting -= loads.keys
        loads.forEach { (id, load) -> slots[id]?.load(load.address, load.isFromOrigin, load.isReturn, load.step) }
    }

    /** Else its file is not read yet, or the profile of the private session is not there yet, or there is none. The tab asks for that. */
    private fun isThereFor(tab: EngineTab): Boolean {
        if (!tab.file.mayLoad) return false
        if (tab.isPrivate) privates.begin()
        return !tab.isPrivate || privates.name != null
    }

    /** Null: as [isThereFor]. A view never changes its profile, so the warm one serves the regular tabs of the first profile alone. */
    private fun slotFor(tab: EngineTab): PageSlot? {
        if (!isThereFor(tab)) return null
        if (tab.isPrivate) return PageSlot(factory, checkNotNull(privates.name), isPrivate = true, later, this)
        return (if (tab.profile == Profile.defaultID) warm.take() else null) ?: PageSlot(factory, names.getValue(tab.profile), isPrivate = false, later, this)
    }

    private class Place(val tab: EngineTab, val window: WindowEngines, val pane: Int)

    /** Null: as [isThereFor]. */
    private fun open(tab: EngineTab): PageSlot? {
        // What a page made is gone. Its file may still say that the tab stands elsewhere.
        if (!tab.file.mayLoad) return null
        val coming = tab.file.coming
        val entry = tab.history.here
        if (isLost(tab)) return null.also { tab.expired() }
        val slot = slotFor(tab) ?: return null
        slot.tab = tab
        slot.lastUse = ++uses
        slots[tab.id] = slot
        // A tab from before, or one that had given its view back. A load that waits has already put its address there.
        val step = coming ?: if (entry == null) tab.file.standing else (tab.history.step(0) as? TabHistory.Step.Load)?.let { PageStep(PageStep.Way.Load, entry = tab.history.mark(0), address = it.address) }
        step?.address?.takeUnless(LocalAddress::isNoPage)?.let { val _ = waiting.getOrPut(tab.id) { Waiting(it, isFromOrigin = false, isReturn = tab.isKnown || coming == null && entry != null && it == tab.lastVisited, step) } }
        return slot
    }

    private fun bring(slot: PageSlot, place: Place) {
        val page = slot.page
        val isThere = slot.window === place.window
        // In a window that nobody sees a quiet page rests, and it wakes before the first frame of the return.
        val isResting = !place.window.isSeen && !slot.staysAwake
        if (isThere && slot.stand == Stand.Shown) {
            rest(slot, isResting)
            move(slot, place)
            slot.pane = place.pane
            coverUndrawn(slot, place)
            return
        }
        Signposter.interval(Signposts.tabAttach) {
            slot.leaving = null
            if (!isThere) takeOut(slot)
            rest(slot, isResting)
            if (isThere) {
                move(slot, place)
                look(slot, PageLook.Shown)
                place.window.parent.drawsAnew(page)
            } else {
                look(slot, PageLook.Shown)
                putIn(slot, place.window, place.pane, below = false)
                if (slot.hasDrawn) place.window.cover(place.pane, page, place.tab)
            }
            coverUndrawn(slot, place)
            slot.pane = place.pane
            slot.stand = Stand.Shown
        }
    }

    /** A view that has drawn no page shows black or white of its own: in whichever way it comes before the eyes, it lies under Plain's paper until it has. */
    private fun coverUndrawn(slot: PageSlot, place: Place) {
        if (slot.hasDrawn) return
        place.window.coverUndrawn(place.pane, slot.page, place.tab, isLoading = slot.hasSight || slot.isLoading || place.tab.id in waiting)
        if (slot.hasSight) place.window.came(place.tab, slot.isLoading)
    }

    internal fun drawn(tab: EngineTab) { slotOf(tab)?.wasDrawn() }

    private fun move(slot: PageSlot, place: Place) {
        if (slot.pane == place.pane) return
        place.window.parent.move(slot.page, place.pane)
        place.window.moved(place.tab, place.pane)
    }

    private fun putAway(slot: PageSlot, stand: Stand) {
        if (slot.isLeaving) return
        if (slot.stand == Stand.Shown) {
            slot.tab?.let { slot.window?.uncover(it) }
            slot.stand = Stand.Heard
            if (slot.page.holdsKeys) {
                look(slot, PageLook.Clear)
                slot.leaving = later.afterFrame {
                    handOn(slot)
                    settle()
                }
                return
            }
        }
        when (stand) {
            Stand.Apart -> {
                takeOut(slot)
                rest(slot, !slot.staysAwake)
            }
            else -> {
                look(slot, PageLook.Invisible)
                if (slot.window == null) windows.firstOrNull { slot.tab?.id in it.neighbours }?.let { putIn(slot, it, 0, below = true) }
                rest(slot, stand == Stand.Kept && !slot.staysAwake)
            }
        }
        slot.stand = stand
    }

    private fun putIn(slot: PageSlot, window: WindowEngines, pane: Int, below: Boolean) {
        slot.page.hostIn(window.parent)
        window.parent.add(slot.page, pane, below)
        slot.window = window
        slot.pane = pane
        // As it was measured: every page in the window has it, the one on screen too.
        if (mostKept > 0) slot.page.keepDrawn(true)
    }

    private fun takeOut(slot: PageSlot) {
        val window = slot.window ?: return
        slot.tab?.let(window::uncover)
        if (mostKept > 0) slot.page.keepDrawn(false)
        window.parent.remove(slot.page)
        slot.page.hostIn(null)
        slot.window = null
        slot.leaving = null
        slot.stand = Stand.Apart
    }

    private fun look(slot: PageSlot, look: PageLook) {
        if (slot.look == look) return
        slot.look = look
        slot.page.stand(look)
    }

    private fun rest(slot: PageSlot, isResting: Boolean) {
        if (slot.isResting == isResting) return
        slot.isResting = isResting
        slot.page.rest(isResting)
    }

    private fun waive(slot: PageSlot, isWaived: Boolean) {
        if (slot.isWaived == isWaived) return
        slot.isWaived = isWaived
        slot.page.waive(isWaived)
    }

    private fun discard(slot: PageSlot) = Signposter.interval(Signposts.tabDiscard) { remove(slot) }

    private fun remove(slot: PageSlot) {
        val tab = slot.tab ?: return
        takeOut(slot)
        slots -= tab.id
        slot.close()
        slot.tab = null
        tab.history.engineHasGone()
        tab.file.viewIsGone(hasList = tab.history.here != null)
        tab.put(Tier.Discarded)
    }

    private companion object {
        val isTaken = AtomicBoolean()
    }
}
