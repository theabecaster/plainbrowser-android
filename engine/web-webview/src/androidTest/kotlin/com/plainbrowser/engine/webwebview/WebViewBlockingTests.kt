package com.plainbrowser.engine.webwebview

import android.net.Uri
import android.os.Process
import android.webkit.ServiceWorkerClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import com.plainbrowser.core.browsercore.BlockedLoad
import com.plainbrowser.core.browsercore.LoadFailure
import com.plainbrowser.core.browsercore.PageOrigin
import com.plainbrowser.core.browsercore.SiteOverlay
import com.plainbrowser.engine.contentblocking.BlockingChoices
import com.plainbrowser.engine.contentblocking.PageBlocker
import com.plainbrowser.testing.webcontract.Ground
import com.plainbrowser.testing.webcontract.inWindow
import com.plainbrowser.testing.webcontract.tell
import com.plainbrowser.engine.web.EngineFactory
import com.plainbrowser.engine.web.EnginePool
import com.plainbrowser.engine.web.EngineProfiles
import com.plainbrowser.engine.web.EngineTab
import com.plainbrowser.engine.web.EngineView
import com.plainbrowser.engine.web.EngineViewEvents
import com.plainbrowser.engine.web.MainLater
import com.plainbrowser.engine.web.PageParent
import com.plainbrowser.engine.web.PageRules
import com.plainbrowser.engine.web.ProfileGate
import com.plainbrowser.engine.web.scripts.ScriptView
import java.io.File
import kotlin.concurrent.thread
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The content blocker with the lists of the app in a real WebView (docs/plan/02, 2.4). Every address is on this device but the listed page, whose request never goes out.
 *
 * The cases with a letter and a number are launches of one app with its data kept, each a process that ends itself: `scripts/engine-profiles-phone.sh`, `blocking`.
 */
class WebViewBlockingTests {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val stored = List(3) { HashSet<String>() }
    private val choices = stored.map { sites -> SiteOverlay({ sites }) { site, isIn -> val _ = if (isIn) sites.add(site) else sites.remove(site) } }.let { (blocking, cookies, opened) -> BlockingChoices(blocking, cookies, opened) }
    private val blocker = PageBlocker(instrumentation.targetContext.assets, choices)

    private class Run(val factory: WebViewFactory, val ground: Ground) {
        fun page(told: Told, profile: String = PROFILE, isPrivate: Boolean = false): WebViewPage {
            val _ = factory.profiles.make(profile)
            return factory.view(told, profile, isPrivate).also {
                it.hostIn(ground)
                ground.add(it, 0, below = false)
            }
        }
    }

