package com.plainbrowser.engine.webwebview

import android.os.Bundle
import android.webkit.WebView
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.Navigation
import androidx.webkit.NavigationListener
import androidx.webkit.WebViewCompat
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.downloadFormGrace
import com.plainbrowser.core.http.ClientGroup
import com.plainbrowser.engine.web.PageFile
import com.plainbrowser.engine.web.WebDownloads
import com.plainbrowser.engine.web.scripts.ScriptWorld
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.coroutines.resume
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Whose load a file is of, and who names it (docs/decisions.md, "Files of forms"). What goes along is read at the server. */
class WebViewFileOwnersTests {
    private val file = "HTTP/1.1 200 OK\r\nContent-Type: application/zip\r\nContent-Disposition: attachment; filename=\"a b.zip\"\r\nContent-Length: 4\r\nConnection: close\r\n\r\nfile"
    private val odd = file.replace("Content-Disposition: attachment; filename=\"a b.zip\"\r\n", "")
    private val bare = file.replace("; filename=\"a b.zip\"", "")

    /** A page of [at], and [other], which is another site and knows the person: `mine` is strict, `open` is not. */
    private class Case(val page: WebViewPage, val told: Told, val site: TestSite) {
        val at = "http://localhost:${site.port}"
        val other = "http://127.0.0.1:${site.port}"

        suspend fun file(): PageFile {
            until("a file") { told.files.isNotEmpty() }
            still()
            return told.files.single()
        }

        /** The names of the cookies that the server at the end got, as Plain asked for it. */
        suspend fun sent(file: PageFile): Set<String> = withContext(Dispatchers.IO) {
            val into = java.io.File.createTempFile("file", null, InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)
            try {
                WebDownloads { null }.accept(file.wish(ClientGroup.Profile("one"))).use { it.bring(into, {}, {}) }
                assertEquals("file", into.readText())
            } finally { val _ = into.delete() }
            site.last(file.address.removePrefix(at).removePrefix(other).substringBefore('#')).substringAfter('[').substringBefore(']').split("; ").filter { it.isNotEmpty() }.map { it.substringBefore('=') }.toSet()
        }

        suspend fun runs(script: String) = page.scripts.evaluate(page.scripts.mainFrame!!, ScriptWorld.PAGE, "$script; true", 5.seconds)
    }

    private fun on(
        body: (port: Int) -> String = { "" }, more: (String) -> String? = { "" }, late: String? = null, lateness: Long = 5000, first: (String) -> String? = { null }, isSecure: Boolean = false, act: suspend Stage.(Case) -> Unit,
    ) {
        val port = AtomicInteger()
        val closed = ServerSocket(0).use { it.localPort }
        TestSite(
            answersLate = late, lateness = lateness,
            onward = { path -> if (path.startsWith("/to?")) 302 to path.substringAfter('?') else Regex("/(30[1378])\\?(.*)").matchEntire(path)?.run { groupValues[1].toInt() to groupValues[2] } },
            answer = { path -> first(path) ?: when { path.startsWith("/file") -> file; path.startsWith("/odd") -> odd; path.startsWith("/bare") -> bare; else -> null } },
        ) { path -> if (path == "/") "<title>page</title>${body(port.get())}" else more(path) }.use { site ->
            port.set(site.port)
            // Nobody listens there, so that the engine shows its error page.
            onStage(secure = { address -> if (isSecure && "127.0.0.1" in address && address.startsWith("http://")) address.replace("http://127.0.0.1:${site.port}", "https://127.0.0.1:$closed") else null }) {
                val told = Told()
                val page = page(told)
                val case = Case(page, told, site)
                val jar = WebViewCompat.getProfile(page.view as WebView).cookieManager
                suspendCancellableCoroutine { on -> jar.removeAllCookies { on.resume(Unit) } }
                for (line in listOf("mine=1; SameSite=Strict", "open=1")) suspendCancellableCoroutine { on -> jar.setCookie(case.other, line) { on.resume(Unit) } }
                page.load("${case.at}/")
                until("the page") { told.now.run { title == "page" && !isLoading } }
                still()
                act(case)
                end(page)
            }
        }
    }

    private val both = setOf("mine", "open")

