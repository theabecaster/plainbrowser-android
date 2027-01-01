package com.plainbrowser.engine.webwebview

import android.Manifest
import android.net.Uri
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.WebView
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.engine.web.EngineViewEvents
import com.plainbrowser.engine.web.scripts.ScriptWorld
import com.plainbrowser.testing.webcontract.tell
import java.io.IOException
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.seconds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The camera, the microphone and the location for a page (docs/plan/02, WE-025), from a real WebView and back into it. Who is asked and what is kept: `SitePermissionsTests`. */
class WebViewWishesTests {
    private suspend fun Stage.there(told: Told, address: String, title: String) = page(told).also {
        it.load(address)
        until("$title is there: ${told.now}") { told.now.run { this.title == title && !isLoading } }
    }

    private fun asks(what: String) = "<title>asks</title><script>navigator.mediaDevices.getUserMedia($what).then(() => 'came', (it) => it.name).then((it) => { document.title = it })</script>"
    private val places = "<title>asks</title><script>const ask = () => navigator.geolocation.getCurrentPosition(() => { document.title = 'came' }, (it) => { document.title = 'code ' + it.code + ' ' + (window.n = (window.n || 0) + 1) }, {timeout: 3000}); ask()</script>"

    @Test fun aPageHearsNo() = onStage {
        TestSite { if (it == "/places") places else if (it == "/both") asks("{video: true, audio: true}") else asks("{audio: true}") }.use { site ->
            val here = "http://localhost:${site.port}"
            val told = Told()
            val page = there(told, "$here/", "NotAllowedError")
            assertEquals(listOf("$here wants Microphone"), told.wishes)
            told.wishes.clear()
            page.load("$here/both")
            until("both are refused: ${told.wishes}") { told.now.title == "NotAllowedError" && told.wishes.isNotEmpty() }
            assertEquals(setOf("Camera", "Microphone"), told.wishes.single().substringAfter("wants ").split(", ").toSet())
            told.wishes.clear()
            page.load("$here/places")
            until("the location is refused: ${told.now}") { told.now.title == "code 1 1" }
            assertEquals(listOf("$here wants Location"), told.wishes)
            end(page)
        }
    }

    /** And with it the grant of Android, which is the test app's own. */
    @Test fun aYesReachesThePage() {
        val phone = InstrumentationRegistry.getInstrumentation()
        phone.uiAutomation.grantRuntimePermission(phone.targetContext.packageName, Manifest.permission.RECORD_AUDIO)
        onStage {
            TestSite { asks("{audio: true}") }.use { site -> end(there(Told().apply { allows = true }, "http://localhost:${site.port}/", "came")) }
        }
    }

    /** The engine keeps no answer of its own: neither a no nor a yes would let it ask Plain the next time. */
    @Test fun aSecondRequestForTheLocationAsksAgain() = onStage {
        TestSite { places }.use { site ->
            val told = Told()
            val page = there(told, "http://localhost:${site.port}/", "code 1 1")
            told.allows = true
            page.load("http://localhost:${site.port}/again")
            until("it asks again: ${told.wishes}") { told.wishes.size == 2 }
            still()
            told.allows = false
            page.load("http://localhost:${site.port}/more")
            until("and after a yes: ${told.wishes}") { told.wishes.size == 3 && told.now.title == "code 1 1" }
            end(page)
        }
    }

