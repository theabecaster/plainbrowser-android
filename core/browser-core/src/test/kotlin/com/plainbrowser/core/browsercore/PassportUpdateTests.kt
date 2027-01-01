package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Update Plain leads to Plain's own store page for every install. On the iPhone that is the App Store's, here Google Play's. */
class PassportUpdateTests {
    @Test fun everyInstallOpensPlainsStorePage() {
        val urls = FixedChoices.passportUpdateURLs
        assertEquals("market://details?id=com.plainbrowser.android", urls.first)
        assertEquals("https://play.google.com/store/apps/details?id=com.plainbrowser.android", urls.fallback)
    }
}
