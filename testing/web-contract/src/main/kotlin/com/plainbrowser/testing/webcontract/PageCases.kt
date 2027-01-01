package com.plainbrowser.testing.webcontract

import android.app.Instrumentation
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.PixelCopy
import com.plainbrowser.core.browsercore.LoadFailure
import com.plainbrowser.engine.web.PageState
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * What an engine can do, asked through the seam alone (docs/plan/01, 2.10): the rows "Engine contract, part 1" of uitests/plans/suites.tsv. The engine module's test names
 * its factory and calls each case from the test thread.
 */
class PageCases(private val phone: Instrumentation, private val engine: EngineRule, private val rule: OneRule, read: (String) -> String) : AutoCloseable {
    private val server = FramesServer { read("frames/$it") }

    fun prepare() = phone.inWindow { onMain { engine.prepare() } }

    /** A page with a picture that never comes is there and loads on. */
    fun loadAndCommit() = inWindow { window ->
        val page = engine.page(window)
        val address = at("told.html?waits")
        page.tell { load(address) }
        same(listOf(address, true, true), page.now.run { listOf(this.address, isLoading, isOnItsWay) }, "address, loading and on its way, right after the call")
        page.until("the page is there and loads on") { !isOnItsWay && isLoading && title.startsWith("Told") }
        same(address, page.now.address, "its address")
        val arrivals = page.now.arrival
        page.read("told.html?whole")
        same(arrivals + 1, page.now.arrival, "arrivals after one more page")
    }

    fun backAndForward() = inWindow { window ->
        val page = engine.page(window)
        fun ways() = page.now.run { canGoBack to canGoForward }
        fun steps(forward: Boolean) = page.tell { historySteps(forward, limit = 9) }.size
        val (first, second) = listOf("told.html?1", "told.html?2")
        page.read(first)
        same(false to false, ways(), "Back and Forward on the first page")
        page.read(second)
        same(true to false, ways(), "Back and Forward on the second")
        same(1 to 0, steps(forward = false) to steps(forward = true), "steps back and forward")
        page.tell { goBack() }
        page.until("the first page is back") { address == at(first) && !isLoading }
        same(false to true, ways(), "Back and Forward after Back")
        same(0 to 1, steps(forward = false) to steps(forward = true), "steps back and forward after Back")
        page.tell { goForward() }
        page.until("the second page is back") { address == at(second) && !isLoading }
        same(true to false, ways(), "Back and Forward after Forward")
    }

    /** Those of the page, and then those that it gives itself. */
    fun titleAndAddress() = inWindow { window ->
        val page = engine.page(window)
        page.tell { load(at("told.html?moves")) }
        page.until("its own address and title") { address == at("told.html?moves") && title.startsWith("Told") }
        page.until("the ones it gave itself") { address == at("moved") && title.startsWith("Moved") }
        holds(page.states.none { it.address == at("moved") && it.isOnItsWay }) { "a move inside the page counts as a page on its way" }
    }

    fun stopLoading() = inWindow { window ->
        val page = engine.page(window)
        page.read("told.html?1")
        val before = page.now
        page.tell { load(at("held")) }
        same(at("held") to true, page.now.run { address to isLoading }, "address and loading, right after the call")
        page.tell { stop() }
        page.until("the page before is all there is") { !isLoading && !isOnItsWay && address == before.address && title == before.title }
        page.tell { load(at("told.html?waits")) }
        page.until("a page that loads on") { !isOnItsWay && isLoading && title.startsWith("Told") && title != before.title }
        page.tell { stop() }
        page.until("it has ended, and stays") { !isLoading && address == at("told.html?waits") }
    }

    /** One for each page that came, and none for a load that failed. */
    fun aVisitForEachPage() = inWindow { window ->
        val page = engine.page(window)
        val pages = listOf("told.html?1", "told.html?2")
        pages.forEach { page.read(it) }
        page.fails()
        same(pages.map(::at), page.visits.toList(), "the visits")
    }

