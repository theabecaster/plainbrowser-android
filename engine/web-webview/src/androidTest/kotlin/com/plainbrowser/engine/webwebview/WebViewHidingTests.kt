package com.plainbrowser.engine.webwebview

import android.webkit.WebView
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.core.browsercore.PageOrigin
import com.plainbrowser.core.browsercore.SiteOverlay
import com.plainbrowser.engine.contentblocking.BlockingChoices
import com.plainbrowser.engine.contentblocking.PageBlocker
import com.plainbrowser.engine.web.PageHiding
import com.plainbrowser.engine.web.PageRules
import com.plainbrowser.engine.web.scripts.FrameDocument
import com.plainbrowser.testing.webcontract.Ground
import com.plainbrowser.testing.webcontract.inWindow
import java.util.Collections
import java.util.concurrent.CountDownLatch
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.json.JSONTokener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What pages hide by the lists of the app, in a real WebView (`hide.js`, `PageHides`). `.con_ads` and its like are in EasyList alone, `#app_gdpr` in the Cookie List alone. */
class WebViewHidingTests {
    private val stored = List(3) { HashSet<String>() }
    private val choices = stored.map { sites -> SiteOverlay({ sites }) { site, isIn -> val _ = if (isIn) sites.add(site) else sites.remove(site) } }.let { (blocking, cookies, opened) -> BlockingChoices(blocking, cookies, opened) }
    private val blocker = PageBlocker(InstrumentationRegistry.getInstrumentation().targetContext.assets, choices)

    /** Each document that asked: where it is, and where the page around it. */
    private val asked = Collections.synchronizedList(mutableListOf<Pair<String, String>>())
    private val told = Told()

