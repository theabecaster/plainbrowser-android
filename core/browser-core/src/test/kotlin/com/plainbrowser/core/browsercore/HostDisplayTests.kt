package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * The address pill's split of a host into its site (the registrable domain) and what stands before it (BrowserCoreTests/HostDisplayTests.swift).
 * A wrong site is a spoofing risk: "evil.co.uk" must never read "co.uk", and "apple.com.evil.example" must read as evil's.
 */
class HostDisplayTests {
    private fun check(vararg rows: Triple<String, String, String>) {
        for ((host, subdomain, site) in rows) assertEquals(HostParts(subdomain, site, true), HostDisplay.split(host), host)
    }

    private fun whole(vararg rows: Pair<String, String>) {
        for ((host, shown) in rows) assertEquals(HostParts("", shown, false), HostDisplay.split(host), host)
    }

    @Test fun plainNames() = check(
        Triple("apple.com", "", "apple.com"),
        Triple("developer.apple.com", "developer.", "apple.com"),
        Triple("www.apple.com", "", "apple.com"),
        Triple("www.developer.apple.com", "developer.", "apple.com"),
        Triple("m.wikipedia.org", "m.", "wikipedia.org"),
        Triple("en.m.wikipedia.org", "en.m.", "wikipedia.org"),
        Triple("a.b.c.d.example.org", "a.b.c.d.", "example.org"),
        // Only a leading "www." goes: one inside the name is part of it.
        Triple("shop.www.example.com", "shop.www.", "example.com"),
        Triple("www.www.example.com", "www.", "example.com"),
        Triple("example.com.", "", "example.com."),
        Triple("developer.apple.com.", "developer.", "apple.com."),
        Triple("Developer.Apple.COM", "developer.", "apple.com"),
    )

    @Test fun manyPartSuffixes() = check(
        Triple("bbc.co.uk", "", "bbc.co.uk"),
        Triple("news.bbc.co.uk", "news.", "bbc.co.uk"),
        Triple("evil.co.uk", "", "evil.co.uk"),
        Triple("www.evil.co.uk", "", "evil.co.uk"),
        Triple("shop.example.com.au", "shop.", "example.com.au"),
        Triple("a.example.co.jp", "a.", "example.co.jp"),
        Triple("x.y.pref.aichi.jp", "x.y.", "pref.aichi.jp"),
        // Wildcard rules: "*.ck" makes every "<name>.ck" a suffix; "!www.ck" is the exception.
        Triple("shop.example.co.ck", "shop.", "example.co.ck"),
        Triple("www.ck", "", "www.ck"),
        Triple("a.www.ck", "a.", "www.ck"),
        Triple("a.b.city.kawasaki.jp", "a.b.", "city.kawasaki.jp"),
        Triple("a.b.c.kawasaki.jp", "a.", "b.c.kawasaki.jp"),
        // Private suffixes: each name under them is someone else's site.
        Triple("alice.github.io", "", "alice.github.io"),
        Triple("blog.alice.github.io", "blog.", "alice.github.io"),
        Triple("bucket.s3.amazonaws.com", "", "bucket.s3.amazonaws.com"),
        Triple("myshop.myshopify.com", "", "myshop.myshopify.com"),
        Triple("project.pages.dev", "", "project.pages.dev"),
    )

    /** "www." stays when it is the registered name itself: dropped, the pill would name a suffix anyone can register under. */
    @Test fun wwwIsKeptWhenItIsTheSite() = check(
        Triple("www.co.uk", "", "www.co.uk"), Triple("www.github.io", "", "www.github.io"), Triple("www.com", "", "www.com"),
        Triple("a.www.github.io", "a.", "www.github.io"),
    )

    /** What an attacker controls is the subdomain, never the site. */
    @Test fun attackHosts() = check(
        Triple("apple.com.evil.example.com", "apple.com.evil.", "example.com"),
        Triple("accounts.google.com.signin.attacker.co.uk", "accounts.google.com.signin.", "attacker.co.uk"),
        Triple("www.paypal.com.secure-login.badsite.net", "paypal.com.secure-login.", "badsite.net"),
        Triple("apple.com.alice.github.io", "apple.com.", "alice.github.io"),
        Triple("com.com.com.evil.org", "com.com.com.", "evil.org"),
        Triple("co.uk.evil.org", "co.uk.", "evil.org"),
    )

