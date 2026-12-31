package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** Which of a page's icons is fetched, and how an icon sits on its tile. */
class FaviconRulesTests {
    private val page = "https://www.example.com/news/today?x=1#top"

    private fun candidate(href: String, sizes: String = "", type: String = "", page: String = this.page, isTouchIcon: Boolean = false) =
        FaviconRules.candidate(href, isTouchIcon, sizes, type, page)

    private fun names(urls: List<String>) = urls.map { it.substringAfterLast('/') }

    @Test fun siteKeyIsTheHostWithoutWww() {
        assertEquals("example.com", FaviconRules.siteKey(page))
        assertEquals("en.wikipedia.org", FaviconRules.siteKey("http://EN.Wikipedia.org/wiki/A"))
        assertNull(FaviconRules.siteKey("about:blank"))
        assertNull(FaviconRules.siteKey("file:///tmp/a.html"))
        assertNull(FaviconRules.siteKey(null))
    }

    /** SiteKeyAgreementTests: the icons' part. */
    @Test fun everyKeyNamesAPageTheSameWay() {
        val sites = listOf(
            "https://www.Example.com/a?b=c#d" to "example.com",
            "http://EXAMPLE.com:8080/" to "example.com",
            "https://m.example.com/" to "m.example.com",
            "https://www.m.example.com/" to "m.example.com",
            "https://wwwexample.com/" to "wwwexample.com",
            "https://user@www.example.org/" to "example.org",
            "http://192.168.1.1/admin" to "192.168.1.1",
            "http://localhost:3000/" to "localhost",
            "http://[2001:DB8::1]:8080/" to "2001:db8::1",
            "https://www.XN--BCHER-KVA.example/" to "xn--bcher-kva.example",
        )
        for ((page, site) in sites) assertEquals(site, FaviconRules.siteKey(page), page)
    }

    @Test fun noKeyForAPageWithoutAHost() {
        for (page in listOf("about:blank", "file:///tmp/a.html", "data:text/html,hi")) assertNull(FaviconRules.siteKey(page), page)
    }

    @Test fun declaredSizeReadsTheLargestSide() {
        assertEquals(32L, FaviconRules.declaredSize("32x32"))
        assertEquals(48L, FaviconRules.declaredSize("16x16 48X48 32x32"))
        assertEquals(0L, FaviconRules.declaredSize("any"))
        assertEquals(0L, FaviconRules.declaredSize(""))
    }

    @Test fun vectorAndInsecureIconsAreLeftOut() {
        assertNull(candidate("https://example.com/i.svg", sizes = "any"))
        assertNull(candidate("https://example.com/i", type = "image/svg+xml"))
        assertNull(candidate("http://example.com/i.png"))
        assertNull(candidate("data:image/png;base64,AAAA"))
        expect(candidate("http://example.com/i.png", page = "http://example.com/") != null)
        val kept = candidate("https://cdn.example.com/i.png", sizes = "180x180", type = "image/png", isTouchIcon = true)
        assertEquals(FaviconCandidate("https://cdn.example.com/i.png", isTouchIcon = true, declaredSize = 180), kept)
    }

    @Test fun theSmallestIconThatIsLargeEnoughComesFirst() {
        fun icon(name: String, touch: Boolean = false, size: Long = 0) = FaviconCandidate("https://example.com/$name", touch, size)
        val ranked = names(
            FaviconRules.ranked(
                listOf(icon("16.png", size = 16), icon("touch.png", touch = true), icon("192.png", size = 192), icon("96.png", size = 96), icon("32.png", size = 32)),
                page,
            ),
        )
        // 96 is the smallest at least 60 px; then the touch icon (180), then 192; the small ones give way to /favicon.ico, always the last try.
        assertEquals(listOf("96.png", "touch.png", "192.png", "favicon.ico"), ranked)
        assertEquals(FixedChoices.faviconAttempts, ranked.size)
    }

    @Test fun aPageWithNoIconsFallsBackToFaviconIco() {
        assertEquals("https://10.0.0.1/favicon.ico", FaviconRules.fallbackUrl("https://a:b@10.0.0.1:/x"))
        assertEquals("http://www.example.com:80/favicon.ico", FaviconRules.fallbackUrl("http://www.example.com:080/a?b#c"))
        assertEquals(listOf("https://www.example.com/favicon.ico"), FaviconRules.ranked(emptyList(), page))
        assertEquals(listOf("http://127.0.0.1:8080/favicon.ico"), FaviconRules.ranked(emptyList(), "http://127.0.0.1:8080/a/b?c"))
    }

    @Test fun smallIconsAreTriedLargestFirst() {
        val small = listOf(16L, 48L, 32L).map { FaviconCandidate("https://example.com/$it.png", isTouchIcon = false, declaredSize = it) }
        assertEquals(listOf("48.png", "32.png", "16.png", "favicon.ico"), names(FaviconRules.ranked(small, page)))
    }

