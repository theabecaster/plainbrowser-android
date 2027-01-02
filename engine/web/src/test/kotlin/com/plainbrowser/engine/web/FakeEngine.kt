package com.plainbrowser.engine.web

import android.graphics.Bitmap
import android.content.Context
import android.view.View
import com.plainbrowser.core.browsercore.LoadFailure
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.Profile
import com.plainbrowser.core.browsercore.iosText
import com.plainbrowser.engine.web.scripts.ScriptHost
import com.plainbrowser.engine.web.scripts.ScriptView
import kotlin.math.abs
import kotlin.time.Duration
import kotlin.time.TimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.jupiter.api.Assertions.assertFalse

/** Pages that write down what is asked of them, in the order it is asked, in one list for the whole engine. */
internal class FakeEngine : EngineFactory {
    val said = mutableListOf<String>()
    val pages = mutableListOf<FakePage>()
    var arePaused = false
    private var done: ((EngineTrouble?) -> Unit)? = null

    var asked = 0
    override fun prepare(done: (EngineTrouble?) -> Unit) { asked++; this.done = done }
    fun isThere(trouble: EngineTrouble? = null) = done!!(trouble)

    /** The profile of each page, in the order of their making. */
    val profiles = mutableListOf<String>()
    override fun view(events: EngineViewEvents, profile: String, isPrivate: Boolean) = profiles.add(if (isPrivate) "$profile, with its scripts" else profile).let { FakePage("page ${pages.size}", said, events) }.also { pages += it }

    val auxiliaries = mutableListOf<FakeAuxiliary>()
    override fun auxiliary(kind: ScriptView, profile: String, isPrivate: Boolean, died: () -> Unit) = FakeAuxiliary(kind, isPrivate, died).also { auxiliaries += it }

    override fun pauseTimers(isPaused: Boolean) {
        arePaused = isPaused
        said += if (isPaused) "timers stop" else "timers go"
    }

    /** What was said since the last look. */
    fun heard() = said.toList().also { said.clear() }
}

/** The engine's profiles for the tests of the pool: a first start, or an ordinary one with [old] names of before beside Personal's. One that is loaded cannot be deleted. */
internal class FakeProfiles(old: List<String> = emptyList(), lost: Set<String> = emptySet()) : EngineProfiles {
    private val own = "regular.${Profile.defaultID.iosText}.1"
    private val loaded = HashSet<String>()
    val known = if (old.isEmpty()) mutableSetOf() else (old + own).toMutableSet()
    val marks = HashMap<String, String>()
    var wipesWork = true

    /** Until then nobody hears of a mark. */
    var readings: CompletableDeferred<Unit> = CompletableDeferred(Unit)

    /** Until then no mark is taken. */
    var writings: CompletableDeferred<Unit> = CompletableDeferred(Unit)
    private var note: NoteRead = if (old.isEmpty()) NoteRead.Missing else NoteRead.Found(ProfileNote(9, mapOf(Profile.defaultID to ProfileNote.Entry(own, own, 1)), lost))

    val gate = ProfileGate(this, CoroutineScope(Dispatchers.Unconfined), object : ProfileNotes {
        override fun read() = note
        override fun write(note: ProfileNote) { this@FakeProfiles.note = NoteRead.Found(note) }
    }, false, TimeSource.Monotonic, Dispatchers.Unconfined)

    override fun names() = known.toSet()
    override fun make(name: String) = object : EngineProfile {
        init { known += name; loaded += name }
        override suspend fun marks(): List<String> { readings.await(); return listOfNotNull(marks[name]) }
        override suspend fun markSince(mark: String) = emptyList<Long>()
        override suspend fun putMark(mark: String): Boolean { writings.await(); marks[name] = mark; return true }
        override suspend fun write() { writing.await(); written += name }
        override suspend fun wipe(): Boolean { whenWiped(name); wiping.await(); wiped += name; return wipesWork }
    }
    var whenWiped: (String) -> Unit = {}
    val wiped = mutableListOf<String>()
    val written = mutableListOf<String>()

