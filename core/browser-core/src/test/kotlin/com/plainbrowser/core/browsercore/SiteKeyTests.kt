package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Against the iPhone's own answers (`site-keys.json`). Its removals and private sessions belong to the stores of step 7.8. */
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
}