    @Test fun whatThePersonAsksForHasAllCookies() {
        for (way in listOf("", "/to?")) on { case ->
            case.page.load(if (way.isEmpty()) "${case.other}/file" else "${case.other}$way${case.other}/file")
            val file = case.file()
            assertNull(way, file.page)
            assertEquals(way, both, case.sent(file))
        }
    }

    /** A page opened the window, and nobody had touched it. */
    @Test fun aWindowThatOpensByItselfIsNotThePersons() {
        for (way in listOf("", "/to?")) on { case ->
            val told = Told()
            val window = page(told)
            window.loadFromNobody(if (way.isEmpty()) "${case.other}/file" else "${case.other}$way${case.other}/file")
            val file = Case(window, told, case.site).file()
            assertEquals(way, setOf("open"), case.sent(file))
            end(window)
        }
    }

    /** The server has no https. Who led there is the same after the try. */
    @Test fun aTryOverHttpsChangesNobody() {
        for (way in listOf("", "/to?")) for (isThePersons in listOf(false, true)) on(isSecure = true) { case ->
            val what = "$way, the person's: $isThePersons"
            val address = if (way.isEmpty()) "${case.other}/file" else "${case.other}$way${case.other}/file"
            if (isThePersons) case.page.load(address) else { val _ = case.runs("location.href = '$address'") }
            val file = case.file()
            assertEquals(what, if (isThePersons) null else "${case.at}/", file.page)
            assertEquals(what, if (isThePersons) both else setOf("open"), case.sent(file))
        }
    }

    /** The engine says nothing of a form before its server sends it on. */
    @Test fun aFormDuringThePersonsLoadIsThePages() = on(
        body = { "<form method=post action='http://127.0.0.1:$it/303?http://127.0.0.1:$it/file'></form>" }, late = "/slow",
    ) { case ->
        val _ = case.runs("addEventListener('click', () => document.forms[0].submit(), {once: true})")
        case.page.load("${case.other}/slow")
        case.page.touch()
        val file = case.file()
        assertEquals("${case.at}/", file.page)
        assertEquals(setOf("open"), case.sent(file))
    }

    @Test fun aReloadIsThePersons() {
        val times = AtomicInteger()
        on(more = { "<title>turns</title>" }, first = { path -> if (path == "/turns" && times.getAndIncrement() > 0) "HTTP/1.1 302 On\r\nLocation: /file\r\nContent-Length: 0\r\nConnection: close\r\n\r\n" else null }) { case ->
            case.page.load("${case.other}/turns")
            until("the other page") { case.told.now.run { title == "turns" && !isLoading } }
            still()
            case.page.reload()
            val file = case.file()
            assertNull(file.page)
            assertEquals(both, case.sent(file))
        }
    }

    /** The engine writes it in its own way. */
    @Test fun anAddressInOtherLettersIsThePersons() = on { case ->
        case.page.load("HTTP://LOCALHOST:${case.site.port}/file#here")
        assertNull(case.file().page)
    }

    /** The page heard the click and refused it. Its next file is another one. */
    @Test fun aClickThatCameToNothingNamesNoFile() {
        for (address in listOf("/odd", "data:application/zip,a")) on({ "<a href='$address'>Go</a>" }) { case ->
            val _ = case.runs("navigation.addEventListener('navigate', event => event.preventDefault(), {once: true}); const a = document.links[0]; a.download = 'first.txt'; a.click()")
            still()
            assertEquals("proved nothing: $address", 0, case.told.files.size)
            val _ = case.runs("document.links[0].download = ''; document.links[0].click()")
            assertNull(address, case.file().wanted())
        }
    }

