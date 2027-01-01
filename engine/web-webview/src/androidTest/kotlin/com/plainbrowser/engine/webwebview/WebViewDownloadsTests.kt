package com.plainbrowser.engine.webwebview

import android.webkit.WebView
import androidx.webkit.WebViewCompat
import com.plainbrowser.core.browsercore.Asker
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.downloadFormGrace
import com.plainbrowser.core.browsercore.downloadPieceBytes
import com.plainbrowser.engine.web.PageFile
import com.plainbrowser.engine.web.scripts.ScriptAnswer
import com.plainbrowser.engine.web.scripts.ScriptWorld
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the engine says of files (docs/decisions.md, "Files of forms"), and in which order: the rules rest on it, so each new WebView is looked at. */
class WebViewDownloadsTests {
    private val file = "HTTP/1.1 200 OK\r\nContent-Type: application/zip\r\nContent-Disposition: attachment; filename=\"a b.zip\"\r\nContent-Length: 4\r\nConnection: close\r\n\r\nfile"

    /** A page that does [script] as soon as it is there. */
    private fun led(script: String, body: String = "", more: (String) -> String? = { null }, answersLate: String? = null, lateness: Long = 400, first: (String) -> String? = { null }, then: suspend Stage.(WebViewPage, Told, TestSite) -> Unit) = TestSite(
        answersLate = answersLate, lateness = lateness,
        onward = { path -> when (path) { "/303" -> 303 to "/file"; "/307" -> 307 to "/file"; else -> if (path.startsWith("/to?")) 302 to path.substringAfter('?') else null } },
        answer = { first(it) ?: if (it.startsWith("/file")) file else if (it.startsWith("/odd")) file.replace("Content-Disposition: attachment; filename=\"a b.zip\"\r\n", "") else if (it == "/nothing") "HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n" else null },
    ) { path -> if (path == "/") "<title>page</title>$body<script>onload = () => setTimeout(() => { $script }, 300)</script>" else more(path) }.use { site ->
        onStage {
            val told = Told()
            val page = page(told)
            // Every case has the same profile.
            suspendCancellableCoroutine { on -> WebViewCompat.getProfile(page.view as WebView).cookieManager.removeAllCookies { on.resume(Unit) } }
            page.load("http://localhost:${site.port}/")
            then(page, told, site)
            end(page)
        }
    }

    private suspend fun Told.file(): PageFile {
        until("a file") { files.isNotEmpty() }
        still()
        return files.single()
    }

    /** As its row will call it, before the last part of the address. */
    private suspend fun PageFile.wanted() = name ?: linkName?.await()

    private fun form(to: String, more: String = "", method: String = "post") = "<form method=$method action=$to $more><input name=q value=1></form>"
    private val send = "document.forms[0].submit()"

    @Test fun aLinkSaysWhatASecondRequestNeeds() = led("document.cookie = 'a=1'; document.links[0].click()", "<a href=/file?x=1>Go</a>") { _, told, site ->
        val file = told.file()
        val at = "http://localhost:${site.port}/"
        assertEquals(listOf("${at}file?x=1", "application/zip", "a b.zip", at, true), file.run { listOf(address, type, name, page, mayAsk) })
        assertEquals("a=1", file.cookies.of(file.address, Asker.ItsSite))
        assertEquals(site.header("/file?x=1", "User-Agent"), file.userAgent)
        assertEquals(site.header("/file?x=1", "Accept-Language"), file.languages)
        assertNull(file.inPage)
        assertEquals("page", told.now.title)
        assertEquals("the engine says it of a link", at, file.referrer)
    }