    /** Until then no wipe has an answer. */
    var wiping: CompletableDeferred<Unit> = CompletableDeferred(Unit)
    /** Until then no cookie is written. */
    var writing: CompletableDeferred<Unit> = CompletableDeferred(Unit)
    val sessions get() = known.filter { it.startsWith("private-") }
    var whenDeleted = {}
    /** How often it was asked, and what happens meanwhile. */
    var forgets = 0
    var whenItForgets: suspend () -> Unit = {}
    override suspend fun forgetSites(listed: Set<String>?) { forgets++; whenItForgets() }
    override fun delete(name: String) = (name !in loaded && known.remove(name)).also { if (it) whenDeleted() }
}

internal class FakeAuxiliary(val kind: ScriptView, val isPrivate: Boolean, val died: () -> Unit) : AuxiliaryView {
    /** A real one stays for as long as the pane has it on the screen. */
    var isOnScreen = false
    var isClosed = false
    private var isAsked = false
    private var ended = {}
    override val view: View get() = error("no Android here")
    override val scripts: ScriptHost get() = error("no engine here")
    override fun preview(address: String) = Unit
    override fun hostIn(parent: PageParent?) = Unit
    override fun close(ended: () -> Unit) {
        check(!isAsked)
        isAsked = true
        this.ended = ended
        if (!isOnScreen) goes()
    }

    fun goes() {
        isClosed = true
        ended()
    }
}

internal class FakePage(val name: String, private val said: MutableList<String>, val events: EngineViewEvents) : EngineView {
    override val view: View get() = error("no Android here")
    override var holdsKeys = false
    var parent: PageParent? = null
    var look = PageLook.Shown
    var isResting = false
    var isWaived = true
    var isClosed = false
    var address: String? = null

    /** The word that the engine owes for a document. */
    class Word(val document: Long, private val then: () -> Unit) : () -> Unit by then
    val words = mutableListOf<Word>()

    /** The one that is in the view, counted. */
    var documents = 0L
    /** The next page that comes is another document. */
    private var isAnother = false
    /** The document in the view is the empty one, also while another is on its way. */
    private var isEmpty = false

    /** Something of Plain's own making, or the engine's error page. @param isAnother it has a document of its own */
    fun tells(state: PageState, isAnother: Boolean) {
        if (isAnother) {
            commits(isErrorPage = state.failure?.isOverPage == false)
            this.isAnother = true
        }
        isEmpty = state.isEmpty || isEmpty && state.failure?.isOverPage == true
        events.changed(state.copy(isEmpty = isEmpty))
    }

    private fun commits(isErrorPage: Boolean = false) {
        documents++
        events.pageHasGone(isErrorPage)
    }

    /** The error page of a first try is in the view, and the load goes on over it: nothing else is told. */
    fun fallsBack() {
        commits(isErrorPage = true)
        isAnother = true
        isEmpty = false
    }

    /** What a view does at once when it is told to rest. */
    var whenItRests = {}
    var whenItLoads = {}

    private fun say(what: String) {
        check(!isClosed) { "$name was closed, and is told: $what" }
        said += "$name $what"
    }

    override fun hostIn(parent: PageParent?) { say(if (parent == null) "in no window" else "in $parent"); this.parent = parent }
    override fun stand(look: PageLook) { say("$look"); this.look = look; if (look == PageLook.Invisible) holdsKeys = false }
    override fun keepDrawn(isOn: Boolean) = say(if (isOn) "stays drawn" else "need not be drawn")
    override fun rest(isResting: Boolean) { say(if (isResting) "rests" else "wakes"); this.isResting = isResting; whenItRests() }
    override fun waive(isWaived: Boolean) { this.isWaived = isWaived }
    override fun takeKeys() { say("takes the keys"); holdsKeys = true }

    /** It gives its word in the same turn. */
    var isQuick = false
    override fun whenDrawn(then: () -> Unit) { if (isQuick) then() else words += Word(documents, then) }
    override fun drawAgain() = say("draws again")