    /** The reason is Plain's own word, and the address is the one that was asked for. */
    fun whyThereIsNoPage() = inWindow { window ->
        val page = engine.page(window)
        page.fails()
        val before = checkNotNull(page.now.failure).number
        page.tell { reload() }
        page.until("it failed again") { !isLoading && failure.let { it != null && it.number != before } }
        page.read("told.html?1")
        same(null, page.now.failure, "the reason once a page is there")
    }

    /** The page stands still until the shell has answered. */
    fun aQuestionHasItsAnswer() = inWindow { window ->
        val page = engine.page(window)
        page.answers.addAll(listOf(true, "Heron"))
        page.tell { load(at("asks.html?question")) }
        page.until("both answers are in the page") { title == "Told true Heron" }
        page.answers.addAll(listOf(false, null))
        page.tell { reload() }
        page.until("and those of the next time") { title == "Told false null" }
    }

    fun aPopupOnlyFromATap() = inWindow { window ->
        val page = engine.page(window)
        page.tell { load(at("asks.html?window")) }
        page.until("the script was refused") { title == "Told null" && !isLoading }
        same(0, page.windows.size, "windows without a tap")
        page.tap()
        page.waitUntil("the tap opens one") { windows.size == 1 }
        val child = page.windows.single()
        child.until("its page is there") { address == at("told.html?window") && !isLoading && title.startsWith("Told") }
        same("Told null", page.now.title, "the page that opened it")
    }

    /** Asked as soon as the page is there, the word comes when its picture is on the screen, and not before. */
    fun firstPaint() = inWindow { window ->
        val page = engine.page(window)
        page.tell { load(at("told.html?waits")) }
        page.until("the page is there") { !isOnItsWay }
        page.isDrawnIn(window)
    }

    /** The page has a number of its own in its title: another load would have another. */
    fun aViewBetweenTwoHosts() = phone.inWindow { first ->
        lateinit var page: EnginePage
        onMain {
            page = engine.page(Ground(first))
            page.read("told.html?1")
            page.isDrawnIn(Ground(first))
        }
        phone.inSecondWindow { activity -> onPages(activity) { second ->
            val before = page.now
            val told = page.states.size
            page.goTo(second)
            page.isDrawnIn(second)
            // For what must not happen: long enough for a load to show. No event tells of nothing.
            delay(800.milliseconds)
            same(before.run { listOf(address, title, arrival) }, page.now.run { listOf(address, title, arrival) }, "the page in its next window")
            holds(page.states.drop(told).none { it.isLoading }) { "it loaded again" }
        } }
    }

    /** It fails at the address that was asked for, like one without a network, and the page before is still there. */
    fun aBlockedRequest() = inWindow { window ->
        val page = engine.page(window)
        page.read("told.html?1")
        val asked = server.nothings
        rule.stopped = at("nothing")
        try {
            page.tell { load(at("nothing")) }
            page.until("the rule's word") { page.refused.isNotEmpty() }
            // As above: a request would have come by then.
            delay(800.milliseconds)
        } finally {
            rule.stopped = null
        }
        same(listOf(at("nothing") to false), page.refused.toList(), "what was refused, and whether it is there")
        same(asked, server.nothings, "requests of the refused page")
        same(listOf(at("nothing"), LoadFailure.BlockedByPlain, true), page.now.run { listOf(address, failure?.reason, failure?.isOverPage) }, "its address, the reason, and whether the page before is there")
        // The control: without the rule the server is asked.
        page.tell { load(at("nothing")) }
        page.until("the server is asked") { server.nothings == asked + 1 }
    }