    @Test fun aPublicPageCannotSendTheDownloadIntoTheLocalNetwork() {
        expect(FaviconRules.allows("https://cdn.example.com/i.png", page))
        expect(!FaviconRules.allows("https://user:secret@example.com/i.png", page), "no credentials in the address")
        expect(!FaviconRules.allows("http://example.com/i.png", page), "no plain HTTP for an HTTPS page")
        expect(!FaviconRules.allows("ftp://example.com/i.png", page))
        val local = listOf(
            "localhost", "127.0.0.1", "10.0.0.5", "192.168.1.1", "172.16.4.2", "169.254.169.254", "100.64.0.1",
            "printer.local", "router", "[::1]", "[fe80::1]", "[fd00::2]", "0.0.0.0", "2130706433", "0x7f000001",
            "localhost.", "127.1", "0177.0.0.1", "[0:0:0:0:0:0:0:1]", "[::ffff:10.0.0.1]", "[::ffff:7f00:1]",
            "[ff02::1]", "nas.home.arpa.",
        )
        for (host in local) expect(!FaviconRules.allows("https://$host/favicon.ico", page), host)
        // A page on the local network may show its own icon, and only its own.
        val home = "http://192.168.1.10:8080/admin"
        expect(FaviconRules.allows("http://192.168.1.10:8080/favicon.ico", home))
        expect(!FaviconRules.allows("http://192.168.1.1/favicon.ico", home))
        expect(FaviconRules.allows("https://example.com/i.png", home))
        expect(FaviconRules.allows("https://[2606:4700::1111]/i.png", page), "a public IPv6 address is a public host")
        expect(FaviconRules.allows("https://[::ffff:8.8.8.8]/i.png", page))
        expect(!FaviconRules.isLocal("[2606:4700::1111]"), "with its brackets too")
    }

    @Test fun styleFollowsThePixels() {
        // Opaque edge to edge: the icon is the tile.
        assertEquals(SiteIconStyle.Tile, SiteIconStyle.of(clear = 0.0, dark = 0.9, light = 0.0))
        assertEquals(SiteIconStyle.Tile, SiteIconStyle.of(clear = 0.04, dark = 0.0, light = 0.2))
        // One dark shape on a clear ground needs a light tile at night; one light shape a dark one.
        assertEquals(SiteIconStyle.DarkGlyph, SiteIconStyle.of(clear = 0.5, dark = 0.95, light = 0.0))
        assertEquals(SiteIconStyle.LightGlyph, SiteIconStyle.of(clear = 0.5, dark = 0.0, light = 0.9))
        // Colors show on either.
        assertEquals(SiteIconStyle.Glyph, SiteIconStyle.of(clear = 0.5, dark = 0.3, light = 0.3))
    }

    @Test fun iconsGetNoBoxUnlessTheyWouldVanish() {
        // Colored icons and full squares: their own shape on either ground, never a box.
        for (dark in listOf(false, true)) {
            assertEquals(SiteIconBacking.None, SiteIconBacking.of(SiteIconStyle.Tile, isGroundDark = dark))
            assertEquals(SiteIconBacking.None, SiteIconBacking.of(SiteIconStyle.Glyph, isGroundDark = dark))
        }
        // A dark mark: bare by day, a light plate at night and in a private list.
        assertEquals(SiteIconBacking.None, SiteIconBacking.of(SiteIconStyle.DarkGlyph, isGroundDark = false))
        assertEquals(SiteIconBacking.Light, SiteIconBacking.of(SiteIconStyle.DarkGlyph, isGroundDark = true))
        // A light mark: bare at night, a dark plate only by day (it was dark in both before).
        assertEquals(SiteIconBacking.None, SiteIconBacking.of(SiteIconStyle.LightGlyph, isGroundDark = true))
        assertEquals(SiteIconBacking.Dark, SiteIconBacking.of(SiteIconStyle.LightGlyph, isGroundDark = false))
    }

    // Android's own: the edges.

    @Test fun theEdgesOfAStyle() {
        assertEquals(SiteIconStyle.Tile, SiteIconStyle.of(clear = 0.05, dark = 1.0, light = 0.0))
        assertEquals(SiteIconStyle.DarkGlyph, SiteIconStyle.of(clear = 0.051, dark = 0.8, light = 0.8))
        assertEquals(SiteIconStyle.LightGlyph, SiteIconStyle.of(clear = 0.051, dark = 0.79, light = 0.8))
        assertEquals(SiteIconStyle.Glyph, SiteIconStyle.of(clear = 0.051, dark = 0.79, light = 0.79))
    }

    /** Pixels that nobody could count: the icon is its own tile, as on the iPhone. */
    @Test fun aShareThatIsNoNumberIsATile() {
        assertEquals(SiteIconStyle.Tile, SiteIconStyle.of(clear = Double.NaN, dark = 0.9, light = 0.0))
        assertEquals(SiteIconStyle.LightGlyph, SiteIconStyle.of(clear = 0.5, dark = Double.NaN, light = 0.9))
        assertEquals(SiteIconStyle.Glyph, SiteIconStyle.of(clear = 0.5, dark = Double.NaN, light = Double.NaN))
    }

