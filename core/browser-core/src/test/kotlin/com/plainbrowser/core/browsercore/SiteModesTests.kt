package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SiteModesTests {
    private var stored = emptyMap<String, ContentMode>()
    private val sites = SiteModes({ stored }) { site, mode -> stored = if (mode == null) stored - site else stored + (site to mode) }

    private fun wants(host: String, isPrivate: Boolean = false) = sites.wantsDesktop("https://$host/a", isPrivate)

    @Test fun aChoiceIsForItsSiteAlone() {
        sites.choose(isDesktop = true, "www.Example.com", isPrivate = false)
        assertEquals(mapOf("example.com" to ContentMode.Desktop), stored)
        for (host in listOf("example.com", "www.example.com", "EXAMPLE.com:8443", "example.com.")) assertEquals(true, wants(host), host)
        for (host in listOf("m.example.com", "example.org")) assertEquals(false, wants(host), host)
    }

    @Test fun thePhonesPageForgetsTheSite() {
        sites.choose(isDesktop = true, "example.com", isPrivate = false)
        sites.choose(isDesktop = false, "www.example.com", isPrivate = false)
        assertTrue(stored.isEmpty())
    }

    @Test fun aPrivateChoiceIsWrittenNowhereAndGoesWithItsSession() {
        sites.choose(isDesktop = true, "stored.example", isPrivate = false)
        sites.choose(isDesktop = true, "example.com", isPrivate = true)
        sites.choose(isDesktop = false, "stored.example", isPrivate = true)
        assertEquals(setOf("stored.example"), stored.keys)
        assertEquals(listOf(true, false), listOf(wants("example.com", isPrivate = true), wants("example.com")))
        assertEquals(listOf(false, true), listOf(wants("stored.example", isPrivate = true), wants("stored.example")), "it goes over the stored one")
        sites.forgetPrivate()
        assertEquals(listOf(false, true), listOf(wants("example.com", isPrivate = true), wants("stored.example", isPrivate = true)))
    }

    @Test fun aPrivateTabSeesALaterChoiceOfTheOthers() {
        sites.choose(isDesktop = true, "example.com", isPrivate = true)
        sites.choose(isDesktop = true, "other.example", isPrivate = false)
        assertEquals(true, wants("other.example", isPrivate = true))
    }

    @Test fun whatHasNoSiteHasNoChoice() {
        for (isPrivate in listOf(false, true)) sites.choose(isDesktop = true, null, isPrivate)
        assertTrue(stored.isEmpty() && sites.private.value.isEmpty())
        for (address in listOf("about:blank", "data:text/html,a", "")) assertNull(sites.wantsDesktop(address, isPrivate = false), address)
    }
}