    /** Who waits for the choices of page appearance to be drawn, and whether it was told of them by someone who does not. */
    var shows: ((Boolean) -> Unit)? = null
    override fun appearancesChanged(drawn: ((Boolean) -> Unit)?) {
        say(if (drawn == null) "has other choices, unseen" else "has other choices")
        shows = drawn
    }
    /** Whether its last load brought back what its tab had. */
    var wasReturn = false

    override fun load(address: String, isReturn: Boolean) {
        wasReturn = isReturn
        isNobodys = false
        say("loads $address")
        whenItLoads()
        this.address = address
        isAsked = true
        events.changed(PageState(address, isLoading = true, isOnItsWay = true, isEmpty = isEmpty))
        if (beginsAtOnce) beginsWithIt()
    }

    /** False: the test says when the engine has begun with what it was told to load. */
    var beginsAtOnce = true

    fun beginsWithIt() {
        under = Any()
        events.begins(isByPage = false, navigation = under)
    }

    /** What the engine names the last load by that began. */
    var under: Any? = null

    /** Its last load came from the empty page. */
    var isNobodys = false
    override fun loadFromNobody(address: String) {
        load(address, isReturn = false)
        isNobodys = true
    }

    override fun stop() {
        isAsked = false
        say("stops")
        tellsPage()
    }

    /** What the last Reload said of a form. */
    var maySendForm: Boolean? = null
    override fun reload(maySendForm: Boolean) {
        this.maySendForm = maySendForm
        say("reloads")
    }
    override fun reloadAtTop() = say("reloads at its top")
    /** What the list gets as it is told to settle. */
    var whenItSettles = {}
    override fun settles() {
        val settles = whenItSettles
        // What was untold is told once.
        whenItSettles = {}
        settles()
    }
    override fun goBack() = say("back")
    override fun goForward() = say("forward")

    /** Its list of addresses, and the place in it. A load that comes is added. */
    var list = emptyList<String>()
    var at = -1
    private var isAsked = false

    /** The engine passes by what nobody touched. */
    var canGoBack = true
    override fun canGo(forward: Boolean) = if (forward) at < list.lastIndex else at > 0 && canGoBack
    override fun tellList() = lists()
    override fun letGoOfList() {
        say("lets go of its list")
        list = listOf(list[at])
        at = 0
        lists()
    }

    /** The document of each place, as long as the engine keeps it. */
    private val names = HashMap<Int, Any>()

    /** The document of the place [from] is that of [to] too. */
    fun sharesPlace(to: Int, from: Int) { names[to] = names[from] ?: names[to]!! }

    /** The engine brings a page back as it was, and does not make it anew. */
    var keepsPages = true

    private fun lists(isAnother: Boolean = false, isAsked: Boolean = false, isForm: Boolean? = null, hasFailed: Boolean = false, isKept: Boolean = false) {
        if (isAnother && !(isKept && at in names)) names[at] = Any()
        events.listed(list.map { PageHistory.Entry("Title of $it", it) }, at, isAnother, isAsked, isForm, hasFailed, navigation = under.takeIf { isAnother }, document = names[at].takeIf { isAnother })
    }

    /** The page went on to [address], by a link or a form in it. */
    fun goesTo(address: String, isForm: Boolean = false, hasFailed: Boolean = false, isAsked: Boolean = false, by: Any? = null) {
        if (by == null) begun() else under = by
        // One that was named is the word of an older load: what was asked for since is over.
        if (isAsked || by != null) this.isAsked = false
        this.address = address
        // The page before has gone by the time the list is told.
        commits()
        isAnother = false
        list = list.take(at + 1) + address
        at++
        lists(isAnother = true, isAsked, isForm, hasFailed)
        comes()
    }

    /** Another document is there at once: nobody was told of a load. */
    fun jumps() {
        isAnother = true
        comes()
    }

    private var hasBegun = false

    /** A load that the page began is on its way. */
    fun begins(isReload: Boolean = false, isStep: Boolean = false, isAgain: Boolean = false, isByPage: Boolean = true, isTold: Boolean = true) {
        hasBegun = true
        under = Any()
        events.begins(isByPage, isReload = isReload, isStep = isStep, isAgain = isAgain, navigation = under)
        if (isTold) events.changed(shown.copy(isLoading = true))
    }

