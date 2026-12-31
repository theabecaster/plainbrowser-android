package com.plainbrowser.engine.web

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PageSecurityTests {
    @Test fun aPageWithACertificateIsSecure() {
        assertEquals(PageSecurity.Secure, PageSecurity.of("https://a.example/", hasCertificate = true))
        assertEquals(PageSecurity.Secure, PageSecurity.of("HTTPS://a.example/", hasCertificate = true))
    }

    /** The engine's own error page stands under the address that was asked for. */
    @Test fun oneWithoutHasNoVerdict() = assertEquals(PageSecurity.None, PageSecurity.of("https://a.example/", hasCertificate = false))

    @Test fun plainHttpIsNotSecure() {
        assertEquals(PageSecurity.NotSecure, PageSecurity.of("http://a.example/", hasCertificate = false))
        assertEquals(PageSecurity.NotSecure, PageSecurity.of("http://localhost:8080/", hasCertificate = false))
    }

    @Test fun whatCameOverNoConnectionHasNoVerdict() =
        listOf(null, "about:blank", "data:text/html,a", "blob:https://a.example/1").forEach { assertEquals(PageSecurity.None, PageSecurity.of(it, hasCertificate = true)) }
}
