package com.plainbrowser.engine.webwebview

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import android.view.Window
import android.webkit.WebView
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.Navigation
import androidx.webkit.NavigationListener
import androidx.webkit.Page
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import com.plainbrowser.engine.web.PageLook
import com.plainbrowser.engine.web.scripts.FrameDocument
import com.plainbrowser.engine.web.scripts.ScriptAnswer
import com.plainbrowser.engine.web.scripts.ScriptMessages
import com.plainbrowser.engine.web.scripts.ScriptWorld
import com.plainbrowser.testing.webcontract.ContractActivity
import com.plainbrowser.testing.webcontract.tell
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import org.junit.Test

/** What the engine's cache for Back gives, costs and loses (docs/plan/02, 2.3). Numbers and facts for a decision; only a picture that never comes though the page was kept fails. */
class WebViewBackCosts {
    private val phone get() = InstrumentationRegistry.getInstrumentation()

    /** Tells of itself what a person would see: whether it came from the cache, and what stands in its field. */
    private val word = "<script>addEventListener('pageshow', (e) => { window.wasCached = e.persisted; });</script><meta name=viewport content='width=device-width'><style>body{margin:0}</style>"
    private val site = { path: String ->
        when (path.substringBefore('?')) {
            // The green place is far down: it is on the screen only when the page is back where it was.
            "/long" -> "$word<title>long</title><input id=name>" + "<p>Some words of a long page that somebody reads.</p>".repeat(900) + "<div style='height:3000px;background:#00ff00'></div>" + "<p>And more.</p>".repeat(900)
            // As many pages of today: the document is there at once, and what it shows comes from a server that takes its time.
            "/slow" -> "$word<title>slow</title><input id=name><div id=place></div><script>fetch('/data', { cache: 'no-store' }).then((a) => a.text()).then(() => " +
                "{ document.getElementById('place').innerHTML = '<div style=\"height:9000px;background:#00ff00\"></div>'; window.isReady = true; });</script>"
            "/data" -> "{}"
            else -> "$word<title>red</title><body style='background:#ff0000'>"
        }
    }

    private suspend fun WebViewPage.ask(script: String): String {
        val document = scripts.mainFrame ?: return "no document"
        return (scripts.evaluate(document, ScriptWorld.PAGE, script, 5.seconds) as? ScriptAnswer.Value)?.json ?: "no answer"
    }

    private suspend fun WebViewPage.isAt(told: Told, title: String, address: String) {
        load(address)
        until("$title is there") { told.now.run { this.title == title && !isLoading } }
    }

    /** The colour in the middle of the window, as it is on the screen. */
    private suspend fun Window.middle(): Int = suspendCancellableCoroutine { on ->
        val picture = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        val (x, y) = decorView.width / 2 to decorView.height / 2
        PixelCopy.request(this, Rect(x, y, x + 1, y + 1), picture, { on.resume(if (it == PixelCopy.SUCCESS) picture.getPixel(0, 0) else 0) }, Handler(Looper.getMainLooper()))
    }

    private fun Int.isNear(other: Int) = listOf(Color.red(this) - Color.red(other), Color.green(this) - Color.green(other), Color.blue(this) - Color.blue(other)).all { abs(it) < 40 }

    /** Milliseconds from [act] until that colour is on the screen. Every look is a trip to the screen and back, so it is a few milliseconds late. */
    private suspend fun Window.until(color: Int, what: String, act: () -> Unit): Long {
        val since = SystemClock.uptimeMillis()
        act()
        withTimeoutOrNull(5.seconds) { while (!middle().isNear(color)) Unit } ?: throw AssertionError("never on the screen: $what, but ${Integer.toHexString(middle())}")
        return SystemClock.uptimeMillis() - since
    }