    /** The site's own word for what its files may know, and what it keeps for its own pages. */
    @Test fun aLinkSaysNoMoreThanItsPageAllows() = led(
        "document.cookie = 'open=1'; document.cookie = 'mine=2; SameSite=Strict'; document.links[0].click()", "<meta name=referrer content=no-referrer><a href=/file>Go</a>",
    ) { _, told, site ->
        val file = told.file()
        assertEquals("" to "", site.header("/file", "Referer") to file.referrer)
        assertEquals(setOf("open=1", "mine=2"), file.cookies.of(file.address, Asker.ItsSite)!!.split("; ").toSet())
        assertEquals("open=1", file.cookies.of(file.address, Asker.AnotherSite))
        assertNull("the engine gives another site's frame none", file.cookies.of(file.address, Asker.AnotherSitesFrame))
    }

    /** The next address of a download has what the one before has set, on the thread that waits for the network. */
    @Test fun whatAnAnswerSetsIsThereAtOnce() = led("document.links[0].click()", "<a href=/file>Go</a>") { _, told, _ ->
        val file = told.file()
        withContext(Dispatchers.IO) {
            repeat(50) {
                file.cookies.came(file.address, Asker.ItsSite, listOf("step=$it; Path=/; HttpOnly", "other=$it; SameSite=Strict"))
                assertEquals(setOf("step=$it", "other=$it"), file.cookies.of(file.address, Asker.ItsSite)!!.split("; ").toSet())
            }
            file.cookies.came(file.address, Asker.AnotherSitesFrame, listOf("step=frame; SameSite=None; Secure"))
            assertEquals("step=49", file.cookies.of(file.address, Asker.AnotherSite))
            file.cookies.came(file.address, Asker.ItsSite, listOf("step=; Path=/; Max-Age=0", "other=; Max-Age=0"))
            assertNull(file.cookies.of(file.address, Asker.ItsSite))
        }
    }

    /** The page before let its server know where it came from, and this one says that nobody hears of it. */
    @Test fun anotherDocumentsRequestSaysNothingOfAFile() = led(
        "document.links[0].click()", "<a href=/next>Go</a>",
        more = { if (it == "/next") "<meta name=referrer content=no-referrer><a download=x href=/next>Save</a><script>onload = () => setTimeout(() => document.links[0].click(), 300)</script>" else "" },
    ) { _, told, site ->
        val file = told.file()
        assertEquals("http://localhost:${site.port}/next", file.address)
        assertNull(file.referrer)
    }

    /** The click after it is the page's own, and its file needs no word of its server. */
    @Test fun aFrameThatFailedHoldsNoFileBack() {
        val asks = AtomicInteger()
        led(
            "document.body.append(Object.assign(document.createElement('iframe'), {src: '/odd'})); setTimeout(() => document.links[0].click(), 1500)", "<a download=x href=/odd>Save</a>",
            first = { if (it == "/odd" && asks.getAndIncrement() == 0) "" else null },
        ) { _, told, site ->
            val file = told.file()
            assertEquals("http://localhost:${site.port}/odd" to false, file.address to file.isInFrame)
        }
    }

    /** One that the person or Plain asks for has no page behind it; one that a page leads to has, in a window of its own too. */
    @Test fun aFileKnowsWhoAskedForIt() {
        led("") { page, told, site ->
            val at = "http://localhost:${site.port}"
            page.load("$at/file")
            assertNull(told.file().page)
        }
        led("document.links[0].click()", "<a download=x href=/file>Go</a>") { _, told, site ->
            val file = told.file()
            println("# a link with download names its referrer: ${file.referrer}")
            assertEquals("http://localhost:${site.port}/", file.page)
        }
    }

    /** The app loads an address, and its server leads over another site to the file. */
    @Test fun aFileKnowsThatItWasLedOverAnotherSite() {
        for ((from, isForeign) in listOf("localhost" to false, "127.0.0.1" to true)) led("") { page, told, site ->
            until("the page") { told.now.title == "page" }
            page.load("http://$from:${site.port}/to?http://localhost:${site.port}/file")
            val file = told.file()
            assertEquals("http://localhost:${site.port}/file", file.address)
            assertEquals(from, listOf(null, isForeign), listOf(file.page, file.isForeign))
        }
    }

