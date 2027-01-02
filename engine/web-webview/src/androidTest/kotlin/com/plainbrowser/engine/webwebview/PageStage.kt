package com.plainbrowser.engine.webwebview

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.WebView
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.Navigation
import androidx.webkit.NavigationListener
import androidx.webkit.Page
import androidx.webkit.WebViewCompat
import com.plainbrowser.core.browsercore.PageAppearanceChoices
import com.plainbrowser.core.browsercore.PressedElement
import com.plainbrowser.core.browsercore.SitePermission
import com.plainbrowser.engine.web.EngineView
import com.plainbrowser.engine.web.EngineViewEvents
import com.plainbrowser.engine.web.PageFile
import com.plainbrowser.engine.web.PageHistory
import com.plainbrowser.engine.web.PageQuestion
import com.plainbrowser.engine.web.PageRules
import com.plainbrowser.engine.web.PageState
import com.plainbrowser.engine.web.ProfileGate
import com.plainbrowser.engine.web.StoppedTrackers
import com.plainbrowser.engine.web.TrackersOfPage
import com.plainbrowser.engine.web.scripts.FrameDocument
import com.plainbrowser.engine.web.scripts.HeldPopup
import com.plainbrowser.testing.webcontract.FramesServer
import com.plainbrowser.testing.webcontract.Ground
import com.plainbrowser.testing.webcontract.inWindow
import java.io.File
import kotlin.coroutines.resume
import kotlin.io.path.createTempDirectory
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertNull

internal class Told : EngineViewEvents {
    val states = mutableListOf<PageState>()
    val parts = mutableListOf<Double>()
    val refused = mutableListOf<Pair<String, Boolean>>()
    var deaths = 0
    val now get() = states.lastOrNull() ?: PageState()
    override fun changed(state: PageState) { states += state }
    override fun progressed(value: Double) { parts += value }
    override fun refused(address: String, isThere: Boolean, by: Any?) {
        refused += address to isThere
        order += "refused $address"
    }

    /** What was refused, and between that the engine's words of loads if a test writes them here ([tellsOrder]). */
    val order = mutableListOf<String>()
    override fun died() { deaths++ }

    /** What history would be told. */
    val visits = mutableListOf<String>()
    override fun visited(address: String, title: String) { visits += "$address [$title]" }
    override fun named(address: String, title: String) { visits += "$address is now [$title]" }

    /** The Privacy Report's counts, each as it was told. */
    val trackers = mutableListOf<TrackersOfPage>()
    override fun trackers(of: TrackersOfPage) { trackers += of }

    val stopped = mutableListOf<StoppedTrackers>()
    override fun stopped(trackers: StoppedTrackers) { stopped += trackers }

    /** How many pages have gone, the empty one of the beginning too. */
    var pagesGone = 0
    /** After how many states the engine's error page took the place of one. */
    val errorPages = mutableListOf<Int>()
    var atPage: () -> Unit = {}
    override fun pageHasGone(isErrorPage: Boolean) {
        atPage()
        pagesGone++
        if (isErrorPage) errorPages += states.size
    }

    /** What the page asked, and what it gets for an answer. */
    val asked = mutableListOf<String>()
    var answer: (PageQuestion<*>) -> Any? = { it.unasked }

    /** Set: the next question waits, and here is the way to answer it. */
    var holds = false
    var held: ((Any?) -> Unit)? = null

    @Suppress("UNCHECKED_CAST")
    override fun <A> asks(question: PageQuestion<A>, answer: (A) -> Unit) {
        asked += question.said
        if (holds) held = { answer(it as A) } else answer(this.answer(question) as A)
    }

    /** What the page wants of the phone, in one line each, and what it gets. Null: it waits, and [wished] has the way to answer. */
    val wishes = mutableListOf<String>()
    var allows: Boolean? = false
    val wished = mutableListOf<(Boolean) -> Unit>()
    override fun wants(permissions: List<SitePermission>, site: String, answer: (Boolean) -> Unit): () -> Unit {
        wishes += "$site wants ${permissions.joinToString()}"
        allows?.let(answer) ?: wished.add(answer)
        return {
            wishes += "taken back"
            wished -= answer
            answer(false)
        }
    }

    /** Makes the view of a window that the page opens. */
    var window: () -> EngineView? = { null }
    override fun opensWindow(): EngineView? {
        moves += "window"
        return window()
    }
    override fun closesWindow() { moves += "closes" }

    val files = mutableListOf<PageFile>()
    /** As the engine tells of a file. */
    var atFile: () -> Unit = {}
    override fun brings(file: PageFile) { atFile(); files += file }

