package com.plainbrowser.engine.webwebview

import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.webkit.WebView
import com.plainbrowser.core.browsercore.PageFoot
import com.plainbrowser.engine.web.EngineViewEvents
import com.plainbrowser.engine.web.PageState
import com.plainbrowser.engine.web.scripts.ScriptWorld
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a real WebView tells of a page that a finger moves: its offset, and a pull that nobody in the page has used. */
class WebViewScrollsTests {
    private val long = "<div style='height:6000px;background:linear-gradient(#fff,#888)'>x</div>"
    private fun box(style: String = "") = "<div id=box style='position:fixed;inset:0;overflow:auto;$style'><div style='height:6000px;background:linear-gradient(#fdd,#833)'>x</div></div>"

    private val pages = mapOf(
        "/long" to long,
        "/short" to "<p>x",
        "/box" to box() + long,
        "/box-scrolled" to box() + long + "<script>box.scrollTop = 2000</script>",
        "/box-contains" to box("overscroll-behavior:contain") + long,
        "/none" to "<style>html{overscroll-behavior:none}</style>$long",
        "/contain" to "<style>html{overscroll-behavior:contain}</style>$long",
        "/own-pull" to "$long<script>addEventListener('touchmove', e => e.preventDefault(), { passive: false })</script>",
        "/map" to "<div style='position:fixed;inset:0;touch-action:none;background:#cdf'></div>$long",
        "/down" to "$long<script>scrollTo(0, 900)</script>",
        // It keeps its own place, as some do, and was at its top when it was left.
        "/keeps" to "$long<script>scrollTo(0, sessionStorage.y ?? 0); addEventListener('scroll', () => sessionStorage.y = scrollY)</script>",
        "/none-of-body" to "<style>body{overscroll-behavior:none}</style>$long",
        "/busy" to "$long<script>setInterval(() => { const end = performance.now() + 40; while (performance.now() < end); }, 50)</script>",
        "/hangs" to "$long<script>addEventListener('touchstart', () => { const end = performance.now() + 2000; while (performance.now() < end); }, { passive: true })</script>",
    ).mapValues { "<!doctype html><meta name=viewport content='width=device-width'><style>body{margin:0}</style>${it.value}" }

    private class Heard : EngineViewEvents {
        var state = PageState()
        val offsets = mutableListOf<Int>()
        var height = 0
        var width = 0
        var pulls = 0
        override fun changed(state: PageState) { this.state = state }
        override fun progressed(value: Double) {}
        /** Where each step says that it began, beside where the last one ended. */
        val gaps = mutableListOf<Int>()
        override fun scrolled(from: Int, offset: Int, height: Int, width: Int) { offsets.lastOrNull()?.let { gaps += from - it }; offsets += offset; this.height = height; this.width = width }
        /** What was known at each step, and what came later. */
        val known = mutableListOf<Boolean?>()
        val answers = mutableListOf<Boolean>()
        private var askedAt = 0L
        var took = 0L
        override fun pulled(mayReload: Boolean?) {
            if (pulls++ == 0) askedAt = SystemClock.elapsedRealtimeNanos()
            known += mayReload
        }
        override fun pullAnswered(mayReload: Boolean) {
            took = (SystemClock.elapsedRealtimeNanos() - askedAt) / 100_000
            answers += mayReload
        }
        val begun = mutableListOf<Boolean>()
        override fun begins(isByPage: Boolean, isInside: Boolean, isReload: Boolean, isStep: Boolean, isAgain: Boolean, navigation: Any?) { begun += isReload }
        var leaves = 0
        override fun pageLeaves() { leaves++ }
        override fun died() {}
        fun forgets() { offsets.clear(); known.clear(); answers.clear(); pulls = 0 }
    }

    private class Finger(private val web: WebView) {
        private val began = SystemClock.uptimeMillis()
        private var y = web.height / 2f

        init { tell(MotionEvent.ACTION_DOWN) }

        private fun tell(action: Int) {
            val event = MotionEvent.obtain(began, SystemClock.uptimeMillis(), action, web.width / 2f, y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            web.dispatchTouchEvent(event)
            event.recycle()
        }

        /** A step in each frame, as the glass tells them. */
        suspend fun goes(by: Float) {
            repeat(STEPS) {
                y += by / STEPS
                tell(MotionEvent.ACTION_MOVE)
                delay(16.milliseconds)
            }
        }

        /** It stands first, so the page does not coast. */
        suspend fun leaves() {
            delay(150.milliseconds)
            tell(MotionEvent.ACTION_MOVE)
            tell(MotionEvent.ACTION_UP)
        }

        private companion object { const val STEPS = 20 }
    }