    /** No page is named then, and the site's strict cookies go along. */
    @Test fun aFileThatTheAppAskedForIsThePersonsAfterRedirectsToo() {
        led("") { page, told, site ->
            val at = "http://localhost:${site.port}"
            until("the page") { told.now.title == "page" }
            page.load("$at/to?$at/to?$at/file")
            assertEquals(listOf("$at/file", null, false), told.file().let { listOf(it.address, it.page, it.isForeign) })
        }
        led("") { page, told, site ->
            val at = "http://localhost:${site.port}"
            until("the page") { told.now.title == "page" }
            still()
            page.load("$at/to?$at/file")
            assertEquals("with a page there", listOf("$at/file", null, false), told.file().let { listOf(it.address, it.page, it.isForeign) })
        }
    }

    /** The app's load is still on its way, and its server takes its time. The engine lets a page take its place only after a touch. */
    @Test fun aFileThatThePageLeadsToDuringTheAppsLoadIsThePages() {
        for (script in listOf("location.href = '/file?its'", "document.links[0].click()")) led("", "<a href='/file?its'>Go</a>", more = { "" }, answersLate = "/slow", lateness = 5000) { page, told, site ->
            val at = "http://localhost:${site.port}"
            until("the page") { told.now.title == "page" }
            still()
            val _ = page.scripts.evaluate(page.scripts.mainFrame!!, ScriptWorld.PAGE, "addEventListener('click', () => { $script }, {once: true}); true", 5.seconds)
            page.load("$at/slow")
            page.touch()
            assertEquals("proved nothing: the app's load is over", "page", (page.view as WebView).title)
            assertEquals(script, listOf("$at/file?its", "$at/"), told.file().let { listOf(it.address, it.page) })
        }
    }

    /** A document of the same site stands in another frame by the time its answer comes, and a script asks for something. */
    @Test fun aFramesDocumentLeavesTheOthersAlone() = led(
        "const add = to => document.body.append(Object.assign(document.createElement('iframe'), {src: to})); add('/odd-late'); add('/doc'); fetch('/send', {method: 'POST', headers: {Accept: 'text/html'}}); setTimeout(() => add('/file'), 2500)",
        more = { "<p>doc" }, answersLate = "/odd-late",
    ) { _, told, site ->
        until("the late one") { site.count("/odd-late") == 1 }
        val file = told.file()
        assertEquals("http://localhost:${site.port}/file", file.address)
        assertTrue("a script's request is no form", file.mayAsk)
    }

    /** A frame may save what its server calls a file, and nothing else. */
    @Test fun aFrameSavesOnlyWhatIsCalledAFile() = led(
        "const add = to => document.body.append(Object.assign(document.createElement('iframe'), {src: to})); add('/odd'); setTimeout(() => add('/file'), 500)",
    ) { _, told, site ->
        val file = told.file()
        assertEquals("http://localhost:${site.port}/file", file.address)
        assertEquals(1, site.count("/odd"))
        assertTrue(file.isInFrame)
    }

    @Test fun ordinaryFilesMayBeAskedFor() {
        for ((script, body) in listOf(
            "location.href = '/file'" to "", "document.links[0].click()" to "<a download href=/file>Go</a>", send to form("/file", method = "get"),
            "history.pushState(1, '', '/b'); location.href = '/file'" to "", "document.body.append(Object.assign(document.createElement('iframe'), {src: '/file'}))" to "",
        )) led(script, body) { _, told, _ -> assertEquals("$script $body", true, told.file().mayAsk) }
    }

    @Test fun theFileOfAFormMayNot() {
        val frame = "<iframe name=f></iframe>"
        for ((to, body) in listOf(
            "/file" to form("/file"), "/303" to form("/303"), "/307" to form("/307"), "/file" to form("/file", "target=f") + frame, "/303" to form("/303", "target=f") + frame, "/307" to form("/307", "target=f") + frame,
        )) led(send, body) { _, told, site ->
            assertEquals(body, false, told.file().mayAsk)
            assertEquals("nothing is sent twice", 1, site.count(to))
        }
    }