    /** What the engine refused: its frame, and where it was to lead. */
    val popups = mutableListOf<Pair<FrameDocument, HeldPopup>>()
    override fun heldBack(document: FrameDocument, popup: HeldPopup) { popups += document to popup }

    /** What happened with links and fingers, in one line each. */
    val moves = mutableListOf<String>()
    override fun tapped() { moves += "tap" }
    override fun followsLink(navigation: Any?) {
        moves += "link"
        begun += if (navigation != null) "a link that had begun" else "a link"
    }

    /** Whose the navigations are that began, and of which kind, in one line each. */
    val begun = mutableListOf<String>()
    override fun begins(isByPage: Boolean, isInside: Boolean, isReload: Boolean, isStep: Boolean, isAgain: Boolean, navigation: Any?) {
        if (!isInside && navigation != null) ends.putIfAbsent(navigation, emptyList())
        begun += listOfNotNull(if (isByPage) "the page" else "Plain", "inside".takeIf { isInside }, "reload".takeIf { isReload }, "step".takeIf { isStep }, "again".takeIf { isAgain }).joinToString(" ")
    }
    override fun triesLink(navigation: Any?) {
        begun += "over https"
        ends(navigation, "over https")
    }

    /** What was told of the end of each navigation that begins another page or has ended: one word, or it is counted twice. */
    val ends = LinkedHashMap<Any, List<String>>()
    private fun ends(navigation: Any?, how: String) { if (navigation != null && navigation !== EngineViewEvents.LATE) ends[navigation] = ends[navigation].orEmpty() + how }
    override fun listed(list: List<PageHistory.Entry>, current: Int, isAnother: Boolean, isAsked: Boolean, isForm: Boolean?, hasFailed: Boolean, navigation: Any?, document: Any?) {
        if (isAnother) answersForm = isForm
        ends(navigation, "a page")
    }

    /** What was said last of a page that came: whether it answers a form. */
    var answersForm: Boolean? = null
    override fun cameToNothing(navigation: Any?) = ends(navigation, "nothing")

    /** Whether an address may be asked for in the clear once https has failed. */
    var mayGoOn = true
    override fun goesOn(navigation: Any?): Boolean {
        ends(navigation, if (mayGoOn) "in the clear" else "not again")
        return mayGoOn
    }

    /** Each address that an app might have, and what the view says of it. [takes]: an app has it. */
    val offered = mutableListOf<String>()
    var takes: (String) -> Boolean = { false }
    override fun appTakes(address: String, hasGesture: Boolean, isRedirect: Boolean, isSameLoad: Boolean): Boolean {
        offered += "$address${if (!isRedirect) ", a link" else if (isSameLoad) ", sent on" else ", of another load"}"
        return takes(address)
    }

    val pressed = mutableListOf<PressedElement>()
    override fun pressed(element: PressedElement) { pressed += element }
    override fun leavesPlain(address: String, hasGesture: Boolean, isMainFrame: Boolean) {
        moves += "$address${if (hasGesture) ", touched" else ""}${if (isMainFrame) "" else ", in a frame"}"
    }
}

/** The site and the words of a question, in one line. */
internal val PageQuestion<*>.said get() = when (this) {
    is PageQuestion.Says -> "$site says $text"
    is PageQuestion.Confirms -> "$site asks $text"
    is PageQuestion.WantsText -> "$site wants $text, $given"
    is PageQuestion.Allows, is PageQuestion.LeavesPlain -> error("no view asks this way")
    is PageQuestion.Files -> "wants ${ask.wants}, ${ask.accept}${if (ask.isCapture) " now" else ""}${ask.name?.let { ", $it" }.orEmpty()}"
    is PageQuestion.SignIn -> "$host: who?${if (isInClear) " in clear" else ""}${if (hasFailed) " again" else ""}"
}

/** One for all tests here, apart from the gate: what they prove is not the profile's. */
internal fun WebViewFactory.testProfile() = "stage".also { val _ = profiles.make(it) }

/** The app's own way, with a store that begins empty. */
internal fun WebViewFactory.testGate(folder: File = createTempDirectory("gate").toFile()) = ProfileGate(profiles, CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate), { folder }, isIsolated = true)

internal class Stage(val factory: WebViewFactory, val ground: Ground, val server: FramesServer, scope: CoroutineScope) : CoroutineScope by scope {
    fun page(told: EngineViewEvents) = factory.view(told, factory.testProfile()).also {
        it.hostIn(ground)
        ground.add(it, 0, below = false)
    }

