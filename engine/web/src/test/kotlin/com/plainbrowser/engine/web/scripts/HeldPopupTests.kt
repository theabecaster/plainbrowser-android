package com.plainbrowser.engine.web.scripts

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** `PopupTests.swift`, the part about what a report may say. */
class HeldPopupTests {
    @Test fun protectionsAreAPlainSearch() {
        for ((features, kept) in listOf(
            "" to "", "width=200,height=100" to "", "NoOpEnEr" to "noopener", "NOREFERRER" to "noopener,noreferrer", "width=1,=xnoreferrerx=0" to "noopener,noreferrer",
            "noopener=0" to "noopener", "x".repeat(16_384) to "", "x".repeat(16_385) to "noopener,noreferrer", "x".repeat(16_376) + "noopener" to "noopener",
        )) assertEquals(kept, HeldPopup.protections(features), features.take(40))
    }

    @Test fun onlyAWebPageOrABlob() {
        for (address in listOf("https://example.com/a?b#c", "http://localhost:8080/", "HTTPS://EXAMPLE.COM", "blob:https://example.com/1", "https://user:key@example.com/", "http://[::1]:80/"))
            assertEquals(address, HeldPopup.read(address, "")?.url)
        for (address in listOf("", "javascript:alert(1)", "data:text/html,x", "file:///etc/hosts", "intent://x", "about:blank", "https:", "https://", "https:///a", "https://?a", "http://#a", "http:example.com"))
            assertNull(HeldPopup.read(address, ""), address)
    }

    @Test fun anAddressHasAnEnd() {
        val start = "https://example.com/"
        assertNotNull(HeldPopup.read(start + "a".repeat(8192 - start.length), ""))
        assertNull(HeldPopup.read(start + "a".repeat(8193 - start.length), ""))
    }
}
