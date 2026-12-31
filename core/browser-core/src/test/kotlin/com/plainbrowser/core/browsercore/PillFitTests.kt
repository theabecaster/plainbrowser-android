package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Who gives way in the resting pill (ShellUITests: AddressPillLeadFitTests, AddressPillPrivateFitTests, AddressPillSiteFitTests, the parts about text and room).
 * The widths are made up, near those of the body font, so that every case is the same on every machine. What is about views (Reload's colour, the private edge, the
 * collapse, the slide of a bar swipe, the compact pill) is not here.
 */
class PillFitTests {
    private var measured = 0

    private fun width(text: String) = text.sumOf { if (it in "il.,:-") 4.7 else if (it in "mwMW") 13.6 else if (it == ' ') 4.6 else if (it == '…') 14.0 else 8.7 }

    private val fit = PillFit(PillWords("Search or enter address", "Private") { "${it.word.english} — " }) { text ->
        measured += 1
        drawnWidth(text)
    }

    private fun drawnWidth(text: PillText) = text.pieces.sumOf { if (it is PillPiece.Words) width(it.text) * (if (it.isStrong) 1.06 else 1.0) else 16.0 }

    private fun nameWidth(name: String) = kotlin.math.ceil(width(name))

    private fun face(
        width: Double, host: String, scheme: String = "https", reader: Boolean = false, translated: Boolean = false, notSecure: Boolean = false,
        isPrivate: Boolean = false, glyphs: PillGlyphs = PillGlyphs(), reload: PillReloadFace = PillReloadFace.Reload, isNarrowRow: Boolean = true,
    ) = fit.face(
        PillPage("$scheme://$host/a/path?q=1", isPrivate = isPrivate, isReader = reader, isTranslated = translated, notSecure = notSecure), width, glyphs, reload, isNarrowRow,
    )

    private val PillFace.string get() = text.string
    /** As the iPhone's `restingHostFits`: all of it can be seen at whatever size, or only the host's head fades, behind a lead that is whole. */
    private val PillFace.fits: Boolean
        get() {
            if (!fades) return kotlin.math.ceil(textWidth) <= kotlin.math.ceil(room) + 0.5
            val host = text.pieces.takeLastWhile { it is PillPiece.Words && (it.ink == PillInk.Site || it.isSubdomain) }
            return drawnWidth(PillText(text.pieces.dropLast(host.size))) * scale < room
        }
    private val PillPiece.Words.isSubdomain get() = ink == PillInk.Quiet && text.endsWith(".")
    private val PillFace.isWhole get() = !fades && scale == 1.0

    /** What follows the private mark and word, a lead word or its sign. */
    private fun shownHost(face: PillFace): String {
        var text = face.string
        for (lead in listOf("Private  ", "Reader — ", "Not Secure — ")) text = text.substringAfter(lead)
        return text.substringAfterLast("${PillText.SIGN} ")
    }

    private fun widths(from: Int, to: Int, step: Int) = (from..to step step).map { it.toDouble() }
    private val widths = widths(110, 430, 8)

    private val hosts = listOf(
        "developer.apple.com" to "apple.com",
        "www.developer.apple.com" to "apple.com",
        "en.m.wikipedia.org" to "wikipedia.org",
        "news.bbc.co.uk" to "bbc.co.uk",
        "a-very-long-subdomain.of-an-even-longer-host-name.example.com" to "example.com",
        // A trusted name in the subdomain.
        "apple.com.evil-site.co.uk" to "evil-site.co.uk",
        "accounts.google.com.signin.attacker.net" to "attacker.net",
        "www.paypal.com.secure-login.badsite.org" to "badsite.org",
        "apple.com.alice.github.io" to "alice.github.io",
    )

    // --- The lead word (AddressPillLeadFitTests) ---

    @Test fun aNarrowReaderPillKeepsItsSymbolAndTheWholeHost() {
        for (width in listOf(230.0, 260.0, 290.0)) {
            val face = face(width, "longwalk.example", reader = true)
            assertTrue(face.string.startsWith("Reader — ") || face.string.startsWith("${PillText.SIGN} "), "$width: ${face.string}")
            assertTrue(face.string.endsWith("longwalk.example"), "$width: ${face.string}")
            assertTrue(face.fits, "$width: ${face.string}")
        }
    }

    @Test fun aWideReaderPillKeepsTheWords() = assertEquals("Reader — longwalk.example", face(420.0, "longwalk.example", reader = true).string)

    @Test fun translatedAndNotSecureGiveWayTheSameWay() {
        for (isTranslated in listOf(true, false)) {
            val face = face(230.0, "longwalk.example", "http", translated = isTranslated, notSecure = !isTranslated)
            assertEquals("${PillText.SIGN} longwalk.example", face.string)
            assertEquals(if (isTranslated) PillLead.Translated else PillLead.NotSecure, (face.text.pieces.first() as PillPiece.Sign).of)
            assertTrue(face.fits)
        }
    }