    /**
     * A host typed in Unicode is judged by what stands before its first such letter too, so "bücher.de" counts as the local "b". The web engine gives every
     * host of a page in ASCII, and so typed it is public.
     */
    @Test fun aHostTypedInUnicodeIsReadAsOnTheIPhone() {
        val other = "https://www.www.a.com/"
        expect(!FaviconRules.allows("https://b\u00FCcher.de/x", other))
        expect(!FaviconRules.allows("https://b\u00FCcher.de/xn--bcher-kva.de", other))
        expect(FaviconRules.allows("https://xn--bcher-kva.de/x", other))
        expect(FaviconRules.allows("https://www.b\u00FCcher.de/x", other), "it is read as www.b")
        expect(FaviconRules.allows("https://b\u00FCcher.de/x", "https://B\u00DCCHER.de/"), "the page's own")
        expect(!FaviconRules.allows("https://b\u00FCcher.de/x", "https://xn--bcher-kva.de/"))
        expect(FaviconRules.allows("https://\uFF45xample.com/x", other), "a wide letter is an ASCII one")
    }

    /** What is downloaded is the ASCII host, so that one is judged too. */
    @Test fun aLocalNameWithAUnicodeLabelIsLocal() {
        for (ending in listOf("local", "lan", "internal", "home.arpa")) {
            val icon = "https://a.b.\u00FC.$ending/x"
            expect(!FaviconRules.allows(icon, "https://www.a.com/"), "$ending from a public page")
            expect(!FaviconRules.allows(icon, "https://xn--bcher-kva.de/"), "$ending from a public page in ASCII, as after a redirect")
            expect(!FaviconRules.allows(icon, "https://a.b.\u00F6.$ending/"), "$ending from another local page")
            expect(FaviconRules.allows(icon, "https://a.b.\u00FC.$ending/"), "$ending from its own page")
            expect(!FaviconRules.allows("https://a.b.xn--tda.$ending/x", "https://www.a.com/"), "$ending in ASCII")
            expect(FaviconRules.allows("https://a.b.xn--tda.$ending/x", "https://a.b.xn--tda.$ending/"), "$ending in ASCII from its own page")
        }
        expect(FaviconRules.allows("https://www.b\u00FCcher.de/x", "https://www.a.com/"), "a public name stays public")
    }

    /** An escape in a host hides no local name: the download goes to what it stands for. */
    @Test fun aLocalNameWithEscapesIsLocal() {
        val public = "https://www.a.com/"
        val local = listOf(
            "a.b.%C3%BC.local", "a.%6cocal", "a.b.%C3%BC.lan", "a.b.%C3%BC.internal", "a.b.%C3%BC.home.arpa", "%31%32%37.0.0.1", "10.%30.0.1",
            "a.b%2Elocal", "a.b.%EF%BC%8Elocal",
        )
        // No host at all once it is decoded: no text, a slash, an escape of an escape.
        val broken = listOf("a.b.%FF", "a.b%2Fc.com", "a.b.%256cocal")
        val allowed = (local + broken).filter { FaviconRules.allows("https://$it/x", public) }
        assertEquals(emptyList<String>(), allowed, "allowed from a public page")
        for (host in local) expect(FaviconRules.allows("https://$host/x", "https://$host/"), "$host from its own page")
        for (host in listOf("www.b%C3%BCcher.de", "www.%65xample.com")) expect(FaviconRules.allows("https://$host/x", public), host)
        // What follows a % in an IPv6 address is its zone.
        expect(!FaviconRules.allows("https://[fe80::1%25en0]/x", public))
        expect(FaviconRules.allows("https://[2606::1%25en0]/x", public))
    }

    @Test fun theEdgesOfTheLocalNetwork() {
        for (host in listOf("9.255.255.255", "11.0.0.0", "126.0.0.1", "128.0.0.1", "169.253.0.1", "169.255.0.1", "172.15.0.1", "172.32.0.1", "192.167.0.1", "192.169.0.1", "100.63.0.1", "100.128.0.1", "223.255.255.255", "fbff::1", "fe7f::1", "fec0::1", "fe00::1"))
            expect(!FaviconRules.isLocal(host), host)
        // An eight in an octal number, a last number of no digits, one over its bytes, and too large a number alone, which begins again at zero.
        for (host in listOf("10.018", "10.0x", "10.256.1", "10.4294967306", "99999999999999999999")) expect(!FaviconRules.isLocal(host), host)
        for (host in listOf("0x.1", "10.18446744073709551616", "::00001")) expect(FaviconRules.isLocal(host), host)
        // An IPv6 address that is none is local to be safe: a group over FFFF, and a gap where eight groups leave none. Zeros before a group are fine.
        for (host in listOf("2606::12345", "2606:1:1:1::1:1:1:1")) expect(FaviconRules.isLocal(host), host)
        expect(!FaviconRules.isLocal("::2606:00001:7f00"))
        for (host in listOf("10.255.255.255", "172.31.0.1", "100.127.0.1", "224.0.0.1", "255.255.255.255", "fc00::", "fdff::1", "fe80::", "febf::1", "ff00::", "::", "::2", "::8.8.8.8", "1:2", "")) expect(FaviconRules.isLocal(host), host)
    }
}