    private suspend fun Stage.open(site: TestSite, path: String): Pair<WebViewPage, Heard> {
        val heard = Heard()
        val page = page(heard)
        page.load("http://127.0.0.1:${site.port}$path")
        until("$path is there") { heard.state.address?.endsWith(path) == true && !heard.state.isLoading }
        var isDrawn = false
        page.whenDrawn { isDrawn = true }
        until("$path is drawn") { isDrawn }
        still()
        heard.forgets()
        return page to heard
    }

    /** Only a page with nothing left above, and a finger that the page does not want for itself. What a whole page says of its edge is not told here. */
    @Test fun aPullIsToldWhereThePageLeavesItOver() = TestSite { pages[it] }.use { site ->
        onStage {
            val said = LinkedHashMap<String, Boolean>()
            val asked = pages.keys - setOf("/busy", "/hangs", "/keeps")
            for (path in asked) {
                val (page, heard) = open(site, path)
                val web = page.view as WebView
                val finger = Finger(web)
                finger.goes(by = web.height * 0.3f)
                finger.leaves()
                still()
                Log.i("scrolls", "$path: pulled ${heard.pulls} times, offsets ${heard.offsets}")
                said[path] = heard.pulls > 0
                end(page)
            }
            assertEquals(asked.associateWith { it in setOf("/long", "/short", "/box", "/none", "/contain", "/none-of-body") }, said)
        }
    }

    /** The page is asked once, at the first step of its first pull, and only `none` of the root element is a no. */
    @Test fun thePageSaysAtItsFirstPullWhetherItTakesOne() = TestSite { pages[it] }.use { site ->
        onStage(limit = 150.seconds) {
            for (path in listOf("/long", "/none", "/contain", "/none-of-body", "/busy", "/hangs")) {
                val (page, heard) = open(site, path)
                val web = page.view as WebView
                suspend fun pull() = Finger(web).run {
                    goes(by = web.height * 0.3f)
                    leaves()
                }
                pull()
                until("$path answers") { heard.answers.isNotEmpty() }
                Log.i("scrolls", "$path says ${heard.answers} after ${heard.took} tenths of a ms, known at each step: ${heard.known}")
                val may = path != "/none"
                assertEquals(path, listOf(may), heard.answers)
                assertEquals("$path: it is not known at the first step", null, heard.known.first())
                heard.forgets()
                pull()
                until("$path is pulled again") { heard.pulls > 0 }
                assertEquals("$path: known, and not asked again", setOf<Boolean?>(may) to emptyList<Boolean>(), heard.known.toSet() to heard.answers)
                if (path == "/none") {
                    page.load("http://127.0.0.1:${site.port}/long")
                    until("the next page is there") { heard.state.address?.endsWith("/long") == true && !heard.state.isLoading }
                    still()
                    heard.forgets()
                    pull()
                    until("the next page is asked anew") { heard.answers == listOf(true) }
                }
                end(page)
            }
        }
    }

    /** Asked and not answered yet, the page leaves: its answer is for nobody, and the next page is asked anew. */
    @Test fun thePageBeforeAnswersNobody() = TestSite { pages[it] }.use { site ->
        onStage {
            for (way in listOf<WebViewPage.() -> Unit>({ load("http://127.0.0.1:${site.port}/long") }, { reload() })) {
                val (page, heard) = open(site, "/hangs")
                Finger(page.view as WebView).run {
                    goes(by = page.view.height * 0.3f)
                    leaves()
                }
                assertEquals("it was pulled, and hangs", true to emptyList<Boolean>(), (heard.pulls > 0) to heard.answers)
                val leaves = heard.leaves
                page.way()
                assertTrue("told at once", heard.leaves > leaves)
                until("the page is there") { heard.state.address != null && !heard.state.isLoading }
                delay(2500.milliseconds)
                assertEquals(emptyList<Boolean>(), heard.answers)
                end(page)
            }
        }
    }

    /** Scrolled far down for a while and back with a finger, as somebody who pulls it has done. An ordinary reload of an address with an anchor goes to that. */
    @Test fun aPageLoadedAgainAtItsTopStaysThere() {
        val asked = Collections.synchronizedList(ArrayList<String>())
        TestSite { path -> asked += path; pages[path] }.use { site ->
            onStage(limit = 90.seconds) {
                for (path in listOf("/long", "/keeps")) {
                    val (page, heard) = open(site, path)
                    val web = page.view as WebView
                    val _ = page.scripts.evaluate(page.scripts.mainFrame!!, ScriptWorld.PAGE, "scrollTo(0, 3000)", 5.seconds)
                    until("it is far down") { web.scrollY > 1000 }
                    delay(1500.milliseconds)
                    while (web.scrollY > 0) Finger(web).run { goes(by = web.height * 0.45f); leaves() }
                    val before = web.copyBackForwardList().size
                    asked.clear()
                    page.reloadAtTop()
                    until("it is asked for again") { path in asked && !heard.state.isLoading }
                    delay(1000.milliseconds)
                    val (at, count) = web.scrollY to asked.count { it == path }
                    val entries = web.copyBackForwardList().size - before
                    // Later steps in the list take what was kept, as after any other load.
                    page.load("http://127.0.0.1:${site.port}/short")
                    until("the next page") { web.url.orEmpty().endsWith("/short") && !heard.state.isLoading }
                    page.goBack()
                    until("and back") { web.url.orEmpty().endsWith(path) && !heard.state.isLoading }
                    assertEquals(path, "at 0, asked 1, 0 entries more, asked on the way back 0", "at $at, asked $count, $entries entries more, asked on the way back ${asked.count { it == path } - count}")
                    end(page)
                }
            }
        }
    }