    /** Each has a word for the address, and the other one's file comes. */
    @Test fun aPageAndItsFrameDoNotNameEachOthersFiles() {
        val arms = { address: String -> "navigation.addEventListener('navigate', event => event.preventDefault(), {once: true}); document.body.append(Object.assign(document.createElement('a'), {id: 'a', download: 'mine.txt', href: '$address'})); document.querySelector('#a').click()" }
        for (isFrames in listOf(false, true)) on({ "<iframe src='http://127.0.0.1:$it/frame'></iframe>" }, more = { "<p>frame" }) { case ->
            until("the frame") { case.page.scripts.documents.any { !it.isMainFrame } }
            still()
            val frame = case.page.scripts.documents.single { !it.isMainFrame }
            suspend fun inFrame(script: String) { val _ = case.page.scripts.evaluate(frame, ScriptWorld.PAGE, "$script; true", 5.seconds) }
            if (isFrames) {
                val _ = case.runs(arms("${case.at}/bare"))
                still()
                inFrame("location.href = '${case.at}/bare'")
            } else {
                inFrame(arms("/odd"))
                still()
                val _ = case.runs("location.href = '${case.other}/odd'")
            }
            val file = case.file()
            assertEquals(isFrames, file.isInFrame)
            assertNull("the frame's: $isFrames", file.wanted())
        }
    }

    @Test fun aFrameWithoutASiteNamesNoFile() = on({ "<iframe sandbox='allow-scripts allow-downloads' srcdoc=\"<a download=x.txt href='data:application/zip,a'>Go</a><script>onload = () => setTimeout(() => document.links[0].click(), 300)</script>\"></iframe>" }) { case ->
        assertNull(case.file().wanted())
    }

    /** The first file has no name, and its question waits behind the page's work. Meanwhile the page names the second one. */
    @Test fun aQuestionThatComesTooLateTakesNoName() = on({ "<a download=report.txt href=/odd>Go</a>" }) { case ->
        val _ = case.runs("location.href = '/odd'; setTimeout(() => { const until = end => { while (performance.now() < end); }, from = performance.now(); until(from + 2500); document.links[0].click(); until(from + 2800); }, 10)")
        until("two files") { case.told.files.size == 2 }
        assertEquals(listOf(null, "report.txt"), case.told.files.map { it.wanted() })
    }

    /** Many pages let go of the address in the next turn. */
    @Test fun aFileThatThePageLetsGoOfAtOnceIsThere() = on({ "<a download=a.bin href='#'>Go</a>" }) { case ->
        val _ = case.runs("const a = document.links[0]; a.href = URL.createObjectURL(new Blob([new Uint8Array(1000)])); a.click(); setTimeout(() => URL.revokeObjectURL(a.href), 0)")
        assertEquals(1000L, case.file().inPage!!.open()?.size)
    }

    /** The engine tells nobody of a link with `download`. Where a server leads it to another site, it goes on as a load like others, and does not pass for one of the person's that goes there. */
    @Test fun aDownloadThatIsLedToAnotherSiteIsTold() = on({ "<a download=a.bin href='#'>Go</a>" }) { case ->
        var starts = emptyList<String>()
        WebViewCompat.addNavigationListener(case.page.view as WebView, object : NavigationListener {
            override fun onNavigationStarted(navigation: Navigation) { starts = starts + navigation.url }
            override fun onNavigationRedirected(navigation: Navigation) = Unit
            override fun onNavigationCompleted(navigation: Navigation) = Unit
        })
        val _ = case.runs("document.links[0].href = '${case.at}/to?${case.other}/file'; document.links[0].click()")
        val file = case.file()
        assertEquals("$starts", listOf("${case.other}/file", "${case.at}/", true), listOf(file.address, file.page, starts.isNotEmpty()))
    }

    /** The page around it is of the same site, and knows nothing of the file. */
    @Test fun aFramesFileIsReadWhereItWasMade() = on({ "<iframe src='/frame'></iframe>" }, more = { if (it == "/frame") "<a download=a.bin href='#'>Go</a>" else "" }) { case ->
        val _ = case.runs("const w = frames[0], a = w.document.links[0]; a.href = w.URL.createObjectURL(new w.Blob([new Uint8Array(1000)])); a.click(); w.setTimeout(() => w.URL.revokeObjectURL(a.href), 0)")
        val file = case.file().inPage!!
        assertEquals(1000L, file.open()?.size)
        assertEquals(1000, file.read(0)?.size)
    }