    @Test fun backAndForward() = onStage(120.seconds) {
        val window = (ground.windowContext as ContractActivity).window
        TestSite(answersLate = "/data", pages = site).use { site ->
            val here = "http://localhost:${site.port}"
            for (kind in listOf("long", "slow")) for (isOn in listOf(false, true)) {
                val told = Told()
                val page = page(told)
                WebSettingsCompat.setBackForwardCacheEnabled((page.view as WebView).settings, isOn)
                val back = mutableListOf<Long>()
                val forward = mutableListOf<Long>()
                val states = mutableSetOf<String>()
                val lost = mutableListOf<String>()
                for (round in 0 until 8) {
                    if (lost.size == 3) break
                    page.isAt(told, kind, "$here/$kind?$round")
                    // Into the middle of the green place, wherever the letters of this phone have put it.
                    window.until(Color.GREEN, "$kind, scrolled") { launch { page.toTheGreenPlace() } }
                    page.ask("document.getElementById('name').value = 'zoe'; 0")
                    // Another site, as most links lead to.
                    window.until(Color.RED, "the next page") { page.load("http://127.0.0.1:${site.port}/red?$round") }
                    until("the next page is read") { !told.now.isLoading }
                    back += try { window.until(Color.GREEN, "$kind, by Back") { page.goBack() } } catch (never: AssertionError) {
                        val state = page.ask("[location.href, document.title, window.wasCached, scrollX, scrollY, innerWidth, innerHeight, document.documentElement.scrollHeight, (document.querySelector('div[style]') || {}).offsetTop, visualViewport.scale, document.visibilityState, performance.getEntriesByType('navigation')[0].type].join(' ')")
                        val what = "round $round: ${never.message}; the page says $state; loading ${told.now.isLoading}, title \"${told.now.title}\""
                        // Without the cache a page is loaded anew, and may have lost its place: that is one of its costs.
                        if (isOn) throw AssertionError(what, never)
                        lost += what
                        continue
                    }
                    until("it is read") { !told.now.isLoading }
                    states += "cached ${page.ask("window.wasCached === true")}, field ${page.ask("document.getElementById('name').value")}, place ${page.ask("scrollY > 1000")}"
                    forward += window.until(Color.RED, "the next page, by Forward") { page.goForward() }
                    until("it is read") { !told.now.isLoading }
                }
                fun List<Long>.said() = if (isEmpty()) "never" else sorted().let { "median ${it[it.size / 2]}, from ${it.first()} to ${it.last()}" }
                phone.tell("$kind, cache ${if (isOn) "on" else "off"}, ms to the right picture: Back ${back.said()}; Forward ${forward.said()}; $states; never the right picture ${lost.size} times $lost")
                end(page)
            }
        }
    }

    private suspend fun WebViewPage.toTheGreenPlace() {
        while (ask("(() => { const place = document.querySelector('div[style]'); if (place) scrollTo(0, place.offsetTop + 1000); return Boolean(place); })()") != "true") yield()
    }

    /** What the pages in the cache cost: all WebView processes of the phone together, with five pages behind the one that is shown. */
    @Test fun memory() = onStage(120.seconds) {
        TestSite(answersLate = "/data", pages = site).use { site ->
            // By turns: what an earlier view left behind must not count for one of the two.
            for (isOn in listOf(false, true, true, false, false, true)) {
                val told = Told()
                val page = page(told)
                WebSettingsCompat.setBackForwardCacheEnabled((page.view as WebView).settings, isOn)
                page.isAt(told, "long", "http://localhost:${site.port}/long?0")
                val one = pages()
                for (n in 1..5) page.isAt(told, "long", "http://${if (n % 2 == 0) "localhost" else "127.0.0.1"}:${site.port}/long?$n")
                phone.tell("memory with the cache ${if (isOn) "on" else "off"}, MB: with one page $one; after six ${pages()}")
                end(page)
            }
        }
    }

    /** Megabytes of each process of WebView, the largest first. */
    private suspend fun pages(): String = withContext(Dispatchers.IO) {
        val text = com.plainbrowser.testing.phone.PhoneShell.ask(phone.uiAutomation, "dumpsys meminfo")
        text.substringAfter("Total PSS by process").substringBefore("Total PSS by OOM").lines().filter { "webview" in it }
            .map { (it.trim().substringBefore("K").replace(",", "").toIntOrNull() ?: 0) / 1024 }.let { "${it.sum()} in $it" }
    }