    private fun run(prepares: Boolean = true, act: suspend Run.() -> Unit) = instrumentation.inWindow { activity ->
        runBlocking {
            withContext(Dispatchers.Main) {
                withTimeout(100.seconds) {
                    if (prepares) withContext(Dispatchers.IO) { blocker.prepare {} }
                    assertTrue("the blocker's files are in this app", blocker.hasAny)
                    val factory = WebViewFactory(activity.applicationContext, CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate), blocker::rules, secure = { null })
                    assertNull(suspendCancellableCoroutine { on -> factory.prepare { on.resume(it) } })
                    Run(factory, Ground(activity)).act()
                }
            }
        }
    }

    /**
     * A page that asks for each of [LOADS] and then has the title "done", and a worker that asks for the same once it is told to, or once somebody opens `/plain?wake`. A worker that is to
     * be `nameless` sends no `Referer`.
     */
    private fun site(at: Int = 0, isOnTheNetwork: Boolean = false) = TestSite(at = at, isOnTheNetwork = isOnTheNetwork, onward = { when (it) { "/onward" -> 302 to LISTED; "/mailed" -> 302 to "mailto:heron@plain.invalid"; else -> if (it.startsWith("/sent?")) 307 to it.substringAfter('?') else null } }, answer = { path ->
        when (path.substringBefore('?')) {
            "/worker.js" -> WordSite.raw("200 OK", "/* */ const ask = async (word) => { for (const a of [...$ASKED, '$OVER']) await fetch(a + '?worker' + word, word.startsWith('nameless') ? { referrerPolicy: 'no-referrer' } : {}).catch(() => 0); }; " +
                "onfetch = (e) => { if (e.request.url.includes('?through')) e.respondWith(fetch(e.request)); if (e.request.url.endsWith('?opened')) e.respondWith(fetch(e.request).then((r) => new Response('<title>done, ' + r.status + ' by the worker</title>', { headers: { 'Content-Type': 'text/html' } }))); const word = e.request.url.split('/plain?')[1]; if (word && word.startsWith('wake')) e.waitUntil(ask(word)); }; onmessage = (e) => e.waitUntil(e.data === 'sees' ? fetch('$AD?sees').then((r) => r.status, (x) => x.name).then((w) => e.source.postMessage(w)) : ask(e.data).then(() => e.source.postMessage(0)));", "Cache-Control: no-store")
            "/nothing" -> "HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n"
            else -> null
        }
    }) { path ->
        val word = path.substringAfter('?', "")
        when (path.substringBefore('?')) {
            "/page" -> "<title>page</title><script>window.ask = async (word) => { for (const a of $ASKED) await new Promise((done) => { const s = document.createElement('script'); s.src = a + '?' + word; s.onload = s.onerror = done; document.head.append(s); }); document.title = 'done ' + word; }; ask('$word')</script>"
            "/works" -> "<title>works</title><script>(async () => { await navigator.serviceWorker.register('/worker.js'); const r = await navigator.serviceWorker.ready; navigator.serviceWorker.onmessage = () => { document.title = 'done'; }; r.active.postMessage('$word'); })()</script>"
            "/sees" -> "<title>sees</title><script>(async () => { const all = [], html = { Accept: 'text/html' }; for (const headers of [{}, html]) { all.push(await fetch('$AD?sees', { headers }).then((r) => r.status, (x) => x.name)); " +
                "all.push(await new Promise((done) => { const x = new XMLHttpRequest(); x.open('GET', '$AD?sees'); for (const h in headers) x.setRequestHeader(h, headers[h]); x.onload = () => done('load ' + x.status); x.onerror = () => done('error ' + x.status); x.send(); })); } " +
                "all.push(await new Promise((done) => { const f = document.createElement('iframe'); f.src = '$AD?sees'; f.onload = () => { try { done('\"' + f.contentDocument.body.textContent.trim() + '\"'); } catch (x) { done(x.name); } }; document.documentElement.append(f); })); " +
                "await navigator.serviceWorker.register('/worker.js'); const r = await navigator.serviceWorker.ready; all.push(await new Promise((done) => { navigator.serviceWorker.onmessage = (e) => done(e.data); r.active.postMessage('sees'); })); document.title = 'done: ' + all.join(', '); })()</script>"
            "/framed" -> "<title>framed</title><script>navigator.serviceWorker.ready.then(() => { const f = document.createElement('iframe'); f.src = 'http://$ALLOWED:' + location.port + '$AD?$word'; f.onload = () => { document.title = 'done, ' + !!navigator.serviceWorker.controller; }; document.documentElement.append(f); })</script>"
            "/quiet" -> "<!doctype html><meta name=referrer content=no-referrer><script src='$AD?$word'></script><title>done $word</title>"
            "/many" -> "<!doctype html><meta name=referrer content=no-referrer>${(0 until 20).joinToString("") { "<script src='$AD?$word-$it'></script>" }}<title>done $word</title>"
            "/named" -> "<!doctype html><script src='$AD?$word'></script><title>done $word</title>"
            "/around" -> "<title>around</title><script>const f = document.createElement('iframe'); f.src = 'http://localhost:' + location.port + '/named?$word'; f.onload = () => { document.title = 'done'; }; document.documentElement.append(f);</script>"
            "/tracked" -> "<title>tracked</title><script src='$GTM'></script><img src='$GTM'><script>const f = document.createElement('iframe'); f.src = 'http://$ALLOWED:' + location.port + '/frame'; document.documentElement.append(f);</script>"
            "/frame" -> "<title>frame</title><script src='$FRAMED' onerror='fetch(\"/frame-stopped\")'></script>"
            "/form" -> "<title>form</title><meta name=viewport content='width=device-width'><form method=post action='/sent?$word'><button style='position:fixed;inset:0;width:100%;height:100%'>Send</button></form>"
            "/link" -> "<title>link</title><meta name=viewport content='width=device-width'><a href='$LISTED' style='position:fixed;inset:0'>Go</a>"
            "/plain", TestSite.HOLD -> "<title>plain</title><p>A page."
            AD -> if (word == "opened") "<title>opened</title>" else null
            else -> null
        }
    }

    private fun TestSite.wentOut(word: String) = LOADS.filter { count("$it?$word") > 0 }
    private val TestSite.here get() = "http://localhost:$port"

    private suspend fun WebViewPage.isDone(told: Told, address: String) {
        load(address)
        until("$address is done") { told.now.run { this.address == address && title.startsWith("done") && !isLoading } }
    }

    @Test fun listedLoadsDoNotGoOut() = run {
        site().use { site ->
            val told = Told()
            val page = page(told)
            page.isDone(told, "${site.here}/page?both")
            assertEquals(listOf(FREE), site.wentOut("both"))
            stored[0] += "localhost"
            page.isDone(told, "${site.here}/page?cookies")
            assertEquals("with Content Blocking off the Cookie List stays", listOf(FREE, AD), site.wentOut("cookies"))
            stored[1] += "localhost"
            page.isDone(told, "${site.here}/page?none")
            assertEquals(LOADS, site.wentOut("none"))
            page.close()
        }
    }

    /** What the page's own document asks for counts, once for each address. A frame's loads do not, and a page that comes back from the cache has its count again. */
    @Test fun theTrackersOfAPageAreCounted() = run {
        site(isOnTheNetwork = true).use { site ->
            val told = Told()
            val page = page(told)
            suspend fun comes(path: String) {
                page.load("http://$COUNTED:${site.port}$path")
                until("$path is there") { told.now.run { address == "http://$COUNTED:${site.port}$path" && !isLoading } }
            }
            comes("/tracked")
            until("it is counted") { told.stopped.isNotEmpty() }
            until("what its frame asks for is stopped too") { site.count("/frame-stopped") == 1 }
            still()
            val count = told.trackers.last()
            assertEquals(mapOf("googletagmanager.com" to setOf("www.googletagmanager.com")), count.all.hosts)
            assertEquals(listOf(setOf("googletagmanager.com") to COUNTED), told.stopped.map { it.trackers.keys to it.host })
            comes("/plain")
            assertEquals("the next page has none", 0, told.trackers.last().all.count)
            page.goBack()
            until("the page is back") { told.now.run { title == "tracked" && !isLoading } }
            until("with its count") { told.trackers.last().all == count.all }
            still()
            assertEquals("it came from the cache, and nothing is recorded twice", 1 to 1, site.count("/tracked") to told.stopped.size)
            page.close()
        }
    }

    /** A stopped load fails, as one without a network does. A frame is empty, and nothing of WebView's own stands in it. */
    @Test fun whatAPageSeesOfAStoppedLoad() = run {
        site().use { site ->
            val told = Told()
            val page = page(told)
            page.isDone(told, "${site.here}/sees")
            assertEquals("done: TypeError, error 0, TypeError, error 0, \"\", TypeError", told.now.title)
            assertEquals(0, site.count("$AD?sees"))
            page.close()
        }
    }

    /** What stops a frame does not stop a page, also when a worker fetches it. */
    @Test fun aPageThatAWorkerFetches() = run {
        site().use { site ->
            val told = Told()
            val page = page(told)
            page.isDone(told, "${site.here}/works?before")
            page.isDone(told, "${site.here}$AD?opened")
            assertEquals("done, 200 by the worker", told.now.title)
            page.close()
        }
    }

    /** It is no page of that worker's, which answers for its own site alone. */
    @Test fun aFrameOfAnotherSiteOnAPageWithAWorker() = run {
        site().use { site ->
            val told = Told()
            val page = page(told)
            page.isDone(told, "${site.here}/works?before")
            page.isDone(told, "${site.here}/framed?through")
            assertEquals("the page has the worker", "done, true", told.now.title)
            assertEquals(0, site.count("$AD?through"))
            page.close()
        }
    }

    /** The choice of a private tab is no other tab's. */
    @Test fun aPrivateChoice() = run {
        site().use { site ->
            choices.blockingOff.set("localhost", isIn = true, isPrivate = true)
            for ((isPrivate, all) in listOf(true to listOf(FREE, AD), false to listOf(FREE))) {
                val told = Told()
                val page = page(told, if (isPrivate) "private-blocking" else PROFILE, isPrivate)
                page.isDone(told, "${site.here}/page?$isPrivate")
                assertEquals(all, site.wentOut("$isPrivate"))
                page.close()
            }
        }
    }

    @Test fun aListedPageFailsAndBackShowsTheOneBefore() = run {
        site().use { site ->
            val told = Told()
            val page = page(told)
            page.load(LISTED)
            until("a load of the app is stopped") { told.now.failure?.reason == LoadFailure.BlockedByPlain }
            assertEquals(LISTED, told.now.address)
            page.load("${site.here}/link")
            until("the page is there") { told.now.run { title == "link" && failure == null && !isLoading } }
            page.touch()
            until("the link is stopped") { told.now.failure?.reason == LoadFailure.BlockedByPlain }
            assertEquals(listOf(LISTED to false, LISTED to false), told.refused)
            page.goBack()
            until("the page before shows") { told.now.run { title == "link" && address == "${site.here}/link" && failure == null } }
            page.close()
        }
    }

    /** A form goes to the site that is allowed, whose answer sends it on to another. WebView shows no such redirect, and that page's first load comes before the word of its commit in some rounds. */
    @Test fun aFormThatIsSentOnTakesNoChoiceAlong() = run {
        site().use { site ->
            stored[0] += ALLOWED
            val told = Told()
            val page = page(told)
            for (kind in listOf("named", "quiet")) repeat(10) { round ->
                val word = "$kind$round"
                page.load("http://$ALLOWED:${site.port}/form?${site.here}/$kind?$word")
                until("the form is there") { told.now.run { title == "form" && !isLoading } }
                page.touch()
                until("$word is done") { told.now.run { title == "done $word" && !isLoading } }
                assertEquals(word, 0, site.count("$AD?$word"))
            }
            // It names its page: one that does not may come before the word of the commit, and is nobody's then.
            page.isDone(told, "http://$ALLOWED:${site.port}/named?own")
            assertEquals("on the site itself it goes out", 1, site.count("$AD?own"))
            page.close()
        }
    }

    /** It may come before the engine's word that its page is there, and it does not say whose it is. */
    @Test fun theFirstLoadHasTheChoiceOfItsOwnPage() = run {
        site().use { site ->
            stored[0] += ALLOWED
            val told = Told()
            val page = page(told)
            repeat(30) { round ->
                page.isDone(told, "http://$ALLOWED:${site.port}/quiet?to$round")
                assertEquals("the allowed one, $round", 1, site.count("$AD?to$round"))
                page.isDone(told, "${site.here}/quiet?from$round")
                assertEquals("the one after it, $round", 0, site.count("$AD?from$round"))
            }
            repeat(10) { round ->
                page.isDone(told, "http://$ALLOWED:${site.port}/many?many$round")
                assertEquals("all of many at once, $round", 20, (0 until 20).sumOf { site.count("$AD?many$round-$it") })
                page.isDone(told, "${site.here}/quiet?between$round")
            }
            page.close()
        }
    }

    /** The page before asks for much while an allowed one is long on its way: each listed load of it may be the first of the next page. */
    @Test fun loadsThatWaitHoldUpNoOther() = run {
        site().use { site ->
            val told = Told()
            val page = page(told)
            val web = page.view as WebView
            suspend fun times(word: String): Pair<List<Int>, List<Int>> {
                page.isDone(told, "${site.here}/quiet?$word")
                val before = site.held
                page.load("http://$ALLOWED:${site.port}${TestSite.HOLD}?$word")
                until("the next page is on its way") { site.held == before + 1 }
                web.evaluateJavascript(
                    "{ const listed = [], others = [], from = performance.now(), ends = (e, all) => { e.onload = e.onerror = () => { all.push(Math.round(performance.now() - from)); " +
                        "if (listed.length + others.length == 60) document.title = 'ended ' + listed + ';' + others; }; }; " +
                        "for (let n = 0; n < 40; n++) { const s = document.createElement('script'); ends(s, listed); s.src = '$AD?$word' + n; document.head.append(s); } " +
                        "for (let n = 0; n < 20; n++) { const i = new Image(); ends(i, others); i.src = '/near.svg?$word' + n; } }",
                    null,
                )
                until("all have ended") { web.title.orEmpty().startsWith("ended ") }
                val (listed, others) = web.title.orEmpty().substringAfter(' ').split(';').map { it.split(',').map(String::toInt) }
                site.letGo()
                until("the next page is there") { told.now.run { address.orEmpty().endsWith("?$word") && title == "plain" && !isLoading } }
                for (n in 0 until 40) assertEquals("$word$n", 0, site.count("$AD?$word$n"))
                return listed to others
            }
            val _ = times("first")
            val free = times("free")
            stored[0] += ALLOWED
            val waiting = times("waiting")
            instrumentation.tell("40 listed loads and then 20 others, ms until each ended: without an exception $free, with one $waiting")
            // One after another they would take 800 ms and more.
            assertTrue("the others came ${waiting.second.max()} ms later, and ${free.second.max()} without an exception", waiting.second.max() < free.second.max() + 200)
            page.close()
        }
    }

    /** Its frames too, of whatever site: the person chose for the page. */
    @Test fun aFrameOfAnotherSiteOnAPageThatIsAllowed() = run {
        site().use { site ->
            val told = Told()
            val page = page(told)
            page.isDone(told, "http://$ALLOWED:${site.port}/around?stopped")
            assertEquals(0, site.count("$AD?stopped"))
            stored[0] += ALLOWED
            page.isDone(told, "http://$ALLOWED:${site.port}/around?framed")
            assertEquals(1, site.count("$AD?framed"))
            page.close()
        }
    }

    /** The device's WebView says none of this to an app. Where one does, a frame is stopped by the rules for loads, and is a document all the same. */
    @Test fun whatSaysThatItIsAFrame() {
        class Request(private val destination: String) : WebResourceRequest {
            override fun getUrl(): Uri = Uri.parse("http://localhost/listed")
            override fun isForMainFrame() = false
            override fun isRedirect() = false
            override fun hasGesture() = false
            override fun getMethod() = "GET"
            override fun getRequestHeaders() = mapOf("sec-fetch-dest" to destination)
        }
        class Rules(private val pages: Boolean) : PageRules {
            override val hasAny = true
            override fun stops(address: String) = pages
            override fun stopsLoad(address: String, method: String, headers: Map<String, String>, source: PageOrigin?, counts: (BlockedLoad) -> Unit) = !pages
        }
        fun answer(destination: String, pages: Boolean) = WebViewWorkers(Rules(pages)).shouldInterceptRequest(Request(destination))?.let { if (it.statusCode == 403) "empty" else "error" }
        assertEquals("a frame, by the rules for loads", listOf("empty", "empty"), listOf("iframe", "frame").map { answer(it, pages = false) })
        assertEquals("and not by those for pages", listOf(null, null), listOf("iframe", "frame").map { answer(it, pages = true) })
        assertEquals("a page the other way around", listOf(null, "empty"), listOf(false, true).map { answer("document", it) })
        assertEquals("a script has no document", listOf("error", null), listOf(false, true).map { answer("script", it) })
    }

    /** Nobody has the rules yet: the page's address stands there, and nothing has gone out. */
    @Test fun theFirstPageWaitsForTheRules() = run(prepares = false) {
        site().use { site ->
            val told = Told()
            val page = page(told)
            page.load("${site.here}/page?first")
            still()
            assertEquals(0, site.count("/page?first"))
            assertEquals("${site.here}/page?first" to true, told.now.address to told.now.isLoading)
            withContext(Dispatchers.IO) { blocker.prepare {} }
            until("it is there") { told.now.title.startsWith("done") }
            assertEquals(listOf(FREE), site.wentOut("first"))
            page.close()
        }
    }

    @Test fun aPreviewIsBlockedToo() = run {
        site().use { site ->
            val _ = factory.profiles.make(PROFILE)
            val preview = factory.auxiliary(ScriptView.PREVIEW, PROFILE, isPrivate = false) {}
            preview.hostIn(ground)
            preview.preview("${site.here}/page?preview")
            until("it is done") { (preview.view as WebView).title.orEmpty().startsWith("done") }
            assertEquals(listOf(FREE), site.wentOut("preview"))
            // It goes to a site that is allowed, and that has no page for it: the page is still that of the site before.
            stored[0] += ALLOWED
            val web = preview.view as WebView
            web.evaluateJavascript("location.href = 'http://$ALLOWED:${site.port}/nothing'", null)
            until("nothing is answered") { site.count("/nothing") == 1 }
            still()
            web.evaluateJavascript("ask('stays')", null)
            until("the page before is done") { web.title.orEmpty().startsWith("done stays") }
            assertEquals(listOf(FREE), site.wentOut("stays"))
            preview.preview("http://$ALLOWED:${site.port}/page?allowed")
            until("the allowed one is done") { web.title.orEmpty().startsWith("done allowed") }
            assertEquals(listOf(FREE, AD), site.wentOut("allowed"))
            // The first load of the next site comes at once and does not say whose it is. In some rounds WebView has not told of the new page by then.
            repeat(10) { round ->
                preview.preview("${site.here}/quiet?next$round")
                until("the next site is done") { web.title.orEmpty() == "done next$round" }
                assertEquals("round $round", 0, site.count("$AD?next$round"))
                preview.preview("http://$ALLOWED:${site.port}/plain?back$round")
                until("the allowed one is there") { web.title.orEmpty() == "plain" }
            }
            preview.preview("http://$ALLOWED:${site.port}/page?allowed")
            until("the allowed one is there again") { web.url.orEmpty().endsWith("?allowed") && web.title.orEmpty().startsWith("done allowed") }
            // The page before stays where a redirect is stopped, and nothing of a listed page is there.
            preview.preview("${site.here}/onward")
            until("it was sent on") { site.count("/onward") == 1 }
            still()
            assertEquals("http://$ALLOWED:${site.port}/page?allowed", web.url)
            suspend fun isStillAllowed(word: String) {
                web.evaluateJavascript("ask('$word')", null)
                until("the page before has asked again") { web.title.orEmpty() == "done $word" }
                assertEquals(word, listOf(FREE, AD), site.wentOut(word))
            }
            isStillAllowed("redirected")
            preview.preview("${site.here}/mailed")
            until("it was sent to an app") { site.count("/mailed") == 1 }
            still()
            isStillAllowed("mailed")
            preview.preview(LISTED)
            until("its empty page is there") { web.url == LISTED }
            still()
            assertEquals("\"\"", suspendCancellableCoroutine { on -> web.evaluateJavascript("document.body.textContent.trim()") { on.resume(it) } })
            preview.close {}
        }
    }

    /** A regular profile that was found again may have a name of the private ones. */
    @Test fun aNameSaysNothingOfPrivacy() = run {
        site().use { site ->
            choices.blockingOff.set("localhost", isIn = true, isPrivate = true)
            for ((profile, isPrivate, all) in listOf(Triple("private-found", false, listOf(FREE)), Triple("other", true, listOf(FREE, AD)))) {
                val told = Told()
                val page = page(told, profile, isPrivate)
                page.isDone(told, "${site.here}/works?$profile")
                assertEquals("a worker in $profile", all, site.wentOut("worker$profile"))
                val preview = factory.auxiliary(ScriptView.PREVIEW, profile, isPrivate) {}
                preview.preview("${site.here}/page?preview$profile")
                until("the preview is done") { (preview.view as WebView).title.orEmpty().startsWith("done") }
                assertEquals("a preview in $profile", all, site.wentOut("preview$profile"))
                preview.close {}
                page.close()
            }
        }
    }

    // --- Workers, over launches that go the app's way: the gate finds the profile, and the pool makes the view ---

    private class Launch(factory: WebViewFactory, ground: Ground, folder: File) {
        private val made = HashSet<String>()
        private val profiles = object : EngineProfiles by factory.profiles {
            override fun make(name: String) = factory.profiles.make(name).also { made += name }
        }

        /** The profile of the first regular view, and whether the app had taken it before that. */
        var first: Pair<String, Boolean>? = null
            private set
        private val engine = object : EngineFactory by factory {
            override fun view(events: EngineViewEvents, profile: String, isPrivate: Boolean): EngineView {
                if (!isPrivate && first == null) first = profile to (profile in made)
                return factory.view(events, profile, isPrivate)
            }
        }
        private val pool = EnginePool(engine, MainLater(), WebViewPoolTests.Shell(), ProfileGate(profiles, CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate), { folder }))
        private val window = pool.window(object : PageParent by ground {
            override fun add(page: EngineView, pane: Int, below: Boolean) = ground.add(page, pane, below)
        }).also { it.isSeen = true }

        init { pool.prepare() }

        fun load(address: String, isPrivate: Boolean = false): EngineTab = pool.makeTab(isPrivate = isPrivate).also {
            window.show(listOf(it))
            it.load(address)
        }

        suspend fun isDone(address: String, isPrivate: Boolean = false) {
            val tab = load(address, isPrivate)
            until("$address is done") { tab.state.value.run { title.startsWith("done") && !isLoading } }
        }
    }

    private fun launch(prepares: Boolean = true, act: suspend Launch.(TestSite) -> Unit) {
        assumeTrue(InstrumentationRegistry.getArguments().getString("probe") == "blocking")
        run(prepares) {
            val launch = Launch(factory, ground, instrumentation.targetContext.noBackupFilesDir.resolve("Engine"))
            site(PORT).use { launch.act(it) }
            instrumentation.tell("DIES")
            Process.killProcess(Process.myPid())
        }
    }

    private suspend fun Launch.worksIn(site: TestSite, launch: String) {
        for (isPrivate in listOf(false, true)) {
            val word = "$launch$isPrivate"
            isDone("${site.here}/works?$word", isPrivate)
            assertEquals("a worker, private $isPrivate", listOf(FREE), site.wentOut("worker$word"))
            instrumentation.tell("the worker's loads say Origin \"${site.header("$FREE?worker$word", "Origin")}\", Referer \"${site.header("$FREE?worker$word", "Referer")}\"")
        }
    }

    @Test fun a1WorkersAreBlocked() = launch { site ->
        worksIn(site, "one")
        // Else the next launch searches for it, and that is another way to it.
        val list = instrumentation.targetContext.dataDir.resolve("app_webview/pref_store")
        until("the engine has written the profile down", 20.seconds) { list.isFile && first!!.first in list.readText() }
    }

    /** The worker of the launch before is there already, and wakes with the first page. */
    @Test fun a2SoAreThoseOfTheLaunchBefore() = launch(prepares = false) { site ->
        val _ = load("${site.here}/plain?wake")
        still()
        assertEquals("before the rules", 0, site.count("/plain?wake"))
        assertEquals("the view was the first to take the profile", false, first?.second)
        withContext(Dispatchers.IO) { blocker.prepare {} }
        until("the worker has asked for all") { site.count("$OVER?workerwake") > 0 }
        assertEquals(listOf(FREE), site.wentOut("workerwake"))
        worksIn(site, "two")
    }

    /** The process goes while the rules are read and a page waits for them. */
    @Test fun a3AnEarlyEnd() = launch(prepares = false) { site ->
        val _ = load("${site.here}/page?early")
        val begun = CompletableDeferred<Unit>()
        thread { blocker.prepare { begun.complete(Unit); Thread.sleep(60_000) } }
        begun.await()
        assertEquals(0, site.count("/page?early"))
    }

    @Test fun a4TheLaunchAfterIt() = launch { site ->
        for (isPrivate in listOf(false, true)) {
            isDone("${site.here}/page?after$isPrivate", isPrivate)
            assertEquals(listOf(FREE), site.wentOut("after$isPrivate"))
        }
        worksIn(site, "four")
    }

    /** A site that is allowed: its own worker is, where its loads say whose it is. */
    @Test fun a5AWorkerOfAnAllowedSite() = launch { site ->
        stored[0] += "localhost"
        isDone("${site.here}/works?allowed")
        instrumentation.tell("a worker of an allowed site: ${site.wentOut("workerallowed")}, Origin \"${site.header("$FREE?workerallowed", "Origin")}\", Referer \"${site.header("$FREE?workerallowed", "Referer")}\"")
        assertEquals("the Cookie List stays", listOf(FREE, AD), site.wentOut("workerallowed"))
        isDone("${site.here}/works?nameless")
        assertEquals("nobody's", listOf(FREE), site.wentOut("workernameless"))
    }

    /** Its worker is there from the launches before. The view is none of the app's, so only what the profile got when it was found can hold the worker back. */
    @Test fun a6AProfileThatNoViewHas() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("probe") == "blocking")
        run {
            val name = factory.profiles.names().first { it.startsWith("regular.") }
            val _ = factory.profiles.make(name)
            // What it costs, at names that the next start of the app takes away.
            val costs = List(10) {
                val made = System.nanoTime()
                val profile = ProfileStore.getInstance().getOrCreateProfile("regular-search.0.${90 + it}")
                val taken = System.nanoTime()
                profile.serviceWorkerController.setServiceWorkerClient(ServiceWorkerClient())
                (taken - made) / 1000 to (System.nanoTime() - taken) / 1000
            }
            instrumentation.tell("the workers of a profile, in us (made, given rules): $costs")
            site(PORT).use { site ->
                val web = WebView(ground.windowContext)
                WebViewCompat.setProfile(web, name)
                web.loadUrl("${site.here}/plain?wakealone")
                until("the worker has asked for all") { site.count("$OVER?workerwakealone") > 0 }
                assertEquals(listOf(FREE), site.wentOut("workerwakealone"))
            }
            instrumentation.tell("DIES")
            Process.killProcess(Process.myPid())
        }
    }

    private companion object {
        const val PROFILE = "blocking"
        const val PORT = 8473

        /** Each in one list alone, for every site and every type. */
        const val FREE = "/free.js"
        const val AD = "/prebid-library.js"
        const val COOKIES = "/_cookiebar.js"
        val LOADS = listOf(FREE, AD, COOKIES)
        const val OVER = "/over"

        /** Another site on this device. */
        const val ALLOWED = "allowed.localhost"
        val ASKED = LOADS.joinToString(prefix = "[", postfix = "]") { "'$it'" }
        const val LISTED = "https://ad.doubleclick.net/ddm/clk/1"

        /** A page on this device that the report counts. It leaves out `localhost` with all names below it, and 127.0.0.1. */
        const val COUNTED = "127.0.0.2"

        /** Each of a tracker that the report knows. None goes out. */
        const val GTM = "https://www.googletagmanager.com/gtm.js?id=GTM-PLAINTEST"
        const val FRAMED = "https://sb.scorecardresearch.com/beacon.js"
    }
}