    /** The engine brings the question of a page that asks at once before its word that the page is there. */
    @Test fun aQuestionWaitsForTheWordOfItsPage() = onStage(limit = 120.seconds) {
        asking().use { site ->
            val here = "http://localhost:${site.port}"
            for ((path, wish) in listOf("places" to "Location", "audio" to "Microphone")) for (way in listOf("the first page", "the same site", "another site", "a reload")) {
                val (told, page) = Told().let { it to page(it) }
                val words = LateWords(page, only = "ended")
                when (way) {
                    "the same site" -> page.load("$here/a")
                    "another site" -> page.load("http://127.0.0.1:${site.port}/a")
                    "a reload" -> page.load("$here/$path")
                }
                if (way != "the first page") until("$way, $path: one is there") { told.now.run { !isLoading && title in setOf("a", "code 1 1", "NotAllowedError") } }
                told.wishes.clear()
                words.holds = true
                if (way == "a reload") page.reload() else page.load("$here/$path")
                until("$way, $path: it waits") { page.wishes.waits == 1 }
                assertEquals("$way, $path: nobody is asked yet", emptyList<String>(), told.wishes)
                told.allows = null
                words.speaks()
                assertEquals("$way, $path: asked once", listOf("$here wants $wish"), told.wishes)
                told.wished.single()(false)
                until("$way, $path: it has its answer") { told.now.run { !isLoading && title in setOf("code 1 1", "NotAllowedError") } }
                assertEquals("$way, $path: and is not taken back", listOf("$here wants $wish"), told.wishes)
                assertEquals(0, page.wishes.waits)
                end(page)
            }
        }
    }

    @Test fun aQuestionThatWaitsEndsWithItsPage() = onStage(limit = 120.seconds) {
        asking().use { site ->
            for (path in listOf("places", "audio")) for (way in listOf("another page", "the view", "the process")) {
                val (told, page) = Told().apply { allows = true }.let { it to page(it) }
                val words = LateWords(page, only = "ended").apply { holds = true }
                page.load("http://localhost:${site.port}/$path")
                until("$way, $path: it waits") { page.wishes.waits == 1 }
                when (way) {
                    "the view" -> end(page)
                    "the process" -> {
                        (page.view as WebView).webViewRenderProcess!!.terminate()
                        until("the process is gone") { told.deaths == 1 }
                    }
                    else -> {
                        val next = "http://127.0.0.1:${site.port}/a"
                        page.load(next)
                        until("the next page is there") { (page.view as WebView).copyBackForwardList().currentItem?.url == next }
                        words.speaks()
                    }
                }
                assertEquals("$way, $path", 0, page.wishes.waits)
                assertEquals("$way, $path: nobody is asked", emptyList<String>(), told.wishes)
                if (way != "the view") end(page)
            }
        }
    }

    /** A reload that the server leaves without an answer: the page that stands there may ask meanwhile, and nobody can say of which of the two it is. */
    @Test fun aQuestionDoesNotOutliveItsLoad() = onStage(limit = 120.seconds) {
        for (way in listOf("stopped", "replaced", "reloaded", "failed", "answered")) {
            val gate = Semaphore(0)
            val reloads = AtomicInteger(-1)
            TestSite {
                if (it == "/calm" && reloads.incrementAndGet() > 0) {
                    gate.acquire()
                    if (way == "failed") throw IOException()
                }
                places.replace("asks", it.drop(1)).replace("; ask()</script>", "</script>")
            }.use { site ->
                site.isStored = false
                val here = "http://localhost:${site.port}"
                val told = Told().apply { allows = null }
                val page = there(told, "$here/calm", "calm")
                page.reload()
                until("$way: the reload is under way") { reloads.get() > 0 }
                val _ = page.scripts.evaluate(checkNotNull(page.scripts.mainFrame), ScriptWorld.PAGE, "ask(); 0", 5.seconds)
                until("$way: it waits") { page.wishes.waits == 1 }
                assertEquals(way, emptyList<String>(), told.wishes)
                when (way) {
                    "stopped" -> page.stop()
                    "replaced" -> page.load("$here/next")
                    "reloaded" -> page.reload()
                    else -> gate.release()
                }
                until("$way: it waits no more") { page.wishes.waits == 0 }
                if (way == "stopped" || way == "reloaded") {
                    until("$way: its page is asked about") { told.wishes == listOf("$here wants Location") }
                    if (way == "reloaded") assertTrue("the later load has no end yet", told.now.isLoading)
                    told.wished.single()(false)
                    if (way == "stopped") until("and has its answer") { told.now.title == "code 1 1" }
                } else {
                    until("$way: the load is over") { !told.now.isLoading }
                    still()
                    // The site is asked for once, by the page that is there. Nobody is asked for one that failed.
                    assertEquals(way, if (way == "failed") emptyList() else listOf("$here wants Location"), told.wishes)
                    told.wished.toList().forEach { it(false) }
                }
                if (way != "failed" && way != "answered") gate.release(2)
                end(page)
            }
        }
    }