    /** It differs from Reload only in where it lands: the way forward stays, and so does what is said of one that fails. */
    @Test fun aPageLoadedAgainAtItsTopIsAReload() {
        val isGone = AtomicBoolean()
        TestSite(answer = { if (isGone.get() && it == "/long") "" else null }) { pages[it] }.use { site ->
            onStage(limit = 90.seconds) {
                val said = listOf<WebViewPage.() -> Unit>({ reload() }, { reloadAtTop() }).map { way ->
                    val (page, heard) = open(site, "/long")
                    val web = page.view as WebView
                    page.load("http://127.0.0.1:${site.port}/short")
                    until("the next page") { heard.state.address.orEmpty().endsWith("/short") && !heard.state.isLoading }
                    page.goBack()
                    until("and back") { heard.state.address.orEmpty().endsWith("/long") && !heard.state.isLoading }
                    fun stands() = heard.state.run { "${address?.substringAfterLast('/')}, forward $canGoForward, ${web.copyBackForwardList().size} entries, failed over its page ${failure?.isOverPage}, reload ${heard.begun}" }
                    suspend fun goes(): String {
                        heard.begun.clear()
                        val asked = site.count("/long")
                        page.way()
                        until("it is over") { site.count("/long") > asked && !heard.state.isLoading && (heard.state.failure != null) == isGone.get() }
                        still()
                        return stands()
                    }
                    val came = goes()
                    isGone.set(true)
                    val failed = goes()
                    isGone.set(false)
                    end(page)
                    Log.i("scrolls", "again: $came; gone: $failed")
                    came to failed
                }
                assertEquals("long, forward true, 2 entries, failed over its page null, reload [true]", said[0].first)
                assertEquals(said[0], said[1])
            }
        }
    }