    /** As the engine tells of every one, if the test has not. */
    private fun begun(isByPage: Boolean = true, isReload: Boolean = false, isStep: Boolean = false) {
        if (!hasBegun) begins(isReload, isStep, isByPage = isByPage, isTold = false)
        hasBegun = false
    }

    /** A finger on a link to another page. @param hasBegun the engine has told of the begin before */
    fun follows(hasBegun: Boolean = false) {
        events.tapped()
        leads(hasBegun)
    }

    /** As the engine tells of a link for some seconds after any touch. */
    fun leads(hasBegun: Boolean = false) {
        assertFalse(events.appTakes("https://link.example/", hasGesture = true, isRedirect = false, isSameLoad = false))
        events.followsLink(under.takeIf { hasBegun })
    }

    /** A link that is asked for over https first. It is the page that goes there, as if by itself. */
    fun triesOverHttps(hasBegun: Boolean = false) {
        events.triesLink(under.takeIf { hasBegun })
        begins(isAgain = true)
    }

    /** The same page once more, and not all of it. */
    fun isThereAgain() {
        begun()
        lists(isAnother = true)
    }

    /** The answer to a form that was sent to the page's own address takes its place. */
    fun answersInPlace(hasFailed: Boolean = false) {
        begun()
        lists(isAnother = true, isForm = true, hasFailed = hasFailed)
        tellsPage()
    }

    /** The page of its load takes the place of the one that is there, which has the same address. */
    fun comesInPlace() {
        isAsked = false
        lists(isAnother = true, isAsked = true, isForm = false)
        isAnother = true
        comes()
    }

    /** `location.replace`, or a Reload that was sent on. */
    fun replacedBy(address: String, isForm: Boolean? = false) {
        begun()
        this.address = address
        list = list.take(at) + address + list.drop(at + 1)
        lists(isAnother = true, isForm = isForm)
        isAnother = true
        comes()
    }

    /** `history.replaceState`. */
    fun rewrites(address: String) {
        events.begins(isByPage = true, isInside = true, navigation = Any())
        this.address = address
        list = list.take(at) + address + list.drop(at + 1)
        lists()
        comes()
    }

    /** `history.pushState`. */
    fun pushes(address: String) {
        events.begins(isByPage = true, isInside = true, navigation = Any())
        this.address = address
        list = list.take(at + 1) + address
        at++
        lists()
        comes()
    }

    /** What it asked for last did not come. @param isOverPage the page before is in the view still */
    fun fails(address: String, isOverPage: Boolean, isForm: Boolean? = null) {
        val failure = PageFailure(address, LoadFailure.NotFound, isOverPage, number = 1)
        if (isOverPage) return fails(failure)
        isAsked = false
        hasBegun = false
        commits(isErrorPage = true)
        this.address = address
        list = list.take(at + 1) + address
        at++
        lists(isAnother = true, isForm = isForm, hasFailed = true)
        events.changed(PageState(address, failure = failure))
    }

    /** The form of the page that is there went out again, and nobody answered. */
    fun failsAtItsReload() {
        begun(isByPage = false, isReload = true)
        commits(isErrorPage = true)
        lists(isAnother = true, isForm = true, hasFailed = true)
        events.changed(PageState(address, failure = PageFailure(address!!, LoadFailure.Other, isOverPage = false, number = 1)))
    }

    /** The engine has done what [goBack] and the like asked for. */
    fun isAt(place: Int, hasFailed: Boolean = false) {
        val isStep = place != at
        begun(isByPage = false, isReload = !isStep, isStep = isStep)
        commits()
        isAnother = false
        at = place
        address = list[place]
        lists(isAnother = true, hasFailed = hasFailed, isKept = isStep && keepsPages)
        comes()
    }

    /** What its tab had before this view. */
    var given: PageKept? = null
    override fun givesBack(kept: PageKept) { given = kept }

