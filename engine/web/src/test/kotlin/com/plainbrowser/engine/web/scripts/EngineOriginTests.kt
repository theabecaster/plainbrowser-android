package com.plainbrowser.engine.web.scripts

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EngineOriginTests {
    @Test fun everyFormOfAnAddressFitsItsOrigin() {
        for (address in listOf(
            "https://example.com", "https://example.com/page?a#b", "https://example.com:443/", "https://user:pass@example.com/", "https://user@example.com:443/a@b",
            "HTTPS://Example.COM/", "https://us%40er:pa%2Fss@example.com/", "https://example.com?a@b",
        )) assertTrue(isOriginOf(address, "https://example.com"), address)
        assertTrue(isOriginOf("http://example.com:80/", "http://example.com"))
        assertTrue(isOriginOf("http://example.com:8080/", "http://example.com:8080"))
        assertTrue(isOriginOf("http://[::1]:80/", "http://[::1]"))
    }

    @Test fun anotherOriginDoesNot() {
        for ((address, origin) in listOf(
            "https://example.com/" to "http://example.com", "https://example.com:80/" to "https://example.com", "http://example.com:443/" to "http://example.com",
            "https://example.com:8443/" to "https://example.com", "https://example.com@other.example/" to "https://example.com",
            "https://other.example/https://example.com" to "https://example.com", "https://example.com/" to "https://example.com:443", "https://example.com/" to "",
        )) assertFalse(isOriginOf(address, origin), "$address $origin")
    }

    @Test fun framesWithoutAnOriginOrAnAddress() {
        assertTrue(isOriginOf("https://example.com/", "null"), "sandboxed")
        for (address in listOf("about:blank", "about:srcdoc", "blob:https://example.com/1", "data:text/html,a")) assertTrue(isOriginOf(address, "https://example.com"), address)
        for (nothing in listOf(null, "")) assertFalse(isOriginOf(nothing, "https://example.com"), "the engine said nothing")
    }
}