    /**
     * `LoadWay` keeps a load that has ended for so long. What comes later is asked for with a question and without strict cookies, so it has to be rare on a phone that is busy. And it takes the
     * engine at its word that a start is told before its file: one right after another to the same address, by the app, a link, a script and a form, nothing is asked.
     * What a redirect leads to has an address of its own: a form right after one that was led there asks.
     */
    @Test fun theFileComesSoonAfterTheEndOfItsLoad() = on({ "<a href='#'>Go</a><form method=post></form>" }) { case ->
        var (end, longest) = TimeSource.Monotonic.markNow() to Duration.ZERO
        var (starts, ends) = 0 to 0
        var late = 0
        WebViewCompat.addNavigationListener(case.page.view as WebView, object : NavigationListener {
            override fun onNavigationStarted(navigation: Navigation) { starts++ }
            override fun onNavigationRedirected(navigation: Navigation) = Unit
            override fun onNavigationCompleted(navigation: Navigation) { if (!navigation.didCommit()) { end = TimeSource.Monotonic.markNow(); ends++ } }
        })
        case.told.atFile = {
            if (starts <= case.told.files.size) late++
            if (ends == case.told.files.size + 1) longest = maxOf(longest, end.elapsedNow())
        }
        // The page of before has work to do, and so has the phone. Each ends by itself.
        val until = TimeSource.Monotonic.markNow() + 60.seconds
        val isOver = AtomicBoolean()
        val busy = List(4) { thread { while (!isOver.get() && until.hasNotPassedNow()) { } } }
        try {
            val _ = case.runs("setInterval(() => { const end = Date.now() + 30; while (Date.now() < end); }, 40)")
            repeat(40) { number ->
                val address = if (number / 4 % 2 == 0) "${case.other}/file" else "${case.other}/to?${case.other}/file/2"
                when (number % 4) {
                    0 -> case.page.load(address)
                    1 -> { val _ = case.runs("document.links[0].href = '$address'; document.links[0].click()") }
                    2 -> { val _ = case.runs("location.href = '$address'") }
                    else -> { val _ = case.runs("document.forms[0].action = '$address'; document.forms[0].submit()") }
                }
                until("file $number") { case.told.files.size == number + 1 }
            }
        } finally {
            isOver.set(true)
            busy.forEach { it.join() }
        }
        val asks = case.told.files.count { it.isForeign }
        InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply { putString("plain", "\n# the longest time from the end of a load to its file, of 40 on a busy phone: ${longest.inWholeMilliseconds} ms; $late came before their start, $asks ask\n") })
        assertEquals("starts, ends, late starts, questions: ${case.told.files.indices.filter { case.told.files[it].isForeign }}", listOf(40, 40, 0, 0), listOf(starts, ends, late, asks))
        assertEquals(List(40) { if (it % 4 == 0) null else "${case.at}/" }, case.told.files.map { it.page })
        assertTrue("$longest", longest < FixedChoices.downloadFormGrace)
    }

    /**
     * `LoadWay` takes the engine at its word that a load of these kinds goes nowhere unseen: each redirect is named before the file comes, with its own address or with the last one. Every site here has a service worker, so each redirect has a request of its own.
     */
    @Test fun eachRedirectIsNamed() = areNamed(isAway = true)
    /** And then nothing is asked: the file is its site's own. */
    @Test fun eachRedirectOfOneSiteIsNamed() = areNamed(isAway = false)

    private fun areNamed(isAway: Boolean) {
        val onward = "const on = new URL(e.request.url); if (on.pathname === '/on') e.respondWith(Response.redirect(on.search.slice(1)))"
        val worker = "HTTP/1.1 200 OK\r\nContent-Type: text/javascript\r\nConnection: close\r\n\r\naddEventListener('activate', e => e.waitUntil(clients.claim())); addEventListener('fetch', e => { $onward });"
        val kinds = mapOf<String, suspend Stage.(Case, String) -> Unit>(
            "the app" to { case, address -> case.page.load(address) },
            "a link" to { case, address -> val _ = case.runs("document.links[0].href = '$address'; document.links[0].click()") },
            "a script" to { case, address -> val _ = case.runs("location.href = '$address'") },
            "a form" to { case, address -> val _ = case.runs("document.forms[0].action = '$address'; document.forms[0].submit()") },
            "a window" to { _, _ -> },
        )
        for ((kind, goes) in kinds) for (status in listOf("/301", "/to", "/303", "/307", "/308", "/on")) atItsOwn(
            "<a href='#'>Go</a><form method=post></form><script>navigator.serviceWorker.register('/worker.js'); navigator.serviceWorker.ready.then(() => { document.title = 'works' })</script>",
            first = { if (it == "/worker.js") worker else null },
        ) { case ->
            until("the worker") { (case.page.view as WebView).title == "works" }
            still()
            val what = "$kind, $status"
            val told = if (kind == "a window") Told() else case.told
            val page = if (kind == "a window") page(told) else case.page
            var names = emptyList<String>()
            WebViewCompat.addNavigationListener(page.view as WebView, object : NavigationListener {
                override fun onNavigationStarted(navigation: Navigation) = Unit
                override fun onNavigationRedirected(navigation: Navigation) { names = names + navigation.url }
                override fun onNavigationCompleted(navigation: Navigation) = Unit
            })
            val order = Order(page, told)
            var atFile: List<String>? = null
            told.atFile = { atFile = names }
            val last = "${case.other}/file"
            // A worker stands in the first place alone.
            val between = "${if (isAway) case.at else case.other}${if (status == "/on") "/307" else status}?$last"
            println("# way KIND $what")
            if (kind == "a window") page.loadFromNobody("${case.other}$status?$between") else goes(case, "${case.other}$status?$between")
            until("$what: a file") { told.files.isNotEmpty() }
            // A navigation is named by where it is now, which may be further on already.
            assertTrue("$what: $atFile", atFile in listOf(listOf(between, last), listOf(last, last)))
            // A form that is sent again as it is looks like another one, and nobody tells of one that a worker takes: both are asked for with a question. The client hears nothing of the first one's redirects.
            val isAsItIs = kind == "a form" && status in listOf("/307", "/308")
            val asks = isAsItIs || kind == "a form" && status == "/on"
            if (isAsItIs) assertEquals(what, emptyList<String>(), order.heard()) else assertEquals(what, emptyList<String>(), order.wrong)
            val file = told.files.single()
            assertEquals(what, listOf(if (kind == "the app") null else "${case.other}/own".takeIf { kind != "a window" }, isAway || asks), listOf(file.page.takeIf { kind != "a window" }, file.isForeign))
            if (kind == "a window") end(page)
        }
    }

    /** What the client has heard of redirects each time that the engine names one. Made before the loads that it is to see. */
    private class Order(page: WebViewPage, private val told: Told) {
        private val named = ArrayList<String>()
        val wrong = ArrayList<String>()
        fun heard() = told.offered.filterNot { it.endsWith(", a link") }.map { it.substringBeforeLast(", ") }
        fun namedOf(last: String) = named.count { it.endsWith(last) }

        init {
            told.offered.clear()
            WebViewCompat.addNavigationListener(page.view as WebView, object : NavigationListener {
                override fun onNavigationStarted(navigation: Navigation) = Unit
                override fun onNavigationRedirected(navigation: Navigation) {
                    named += navigation.url
                    // Every address on the way of a load holds its last one. Where the start is told late, all are named with that.
                    val last = navigation.url.substringAfterLast('?')
                    if (navigation.url !in heard() || namedOf(last) > heard().count { it.endsWith(last) }) wrong += "${navigation.url} is named, heard: ${heard()}"
                }
                override fun onNavigationCompleted(navigation: Navigation) = Unit
            })
        }
    }

    /**
     * `LoadWay` relies on it, and [areNamed] asks it of each kind alone. Here a load begins while another one waits for its server, or is led on. What a page begins by itself while the app's load is
     * open the engine leaves out, so there the app begins both.
     *
     * The first one waits, was led on and then waits, or is being led on.
     */
    @Test fun theClientHearsOfARedirectBeforeItIsNamed() {
        val kinds = mapOf<String, suspend Case.(String) -> Unit>(
            "the app" to { page.load(it) },
            "a link" to { val _ = runs("document.links[0].href = '$it'; document.links[0].click()") },
            "a script" to { val _ = runs("location.href = '$it'") },
        )
        for (state in listOf("waits", "was led on", "is led on")) for ((old, begins) in kinds) for ((new, goes) in kinds) {
            if (old == "the app" && new != "the app") continue
            on({ "<a href='#'>Go</a>" }, late = "/slow") { case ->
                val what = "$new while $old $state"
                val order = Order(case.page, case.told)
                case.page.tellsOrder(case.told)
                // The last address of each is another one, so that each word is known for its load's.
                val (first, second) = (if (state == "is led on") "${case.other}/file/1" else "${case.other}/slow") to "${case.other}/file/2"
                case.begins(if (state == "waits") first else "${case.other}/303?${case.at}/301?$first")
                if (state == "was led on") until("$what: the first one is there") { order.namedOf(first) == 2 }
                case.goes("${case.other}/to?${case.at}/303?$second")
                try { until("$what: a file") { case.told.files.any { it.address == second } } } catch (never: AssertionError) { throw AssertionError("${never.message}, but ${case.told.files.map { it.address }} after ${case.told.order}", never) }
                assertEquals(what, emptyList<String>(), order.wrong)
                assertEquals(what, 2, order.namedOf(second))
                InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply { putString("plain", "\n# $what: ${order.namedOf(first)} redirects of the first one were named, 2 of the second, each was heard before\n") })
            }
        }
    }

    // A link's `download`, of which the engine tells nobody.

    private fun atItsOwn(body: String, first: (String) -> String? = { null }, act: suspend Stage.(Case) -> Unit) = on(more = { path -> if (path == "/own") "<title>own</title>$body" else "" }, first = first) { case ->
        case.page.load("${case.other}/own")
        until("its own page") { case.told.now.run { title in listOf("own", "works") && !isLoading } }
        still()
        act(case)
    }

    @Test fun aFileOfAPagesOwnLinkHasAllCookies() = atItsOwn("<a download=x.zip href=/file>Go</a>") { case ->
        val _ = case.runs("document.links[0].click()")
        val file = case.file()
        assertEquals("${case.other}/own", file.page)
        assertEquals(both, case.sent(file))
    }

    /** The link was for another address, and nobody saw what was on the way. */
    @Test fun aLinkThatIsSentOnIsNotItsSitesOwn() = atItsOwn("<a download=x.zip href='/to?/file'>Go</a>") { case ->
        val _ = case.runs("document.links[0].click()")
        assertEquals(setOf("open"), case.sent(case.file()))
    }

    /** It cannot say that it has such a link. The row is there meanwhile, and the main thread goes on. */
    @Test fun aBusyPagesFileIsNotItsSitesOwn() = atItsOwn("<a download=x.zip href=/file>Go</a>") { case ->
        val _ = case.runs("document.links[0].click(); setTimeout(() => { const end = Date.now() + 4000; while (Date.now() < end); }, 0)")
        until("a file") { case.told.files.isNotEmpty() }
        val file = case.told.files.single()
        assertFalse("proved nothing: it has answered", file.isOfALink!!.isCompleted)
        assertEquals(setOf("open"), case.sent(file))
    }

    /** The tab closes while its page is asked. */
    @Test fun aClosedTabAsksForNothingMore() = atItsOwn("<a download=x.zip href=/file>Go</a>") { case ->
        val _ = case.runs("document.links[0].click(); setTimeout(() => { const end = Date.now() + 4000; while (Date.now() < end); }, 0)")
        until("a file") { case.told.files.isNotEmpty() }
        val (file, before) = case.told.files.single() to case.site.count("/file")
        case.page.close()
        assertNull(file.isOfALink!!.await())
        assertTrue(runCatching { case.sent(file) }.exceptionOrNull() is java.io.IOException)
        assertEquals(before, case.site.count("/file"))
    }

    /** What the person asked for was a place in the page, or a form that is not sent again. Then the page loads itself. */
    @Test fun whatBroughtNothingLeavesNoClaim() {
        val times = AtomicInteger()
        on(more = { "<title>turns</title>" }, first = { path -> if (path == "/turns" && times.getAndIncrement() > 0) file else null }) { case ->
            case.page.load("${case.other}/turns")
            until("the other page") { case.told.now.run { title == "turns" && !isLoading } }
            still()
            case.page.load("${case.other}/turns#here")
            still()
            val _ = case.runs("location.reload()")
            val file = case.file()
            assertEquals("${case.other}/turns#here", file.page)
            assertEquals(setOf("open"), case.sent(file))
        }
    }

    /** A service worker answers, and no request is seen: itself, or by leading on. */
    @Test fun whatAServiceWorkerAnswersIsThePersons() {
        val worker = "HTTP/1.1 200 OK\r\nContent-Type: text/javascript\r\nConnection: close\r\n\r\naddEventListener('activate', e => e.waitUntil(clients.claim())); " +
            "addEventListener('fetch', e => { const path = new URL(e.request.url).pathname; if (path === '/itself') e.respondWith(new Response('file', {headers: {'Content-Type': 'application/zip', 'Content-Disposition': 'attachment'}})); " +
            "if (path === '/on') e.respondWith(Response.redirect('/file')); })"
        for ((path, last) in listOf("/itself" to "/itself", "/on" to "/file")) atItsOwn(
            "<script>navigator.serviceWorker.register('/worker.js'); navigator.serviceWorker.ready.then(() => { document.title = 'works' })</script>", first = { if (it == "/worker.js") worker else null },
        ) { case ->
            until("the worker") { case.page.view.let { it as WebView }.title == "works" }
            still()
            case.page.load("${case.other}$path")
            val file = case.file()
            assertEquals(listOf("${case.other}$last", null, false), listOf(file.address, file.page, file.isForeign))
        }
    }

    // Names.

    /** The page's clicks after it, which it refused all, take no place from a link whose file is on its way. */
    @Test fun refusedClicksTakeNoNameAway() {
        val clicked = CountDownLatch(1)
        on({ "<a download=first.txt href=/odd>Go</a>" }, first = { path -> if (path == "/odd") odd.also { val _ = clicked.await(10, TimeUnit.SECONDS) } else null }) { case ->
            val _ = case.runs("const a = document.links[0]; a.click(); navigation.addEventListener('navigate', event => event.preventDefault()); for (let i = 0; i < 100; i++) { a.href = '/other' + i; a.click(); }")
            clicked.countDown()
            assertEquals("first.txt", case.file().wanted())
        }
    }

    /** The page is asked about the first file, which has no name, and answers only when nobody waits any more. Its link was for the second one. */
    @Test fun aCallThatComesTooLateTakesNoName() {
        val times = AtomicInteger()
        // How long the server takes is what the case is about: the first answer comes before the page is busy, and the second after its word.
        on({ "<a download=report.txt href=/odd>Go</a>" }, first = { path -> if (path == "/odd") odd.also { Thread.sleep(if (times.getAndIncrement() == 0) 500 else 4000) } else null }) { case ->
            val _ = case.runs("location.href = '/odd'; setTimeout(() => document.links[0].click(), 200); setTimeout(() => { const end = Date.now() + 2000; while (Date.now() < end); }, 300)")
            until("two files") { case.told.files.size == 2 }
            assertEquals(listOf(null, "report.txt"), case.told.files.map { it.wanted() })
        }
    }

    /** The frame has a word for the address, and the page is sent on to it. */
    @Test fun aFrameDoesNotNameWhatThePageWasLedTo() = on({ "<iframe src='http://127.0.0.1:$it/frame'></iframe>" }, more = { "<p>frame" }) { case ->
        until("the frame") { case.page.scripts.documents.any { !it.isMainFrame } }
        still()
        val frame = case.page.scripts.documents.single { !it.isMainFrame }
        val word = "navigation.addEventListener('navigate', event => setTimeout(() => event, 0)); document.body.append(Object.assign(document.createElement('a'), {id: 'a', download: 'frame.txt', href: '/odd'})); document.querySelector('#a').click(); true"
        val _ = case.page.scripts.evaluate(frame, ScriptWorld.PAGE, word, 5.seconds)
        val _ = case.runs("location.href = '/to?${case.other}/odd'")
        until("two files") { case.told.files.size == 2 }
        assertEquals(setOf("frame.txt", null), case.told.files.map { it.wanted() }.toSet())
    }

    private suspend fun PageFile.wanted() = name ?: linkName?.await()
}