    /** The person says yes when the page that asked has broken off. */
    @Test fun aYesForAPageThatBrokeOffIsANo() {
        val phone = InstrumentationRegistry.getInstrumentation()
        phone.uiAutomation.grantRuntimePermission(phone.targetContext.packageName, Manifest.permission.RECORD_AUDIO)
        onStage {
            asking().use { site ->
                for ((path, no) in listOf("audio" to "NotAllowedError", "places" to "code 1 1")) {
                    site.breaksOff = "/$path"
                    val told = Told().apply { allows = null }
                    val page = page(told)
                    page.load("http://localhost:${site.port}/$path")
                    until("$path: it asks") { told.wished.isNotEmpty() }
                    site.letBodyGo()
                    until("$path: it breaks off: ${told.now}") { told.now.failure != null }
                    told.wished.toList().forEach { it(true) }
                    until("$path: the page hears no: ${(page.view as WebView).title}") { (page.view as WebView).title == no }
                    end(page)
                }
            }
        }
    }

    private fun asking() = TestSite { if (it == "/places") places else if (it == "/audio") asks("{audio: true}") else "<title>a</title>" }

    /** Plain has no approval for them, and this engine then has none of it: a site offers its password by itself, and nobody has to be told. */
    @Test fun aPageSeesNoPasskeys() = onStage {
        TestSite { "<script>navigator.credentials.get({publicKey: {challenge: new Uint8Array(16)}}).then(() => 'got', (it) => it.name).then((it) => { document.title = [typeof PublicKeyCredential, it].join(' ') })</script>" }.use { site ->
            end(there(Told(), "http://localhost:${site.port}/", "undefined NotSupportedError"))
        }
    }

    /** As on the iPhone: the person knows the page, not what it has built in. */
    @Test fun aFrameOfAnotherSiteAsksInTheNameOfThePage() = TestSite { asks("{audio: true}") }.use { other ->
        TestSite { "<title>page</title><iframe allow='microphone' src='http://127.0.0.1:${other.port}/'></iframe>" }.use { site ->
            onStage {
                val told = Told()
                val page = there(told, "http://localhost:${site.port}/", "page")
                until("the frame asks") { told.wishes.isNotEmpty() }
                assertEquals(listOf("http://localhost:${site.port} wants Microphone"), told.wishes)
                end(page)
            }
        }
    }

    /** The next page wants the same. The first one has its no when it goes, and the yes that comes later is for neither. */
    @Test fun anAnswerAfterThePageHasGoneIsNobodys() = onStage {
        TestSite { asks("{audio: true}").replace("asks", it.drop(1).ifEmpty { "asks" }) }.use { site ->
            val told = Told().apply { allows = null }
            val page = there(told, "http://localhost:${site.port}/", "asks")
            until("it asks") { told.wished.isNotEmpty() }
            val late = told.wished.single()
            val before = told.pagesGone
            page.load("http://localhost:${site.port}/next")
            until("the next page asks: ${told.wishes}") { told.now.title == "next" && told.wishes.size == 3 }
            val here = "http://localhost:${site.port}"
            assertEquals(listOf("$here wants Microphone", "taken back", "$here wants Microphone"), told.wishes)
            assertEquals("and Plain hears that the page has gone", before + 1, told.pagesGone)
            late(true)
            still()
            assertEquals("next", told.now.title)
            told.wished.single()(false)
            until("it has its own answer: ${told.now}") { told.now.title == "NotAllowedError" }
            end(page)
        }
    }

    // --- What the engine is told, word for word ---

    private class Request(private val from: String, private vararg val wanted: String) : PermissionRequest() {
        val said = mutableListOf<String>()
        var hears = {}
        override fun getOrigin(): Uri = Uri.parse(from)
        override fun getResources() = arrayOf(*wanted)
        override fun grant(resources: Array<String>) { said += "grant ${resources.joinToString { it.substringAfterLast('.') }}"; hears() }
        override fun deny() { said += "deny" }
    }

