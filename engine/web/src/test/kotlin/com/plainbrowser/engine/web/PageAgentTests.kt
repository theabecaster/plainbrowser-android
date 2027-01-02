package com.plainbrowser.engine.web

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class PageAgentTests {
    private val chrome = "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/149.0.0.0 Mobile Safari/537.36"

    @Test fun itIsChromesTextWithTheEnginesVersion() {
        val long = "Mozilla/5.0 (Linux; Android 16; Some Phone Build/AB1.2; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/149.0.7827.5 Mobile Safari/537.36"
        val short = "Mozilla/5.0 (Linux; Android 10; K; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/149.0.0.0 Safari/537.36"
        assertEquals(chrome, PageAgent.of(long))
        assertEquals(chrome, PageAgent.of(short))
        assertEquals(chrome, PageAgent.of(chrome), "its own text is the same again")
    }

    @Test fun aDesktopPageIsAskedForWithChromesOwnTextForThat() {
        val desktop = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/149.0.0.0 Safari/537.36"
        assertEquals(desktop, PageAgent.of(chrome, isDesktop = true))
        assertEquals(chrome, PageAgent.of(desktop), "and back")
    }

    @Test fun withoutAVersionNothingIsMadeUp() = assertNull(PageAgent.of("Mozilla/5.0 (Linux; wv) Version/4.0 HeadlessChrome/12"))

    @Test fun theAppsBrandGoesAndTheOthersKeepTheirOrder() =
        assertEquals(listOf("Not)A;Brand", "Chromium"), PageAgent.brands(listOf("Not)A;Brand", "Android WebView", "Chromium")) { it })

    /** As the engine sends it (`WebViewDownloadsTests` compares the first with a request): each language alone after the last of its places. */
    @Test fun theLanguagesAreTheEnginesOwn() {
        assertEquals("en-US,en;q=0.9", PageAgent.languages(listOf("en-US")))
        assertEquals("es-ES,es;q=0.9,en-US;q=0.8,en;q=0.7", PageAgent.languages(listOf("es-ES")))
        assertEquals("de-DE,de-AT;q=0.9,de;q=0.8,en-US;q=0.7,en;q=0.6", PageAgent.languages(listOf("de-DE", "de-AT")))
        assertEquals("en-GB,en-US;q=0.9,en;q=0.8", PageAgent.languages(listOf("en-GB")))
        assertEquals("q=0.1", PageAgent.languages(listOf("de", "fr", "it", "pt", "nl", "sv", "da", "fi", "pl", "cs", "hu")).takeLast(5))
    }
}