    @Test fun aPrivateReaderPillNeverCutsTheWordPrivateOrTheMode() {
        val face = face(260.0, "longwalk.example", reader = true, isPrivate = true)
        assertFalse("…" in face.string)
        assertTrue(face.string.endsWith("longwalk.example") && face.fits, face.string)
    }

    // --- Private (AddressPillPrivateFitTests) ---

    @Test fun privateIsWholeOrGivesWay() {
        for (host in listOf("developer.apple.com", "developer.mozilla.org", "a-very-long-subdomain.of-an-even-longer-host-name.example.com", "example.com")) {
            for (width in widths(160, 360, 10)) {
                val face = face(width, host, isPrivate = true)
                assertTrue(face.fits, "$width: ${face.string}")
                assertTrue("Private" in face.string || "Priv" !in face.string, face.string)
                assertTrue(face.string.endsWith(host.takeLast(4)), face.string)
                assertFalse("…" in face.string, face.string)
                if ("Private" in face.string) assertTrue(face.isWhole, "$width: the word goes before the site is cut: ${face.string}")
            }
        }
    }

    @Test fun aSearchWithALineBreakReadsOnOneLine() {
        val page = PillPage("https://www.google.com/search?q=cats%0Adogs", query = "cats\ndogs\r\nbirds\u2028fish", isPrivate = true)
        for (width in listOf(226.0, 360.0)) assertTrue(fit.face(page, width, PillGlyphs(), PillReloadFace.Reload).string.endsWith("cats dogs birds fish"))
    }

    @Test fun aLongPrivateSearchIsMeasuredAFewTimes() {
        measured = 0
        fit.face(PillPage("https://www.google.com/search?q=x", query = "שלום עולם ".repeat(300), isPrivate = true), 226.0, PillGlyphs(), PillReloadFace.Reload)
        assertTrue(measured < 40, "$measured")
    }

    @Test fun notSecureKeepsTheWordAndTheSymbol() {
        val host = "www.a-rather-long-host-name-for-plain.127.0.0.1.nip.io"
        for (width in widths(160, 360, 10)) {
            val text = face(width, "$host:8080", "http", notSecure = true, isPrivate = true).string
            assertTrue("Private" in text || "Priv" !in text, text)
            assertTrue(text.endsWith("p.io"), text)
            val signs = text.count { "$it" == PillText.SIGN }
            assertTrue(signs >= 1, "the private mark: $text")
            if (signs == 1 && "Not Secure" !in text) assertFalse("Private" in text, "the word goes before the sign: $text")
        }
        assertTrue("Not Secure" in face(900.0, host, "http", notSecure = true, isPrivate = true).string)
    }

    @Test fun onlyAPrivatePillDropsTheWarningSymbolToKeepTheHost() {
        val text = face(112.0, "localhost:8080", "http", notSecure = true, isPrivate = true).string
        assertEquals("${PillText.SIGN} localhost", text)
        for (width in widths(60, 200, 4)) {
            val shown = face(width, "localhost:8080", "http", notSecure = true).string
            assertTrue(shown.startsWith("${PillText.SIGN} ") || "Not Secure" in shown, "never without it: $shown")
        }
    }

    @Test fun aShortNotSecureHostKeepsTheWord() {
        val face = face(250.0, "localhost:8080", "http", notSecure = true, isPrivate = true)
        assertTrue("Private" in face.string && face.string.endsWith("localhost") && face.fits, face.string)
    }

    @Test fun aTinyHostThatCannotFitDropsTheWord() {
        for (width in widths(80, 220, 5)) {
            val face = face(width, "a.co", isPrivate = true)
            if ("Private" in face.string) assertTrue(face.isWhole, "$width: ${face.string}")
        }
        assertFalse("Private" in face(80.0, "a.co", isPrivate = true).string)
    }

    @Test fun oneResizedPillBesidePageAppearance() {
        val glyphs = PillGlyphs(appearance = true)
        var hadWord = false
        for (width in widths(160, 420, 10)) {
            val text = face(width, "developer.apple.com", isPrivate = true, glyphs = glyphs).string
            assertTrue(text.endsWith(".com"), text)
            if (hadWord) assertTrue("Private" in text, "the word went at $width")
            hadWord = hadWord || "Private" in text
        }
        assertTrue(hadWord)
        assertTrue(face(900.0, "developer.apple.com", isPrivate = true, glyphs = glyphs).string.endsWith("Private  developer.apple.com"))
    }

    // --- The site (AddressPillSiteFitTests) ---