    /** The link is tapped while the server still thinks about the form. */
    @Test fun aFileBesideAFormWaitsForItsAnswer() = led("$send; setTimeout(() => document.links[0].click(), 200)", form("/slow", "target=f") + "<iframe name=f></iframe><a href=/file>Go</a>", more = { "" }, answersLate = "/slow") { _, told, _ -> assertEquals(false, told.file().mayAsk) }

    @Test fun afterAFormsPageItsFilesMayBeAskedFor() = led(send, form("/found"), more = { "<title>found</title><script>onload = () => { location.href = '/file' }</script>" }) { _, told, _ ->
        assertEquals(true, told.file().mayAsk)
    }

    /** Waits for the server's answer, and from there for Plain's own second and half a second more. */
    @Test fun afterAFormWithoutAPageToo() {
        val times = ConcurrentHashMap<String, ComparableTimeMark>()
        led(send, form("/nothing"), first = { times[it] = TimeSource.Monotonic.markNow(); null }) { page, told, _ ->
            val begun = TimeSource.Monotonic.markNow()
            until("the form's answer") { times.containsKey("/nothing") }
            val answered = times.getValue("/nothing")
            until("the engine has heard it") { !told.now.isLoading }
            val heard = TimeSource.Monotonic.markNow()
            // Plain's second passes on the phone's own clock, and nothing says that it is over.
            delay(FixedChoices.downloadFormGrace + 500.milliseconds - answered.elapsedNow())
            val _ = page.scripts.evaluate(page.scripts.mainFrame!!, ScriptWorld.PAGE, "location.href = '/file'; true", 5.seconds)
            val file = told.file()
            val order = "answered ${answered - begun}, heard ${heard - begun}, the file asked for ${times.getValue("/file") - begun}"
            println("# $order")
            assertEquals(order, true, file.mayAsk)
        }
    }

    @Test fun afterAFormInAFrameToo() = led("$send; document.querySelector('iframe').onload = () => { location.href = '/file' }", form("/signed", "target=f") + "<iframe name=f></iframe>", more = { "<p>in" }) { _, told, _ ->
        assertEquals(true, told.file().mayAsk)
    }

    @Test fun whatThePageMadeIsReadThere() = led("const a = document.links[0]; a.href = URL.createObjectURL(new Blob([new Uint8Array([0, 255, 10])], {type: 'application/zip'})); a.click()", "<a download='made here.zip' href='#'>Go</a>") { page, told, _ ->
        val file = told.file()
        assertEquals(listOf("made here.zip", true), listOf(file.wanted(), file.mayAsk))
        val pieces = file.inPage!!
        assertEquals(3L to "application/zip", pieces.open()!!.run { size to type })
        assertArrayEquals(byteArrayOf(0, -1, 10), pieces.read(0))
        page.load("about:blank")
        until("the page has gone") { told.pagesGone > 1 }
        assertNull(pieces.read(0))
    }

    /** The engine says no name of a link's `download` itself (`LinkNames`). The server's own comes first, and a link to another site gives none. */
    @Test fun aLinkNamesItsFile() = led(
        "", "<a id=here>Go</a><iframe src=/frame></iframe>", more = { "<a id=here>Go</a>" },
    ) { page, told, site ->
        until("the frame") { page.scripts.documents.any { !it.isMainFrame } }
        still()
        val documents = listOf(page.scripts.mainFrame!!) + page.scripts.documents.filter { !it.isMainFrame }
        val asked = listOf(
            "a blob" to "URL.createObjectURL(new Blob(['a']))" to "x y.txt", "data" to "'data:text/plain,a'" to "x y.txt", "its site" to "'/odd'" to "x y.txt",
            "a name of the server" to "'/file'" to "a b.zip", "another site" to "'http://127.0.0.1:${site.port}/odd'" to null,
        )
        for ((frame, document) in documents.withIndex()) for ((its, name) in asked) for (link in listOf("document.querySelector('#here')", "document.createElement('a')")) {
            val before = told.files.size
            val _ = page.scripts.evaluate(document, ScriptWorld.PAGE, "{ const a = $link; a.download = 'x y.txt'; a.href = ${its.second}; a.click(); } true", 5.seconds)
            // A frame that another site's answer comes to saves only what its server calls a file.
            val isNone = frame == 1 && name == null
            if (!isNone) until("${its.first} $frame $link") { told.files.size > before }
            still()
            assertEquals("${its.first}, frame $frame, $link", if (isNone) emptyList() else listOf(name), told.files.drop(before).map { it.wanted() })
        }
    }

