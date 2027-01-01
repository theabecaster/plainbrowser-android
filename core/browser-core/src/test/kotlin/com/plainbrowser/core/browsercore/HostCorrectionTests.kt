package com.plainbrowser.core.browsercore

import com.plainbrowser.core.browsercore.HostCorrection.Candidate
import com.plainbrowser.core.browsercore.HostCorrection.Confidence
import com.plainbrowser.core.browsercore.HostCorrection.Outcome
import com.plainbrowser.core.browsercore.HostCorrection.Reason
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * A typed address whose site can't be found: which sites Plain offers, which it opens by itself, and the rule that a guess never opens a
 * lookalike (BrowserCoreTests/HostCorrectionTests.swift).
 */
class HostCorrectionTests {
    private fun candidates(typed: String, vararg known: String) = HostCorrection.candidates(typed, known.toSet())

    @Test fun aMistypedEndingIsFixedAndSure() {
        assertEquals(Candidate("developer.apple.com", Confidence.Go, Reason.Ending), candidates("developer.apple.clm").first())
        for ((typed, meant) in listOf(
            "example.con" to "example.com", "example.cmo" to "example.com", "example.ocm" to "example.com", "example.comm" to "example.com",
            "mozilla.ogr" to "mozilla.org", "example.nte" to "example.net", "www.example.xom" to "www.example.com",
        )) {
            val first = candidates(typed).first()
            assertEquals(meant, first.host, typed)
            assertEquals(Confidence.Go, first.confidence, typed)
        }
    }

    /** `.co` is Colombia's: a name under it can exist. */
    @Test fun aRealEndingThatMayBeMistypedIsOnlyOffered() {
        assertEquals(listOf("developer.apple.com"), candidates("developer.apple.co").map { it.host })
        expect(candidates("developer.apple.co").all { it.confidence == Confidence.Suggest })
        assertEquals(Confidence.Suggest, candidates("shop.example.cm").first().confidence)
    }

    /** Where the name ends is a guess: `www.intercom` is not `inter.com`. */
    @Test fun aMissingDotIsOnlyOffered() {
        val fixes = candidates("www.applecom")
        assertEquals("www.apple.com", fixes.first().host)
        expect(fixes.all { it.confidence == Confidence.Suggest })
    }

    @Test fun anEndingFixChangesOnlyTheEnding() {
        for ((typed, before) in listOf(
            "a.b.example.clm" to "a.b.example", "login.secure-bank.con" to "login.secure-bank", "xn--80ak6aa92e.ogr" to "xn--80ak6aa92e",
        )) {
            val fixes = candidates(typed).filter { it.reason == Reason.Ending }
            expect(fixes.isNotEmpty(), typed)
            for (fix in fixes) assertEquals(before, fix.host.substringBeforeLast('.'), typed)
        }
    }

    @Test fun aVisitedSiteOneKeyAwayIsSure() {
        val known = arrayOf("github.com", "news.ycombinator.com")
        assertEquals(Candidate("github.com", Confidence.Go, Reason.Visited), candidates("githb.com", *known).first())
        assertEquals("news.ycombinator.com", candidates("news.ycombniator.com", *known).first().host)
        assertEquals("www.github.com", candidates("www.githbu.com", "www.github.com").first().host)
        // Compared without `www.`, but the site opened is the host exactly as visited, never one made from it.
        val customer = candidates("custmer.com", "www.customer.com")
        assertEquals(Candidate("www.customer.com", Confidence.Go, Reason.Visited), customer.first())
        expect(customer.none { it.host == "customer.com" })
        // Two keys away is someone else's site.
        assertEquals(emptyList<Candidate>(), candidates("gthb.com", *known))
    }

    /** A private tab passes no known hosts: only the ending rules apply. */
    @Test fun noHistoryMeansNoVisitedCandidate() {
        assertEquals(listOf(Candidate("github.com", Confidence.Suggest, Reason.WellKnown)), candidates("githb.com"))
    }

    @Test fun aWellKnownSiteIsOnlyOffered() {
        assertEquals(listOf(Candidate("developer.apple.com", Confidence.Suggest, Reason.WellKnown)), candidates("developer.aple.com"))
        assertEquals("wikipedia.org", candidates("wikipeida.org").first().host)
        assertEquals(Confidence.Suggest, candidates("wikipeida.org").first().confidence)
    }

    /** One key from `x.com` or `bbc.com` is too many other names. */
    @Test fun shortNamesAreNotCompared() = assertEquals(emptyList<Candidate>(), candidates("bbb.com", "bbc.com"))

    /** Typos of big sites are offered, never taken: `paypa1.com` and the like resolve to someone else. */
    @Test fun aLookalikeNeverOpensByItself() {
        for (typed in listOf("paypai.com", "gooogle.com", "arnazon.com", "faceb00k.com", "rnicrosoft.com")) {
            val found = candidates(typed)
            expect(found.all { it.confidence == Confidence.Suggest }, typed)
            expect(HostCorrection.outcome(found, found.mapTo(HashSet()) { it.host }) !is Outcome.Go, typed)
        }
    }