    @Test fun theWholeHostWhileItFitsWithTheSubdomainDimmed() = assertEquals(
        listOf(PillPiece.Words("developer.", PillInk.Quiet), PillPiece.Words("apple.com", PillInk.Site)), face(420.0, "developer.apple.com").text.pieces,
    )

    @Test fun theSiteAloneWhereTheHostHasNoRoom() {
        val face = face(215.0, "developer.apple.com")
        assertEquals("apple.com", face.string)
        assertTrue(face.isWhole && face.showsReload)
    }

    /** `HostLabel.makeFit`: only the host fades. What says that a page is private or not secure stays whole before it. */
    @Test fun theLeadStaysWholeWhereTheHostFades() {
        val host = "a-very-long-host-name-for-one-site.com"
        val mark = face(200.0, host, isPrivate = true)
        assertTrue(mark.fades)
        assertEquals("${PillText.SIGN} $host", mark.string)
        assertEquals(kotlin.math.ceil((16.0 + width(" ")) * mark.scale), mark.leadWidth, "the private mark and its space")
        val sign = face(200.0, host, scheme = "http", notSecure = true)
        assertTrue(sign.fades)
        assertEquals(kotlin.math.ceil((16.0 + width(" ")) * sign.scale), sign.leadWidth, "the warning and its space")
        // A site's name takes the word Private's room; a search leaves the word where ten of its characters stay.
        val search = PillPage("https://www.google.com/search?q=x", isPrivate = true, query = "how high can a heron fly over the open sea at night")
        val words = fit.face(search, 300.0, PillGlyphs(), PillReloadFace.Reload)
        assertTrue(words.fades && words.string.contains("Private  "))
        assertEquals(kotlin.math.ceil((16.0 + width(" ") + width("Private") * 1.06 + width("  ")) * words.scale), words.leadWidth, "the mark and the word")
        assertEquals(0.0, face(200.0, host).also { assertTrue(it.fades) }.leadWidth, "a host alone")
        assertEquals(0.0, face(420.0, "apple.com", isPrivate = true).also { assertTrue(it.isWhole) }.leadWidth, "nothing fades")
    }

    @Test fun aSiteTooLongIsDrawnSmallerThenFades() {
        val name = nameWidth("wikipedia.org")
        var sawSmaller = false
        for (narrower in 0..16 step 2) {
            val face = face(name - narrower + 32, "en.wikipedia.org")
            assertEquals("wikipedia.org", face.string)
            assertTrue(face.scale >= 0.9)
            if (face.scale < 1 && !face.fades) sawSmaller = true
            if (face.fades) assertEquals(0.9, face.scale, "the fade only at the smallest size")
        }
        assertTrue(sawSmaller)
        val all = PillGlyphs(comments = true, packages = true)
        val faded = face(nameWidth("stackoverflow.com") * 0.7 + 32, "stackoverflow.com", glyphs = all)
        assertEquals("stackoverflow.com", faded.string)
        assertTrue(faded.fades && faded.scale == 0.9 && faded.glyphs.count == 0)
        assertEquals(PillCut.HostFades, faded.cut)
        assertEquals(faded.roomStart + faded.room, faded.textStart + faded.textWidth, 0.001, "its end is where the room ends")
        assertTrue(face(nameWidth("stackoverflow.com") + 34, "stackoverflow.com", glyphs = all).isWhole)
    }

    @Test fun neverPartOfASubdomain() {
        val glyphs = PillGlyphs(comments = true, packages = true)
        for (reader in listOf(false, true)) for (notSecure in listOf(false, true)) for (isPrivate in listOf(false, true)) for ((host, site) in hosts) {
            val whole = host.removePrefix("www.")
            var sawSiteAlone = false
            for (width in widths) {
                val face = face(width, host, reader = reader, notSecure = notSecure, isPrivate = isPrivate, glyphs = glyphs)
                val shown = shownHost(face)
                val note = "$host at $width: ${face.string}"
                assertTrue(shown == whole || shown == site, note)
                if (shown == site) sawSiteAlone = true
                if (shown == whole && whole != site) assertTrue(face.isWhole, "the whole host only where it fits. $note")
                if (!face.isWhole) assertTrue(face.glyphs.count == 0 && !face.showsReload, "the glyphs and Reload give way first. $note")
                if (width >= 150) assertTrue(face.fits, note)
            }
            assertTrue(sawSiteAlone, "$host: some width shows $site alone")
        }
    }

    @Test fun anAttackHostReadsAsItsSite() {
        val host = "apple.com.evil-site.co.uk"
        assertEquals(PillPiece.Words("apple.com.", PillInk.Quiet), face(430.0, host).text.pieces.first())
        val tight = face(240.0, host, glyphs = PillGlyphs(comments = true))
        assertEquals("evil-site.co.uk", tight.string)
        assertTrue(tight.isWhole)
    }