    /** The page's script works on for four seconds after the click. Nobody waits for its name that long, and what it says later changes nothing. */
    @Test fun aBusyPageHoldsNoDownloadUp() = led(
        "document.links[0].click(); setTimeout(() => { const end = Date.now() + 4000; while (Date.now() < end); document.title = 'free'; }, 0)", "<a download=mine.txt href=/odd>Go</a>",
    ) { _, told, site ->
        until("the server is asked") { site.count("/odd") == 1 }
        val asked = TimeSource.Monotonic.markNow()
        until("the file") { told.files.isNotEmpty() }
        assertNull(told.files.single().wanted())
        val took = asked.elapsedNow()
        assertTrue("$took", took < 2.seconds)
        assertEquals("proved nothing: the page was free", "page", told.now.title)
        until("the page is free") { told.now.title == "free" }
        still()
        assertEquals(1, told.files.size)
    }

    private val busy = "document.links[0].click(); setTimeout(() => { const end = Date.now() + 4000; while (Date.now() < end); }, 0)"

    /** The tab or its window is closed while its page is being asked. */
    @Test fun aPageThatGoesNamesNothing() = led(busy, "<a download=mine.txt href=/odd>Go</a>") { page, told, _ ->
        until("the file") { told.files.isNotEmpty() }
        val name = told.files.single().linkName!!
        assertFalse("proved nothing: it has answered", name.isCompleted)
        page.close()
        val closed = TimeSource.Monotonic.markNow()
        assertNull(name.await())
        assertTrue("${closed.elapsedNow()}", closed.elapsedNow() < 300.milliseconds)
    }

    /** The first is without a name for a second, and the server names the second one. */
    @Test fun filesAreToldOfInTheOrderInWhichTheyCome() = led(
        "document.links[0].click(); setTimeout(() => { const until = end => { while (performance.now() < end); }, from = performance.now(); until(from + 500); document.links[1].click(); until(from + 4000); }, 0)", "<a download=mine.txt href=/odd>Go</a><a href=/file>Go</a>",
    ) { _, told, _ ->
        until("two files") { told.files.size == 2 }
        assertEquals(listOf("/odd", "/file"), told.files.map { it.address.substring(it.address.lastIndexOf('/')) })
        assertFalse("proved nothing: it had its name", told.files.first().linkName!!.isCompleted)
        assertEquals(listOf(null, "a b.zip"), told.files.map { it.wanted() })
    }

    /** The name goes with the click that it was given for, and with no later file of the address. */
    @Test fun aLinksNameIsUsedOnce() = led("const a = document.links[0]; a.click(); setTimeout(() => { a.removeAttribute('download'); a.click(); }, 1000)", "<a download=first.txt href=/odd>Go</a>") { _, told, _ ->
        until("two files") { told.files.size == 2 }
        assertEquals(listOf("first.txt", null), told.files.map { it.wanted() })
    }

    /** The link's name was for the first file too, which its server names otherwise. */
    @Test fun aNameThatTheServerPassedOverIsUsedUp() {
        val times = AtomicInteger()
        led("const a = document.links[0]; a.click(); setTimeout(() => { a.removeAttribute('download'); a.click(); }, 1000)", "<a download=first.txt href=/odd>Go</a>", first = { path -> file.takeIf { path == "/odd" && times.incrementAndGet() == 1 } }) { _, told, _ ->
            until("two files") { told.files.size == 2 }
            assertEquals(listOf("a b.zip", null), told.files.map { it.wanted() })
        }
    }