    private fun EngineViewEvents.wishes(page: String? = "https://a.com/page") = PageWishes(this, { page }, { emptySet() })

    @Test fun theEngineNeverKeepsAnAnswer() {
        for (isAllowed in listOf(true, false)) {
            val said = mutableListOf<String>()
            Told().apply { allows = isAllowed }.wishes().asksForLocation("https://a.com/", GeolocationPermissions.Callback { origin, allow, retain -> said += "$origin $allow, kept: $retain" })
            assertEquals(listOf("https://a.com/ $isAllowed, kept: false"), said)
        }
        val said = mutableListOf<String>()
        Told().wishes(null).asksForLocation("https://a.com/", GeolocationPermissions.Callback { _, allow, retain -> said += "$allow, kept: $retain" })
        assertEquals("without a page", listOf("false, kept: false"), said)
    }

    @Test fun onlyTheCameraAndTheMicrophoneAreGranted() {
        val camera = PermissionRequest.RESOURCE_VIDEO_CAPTURE
        val told = Told().apply { allows = true }
        for ((wanted, heard) in listOf(
            arrayOf(camera) to "grant VIDEO_CAPTURE",
            arrayOf(camera, PermissionRequest.RESOURCE_AUDIO_CAPTURE) to "grant VIDEO_CAPTURE, AUDIO_CAPTURE",
            arrayOf(PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID) to "deny",
            arrayOf(camera, PermissionRequest.RESOURCE_MIDI_SYSEX) to "deny",
            emptyArray<String>() to "deny",
        )) assertEquals(listOf(heard), Request("https://a.com/", *wanted).also(told.wishes()::asks).said)
        assertEquals("nobody is asked about the rest", 2, told.wishes.size)
    }

    @Test fun aPageInClearAsksNobody() {
        val told = Told().apply { allows = true }
        for ((page, from) in listOf("http://a.com/" to "http://a.com/", "https://a.com/" to "http://b.com/", "http://a.com/" to "https://b.com/", null to "https://a.com/")) {
            assertEquals("$from in $page", listOf("deny"), Request(from, PermissionRequest.RESOURCE_VIDEO_CAPTURE).also(told.wishes(page)::asks).said)
        }
        assertTrue(told.wishes.isEmpty())
    }

    @Test fun whatTheEngineTakesBackIsAnsweredOnce() {
        val told = Told().apply { allows = null }
        val wishes = told.wishes()
        val request = Request("https://a.com/", PermissionRequest.RESOURCE_VIDEO_CAPTURE)
        wishes.asks(request)
        val late = told.wished.single()
        wishes.takesBack(Request("https://a.com/"))
        assertEquals("another one's", emptyList<String>(), request.said)
        repeat(2) { wishes.takesBack(request) }
        late(true)
        assertEquals(listOf("deny"), request.said)
        val said = mutableListOf<Boolean>()
        wishes.asksForLocation("https://a.com/", GeolocationPermissions.Callback { _, allow, _ -> said += allow })
        repeat(2) { wishes.takesBackLocation() }
        assertEquals(listOf(false), said)
        said.clear()
        repeat(2) { wishes.asksForLocation("https://a.com/", GeolocationPermissions.Callback { _, allow, _ -> said += allow }) }
        wishes.takesBackLocation()
        assertEquals("both that were open", listOf(false, false), said)
        assertEquals(1, told.wishes.count { it.endsWith("Camera") })
    }

