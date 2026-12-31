package com.plainbrowser.core.browsercore

import kotlin.math.abs
import kotlin.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Which page stands nearest the field (BrowserCoreTests/TopHitTests.swift). */
class TopHitTests {
    private fun urls(typed: String, vararg history: PageCandidate) =
        AddressBarSuggestions.merge(typed, history.toList(), emptyList(), searches = emptyList()).pageURLs()

    @Test fun siteRootBeatsDeepPagesWhileTypingAHost() {
        for (typed in listOf("g", "git", "github.co", "GitHub.com")) {
            val found = urls(typed, page("https://github.com/apple/swift", "apple/swift", 90.0), page("https://github.com/", "GitHub", 5.0))
            assertEquals("https://github.com/", found.first(), typed)
        }
    }

    @Test fun siteIsMadeFromADeepPageWhenTheRootWasNeverVisited() = assertEquals(
        listOf("https://www.github.com/", "https://www.github.com/apple/swift?tab=readme#top"),
        urls("git", page("https://www.github.com/apple/swift?tab=readme#top", "apple/swift", 9.0)),
    )

    /** The site made from a page keeps the page's scheme and port, and never its user or password. */
    @Test fun theSiteMadeKeepsThePortAndNoPassword() = assertEquals(
        "http://nas.example:8080/", urls("nas", page("http://me:word@nas.example:8080/photos?a=1#b", null, 1.0)).first(),
    )

    @Test fun onceThePathStartsTheBestMatchingPageWins() = assertEquals(
        "https://github.com/apple/swift-testing",
        urls(
            "github.com/apple/swift", page("https://github.com/", "GitHub", 50.0), page("https://github.com/apple/swift", "apple/swift", 10.0),
            page("https://github.com/apple/swift-testing", "swift-testing", 20.0),
        ).first(),
    )

    /** "news" gets the site of "news.example/git-tips"; "git" matches no host. */
    @Test fun textThatOnlyMatchesAPathIsNotASite() {
        val tips = page("https://news.example/git-tips", "Git tips", 50.0)
        assertEquals("https://news.example/", urls("news", tips).first())
        assertEquals(listOf("https://news.example/git-tips"), urls("git", tips))
    }

    @Test fun thePageLastPickedForThisInputComesFirst() = assertEquals(
        listOf("https://gist.github.com/me/notes", "https://github.com/", "https://gitlab.com/"),
        urls(
            "gi", page("https://github.com/", "GitHub", 50.0), page("https://gist.github.com/me/notes", "Notes", 1.0, adaptive = 1.9),
            page("https://gitlab.com/", "GitLab", 5.0, adaptive = 1.0),
        ),
    )

    @Test fun adaptiveUseSurvivesMergingVariants() = assertEquals(
        "https://other.example/a",
        urls(
            "ex", page("https://example.com/", "Example", 80.0), page("https://other.example/a", null, 1.0),
            page("http://other.example/a#x", null, null, adaptive = 2.0),
        ).first(),
    )

    @Test fun typedVisitsWeighMoreThanLinks() {
        val now = Instant.fromEpochSeconds(1_800_000_000)
        var linked: Double? = null
        repeat(3) { linked = Frecency.adding(now, VisitKind.Link.weight, linked) }
        val typed = Frecency.adding(now, VisitKind.Typed.weight, null)
        expect(typed > need(linked))
        expect(abs(Frecency.score(typed, now) - 4) < 1e-9)
    }
}
