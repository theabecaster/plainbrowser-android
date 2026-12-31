package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The cases of `NavigationRulesTests.swift`, and what is Android's own part: the address that is asked for in its place. */
class HttpsFirstTests {
    @Test fun whatIsAtHomeStaysAsItIs() {
        for (address in listOf(
            "http://127.0.0.1:8080/a", "http://192.168.0.10/", "http://[::1]:3000/", "http://[::1]/", "http://localhost/", "http://printer.local/", "http://nas/", "http://example.com:8080/",
            "http://a.LAN/", "http://a.home.arpa/", "http://a.internal/", "http://a.localhost/",
        )) assertNull(HttpsFirst.of(address), address)
    }

    @Test fun whatIsNoHttpIsLeftAlone() {
        for (address in listOf("https://127.0.0.1:8443/", "https://localhost/", "https://example.com/", "about:blank", "data:text/html,http://a.com", "", "http://")) assertNull(HttpsFirst.of(address), address)
    }

    @Test fun theRestIsAskedForOverHttps() {
        for ((address, secure) in listOf(
            "http://example.com/" to "https://example.com/", "http://example.com:80/a?b=http://c#d" to "https://example.com/a?b=http://c#d", "HTTP://1.example.com" to "https://1.example.com",
            "http://user@example.com:80" to "https://user@example.com", "http://1.2.3.4.example/" to "https://1.2.3.4.example/",
        )) assertEquals(secure, HttpsFirst.of(address))
    }

    /** A name without a scheme is asked for over https, so there is no try and no way back, as on the iPhone. */
    @Test fun aTypedNameIsAskedForOverHttpsAlone() {
        for ((typed, address) in listOf("example.com" to "https://example.com", "https://example.com/a" to "https://example.com/a", "http://example.com/a" to "http://example.com/a"))
            assertEquals(AddressBarInput.Url(address), AddressBarInput.of(typed))
        assertNull(HttpsFirst.of("https://example.com"))
        assertEquals("https://example.com/a", HttpsFirst.of("http://example.com/a"))
    }

    @Test fun aSiteThatIsThereWithoutItIsNotTriedAgain() {
        assertTrue(HttpsFirst.isKnownWithout("http://example.com/a", "http://EXAMPLE.com/b"))
        assertFalse(HttpsFirst.isKnownWithout("http://example.com/a", "http://www.example.com/b"))
        assertFalse(HttpsFirst.isKnownWithout("https://example.com/a", "http://example.com/b"))
        assertFalse(HttpsFirst.isKnownWithout(null, "http://example.com/b"))
    }
}
