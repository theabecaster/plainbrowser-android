package com.plainbrowser.engine.web

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LocalAddressTests {
    @Test fun thePhonesOwnFilesAreRefused() {
        for (address in listOf(
            "file:///data/data/a/files/x", "FILE:///sdcard/x", "  file:///x", "\u0000file:///x", "fi\nle:///x", "content://com.a/b", "Content://a", "view-source:file:///x", "view-source: content://a",
            "filesystem:https://a.com/temporary/x", "javascript:alert(1)",
        )) assertTrue(LocalAddress.isRefused(address), address)
    }

    @Test fun aViewOfAViewOfTheSourceHasNoEnd() {
        val many = "view-source:".repeat(20_000)
        assertTrue(LocalAddress.isRefused(many + "file:///x"))
        assertFalse(LocalAddress.isRefused(many + "https://a.com/"))
    }

    /** Such an address is the page itself. */
    @Test fun aPageInAnAddressIsNotWrittenDown() {
        for (address in listOf("data:text/html,heron", "DATA:text/html,heron")) assertEquals("data:", LocalAddress.stored(address))
        for (address in listOf("https://a.com/data:x", "blob:https://a.com/1", "about:blank")) assertEquals(address, LocalAddress.stored(address))
    }

    @Test fun pagesAreNot() {
        for (address in listOf("https://a.com/file:///x", "http://file/", "about:blank", "https://a.com/?content:", "content.com", "")) assertFalse(LocalAddress.isRefused(address), address)
    }
}