    /** What the pool and the app do to a view, and whether the page before is still there after it. */
    @Test fun whatThePagesOutlive() = onStage(120.seconds) {
        TestSite(answersLate = "/data", pages = site).use { site ->
            val acts = linkedMapOf<String, suspend (WebViewPage) -> Unit>(
                "nothing" to {},
                "out of sight in the window, and back" to { page -> page.stand(PageLook.Invisible); page.rest(true); still(); page.rest(false); page.stand(PageLook.Shown) },
                "out of the window, and back" to { page -> ground.remove(page); still(); ground.add(page, 0, below = false) },
                "drawn unseen, and no longer" to { page -> page.keepDrawn(true); still(); page.keepDrawn(false) },
                "another window's context" to { page -> page.hostIn(null); page.hostIn(ground) },
                "Reload Without Cache" to { page -> page.reloadFromOrigin() },
            )
            for ((name, act) in acts) {
                val told = Told()
                val page = page(told)
                WebSettingsCompat.setBackForwardCacheEnabled((page.view as WebView).settings, true)
                val events = mutableListOf<String>()
                val seen = mutableListOf<Page>()
                // Which page the engine speaks of: the same object is the same page.
                fun name(page: Page?) = page?.let { p -> seen.indexOfFirst { it === p }.takeIf { it >= 0 } ?: seen.size.also { seen += p } }
                WebViewCompat.addNavigationListener(page.view as WebView, object : NavigationListener {
                    override fun onNavigationCompleted(navigation: Navigation) { events += "completed ${navigation.didCommit()} page ${name(navigation.page)}" }
                    override fun onPageLoadEvent(page: Page) { events += "read ${name(page)}" }
                    override fun onPageDeleted(page: Page) { events += "deleted ${name(page)}" }
                })
                page.isAt(told, "slow", "http://localhost:${site.port}/slow")
                page.isAt(told, "red", "http://127.0.0.1:${site.port}/red")
                act(page)
                still()
                until("$name: it is read") { !told.now.isLoading }
                page.goBack()
                still()
                phone.tell("after \"$name\": from the cache ${page.ask("window.wasCached === true")}; \"${told.now.title}\", loading ${told.now.isLoading}; $events")
                until("$name: the page is back") { told.now.run { title == "slow" && !isLoading } }
                end(page)
            }
        }
    }

    /** By which ways a page hears itself that it sets out. */
    @Test fun whoHearsThatAPageSetsOut() = onStage {
        TestSite(answersLate = "/data", pages = site).use { site ->
            val (here, there) = listOf("http://localhost:${site.port}", "http://127.0.0.1:${site.port}")
            val ways = linkedMapOf<String, suspend (WebViewPage) -> Unit>(
                "a load of the app" to { page -> page.load("$there/red?2") },
                "Back" to { page -> page.goBack() },
                "a reload" to { page -> page.reload() },
                "the page's own" to { page -> page.ask("setTimeout(() => { location.href = '$there/red?2'; }); 0") },
            )
            for ((name, way) in ways) {
                val words = mutableListOf<String>()
                val gone = mutableListOf<FrameDocument>()
                val told = Told()
                val page = factory.view(told, factory.testProfile(), isPrivate = false, null, object : ScriptMessages {
                    override fun received(document: FrameDocument, handler: String, json: String) { if (handler == "plainPress") words += json }
                    override fun ended(document: FrameDocument) { gone += document }
                }).also {
                    it.hostIn(ground)
                    ground.add(it, 0, below = false)
                }
                page.isAt(told, "red", "$here/red?0")
                page.isAt(told, "slow", "$here/slow")
                val document = checkNotNull(page.scripts.mainFrame)
                page.scripts.evaluate(document, ScriptWorld.ENGINE, "navigation.addEventListener('navigate', () => webkit.messageHandlers.plainPress.postMessage('setsOut')); 0", 5.seconds)
                way(page)
                until("$name: the page has gone") { document in gone }
                still()
                phone.tell("$name: the page ${if (words.any { "setsOut" in it }) "heard" else "did not hear"} that it sets out")
                end(page)
            }
        }
    }

    /** For a site whose JavaScript is off: what of ours runs all the same. */
    @Test fun withoutJavaScript() = onStage {
        TestSite(answersLate = "/data", pages = site).use { site ->
            val told = Told()
            val page = page(told)
            (page.view as WebView).settings.javaScriptEnabled = false
            page.isAt(told, "red", "http://localhost:${site.port}/red")
            still()
            val document = page.scripts.mainFrame
            val answers = if (document == null) "no document said hello" else listOf(ScriptWorld.ENGINE, ScriptWorld.AUTO_FILL, ScriptWorld.PAGE).map { "$it ${page.scripts.evaluate(document, it, "document.title", 5.seconds)}" }.toString() +
                ", a call ${page.scripts.callAsync(document, ScriptWorld.ENGINE, "return document.title", emptyMap(), 5.seconds)}"
            phone.tell("JavaScript off: $answers; the ground ${told.now.ground}")
            end(page)
        }
    }
}
