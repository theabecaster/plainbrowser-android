package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** What submitted text means: a page or a search (BrowserCoreTests/AddressBarInputTests.swift). */
class AddressBarInputTests {
    @Test fun urls() {
        for ((text, expected) in listOf(
            "example.com" to "https://example.com",
            "swift.org/documentation" to "https://swift.org/documentation",
            "  Apple.com  " to "https://Apple.com",
            "https://www.apple.com/iphone" to "https://www.apple.com/iphone",
            "http://neverssl.com" to "http://neverssl.com",
            "about:blank" to "about:blank",
            "localhost:8080" to "http://localhost:8080",
            "192.168.1.1" to "http://192.168.1.1",
            "10.0.0.2:3000/admin" to "http://10.0.0.2:3000/admin",
        )) assertEquals(AddressBarInput.Url(expected), AddressBarInput.of(text), text)
    }

    @Test fun searches() {
        for (text in listOf("hello world", "swift", "what is example.com", "3.14", "999.1.1.1", "foo.", "https://", "mailto:me@example.com")) {
            assertEquals(AddressBarInput.Search(text), AddressBarInput.of(text), text)
        }
    }

    @Test fun emptyTextIsNothing() {
        assertEquals(null, AddressBarInput.of(""))
        assertEquals(null, AddressBarInput.of(" \n\t"))
    }

    /** No iPhone twin: what the recorded sample and the ported tests leave out. */
    @Test fun oddAddresses() {
        assertEquals(AddressBarInput.Url("http://LOCALHOST"), AddressBarInput.of("LOCALHOST"))
        assertEquals(AddressBarInput.Search("1.2.3.4.5"), AddressBarInput.of("1.2.3.4.5"))
        for (open in listOf("http://[::1/a]", "http://[::1%en0/a]")) assertEquals(AddressBarInput.Search(open), AddressBarInput.of(open))
        // Persian, with a sign that keeps two letters apart, and the same sign between two Latin letters.
        assertEquals(AddressBarInput.Url("https://xn--mgba3gch31f060k.com/"), AddressBarInput.of("https://\u0646\u0627\u0645\u0647\u200C\u0627\u06CC.com/"))
        assertEquals(AddressBarInput.Search("https://a\u200Cb.com/"), AddressBarInput.of("https://a\u200Cb.com/"))
    }

    @Test fun bytesThatAreNoTextAreNotDecoded() {
        assertEquals("\u00FC", percentDecoded("%C3%BC"))
        assertEquals(null, percentDecoded("%FF"))
        assertEquals(null, percentDecoded("%C3"))
    }
}