    @Test fun whoWaitsHasOneAnswer() {
        val camera = PermissionRequest.RESOURCE_VIDEO_CAPTURE
        // What happens to one that waits, and what it and a location hear of it.
        val ends = listOf<Pair<String, PageWishes.(PermissionRequest) -> Unit>>(
            "taken back" to { takesBack(it); takesBackLocation() }, "the view or its process is gone" to { over() },
            "its page is there" to { settled() }, "a page of another site is there" to { settled() }, "no page is there" to { settled() },
        )
        for ((end, comes) in ends) {
            val told = Told().apply { allows = true }
            var there: String? = null
            var arriving = setOf("one", "two")
            val wishes = PageWishes(told, { there }, { arriving })
            val (request, places) = Request("https://a.com/", camera) to mutableListOf<Boolean>()
            wishes.asks(request)
            wishes.asksForLocation("https://a.com/", GeolocationPermissions.Callback { _, allow, _ -> places += allow })
            arriving = setOf("two", "three")
            wishes.settled()
            assertEquals("$end: one of its loads is under way still", 2, wishes.waits)
            assertEquals(emptyList<String>(), request.said + told.wishes)
            // One that began after the question brings no answer to it.
            arriving = setOf("three")
            there = when (end) { "its page is there" -> "https://a.com/page"; "a page of another site is there" -> "https://b.com/"; else -> null }
            repeat(2) { wishes.comes(request) }
            assertEquals("$end: at once", 0, wishes.waits)
            wishes.settled()
            wishes.over()
            val isAsked = end == "its page is there"
            assertEquals(end, if (isAsked) "grant VIDEO_CAPTURE" else "deny", request.said.single())
            assertEquals(end, listOf(isAsked), places)
            assertEquals(end, if (isAsked) listOf("https://a.com wants Camera", "https://a.com wants Location") else emptyList(), told.wishes)
            assertEquals(end, 0, wishes.waits)
        }
    }
    /** The answer to the first may end the second in the same moment. */
    @Test fun whatTheFirstAnswerBringsCountsForTheNext() {
        val camera = PermissionRequest.RESOURCE_VIDEO_CAPTURE
        for (way in listOf("taken back", "the view is gone", "another page", "nothing")) {
            val told = Told().apply { allows = true }
            var there = "https://a.com/page"
            var arriving = setOf("one")
            val wishes = PageWishes(told, { there }, { arriving })
            val (first, second) = Request("https://a.com/", camera) to Request("https://a.com/", camera)
            first.hears = {
                when (way) {
                    "taken back" -> wishes.takesBack(second)
                    "the view is gone" -> wishes.over()
                    "another page" -> there = "https://b.com/"
                }
            }
            wishes.asks(first)
            wishes.asks(second)
            arriving = emptySet()
            wishes.settled()
            assertEquals(way, listOf("grant VIDEO_CAPTURE"), first.said)
            assertEquals(way, listOf(if (way == "nothing") "grant VIDEO_CAPTURE" else "deny"), second.said)
            assertEquals(way, if (way == "nothing") 2 else 1, told.wishes.size)
            assertEquals(way, 0, wishes.waits)
        }
    }
    @Test fun aYesIsForThePageThatAsked() {
        for ((then, isGranted) in listOf("https://a.com/other" to true, "https://b.com/page" to false, null to false)) {
            val told = Told().apply { allows = null }
            var there: String? = "https://a.com/page"
            val wishes = PageWishes(told, { there }, { emptySet() })
            val (request, places) = Request("https://a.com/", PermissionRequest.RESOURCE_VIDEO_CAPTURE) to mutableListOf<Boolean>()
            wishes.asks(request)
            wishes.asksForLocation("https://a.com/", GeolocationPermissions.Callback { _, allow, _ -> places += allow })
            there = then
            told.wished.toList().forEach { it(true) }
            assertEquals("$then", listOf(if (isGranted) "grant VIDEO_CAPTURE" else "deny"), request.said)
            assertEquals("$then", listOf(isGranted), places)
        }
    }

    @Test fun whoAsksAfterTheEndHearsNo() {
        val told = Told().apply { allows = true }
        val wishes = PageWishes(told, { "https://a.com/page" }, { setOf("one") })
        val said = mutableListOf<String>()
        fun asks(name: String, hears: () -> Unit = {}) = wishes.asksForLocation("https://a.com/", GeolocationPermissions.Callback { _, allow, _ -> said += "$name $allow"; hears() })
        asks("first") { asks("in answer") }
        wishes.over()
        asks("later")
        assertEquals(listOf("first false", "in answer false", "later false"), said)
        assertEquals(0, wishes.waits)
        assertEquals(emptyList<String>(), told.wishes)
    }
}