    /** On iOS Messages gave way first; that glyph is gone from the pill. The package stands in its place in the order. */
    @Test fun theGlyphsYieldBeforeTheSiteIsCut() {
        val site = nameWidth("stackoverflow.com")
        val both = PillGlyphs(comments = true, packages = true)
        val one = face(site + 90, "stackoverflow.com", glyphs = both)
        assertTrue(one.isWhole && !one.showsReload)
        assertEquals(PillGlyphs(comments = true), one.glyphs)
        val none = face(site + 40, "stackoverflow.com", glyphs = both)
        assertTrue(none.isWhole)
        assertEquals(0, none.glyphs.count)
    }

    @Test fun pageAppearanceGivesWayOnTheNarrowRowOnlyAndListenNever() {
        val site = nameWidth("stackoverflow.com")
        val glyphs = PillGlyphs(listen = true, appearance = true)
        assertEquals(PillGlyphs(listen = true), face(site + 40, "stackoverflow.com", glyphs = glyphs).glyphs)
        assertEquals(glyphs, face(site + 40, "stackoverflow.com", glyphs = glyphs, isNarrowRow = false).glyphs)
    }

    @Test fun reloadYieldsWhenTheNameDoesNotFit() {
        for (host in listOf("stackoverflow.com", "x.com", "nationaltrust.org.uk")) for (width in widths) {
            val shows = nameWidth(host) <= width - 16 - 50
            for (reload in listOf(PillReloadFace.Reload, PillReloadFace.Stop)) {
                val face = face(width, host, reload = reload)
                assertEquals(shows, face.showsReload, "$host at $width")
                if (shows) assertTrue(face.isWhole, "beside Reload only whole")
            }
        }
        assertFalse(face(400.0, "x.com", reload = PillReloadFace.Hidden).showsReload)
    }

    @Test fun hostsWithoutASubdomainAreUnchanged() {
        for (host in listOf("192.168.0.10", "localhost", "printer.lan", "longwalk.example", "alice.github.io")) {
            for (width in listOf(150.0, 260.0, 420.0)) assertEquals(host, face(width, host, "http").string)
        }
    }

    @Test fun privateGivesWayBeforeTheSiteIsCut() {
        var dropped = false
        for (width in widths) {
            val face = face(width, "developer.apple.com", isPrivate = true)
            if ("Private" in face.string) assertTrue(face.string.endsWith("apple.com") && face.isWhole, "$width: ${face.string}") else {
                dropped = true
                assertFalse("developer" in face.string)
            }
        }
        assertTrue(dropped)
    }

    // --- Where it stands (no case in Swift: there the layout does it) ---

    @Test fun theHostStandsInThePillsMiddleUntilSomethingIsInTheWay() {
        val short = face(324.0, "x.com")
        assertEquals((324.0 - nameWidth("x.com")) / 2, short.textStart, 0.001, "not in the middle of its room")
        val long = nameWidth("stackoverflow.com")
        val pushed = face(long + 70, "stackoverflow.com")
        assertTrue(pushed.showsReload)
        assertEquals(20.0, pushed.textStart, 0.001, "Reload pushes it off the middle")
    }

    @Test fun anEmptyTabSaysWhereToType() {
        val face = fit.face(PillPage(), 180.0, PillGlyphs(), PillReloadFace.Hidden)
        assertEquals("Search or enter address", face.string)
        assertEquals(PillCut.End, face.cut)
        assertEquals("${PillText.SIGN} Search or enter address", fit.face(PillPage(isPrivate = true), 324.0, PillGlyphs(), PillReloadFace.Hidden).string)
    }

    @Test fun aSearchReadsAsItsWordsUnlessThePageHasAMode() {
        val page = PillPage("https://www.google.com/search?q=cats", query = "cats")
        assertEquals("cats", fit.face(page, 324.0, PillGlyphs(), PillReloadFace.Reload).string)
        assertEquals("Reader — google.com", fit.face(page.copy(isReader = true), 324.0, PillGlyphs(), PillReloadFace.Reload).string)
    }

    @Test
    fun aPageOfResultsHasTheWordsOfItsSearch() {
        val engine = FixedChoices.defaultSearchEngine
        val results = engine.resultsURL("heron & ibis")
        assertEquals(PillPage(results, "heron & ibis"), PillPage.of(results, engine))
        assertEquals(PillPage(results, null), PillPage.of(results, SearchEngine.kagi), "of an engine that is not the person's")
        assertEquals(PillPage("https://example.com/search?q=heron", null, notSecure = true), PillPage.of("https://example.com/search?q=heron", engine, notSecure = true))
        assertEquals(PillPage(), PillPage.of(null, engine))
    }
}