    /** `example.cm` (visited) and `example.com` (the ending fixed) are both one step from `example.cpm`: neither is sure. */
    @Test fun twoSureAnswersThatDifferAreBothOnlyOffered() {
        val found = candidates("example.cpm", "example.cm")
        assertEquals(setOf("example.com", "example.cm"), found.mapTo(HashSet()) { it.host })
        expect(found.all { it.confidence == Confidence.Suggest })
        assertEquals(Outcome.Suggest(listOf("example.com", "example.cm")), HostCorrection.outcome(found, setOf("example.com", "example.cm")))
    }

    @Test fun aVisitedSiteThatIsAlsoTheEndingFixStaysSure() =
        assertEquals(listOf(Candidate("github.com", Confidence.Go, Reason.Ending)), candidates("github.con", "github.com"))

    /** No iPhone twin: ".co" may be a mistyped ".com", and the site next to it was visited. */
    @Test fun theSureAnswerComesFirst() = assertEquals(
        listOf(Candidate("exampla.co", Confidence.Go, Reason.Visited), Candidate("example.com", Confidence.Suggest, Reason.Ending)),
        candidates("example.co", "exampla.co"),
    )

    @Test fun theOutcomeFollowsWhatResolves() {
        val apple = "developer.apple.com"
        val sure = listOf(Candidate(apple, Confidence.Go, Reason.Ending))
        assertEquals(Outcome.Go(apple), HostCorrection.outcome(sure, setOf(apple)))
        // A sure fix that doesn't resolve is no fix.
        assertEquals(Outcome.Search, HostCorrection.outcome(sure, emptySet()))
        val offered = listOf(Candidate(apple, Confidence.Suggest, Reason.Ending))
        assertEquals(Outcome.Suggest(listOf(apple)), HostCorrection.outcome(offered, setOf(apple)))
        // A sure one beside an offered one that also resolves: the person picks.
        val both = sure + Candidate("developer.apple.co.uk", Confidence.Suggest, Reason.WellKnown)
        assertEquals(Outcome.Suggest(listOf(apple, "developer.apple.co.uk")), HostCorrection.outcome(both, setOf(apple, "developer.apple.co.uk")))
        assertEquals(Outcome.Go(apple), HostCorrection.outcome(both, setOf(apple)))
        // Nothing likely: search. A private name: the error page.
        assertEquals(Outcome.Search, HostCorrection.outcome(emptyList(), emptySet()))
        assertEquals(Outcome.ShowError, HostCorrection.outcome(sure, setOf(apple), isPublicName = false))
        // At most three.
        val many = (1..5).map { Candidate("site$it.com", Confidence.Suggest, Reason.WellKnown) }
        assertEquals(Outcome.Suggest(listOf("site1.com", "site2.com", "site3.com")), HostCorrection.outcome(many, many.mapTo(HashSet()) { it.host }))
    }

    @Test fun privateAndLocalNamesAreNeverCorrectedOrSearched() {
        for (url in listOf(
            "https://developer.apple.clm/documentation", "http://example.com", "https://plaintest-zqxv.com", "https://example.co.uk",
        )) expect(HostCorrection.isPublicName(url), url)
        for (url in listOf(
            "http://192.168.0.10", "http://localhost:8080", "https://example.com:8443", "http://printer.local", "http://router.lan",
            "https://buildbox.tail1234.ts.net", "http://intranet", "about:blank", "ftp://example.com",
            // An ending of a private network's own: never searched.
            "http://build.team/", "http://build.team1/",
            // A password never goes into a search or to another host.
            "https://alice:secret@unresolvable-host.com/",
        )) expect(!HostCorrection.isPublicName(url), url)
    }

    @Test fun oneEdit() {
        for ((a, b) in listOf("github" to "githb", "github" to "gihtub", "github" to "githubb", "github" to "gitxub", "a" to "")) {
            expect(HostCorrection.isOneEdit(a, b), "$a $b")
            expect(HostCorrection.isOneEdit(b, a), "$b $a")
        }
        for ((a, b) in listOf("github" to "github", "github" to "gthb", "github" to "hitgub", "abcd" to "badc")) {
            expect(!HostCorrection.isOneEdit(a, b), "$a $b")
        }
    }

    @Test fun theCorrectedAddressKeepsEverythingButTheHost() = assertEquals(
        "https://developer.apple.com/documentation/swiftui?x=1#top",
        HostCorrection.withHost("https://developer.apple.clm/documentation/swiftui?x=1#top", "developer.apple.com"),
    )

    @Test fun anEngineWritesAnAddressItsOwnWay() {
        for (told in listOf("https://a.com/", "https://A.com", "http://a.com/")) expect(HostCorrection.isSame(told, "https://a.com"), told)
        for (told in listOf("https://b.com/", "https://a.com/x", "https://a.com/?q", "about:blank")) expect(!HostCorrection.isSame(told, "https://a.com"), told)
    }
}
