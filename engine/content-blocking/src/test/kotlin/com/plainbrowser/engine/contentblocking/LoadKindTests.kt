package com.plainbrowser.engine.contentblocking

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class LoadKindTests {
    private fun kind(address: String = "https://a.example/x", vararg headers: Pair<String, String>) = LoadKind.ofWebView(false, address, mapOf(*headers))

    @Test fun `the document of the tab is a page, whatever its headers say`() {
        assertEquals(LoadKind.PAGE, LoadKind.ofWebView(true, "https://a.example/x.js", mapOf("Sec-Fetch-Dest" to "iframe")))
    }

    @Test fun `the engine's own word goes first`() {
        val told = mapOf(
            "iframe" to LoadKind.FRAME, "document" to LoadKind.FRAME, "script" to LoadKind.SCRIPT, "worker" to LoadKind.SCRIPT, "serviceworker" to LoadKind.SCRIPT,
            "style" to LoadKind.STYLE, "image" to LoadKind.IMAGE, "font" to LoadKind.FONT, "video" to LoadKind.MEDIA, "object" to LoadKind.OBJECT,
            "empty" to LoadKind.FETCH, "manifest" to LoadKind.OTHER, "Image" to LoadKind.IMAGE,
        )
        for ((word, wanted) in told) assertEquals(wanted, kind("https://a.example/x.css", "Accept" to "text/html", "sec-fetch-dest" to word), word)
    }

    @Test fun `without it Accept speaks, then the address's ending`() {
        assertEquals(LoadKind.FRAME, kind(headers = arrayOf("Accept" to "text/html,application/xhtml+xml")))
        assertEquals(LoadKind.STYLE, kind(headers = arrayOf("accept" to "text/css,*/*;q=0.1")))
        assertEquals(LoadKind.IMAGE, kind(headers = arrayOf("Accept" to "image/avif,image/webp,*/*;q=0.8")))
        val any = "Accept" to "*/*"
        val endings = mapOf(
            "https://a.example/a/b.JS?x=1.png#.css" to LoadKind.SCRIPT, "https://a.example/f.woff2" to LoadKind.FONT, "https://a.example/v.mp4" to LoadKind.MEDIA,
            "https://a.example/p.gif" to LoadKind.IMAGE, "https://a.example/s.css" to LoadKind.STYLE,
            "https://a.example/api" to LoadKind.UNKNOWN, "https://a.js" to LoadKind.UNKNOWN, "https://a.example/dir.js/x" to LoadKind.UNKNOWN, "" to LoadKind.UNKNOWN,
        )
        for ((address, wanted) in endings) assertEquals(wanted, kind(address, any), address)
    }

    /** `<a ping>` names itself. `sendBeacon` does not: it looks like a fetch, which the plan names as a gap (docs/plan/02, 2.4). */
    @Test fun `a ping is known by its own headers`() {
        assertEquals(LoadKind.PING, kind(headers = arrayOf("ping-to" to "https://b.example/", "Accept" to "*/*")))
        assertEquals(LoadKind.PING, kind(headers = arrayOf("Ping-To" to "https://b.example/", "Sec-Fetch-Dest" to "empty")))
        assertEquals(LoadKind.FETCH, kind(headers = arrayOf("Sec-Fetch-Dest" to "empty", "Sec-Fetch-Mode" to "no-cors", "Content-Type" to "text/plain;charset=UTF-8")))
    }

    /** `Kind::from_number` in rust/blocker/src/engines.rs, whose test counts to thirteen too. */
    @Test fun `the numbers are the library's`() {
        assertEquals(listOf("PAGE", "FRAME", "SCRIPT", "STYLE", "IMAGE", "FONT", "MEDIA", "FETCH", "PING", "WEB_SOCKET", "OBJECT", "OTHER", "UNKNOWN"), LoadKind.entries.map { it.name })
        assertEquals(listOf("LOAD", "NETWORK", "PAGES", "COOKIES"), BlockDecision.entries.map { it.name })
    }

    @Test fun `a worker's source is its origin, else its referrer, else nothing`() {
        assertEquals("https://a.example", workerSource(mapOf("origin" to "https://a.example", "Referer" to "https://b.example/sw.js")))
        assertEquals("https://b.example/sw.js", workerSource(mapOf("Origin" to "null", "Referer" to "https://b.example/sw.js")))
        assertEquals("", workerSource(mapOf("Origin" to "null", "Referer" to "android-app://x")))
        assertEquals("", workerSource(emptyMap()))
    }
}