    /** As in [aLinksNameIsUsedOnce], where the app itself asks for the address in between. */
    @Test fun aFileOfTheAppTakesNoLinksWord() = led("navigation.addEventListener('navigate', (e) => { if (e.downloadRequest != null) e.preventDefault(); }); document.links[0].click()", "<a download=first.txt href=/odd>Go</a>") { page, told, site ->
        still()
        assertEquals("proved nothing: the link brought it", 0, told.files.size)
        page.load("http://localhost:${site.port}/odd")
        until("the app's file") { told.files.size == 1 }
        told.files.single().run { assertEquals(listOf(null, null), listOf(linkName, isOfALink)) }
        still()
        val _ = page.scripts.evaluate(page.scripts.mainFrame!!, ScriptWorld.PAGE, "location.href = '/odd'; true", 5.seconds)
        until("the page's file") { told.files.size == 2 }
        assertNull(told.files.last().wanted())
    }

    /** Cancelled before the page has given it: nothing of it stays there. And what it holds goes with the page, also into the engine's cache. */
    @Test fun aClosedFileIsHeldNoMore() = led(
        "const a = document.links[0]; for (const at of [1, 2]) { a.href = URL.createObjectURL(new Blob([new Uint8Array(20000000)])); a.click(); }", "<a download=a.bin href='#'>Go</a>",
    ) { page, told, site ->
        until("two files") { told.files.size == 2 }
        val (first, second) = told.files.map { it.inPage!! }
        val opening = launch { val _ = first.open() }
        yield()
        first.close()
        opening.cancelAndJoin()
        assertEquals(20_000_000L, second.open()!!.size)
        fun held() = "JSON.stringify([...globalThis.__plainFiles.values()].map(it => it?.size))"
        suspend fun says(script: String) = (page.scripts.evaluate(page.scripts.mainFrame!!, ScriptWorld.ENGINE, script, 5.seconds) as ScriptAnswer.Value).json
        // The word of the close is on its way to the page.
        until("only the second is held") { says(held()) == "\"[20000000]\"" }
        val _ = says("dispatchEvent(new PageTransitionEvent('pagehide', {persisted: true}))")
        assertEquals("\"[]\"", says(held()))
        assertNull(second.read(0))
    }

    /** As most pages do it: the address is gone as soon as the click is over. */
    @Test fun aLargeFileThatThePageLetsGoOfComesInPieces() = led(
        "const a = document.links[0], all = new Uint8Array(1000003).map((_, at) => at * 7); a.href = URL.createObjectURL(new Blob([all])); a.click(); setTimeout(() => { URL.revokeObjectURL(a.href); document.title = 'let go' }, 1000)",
        "<a download=large.bin href='#'>Go</a>",
    ) { page, told, _ ->
        until("a file") { told.files.isNotEmpty() }
        val pieces = told.files.single().inPage!!
        assertEquals(1_000_003L, pieces.open()!!.size)
        until("the page lets go of it") { (page.view as WebView).title == "let go" }
        val all = java.io.ByteArrayOutputStream()
        while (all.size() < 1_000_003) all.write(pieces.read(all.size().toLong())!!.also { assertTrue(it.size in 1..FixedChoices.downloadPieceBytes) })
        assertArrayEquals(ByteArray(1_000_003) { (it * 7).toByte() }, all.toByteArray())
        pieces.close()
        until("nothing of it is held") { pieces.read(0) == null }
    }

    @Test fun whatStandsInItsAddressComesWhole() = led("document.links[0].click()", "<a download=notes.txt href='data:text/plain,Made%20here'>Go</a>") { _, told, _ ->
        val file = told.file()
        assertEquals(listOf("data:text/plain,Made%20here", "notes.txt", true), listOf(file.address, file.wanted(), file.mayAsk))
    }
}