    fun end(page: WebViewPage) {
        (page.view.parent as? ViewGroup)?.removeView(page.view)
        page.hostIn(null)
        page.close()
    }
}

internal fun onStage(limit: Duration = 60.seconds, rules: PageRules = PageRules.None, secure: (String) -> String? = { null }, mayUseLocalNetwork: () -> Boolean = { true }, wantsDesktop: (String) -> Boolean? = { null }, appearances: (Boolean) -> PageAppearanceChoices = { PageAppearanceChoices() }, act: suspend Stage.() -> Unit) = InstrumentationRegistry.getInstrumentation().inWindow { activity ->
    FramesServer { WebViewContractTests.asset("frames/$it") }.use { server ->
        runBlocking {
            withContext(Dispatchers.Main) {
                withTimeout(limit) {
                    val factory = WebViewFactory(activity.applicationContext, CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate), { rules }, secure, mayUseLocalNetwork = mayUseLocalNetwork, wantsDesktop = { address, _ -> wantsDesktop(address) }, appearances = appearances)
                    assertNull("this WebView has all that Plain needs", suspendCancellableCoroutine { on -> factory.prepare { on.resume(it) } })
                    Stage(factory, Ground(activity), server, this).act()
                }
            }
        }
    }
}

internal suspend fun until(what: String, limit: Duration = 10.seconds, isTrue: suspend () -> Boolean) {
    repeat((limit / 50.milliseconds).toInt()) {
        if (isTrue()) return
        // The interval of a bounded wait: the engine's words come when they come.
        delay(50.milliseconds)
    }
    throw AssertionError("never: $what")
}

internal fun WebViewPage.tellsOrder(told: Told) = WebViewCompat.addNavigationListener(view as WebView, object : NavigationListener {
    override fun onNavigationStarted(navigation: Navigation) { told.order += "started ${navigation.url}" }
    override fun onNavigationRedirected(navigation: Navigation) { told.order += "sent on to ${navigation.url}" }
    override fun onNavigationCompleted(navigation: Navigation) { told.order += "ended ${navigation.url}, a page ${navigation.didCommit()}, status ${navigation.statusCode}, error ${runCatching { navigation.webResourceError?.errorCode }.getOrElse { "unknown" }}" }
})

/** Hands the engine's words of loads on to a page, and keeps them, or [only] that one, while [holds]: in which order the engine says them cannot be chosen. */
internal class LateWords(private val page: WebViewPage, private val only: String? = null) : NavigationListener {
    var holds = false
    private val kept = mutableListOf<Pair<String, () -> Unit>>()

    init {
        WebViewCompat.removeNavigationListener(page.view as WebView, page.navigations)
        WebViewCompat.addNavigationListener(page.view as WebView, this)
    }

    private fun says(name: String, word: () -> Unit) { if (holds && (only == null || only == name)) kept += name to word else word() }

    /** @return what it kept */
    fun speaks(): List<String> {
        holds = false
        val words = kept.toList()
        kept.clear()
        words.forEach { (_, word) -> word() }
        return words.map { it.first }
    }

    override fun onNavigationStarted(navigation: Navigation) = says("started") { page.navigations.onNavigationStarted(navigation) }
    override fun onNavigationRedirected(navigation: Navigation) = says("sent on") { page.navigations.onNavigationRedirected(navigation) }
    override fun onNavigationCompleted(navigation: Navigation) = says("ended") { page.navigations.onNavigationCompleted(navigation) }
    override fun onPageLoadEvent(page: Page) = says("loaded") { this.page.navigations.onPageLoadEvent(page) }
    override fun onPageDeleted(page: Page) = says("gone") { this.page.navigations.onPageDeleted(page) }
}

/** For what must not happen: long enough for it to show. No event tells of nothing. */
internal suspend fun still() = delay(800.milliseconds)

/** A person's finger in the middle. Without one the engine takes a page for one that nobody used, and Back leads past it. */
internal suspend fun WebViewPage.touch() {
    var isDrawn = false
    whenDrawn { isDrawn = true }
    until("the page is drawn") { isDrawn }
    still()
    val end = SystemClock.uptimeMillis()
    // It rested on the glass for 60 ms.
    for ((action, at) in listOf(MotionEvent.ACTION_DOWN to end - 60, MotionEvent.ACTION_UP to end)) {
        val event = MotionEvent.obtain(end - 60, at, action, view.width / 2f, view.height / 2f, 0)
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        view.dispatchTouchEvent(event)
        event.recycle()
    }
}