    /** What it answers when it is asked for its place. Null: it is busy for ever. */
    var place: String? = "[0,0,800,[]]"
    override fun askPlace(then: () -> Unit) {
        placed(place ?: return, isAsked = true)
        then()
    }
    fun placed(json: String, origin: String = PageKept.originOf(address!!)!!, isAsked: Boolean = false) = events.placed(PagePlace.of(json)!!, origin, isAsked)

    override fun source() = address?.let { PageSource(it, "agent") { to, _ -> "for=$to" } }
    override fun reloadFromOrigin() = say("reloads from the origin")
    override fun loadFromOrigin(address: String, isReturn: Boolean) {
        load(address, isReturn)
        say("from the origin")
    }

    /** Set: another list than its own. */
    var steps: List<HistoryStep>? = null
    private fun ownSteps() = list.mapIndexed { place, address -> HistoryStep("", address, place - at, address) }.filter { it.offset != 0 }.sortedBy { abs(it.offset) }
    override fun historySteps(forward: Boolean, limit: Int) = (steps ?: ownSteps()).filter { (it.offset > 0) == forward }.take(limit)
    override fun go(step: HistoryStep) = say("goes to ${step.address}")

    /** Its last words, which are nobody's. */
    override fun close() {
        say("closes")
        isClosed = true
        events.changed(PageState("about:blank"))
    }

    /** The engine begins a load that [load] did not ask for, over the page that is there. */
    fun setsOut() {
        isAnother = true
        events.changed(shown.copy(isLoading = true, isOnItsWay = true, isEmpty = isEmpty))
    }

    fun fails() {
        if (isAsked) {
            isAsked = false
            list = list.take(at + 1) + address!!
            at++
            lists(isAnother = true, isAsked = true, hasFailed = true)
        }
        shown = PageState(address, failure = PageFailure(address!!, LoadFailure.NotFound, isOverPage = true, number = 1))
        tellsPage()
    }

    /** What it says of the page that is there, or of none. */
    private var shown = PageState()
    private fun tellsPage() = events.changed(shown)

    /** The document of its load is there. */
    fun comes(title: String = "", isLoading: Boolean = false, hasFailed: Boolean = false) {
        if (isAsked || isAnother) commits()
        isEmpty = false
        isAnother = false
        if (isAsked) {
            isAsked = false
            list = list.take(at + 1) + address!!
            at++
            lists(isAnother = true, isAsked = true, hasFailed = hasFailed)
        }
        shown = PageState(address, title)
        events.changed(shown.copy(isLoading = isLoading))
    }

    /** Its load failed, and the engine has no entry for that. */
    fun fails(failure: PageFailure) {
        isAsked = false
        hasBegun = false
        hasFailure = at >= 0
        events.failed(under)
        events.cameToNothing(under)
        events.changed(shown.copy(address = failure.address, failure = failure))
    }

    private var hasFailure = false
    override fun leaveFailure() = hasFailure.also {
        hasFailure = false
        if (it) tellsPage()
    }

    /** An answer without a page, or a download. */
    fun comesToNothing() {
        isAsked = false
        hasBegun = false
        events.cameToNothing(under)
        tellsPage()
    }

    fun tells(use: PageUse = PageUse(), title: String = "") = events.changed(PageState(address, title, use = use))
}

internal class FakeWindow(private val name: String, private val said: MutableList<String>) : PageParent {
    /** From the bottom to the top. */
    val pages = mutableListOf<EngineView>()
    private val covers = LinkedHashMap<EngineTab, Int>()
    val covered get() = covers.values.toSet()
    fun cover(tab: EngineTab) = covers[tab]
    override val windowContext: Context get() = error("no Android here")

    override fun add(page: EngineView, pane: Int, below: Boolean) {
        check(page !in pages)
        said += "${(page as FakePage).name} into $name, pane $pane"
        if (below) pages.add(0, page) else pages += page
    }

    override fun move(page: EngineView, pane: Int) {
        check(page in pages)
        said += "${(page as FakePage).name} to pane $pane"
    }

