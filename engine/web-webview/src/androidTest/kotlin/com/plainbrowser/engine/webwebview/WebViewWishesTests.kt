package com.plainbrowser.engine.webwebview

import android.Manifest
import android.net.Uri
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.engine.web.EngineViewEvents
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
        override fun getOrigin(): Uri = Uri.parse(from)
        override fun getResources() = arrayOf(*wanted)
        override fun grant(resources: Array<String>) { said += "grant ${resources.joinToString { it.substringAfterLast('.') }}" }
        override fun deny() { said += "deny" }
    }

    private fun EngineViewEvents.wishes(page: String? = "https://a.com/page") = PageWishes(this) { page }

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
}