    /** The view lives on in no window, and nothing holds the one that it was in. */
    fun teardownLeaksNoActivity() {
        lateinit var page: EnginePage
        lateinit var left: Closed
        phone.inWindow { activity ->
            onMain {
                page = engine.page(Ground(activity))
                page.read("told.html?1")
                page.isDrawnIn(Ground(activity))
                left = Closed("a window", mapOf("the window" to activity))
                page.goTo(null)
            }
        }
        // With another window in front: Android itself holds the last one for a while.
        inWindow { window ->
            same(emptyList<String>(), left.waitFor(10.seconds), "what is still there of the window")
            page.goTo(window)
            page.isDrawnIn(window)
        }
    }

    /** Every page is closed by now. */
    override fun close() {
        engine.close()
        server.close()
    }

    private fun at(path: String) = "${server.origin}/$path"

    private fun inWindow(act: suspend (Ground) -> Unit) = phone.inWindow { onPages(it, act) }

    /** Closes every page in the end. */
    private fun onPages(activity: ContractActivity, act: suspend (Ground) -> Unit) = onMain { try { act(Ground(activity)) } finally { engine.closePages() } }

    private fun onMain(act: suspend () -> Unit) = runBlocking { withContext(Dispatchers.Main) { withTimeout(40.seconds) { act() } } }

    /** Nobody listens there. */
    private suspend fun EnginePage.fails() {
        val nobody = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { "http://127.0.0.1:${it.localPort}/" }
        tell { load(nobody) }
        until("the reason") { !isLoading && failure?.reason == LoadFailure.Refused }
        same(nobody, now.failure?.address, "the address that failed")
    }

    /** A person's finger in the middle, on a page that is drawn and a little older. */
    private suspend fun EnginePage.tap() {
        withTimeout(10.seconds) { suspendCancellableCoroutine { on -> tell { whenDrawn { on.resume(Unit) } } } }
        // The engine takes no finger that could have been meant for the page before, and has no event for it.
        delay(800.milliseconds)
        val end = SystemClock.uptimeMillis()
        for ((action, at) in listOf(MotionEvent.ACTION_DOWN to end - 60, MotionEvent.ACTION_UP to end)) tell {
            val event = MotionEvent.obtain(end - 60, at, action, view.width / 2f, view.height / 2f, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            view.dispatchTouchEvent(event)
            event.recycle()
        }
    }

    private suspend fun EnginePage.read(path: String) {
        tell { load(at(path)) }
        until("$path is read") { address == at(path) && !isLoading && !isOnItsWay && title.startsWith("Told") }
    }

    private suspend fun EnginePage.until(what: String, holds: PageState.() -> Boolean) = waitUntil(what) { now.holds() }

    private suspend fun EnginePage.waitUntil(what: String, holds: EnginePage.() -> Boolean) {
        repeat(500) {
            if (holds()) return
            // The interval of a bounded wait of 10 s: the engine's words come when they come.
            delay(20.milliseconds)
        }
        throw AssertionError("never: $what. After ${states.size} words: $now")
    }

    /** The word of the engine, one frame of the window, and then the colour in its middle. */
    private suspend fun EnginePage.isDrawnIn(window: Ground) {
        val activity = window.activity
        withTimeout(10.seconds) { suspendCancellableCoroutine { on -> tell { whenDrawn { on.resume(Unit) } } } }
        withTimeout(5.seconds) {
            suspendCancellableCoroutine { on ->
                activity.ground.viewTreeObserver.registerFrameCommitCallback { on.resume(Unit) }
                activity.ground.invalidate()
            }
        }
        val middle = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        val (x, y) = activity.ground.run { width / 2 to height / 2 }
        val copied = suspendCancellableCoroutine { on -> PixelCopy.request(activity.window, Rect(x, y, x + 1, y + 1), middle, { on.resume(it) }, Handler(Looper.getMainLooper())) }
        same(PixelCopy.SUCCESS, copied, "the look at the window")
        same("#%08X".format(Color.parseColor("#1a7f37")), "#%08X".format(middle.getPixel(0, 0)), "the colour in the middle of the window, once the page is told as drawn")
    }
}