    /** International names arrive in their ASCII form; the list's own international rules match in that form. */
    @Test fun internationalNames() = check(
        Triple("xn--bcher-kva.de", "", "xn--bcher-kva.de"),
        Triple("shop.xn--bcher-kva.de", "shop.", "xn--bcher-kva.de"),
        // 公司.cn is a suffix: "a.b.公司.cn" is b's.
        Triple("a.b.xn--55qx5d.cn", "a.", "b.xn--55qx5d.cn"),
        // 中国 as a top-level name.
        Triple("www.example.xn--fiqs8s", "", "example.xn--fiqs8s"),
    )

    /** No known site: shown whole (less a leading "www."), cut at the head when it must be. */
    @Test fun hostsWithoutASite() = whole(
        "localhost" to "localhost", "www.localhost" to "localhost", "127.0.0.1" to "127.0.0.1", "192.168.0.10" to "192.168.0.10",
        "0x7f.1" to "0x7f.1", "[::1]" to "[::1]", "[2001:db8::1]" to "[2001:db8::1]", "printer.lan" to "printer.lan",
        "nas.home.arpa.internal" to "nas.home.arpa.internal", "longwalk.example" to "longwalk.example",
        // A suffix itself is no one's site.
        "github.io" to "github.io", "co.uk" to "co.uk", "com" to "com", "www" to "www", "www." to "www.", "" to "", "." to ".",
        "a..com" to "a..com", ".com" to ".com",
        // Not in plain ASCII form: never split (a percent-encoded label would hide the tenant).
        "alice.%67ithub.io" to "alice.%67ithub.io", "alice.github%2eio.evil.com" to "alice.github%2eio.evil.com",
        "bücher.example.com" to "bücher.example.com", "a b.example.com" to "a b.example.com", "user@example.com" to "user@example.com",
    )

    /** An IP address under a real ending is a name like any other ("1.2.3.4.nip.io"). */
    @Test fun anAddressInsideAName() = check(Triple("host-name.127.0.0.1.nip.io", "host-name.127.0.0.1.", "nip.io"))

    @Test fun theRulesAreSortedAndFound() {
        for (rule in listOf("com", "co.uk", "*.ck", "!www.ck", "github.io", "xn--55qx5d.cn", "!city.kawasaki.jp", "zw")) {
            expect(PublicSuffixList.contains(rule), rule)
        }
        for (rule in listOf("", "c", "co.u", "o.uk", "apple.com", "*", "!", "\n", "com\n", "zzzzzz", " ")) {
            expect(!PublicSuffixList.contains(rule), rule)
        }
        // Every line is where the search looks for it.
        val lines = pinnedSuffixes()
        lines.forEachIndexed { at, line ->
            expect(at == 0 || lines[at - 1] < line, "sorted at line ${at + 1}")
            expect(PublicSuffixList.contains(line), line)
        }
        assertEquals(10_563, lines.size)
    }

    /** The rules in the app are the ones of the pinned iPhone file, none more and none less. */
    @Test fun theRulesAreTheIPhones() = assertEquals(pinnedSuffixes(), PublicSuffixRules.parts.flatMap { it.lines() })

    @Test fun aNameLongerThanDNSAllowsIsNotSplit() {
        val long = "a.".repeat(130) + "example.com"
        whole(long to long)
        // The longest name DNS has, and one more.
        val most = "a.".repeat(121) + "example.com"
        assertEquals(253, most.length)
        assertEquals("example.com", HostDisplay.split(most).site)
        whole("b$most" to "b$most")
    }

    /** The host of a URL, port and user left out. */
    @Test fun hostsFromURLs() {
        for ((address, subdomain, site) in listOf(
            Triple("https://user:pw@developer.apple.com:8443/a?b#c", "developer.", "apple.com"),
            Triple("https://apple.com@evil.co.uk/login", "", "evil.co.uk"),
            Triple("https://DEVELOPER.APPLE.COM/", "developer.", "apple.com"),
        )) check(Triple(need(HostDisplay.host(address)), subdomain, site))
    }