    override fun remove(page: EngineView) {
        check(pages.remove(page))
        said += "${(page as FakePage).name} out of $name"
    }

    /** Whose cover says that a page is on its way. */
    val coming = mutableSetOf<EngineTab>()

    /** Those under which the page gets its keys. */
    private val withKeys = HashSet<EngineTab>()
    fun givesKeys(tab: EngineTab) = tab in withKeys
    override fun cover(pane: Int, tab: EngineTab, comes: Boolean, isDrawn: Boolean) {
        covers[tab] = pane
        if (comes) coming += tab else coming -= tab
        if (isDrawn) withKeys += tab else withKeys -= tab
    }
    var uncoverings = 0
    private val uncovered = HashMap<EngineTab, Int>()
    fun uncoverings(tab: EngineTab) = uncovered[tab] ?: 0
    override fun uncover(tab: EngineTab) {
        check(covers.remove(tab) != null)
        uncoverings++
        uncovered[tab] = uncoverings(tab) + 1
    }
    override var mayHoldPrivate = false
    override fun drawsAnew(page: EngineView) { said += "${(page as FakePage).name} is drawn" }
    override fun showing(page: EngineView) = PageShown.NotYet
    override fun toString() = name
}

internal class FakeCamera : TabCamera {
    val said = mutableListOf<String>()
    /** When a picture is there, or has come to nothing. */
    var takes = { ended: (isTaken: Boolean) -> Unit -> ended(true) }
    override fun take(id: TabID, isPrivate: Boolean, address: String, page: EngineView, parent: PageParent, moment: PictureMoment, ended: (isTaken: Boolean) -> Unit) {
        val pages = (parent as FakeWindow).pages
        said += "${(page as FakePage).name}${if (isPrivate) ", private" else ""}${if (pages.last() === page) "" else ", under another"}${mapOf(PictureMoment.WindowPauses to ", at a pause", PictureMoment.WindowStops to ", the last")[moment].orEmpty()}"
        takes(ended)
    }
    /** What a capture has for an answer, whenever that comes. */
    var answer = CompletableDeferred<Bitmap?>().also { it.complete(null) }
    override suspend fun capture(page: EngineView, parent: PageParent, width: Int): Bitmap? {
        said += "${(page as FakePage).name}, $width wide"
        return answer.await()
    }
    override fun showsNone(id: TabID) { said += "none" }
    override fun closed(id: TabID) { said += "closed" }
    override fun endPrivateSession() { said += "private ends" }
    override fun giveBackMemory() { said += "gives back" }
    fun heard() = said.toList().also { said.clear() }
}

/** Time that goes on when the test says so. */
internal class FakeTime : Later {
    private class Act(val at: Duration, val number: Int, val run: () -> Unit)

    private val acts = mutableListOf<Act>()
    private val frame = mutableListOf<Act>()
    private var now = Duration.ZERO
    private var number = 0
    val waits get() = acts.size

    override fun after(wait: Duration, act: () -> Unit) = put(acts, now + wait, act)
    override fun afterFrame(act: () -> Unit) = put(frame, now, act)

    /** So long the main thread has something to do before it is idle. */
    var busyFor = Duration.ZERO
    override fun whenIdle(act: () -> Unit) = put(acts, now + busyFor, act)

    private fun put(list: MutableList<Act>, at: Duration, run: () -> Unit): Later.Cancel {
        val act = Act(at, number++, run)
        list += act
        return Later.Cancel { list -= act }
    }

    fun pass(time: Duration) {
        val end = now + time
        while (true) {
            val next = acts.filter { it.at <= end }.minWithOrNull(compareBy({ it.at }, { it.number })) ?: break
            acts -= next
            now = next.at
            next.run()
        }
        now = end
    }

    /** The first that waits for a frame, alone: what comes after a frame may come late, when the next has begun. */
    fun oneFrameActRuns() = frame.removeAt(0).run()

    fun frameEnds() {
        val due = frame.toList()
        frame.clear()
        due.forEach { it.run() }
    }
}
