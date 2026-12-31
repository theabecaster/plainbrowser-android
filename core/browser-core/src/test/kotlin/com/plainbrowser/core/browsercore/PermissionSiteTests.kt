package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class PermissionSiteTests {
    private fun own(address: String) = PermissionSite.of(address, address)

    @Test fun theWholeOrigin() {
        assertEquals("https://a.example", own("https://a.example/x?y=1#z"))
        assertEquals("https://a.example", own("https://A.example:443/"))
        assertEquals("https://a.example:8443", own("https://a.example:8443/"))
        assertEquals("https://www.a.example", own("https://www.a.example"), "another origin than without www.")
    }

    /** As WebKit tells the iPhone: the main frame's origin. */
    @Test fun aFrameAsksInThePagesName() {
        assertEquals("https://shop.example", PermissionSite.of("https://shop.example/pay", "https://camera.example/"))
        assertNull(PermissionSite.of("https://shop.example/", "http://camera.example/"))
        assertNull(PermissionSite.of("http://shop.example/", "https://camera.example/"))
        assertNull(PermissionSite.of(null, "https://camera.example/"), "nobody knows the page")
    }

    @Test fun thisPhoneNeedsNoCertificate() {
        for ((address, site) in mapOf("http://localhost:3000/" to "http://localhost:3000", "http://app.localhost/" to "http://app.localhost", "http://127.0.0.1:80/" to "http://127.0.0.1", "http://[::1]:8080/" to "http://[::1]:8080"))
            assertEquals(site, own(address))
    }

    @Test fun nobodyElseAsks() {
        for (bad in listOf("http://a.example/", "http://192.168.1.1/", "http://localhost.evil.example/", "http://127.evil.example/", "file:///a", "content://a/b", "about:blank", "data:text/html,a", "blob:https://a.example/1", "null", "", "https://", "https://a.example@b.example/"))
            assertNull(own(bad), bad)
    }
}
