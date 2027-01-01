package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Against the iPhone's own answers (`site-keys.json`). */
class SiteKeyTests {
    private val vectors = contractFile("site-keys.json")

    @Test fun `the entry of a host and of a page`() {
        compareContract(vectors.list("hosts"), "blocking") { SiteKey.site(it.text("host")) }
        val pages = vectors.list("pages").filter { page -> page.text("url")!!.let { it.startsWith("http") } }
        compareContract(pages, "blocking") { SiteKey.site(PageOrigin.of(it.text("url")!!).host) }
        compareContract(pages, "host") { PageOrigin.of(it.text("url")!!).host }
    }

    @Test fun `an entry covers its subdomains and nothing else`() =
        compareContract(vectors.list("covered"), "covered") { SiteKey.isIn(it.text("host"), it.texts("entries").toSet()) }

    @Test fun `a choice made on one page holds on another`() =
        compareContract(vectors.list("choices"), "content_blocking_off") {
            SiteKey.isIn(PageOrigin.of(it.text("at")!!).host, setOf(SiteKey.site(PageOrigin.of(it.text("on")!!).host)!!))
        }

    /** The stored entries in [regular], and all that the vectors name as sites. */
    private class Sites(var regular: Set<String>) {
        val overlay = SiteOverlay({ regular }) { site, isIn -> regular = if (isIn) regular + site else regular - site }
        fun entries(isPrivate: Boolean) = ALL.filter { overlay.isEntry(it, isPrivate) }
    }

    @Test fun `a site is taken out with every entry that covers it`() {
        for (isPrivate in listOf(false, true)) compareContract(vectors.list("removals"), "left") {
            val sites = Sites(it.texts("entries").toSet())
            sites.overlay.set(it.text("site"), false, isPrivate)
            assertEquals(if (isPrivate) it.texts("entries").sorted() else it.texts("left"), sites.regular.sorted())
            sites.entries(isPrivate)
        }
    }

    @Test fun `a private session goes over the stored sites`() {
        for (session in vectors.list("private_sessions")) {
            val sites = Sites(session.texts("regular").toSet())
            compareContract(session.list("steps"), "sites_in_private") {
                when (it.text("do")) {
                    "off" -> sites.overlay.set(it.text("site"), true, isPrivate = true)
                    "on" -> sites.overlay.set(it.text("site"), false, isPrivate = true)
                    "regular" -> sites.regular = it.texts("sites").toSet()
                    "end" -> sites.overlay.forgetPrivate()
                    else -> error("an unknown step")
                }
                assertEquals(sites.regular.sorted(), sites.entries(isPrivate = false))
                sites.entries(isPrivate = true)
            }
        }
    }

    @Test fun `a private choice tells of itself and a stored one does not`() {
        val sites = Sites(emptySet())
        val before = sites.overlay.private.value
        sites.overlay.set("a.example", isIn = true, isPrivate = false)
        assertEquals(before, sites.overlay.private.value)
        sites.overlay.set("a.example", isIn = false, isPrivate = true)
        assertEquals(mapOf("a.example" to false, "example" to false), sites.overlay.private.value)
        sites.overlay.forgetPrivate()
        assertEquals(before, sites.overlay.private.value)
    }

    @Test fun `a choice is for the entry of the host and holds on its subdomains`() {
        val sites = Sites(emptySet())
        sites.overlay.set("WWW.Example.com.", true, isPrivate = false)
        sites.overlay.set(null, true, isPrivate = false)
        assertEquals(setOf("example.com"), sites.regular)
        for (isPrivate in listOf(false, true)) {
            assertTrue(sites.overlay.contains("m.example.com", isPrivate))
            assertTrue(!sites.overlay.contains("example.org", isPrivate))
            assertTrue(!sites.overlay.contains(null, isPrivate))
        }
        sites.overlay.set("m.example.com", false, isPrivate = true)
        assertTrue(!sites.overlay.contains("example.com", isPrivate = true))
        assertTrue(sites.overlay.contains("example.com", isPrivate = false))
    }

    /** It ends while the site is looked up, here as soon as the stored sites are read. */
    @Test fun `the end of a private session does not split an answer`() {
        lateinit var overlay: SiteOverlay
        overlay = SiteOverlay({ overlay.forgetPrivate(); emptySet() }) { _, _ -> }
        overlay.set("example.com", true, isPrivate = true)
        assertTrue(overlay.contains("m.example.com", isPrivate = true))
        assertTrue(!overlay.contains("m.example.com", isPrivate = true))
    }

    @Test fun `an origin has nothing that a page can write`() {
        val long = "x".repeat(2 shl 20)
        for (address in listOf("https://www.a.example/", "https://www.a.example/$long", "https://www.a.example?$long", "https://www.a.example/#$long", "https://$long:word@www.a.example/\uD800")) {
            assertEquals("https://www.a.example/", PageOrigin.of(address).address)
            assertEquals("www.a.example", PageOrigin.of(address).host)
        }
        assertEquals("http://a.example:8080/", PageOrigin.of("http://a.example:8080/x").address)
        assertEquals("http://[2001:db8::1]:81/", PageOrigin.of("http://[2001:db8::1]:81/x").address)
        assertEquals("https://xn--bcher-kva.example/", PageOrigin.of("https://bücher.example/ü").address)
    }

    @Test fun `a page without a site is unknown`() {
        for (address in listOf("", "about:blank", "data:text/html,x", "nonsense", "https://", "file:///a", "file://a.example/a", "ftp://a.example/", "blob:https://a.example/1", "https://a b/")) {
            assertSame(PageOrigin.unknown, PageOrigin.of(address), address)
        }
        assertTrue(!SiteKey.isIn(PageOrigin.unknown.host, setOf("a.example", "")))
    }

    private companion object {
        val ALL = listOf("a.example.org", "a.m.example.com", "com", "example.com", "example.org", "m.example.com", "none.org", "org", "other.com", "x.other.com")
    }
}