    /** What is fixed at the lower edge, in the time of a hit test on a page of any size. */
    @Test fun thePageSaysWhatStandsAtItsLowerEdge() {
        fun fixed(style: String, inside: String = "<button>Buy</button>") = "$long<div style='position:fixed;bottom:0;left:0;right:0;background:#357;$style'>$inside</div>"
        val many = "<div>" + "<p>A line of <b>many</b>, with a <a href=x>link</a>.</p>".repeat(20_000) + "</div>"
        val feet = mapOf(
            "/text" to (long to PageFoot.None),
            "/many" to (many to PageFoot.None),
            "/many-footer" to (many + fixed("") to PageFoot.Stands),
            "/header" to ("<div style='position:fixed;top:0;left:0;right:0;height:50px;background:#357'>x</div>$long" to PageFoot.None),
            "/footer" to (fixed("") to PageFoot.Stands),
            "/corner" to ("$long<button style='position:fixed;bottom:0;right:0;width:30%;height:60px'>?</button>" to PageFoot.Stands),
            "/high" to (fixed("bottom:60px") to PageFoot.None),
            "/padded" to (fixed("padding-bottom:60px") to PageFoot.Clear),
            "/spacer" to (fixed("", "<button>Buy</button><div style='height:60px'></div>") to PageFoot.Clear),
            "/spacer-word" to ("<style>#s::after { content: 'Buy' }</style>" + fixed("", "<button>Buy</button><div id=s style='height:60px'></div>") to PageFoot.Stands),
            "/sticky" to ("$long<div style='position:sticky;bottom:0;height:50px;background:#357'>x</div>" to PageFoot.Stands),
            "/sticky-top" to ("<div style='position:sticky;top:0;height:50px'>x</div>$long" to PageFoot.None),
            "/inside" to ("$long<x-foot></x-foot><script>document.querySelector('x-foot').attachShadow({ mode: 'open' }).innerHTML = `<div style='position:fixed;bottom:0;left:0;right:0;height:50px'><button>Buy</button></div>`</script>" to PageFoot.Stands),
            // Names of fields that lie over what a form or the document says of itself.
            "/named-form" to ("$long<form style='position:fixed;bottom:0;left:0;right:0;height:50px;background:#357'>${listOf("parentElement", "parentNode", "assignedSlot", "shadowRoot", "localName", "firstChild", "nextSibling", "nodeType", "getRootNode").joinToString("") { "<input name=$it>" }}</form>" to PageFoot.Stands),
            "/named-document" to ("$long${listOf("elementFromPoint", "head", "documentElement", "querySelector").joinToString("") { "<img name=$it>" }}" to PageFoot.None),
            "/circle" to ("$long<form style='position:absolute;inset:0;height:6000px'><input name=parentElement><input name=parentNode></form>" to PageFoot.None),
            // Pages made to keep a script at it: each is taken for one with a footer.
            "/deep" to ("$long<div id=d style='position:fixed;inset:0'></div><script>let at = d; for (let n = 0; n < 1100; n++) at = at.appendChild(document.createElement('div')); at.style.cssText = 'position:absolute;inset:0;background:#cdf'; d.style.position = 'absolute'; d.style.height = '6000px'</script>" to PageFoot.Stands),
            "/shadows" to ("$long<script>let at = document.body; for (let n = 0; n < 700; n++) { const box = document.createElement('div'); box.style.cssText = 'position:absolute;inset:0;height:6000px'; at.append(box); at = box.attachShadow({ mode: 'open' }) }</script>" to PageFoot.Stands),
            "/long-text" to (fixed("", "<button>Buy</button><div id=t style='height:60px;overflow:hidden'></div>") + "<script>t.textContent = ' '.repeat(5e6)</script>" to PageFoot.Stands),
            "/metas" to ("<meta name=viewport content='width=device-width, viewport-fit=cover'>" + fixed("padding-bottom:env(safe-area-inset-bottom)") + "<script>for (let n = 0; n < 20000; n++) document.head.append(document.createElement('meta'))</script>" to PageFoot.Stands),
            "/cover" to ("<meta name=viewport content='width=device-width, viewport-fit=cover'>" + fixed("padding-bottom:env(safe-area-inset-bottom)") to PageFoot.Lifts),
        )
        TestSite { path -> feet[path]?.let { "<!doctype html><meta name=viewport content='width=device-width'><style>body{margin:0}</style>${it.first}" } }.use { site ->
            onStage(limit = 150.seconds) {
                val said = LinkedHashMap<String, PageFoot?>()
                for (path in feet.keys) {
                    val (page, _) = open(site, path)
                    var foot: PageFoot? = null
                    val took = List(5) {
                        foot = null
                        val from = SystemClock.elapsedRealtimeNanos()
                        var after = 0L
                        page.askFoot((32 * page.view.resources.displayMetrics.density).toInt()) {
                            foot = it
                            after = SystemClock.elapsedRealtimeNanos() - from
                        }
                        until("$path answers") { foot != null }
                        after / 100_000
                    }
                    Log.i("scrolls", "foot $path: $foot after $took tenths of a ms")
                    said[path] = foot
                    end(page)
                }
                assertEquals(feet.mapValues { it.value.second }, said)
            }
        }
    }

    /** The offsets are the page's own, in order, and a box inside it has none. */
    @Test fun aScrollIsToldOfThePageAlone() = TestSite { pages[it] }.use { site ->
        onStage {
            val (page, heard) = open(site, "/long")
            val web = page.view as WebView
            val finger = Finger(web)
            finger.goes(by = web.height * -0.3f)
            finger.leaves()
            still()
            Log.i("scrolls", "up: offsets ${heard.offsets}, height ${heard.height}, width ${heard.width} in ${web.width}")
            assertTrue("it goes one way: ${heard.offsets}", heard.offsets.size > 5 && heard.offsets == heard.offsets.sorted())
            assertTrue("each step begins where the last one ended: ${heard.gaps}", heard.gaps.all { it == 0 })
            assertEquals("the last word is where it stands", web.scrollY, heard.offsets.last())
            assertEquals(6000 * web.resources.displayMetrics.density, heard.height.toFloat(), 3f)
            assertEquals(web.width.toFloat(), heard.width.toFloat(), 1f)
            assertEquals("upward nothing is pulled", 0, heard.pulls)
            heard.forgets()
            val _ = page.scripts.evaluate(page.scripts.mainFrame!!, ScriptWorld.PAGE, "scrollTo(0, 1e9)", 5.seconds)
            until("it is at its end") { heard.offsets.lastOrNull()?.let { it >= heard.height - web.height - 1 } == true }
            assertEquals("the end is where height and view say", (heard.height - web.height).toFloat(), heard.offsets.last().toFloat(), 1f)
            end(page)

            val (boxed, silent) = open(site, "/box")
            val other = Finger(boxed.view as WebView)
            other.goes(by = web.height * -0.3f)
            other.leaves()
            still()
            Log.i("scrolls", "box: offsets ${silent.offsets}")
            assertEquals(emptyList<Int>(), silent.offsets)
            end(boxed)
        }
    }
}