    private fun run(act: suspend WebViewPage.(TestSite) -> Unit) = InstrumentationRegistry.getInstrumentation().inWindow { activity ->
        site().use { site ->
            runBlocking {
                withContext(Dispatchers.Main) {
                    withTimeout(60.seconds) {
                        withContext(Dispatchers.IO) { blocker.prepare {} }
                        val rules = blocker.rules(isPrivate = false)
                        val noting = object : PageRules by rules {
                            override fun hides(address: String, source: PageOrigin): PageHiding? {
                                if ("/sandbox" in address) Thread.sleep(500)
                                return rules.hides(address, source).also { asked += address to source.address }
                            }
                        }
                        val factory = WebViewFactory(activity.applicationContext, CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate), { noting }, secure = { null })
                        assertNull(suspendCancellableCoroutine { on -> factory.prepare { on.resume(it) } })
                        val page = factory.view(told, factory.testProfile())
                        val ground = Ground(activity)
                        page.hostIn(ground)
                        ground.add(page, 0, below = false)
                        page.act(site)
                        page.close()
                    }
                }
            }
        }
    }

    private fun site() = TestSite(answer = { path -> if (path.startsWith("/sandbox")) SANDBOX else null }) { path ->
        when (path.substringBefore('?')) {
            "/names" -> "<!doctype html><title>names</title>$NAMES<div id=old>changes</div><div id=place></div><script>document.write('<div class=ad-hint id=written>written</div>')</script>"
            "/frames" -> "<!doctype html><title>frames</title>$NAMES<script>const frame = (about) => { const f = Object.assign(document.createElement('iframe'), about); document.body.append(f); return f; }; " +
                "frame({ id: 'none' }); frame({ id: 'empty', srcdoc: '' }); frame({ id: 'stopped', src: '/prebid-library.js' }); frame({ id: 'own', srcdoc: `$NAMES` }); frame({ id: 'there', src: 'http://$OTHER:' + location.port + '/inside' }); " +
                "const w = frame({ id: 'late' }).contentDocument; w.open(); w.write(`$NAMES`); w.close();</script>"
            "/inside" -> "<!doctype html>$NAMES<script>setTimeout(() => { top.postMessage([...document.querySelectorAll('p, div')].map((e) => e.offsetHeight > 0).join(), '*'); }, 1500)</script>"
            "/other" -> "<!doctype html><title>other</title><p>Words."
            else -> null
        }
    }
    private val TestSite.here get() = "http://$HERE:$port"

    private suspend fun WebViewPage.opens(address: String, title: String) {
        load(address)
        until("$address is there") { told.now.run { this.address == address && this.title == title && !isLoading } }
    }

    private suspend fun WebViewPage.says(script: String): String =
        suspendCancellableCoroutine { on -> (view as WebView).evaluateJavascript(script) { said -> on.resume(JSONTokener(said).nextValue().toString()) } }

    /** Waits until [selector] is as it must be, and gives the last word of it. */
    private suspend fun WebViewPage.isShown(selector: String, wanted: Boolean, within: String = "document") {
        var said = ""
        repeat(60) {
            said = says("(() => { const e = $within.querySelector('$selector'); return e ? String(e.offsetHeight > 0) : 'not there'; })()")
            if (said == "$wanted") return
            delay(50.milliseconds)
        }
        throw AssertionError("$selector in $within is shown: $said, not $wanted")
    }

    @Test fun namesAtTheLoadAndLater() = run { site ->
        opens("${site.here}/names", "names")
        for (hidden in listOf(".con_ads", "#app_gdpr", "#written")) isShown(hidden, false)
        isShown("#story", true)
        says("place.insertAdjacentHTML('beforeend', '<section><div class=ad-click id=later>later</div></section>'); old.className = 'ad-hero'; 0")
        isShown("#later", false)
        isShown("#old", false)
        isShown("#story", true)
    }

    @Test fun eachSwitchAlone() = run { site ->
        for ((off, ads, cookies) in listOf(Triple(listOf(0), true, false), Triple(listOf(1), false, true), Triple(listOf(0, 1), true, true))) {
            stored.forEach { it.clear() }
            off.forEach { stored[it] += HERE }
            opens("${site.here}/names?${off.joinToString("")}", "names")
            // First what hides: after that the other one has had its time.
            for ((name, isShown) in listOf(".con_ads" to ads, "#app_gdpr" to cookies).sortedBy { it.second }) isShown(name, isShown)
            still()
            isShown(".con_ads", ads)
            isShown("#app_gdpr", cookies)
        }
    }

    /** One that is empty or stopped has nothing to hide, and a page may bring dozens of them. */
    @Test fun whichFramesAsk() = run { site ->
        opens("${site.here}/frames", "frames")
        isShown(".con_ads", false, "document.getElementById('own').contentDocument")
        isShown("#story", true, "document.getElementById('own').contentDocument")
        still()
        // No script of ours reaches a frame that the page writes itself. A WebView that closes this gap fails here, to be told of.
        isShown(".con_ads", true, "document.getElementById('late').contentDocument")
        val page = PageOrigin.of(site.here).address
        assertEquals(
            listOf("${site.here}/frames", "http://$OTHER:${site.port}/inside", site.here).sorted().map { it to page },
            asked.sortedBy { it.first },
        )
    }

    /** What the person chose for the page holds in its frames, whatever they chose for the frame's own site. */
    @Test fun aFrameGoesByThePageAroundIt() = run { site ->
        for ((site1, shown) in listOf(HERE to "true,true,false", OTHER to "true,false,false")) {
            stored[0].clear()
            stored[0] += site1
            opens("${site.here}/names?$site1", "names")
            says("document.title = 'waits'; addEventListener('message', (e) => { document.title = e.data; }); const f = document.createElement('iframe'); f.src = 'http://$OTHER:' + location.port + '/inside'; document.body.append(f); 0")
            until("the frame says what it shows, with $site1 off") { told.now.title.contains(',') }
            assertEquals("blocking is off on $site1", shown, told.now.title)
        }
    }

    /** The engine calls its origin `null`, and the frame asks long before the rules have answered the page. */
    @Test fun theFramesOfAPageInASandboxGoByItsAddress() = run { site ->
        for ((site1, shown) in listOf(HERE to "true,true,true", OTHER to "true,false,false")) {
            stored.forEach { it.clear() }
            stored.take(2).forEach { it += site1 }
            load("${site.here}/sandbox?$site1")
            until("the frame says what it shows, with $site1 off: ${told.now}") { told.now.title.startsWith("?$site1 ") }
            assertEquals("the lists are off on $site1", "?$site1 $shown", told.now.title)
        }
    }

    @Test fun whoseChoicesAFrameGoesBy() = run { site ->
        load("${site.here}/sandbox")
        until("the page speaks: ${told.now}") { told.now.title.contains(',') }
        val main = checkNotNull(scripts.mainFrame)
        opens("${site.here}/other", "other")
        val frame = checkNotNull(scripts.mainFrame)
        assertEquals("null", main.origin)
        val heard = Collections.synchronizedList(mutableListOf<Pair<String, String>>())
        val go = CountDownLatch(1)
        val hides = PageHides(object : PageRules by PageRules.None {
            override fun hides(address: String, source: PageOrigin) = null.also { heard += address to source.address; if ("page" in address) go.await() }
        }) { main }
        suspend fun asks(document: FrameDocument, address: String) = hides.reply(document, PageHides.HANDLER, "[\"$address\"]")
        asks(frame, "https://ads.test/early")
        assertEquals("nobody knows yet what was switched off", emptyList<Pair<String, String>>(), heard.toList())
        coroutineScope {
            launch { asks(main, "https://page.test/a") }
            launch { asks(frame, "https://ads.test/b") }
            yield()
            go.countDown()
        }
        assertEquals(listOf("https://page.test/a", "https://ads.test/b").map { it to "https://page.test/" }, heard.toList())
        hides.ended(main)
        asks(frame, "https://ads.test/c")
        assertEquals("nothing of it is kept after its end", 2, heard.size)
    }

    @Test fun aPageThatIsBackGoesOnHiding() = run { site ->
        opens("${site.here}/names", "names")
        isShown(".con_ads", false)
        says("window.isTheSame = true; 0")
        touch()
        opens("${site.here}/other", "other")
        goBack()
        until("the page is back") { told.now.run { title == "names" && !isLoading } }
        assertEquals("it comes from the cache", "true", says("String(window.isTheSame === true)"))
        isShown(".con_ads", false)
        says("place.innerHTML = '<div class=ad-click id=later>later</div>'; 0")
        isShown("#later", false)
    }

    @Test fun aPageThatSetsItsOwnSheets() = run { site ->
        opens("${site.here}/names", "names")
        isShown(".con_ads", false)
        says("const own = new CSSStyleSheet(); document.adoptedStyleSheets = [own]; place.textContent = 'changed'; 0")
        isShown(".con_ads", false)
        assertEquals("2", says("String(document.adoptedStyleSheets.length)"))
        // Sixty times, at each change anew.
        says("let left = 60; new MutationObserver(() => { document.adoptedStyleSheets = [own]; if (left--) place.textContent = 'again ' + left; }).observe(place, { childList: true }); place.textContent = 'go'; 0")
        still()
        isShown(".con_ads", true)
    }

    private companion object {
        /** Not `localhost`: EasyList hides nothing there by a class or an id. */
        const val HERE = "page.localhost"

        /** Another site on this device. */
        const val OTHER = "allowed.localhost"
        private const val FRAMING = "<!doctype html><script>addEventListener('message', (e) => { document.title = location.search + ' ' + e.data; });" +
            "document.write('<body><iframe src=http://$OTHER:' + location.port + '/inside></iframe>')</script>"
        const val SANDBOX = "HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Security-Policy: sandbox allow-scripts\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n$FRAMING"
        const val NAMES = "<p id=story class=story-text>Words that nobody hides.</p><div class=con_ads>an advert</div><div id=app_gdpr>a banner</div>"
    }
}