    /**
     * The pill's host for a URL, then its split: always ASCII, never decoded to Unicode, so a look-alike name reads as its `xn--` form. Labels
     * that are valid only under an older rule, or not Punycode at all, show exactly as they are. Columns: the URL, the host shown, its
     * subdomain and site.
     */
    @Test fun internationalHostsShowInASCII() {
        for (row in listOf(
            // Valid international names, in their ASCII form.
            listOf("https://xn--bcher-kva.de/", "xn--bcher-kva.de", "", "xn--bcher-kva.de"),
            listOf("https://shop.xn--bcher-kva.de/", "shop.xn--bcher-kva.de", "shop.", "xn--bcher-kva.de"),
            // Whole-script and mixed-script look-alikes of apple.com: never shown in Cyrillic.
            listOf("https://xn--80ak6aa92e.com/", "xn--80ak6aa92e.com", "", "xn--80ak6aa92e.com"),
            listOf("https://xn--pple-43d.com/", "xn--pple-43d.com", "", "xn--pple-43d.com"),
            listOf("https://apple.com.xn--pple-43d.com/", "apple.com.xn--pple-43d.com", "apple.com.", "xn--pple-43d.com"),
            // Old-style labels: Cherokee small a, a leading combining mark, a bidi mix. Shown as they are.
            listOf("https://xn--kz9a.com/", "xn--kz9a.com", "", "xn--kz9a.com"),
            listOf("https://xn--a-wbb.com/", "xn--a-wbb.com", "", "xn--a-wbb.com"),
            listOf("https://www.xn--a-0hc.com/", "www.xn--a-0hc.com", "", "xn--a-0hc.com"),
            // Not Punycode at all: still the name's own ASCII.
            listOf("https://xn--a.com/", "xn--a.com", "", "xn--a.com"),
            listOf("https://xn--zzzzzzzzzzzzzz.com/", "xn--zzzzzzzzzzzzzz.com", "", "xn--zzzzzzzzzzzzzz.com"),
            // Mixed: a valid label, an old-style one and an invalid one in one name.
            listOf("https://xn--bcher-kva.xn--kz9a.com/", "xn--bcher-kva.xn--kz9a.com", "xn--bcher-kva.", "xn--kz9a.com"),
            listOf("https://xn--kz9a.xn--a.co.uk/", "xn--kz9a.xn--a.co.uk", "xn--kz9a.", "xn--a.co.uk"),
            // Upper case, as a link may spell it.
            listOf("https://XN--BCHER-KVA.DE/", "XN--BCHER-KVA.DE", "", "xn--bcher-kva.de"),
            // Made from Unicode text: the ASCII form, as the engine will load it.
            listOf("https://bücher.de/", "xn--bcher-kva.de", "", "xn--bcher-kva.de"),
            listOf("https://аpple.com/", "xn--pple-43d.com", "", "xn--pple-43d.com"),
            listOf("https://www.Bücher.de/", "www.xn--bcher-kva.de", "", "xn--bcher-kva.de"),
            listOf("https://ꭰ.com/", "xn--58d.com", "", "xn--58d.com"),
        )) {
            val shown = need(HostDisplay.host(row[0]))
            assertEquals(row[1], shown, row[0])
            check(Triple(shown, row[2], row[3]))
        }
    }

    /**
     * Escapes the pill never decodes: an escaped ASCII character names another host ("exa%2Emple" unescaped is "exa.mple"), and escapes
     * typed by hand decode to raw Unicode. Both are shown whole, as escapes, and never split (no site is vouched for).
     */
    @Test fun escapesStayEscaped() {
        for ((url, host) in listOf(
            "https://exa%2Emple.com/" to "exa%2Emple.com", "https://b%C3%BCcher.de/" to "b%C3%BCcher.de", "https://%D0%B0pple.com/" to "%D0%B0pple.com",
        )) {
            assertEquals(host, HostDisplay.host(url), url)
            whole(host to host)
        }
    }

    @Test fun noHostShowsNone() {
        assertEquals(null, HostDisplay.host("about:blank"))
        assertEquals(null, HostDisplay.host("file:///tmp/a.html"))
    }

    @Test fun answersAreKept() {
        expect(HostDisplay.parts("developer.apple.com") === HostDisplay.parts("developer.apple.com"))
        assertEquals("developer.apple.com", HostDisplay.parts("developer.apple.com").whole)
    }

    /** A flood of hosts (a redirect chain) starts over: the answers kept never grow past the limit, and stay right. */
    @Test fun aFloodOfHostsStartsOver() {
        repeat(FixedChoices.hostDisplayCacheLimit * 3) { assertEquals("site$it.com", HostDisplay.parts("www.site$it.com").site) }
        expect(HostDisplay.keptAnswers in 1..FixedChoices.hostDisplayCacheLimit, "${HostDisplay.keptAnswers}")
    }

    @Test fun `a row shows the host and the path, without the scheme, www and the query`() {
        for ((url, shown) in listOf(
            "https://www.example.com/" to "example.com", "https://example.com" to "example.com", "https://example.com/a%20b/" to "example.com/a%20b/",
            "http://example.com:8080/a?b=c#d" to "example.com:8080/a", "https://xn--bcher-kva.de/a" to "xn--bcher-kva.de/a", "http://[::1]:80/" to "::1:80",
            "about:blank" to "about:blank",
        )) assertEquals(shown, HostDisplay.address(url))
    }
}
