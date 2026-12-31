package com.plainbrowser.core.browsercore

import com.plainbrowser.core.browsercore.LinkTracking.Use
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

/** Link tracking parameters (DA-108; BrowserCoreTests/LinkTrackingTests.swift). */
class LinkTrackingTests {
    private fun check(expected: String, url: String, use: Use = Use.Sharing) = assertEquals(expected, LinkTracking.cleaned(url, use), url)

    @Test fun sharingRemovesClickIdsCampaignTagsAndKeepsTheRest() {
        check("https://example.com/a?id=7", "https://example.com/a?id=7&utm_source=news&utm_medium=email&fbclid=AbC")
        check("https://example.com/?q=plain+browser#top", "https://example.com/?gclid=1&q=plain+browser&mc_cid=2&mc_eid=3#top")
        // Every tracked name: nothing left, and no bare "?".
        check("https://example.com/path", "https://example.com/path?utm_campaign=x&msclkid=y")
        check("https://example.com/path#frag", "https://example.com/path?utm_campaign=x#frag")
    }

    @Test fun navigationRemovesOnlyAdClickIds() {
        check("https://shop.example/item?utm_source=ad&color=red", "https://shop.example/item?utm_source=ad&gclid=Cj0K&color=red", Use.Navigation)
        check("https://example.com/?utm_source=x", "https://example.com/?utm_source=x", Use.Navigation)
        // Unsubscribe and preference pages, and deep links, load with their identifiers.
        for (page in listOf(
            "https://hs-123.hubspot.com/hs/manage-preferences/unsubscribe-all?_hsenc=p2A&_hsmi=987",
            "https://example.us1.list-manage.com/unsubscribe?u=abc&id=def&mc_eid=123",
            "https://unsubscribe.mailerlite.com/unsubscribe/1?ml_subscriber=4&ml_subscriber_hash=de",
            "https://example.app.link/route?_branch_match_id=123",
        )) check(page, page, Use.Navigation)
        // Shared, they go: they would name the person to everyone who opens the link.
        check("https://example.us1.list-manage.com/unsubscribe?u=abc", "https://example.us1.list-manage.com/unsubscribe?u=abc&mc_eid=123")
    }

    @Test fun untouchedAddressesComeBackAsTheyWere() {
        for (url in listOf(
            "https://example.com/", "https://example.com/?q=a%20b&x=%2F", "https://example.com/?utm=1&utm_=2", "https://example.com/?&&",
            "http://localhost:8080/?id=1", "mailto:a@b.c?subject=utm_source", "https://example.com/#utm_source=x", "file:///tmp/a?fbclid=1",
        )) assertSame(url, LinkTracking.cleaned(url, Use.Sharing), url)
    }

    @Test fun otherParametersKeepTheirExactEncodingAndOrder() =
        check("https://example.com/s?q=%E2%9C%93+ok&b=a%26b&a=", "https://example.com/s?q=%E2%9C%93+ok&fbclid=1&b=a%26b&a=")

    /** Names match exactly as the lists write them (decoded): a site's own `GCLID` stays. */
    @Test fun namesMatchExactlyAsListed() {
        check("https://example.com/?UTM_Source=x&FBCLID=1&keep=1", "https://example.com/?UTM_Source=x&FBCLID=1&hsCtaTracking=2&keep=1")
        check("https://example.com/?GCLID=1", "https://example.com/?GCLID=1&gclid=2", Use.Navigation)
        check("https://example.com/?keep=1", "https://example.com/?utm%5Fsource=x&keep=1")
    }

    /** Only Google Analytics' own `utm_` names: a map's `utm_zone` is a place, not a campaign. */
    @Test fun onlyTheListedCampaignNamesGo() {
        check(
            "https://maps.example.com/convert?utm_zone=18N&utm_easting=585628",
            "https://maps.example.com/convert?utm_zone=18N&utm_easting=585628&utm_source=x",
        )
        check("https://example.com/", "https://example.com/?utm_social-type=x&utm_id=1&utm_reader=2")
    }

    /** A signed address is never changed: its signature covers the query as written. */
    @Test fun signedAddressesStayWhole() {
        for (signed in listOf(
            "https://example.test/download?file=report&gclid=abc&signature=S",
            "https://bucket.s3.amazonaws.com/f.pdf?X-Amz-Algorithm=A&fbclid=abc&X-Amz-Signature=dead",
            "https://storage.googleapis.com/b/f?utm_source=app&X-Goog-Signature=beef",
            "https://api.example.com/cb?oauth_signature=x&fbclid=1",
            "https://d1.cloudfront.net/f?Expires=1&Signature=s&Key-Pair-Id=k&utm_source=x",
            "https://example.blob.core.windows.net/c/f?sv=1&sig=abc&utm_source=x",
            "https://example.com/reset?token=abc&utm_source=mail",
        )) {
            check(signed, signed)
            check(signed, signed, Use.Navigation)
        }
    }

    /** A relative address is left whole; a host's trailing dot is the same site. */
    @Test fun relativeAddressesAndTrailingDots() {
        check("/watch?v=1&fbclid=abc", "/watch?v=1&fbclid=abc", Use.Navigation)
        check("//example.com/watch?v=1&fbclid=abc", "//example.com/watch?v=1&fbclid=abc", Use.Navigation)
        check("https://youtube.com./watch?v=1", "https://youtube.com./watch?v=1&si=abc")
        check("https://example.com/", "https://example.com/?&fbclid=1")
    }

    @Test fun shareIdsGoOnlyOnTheirOwnSites() {
        check("https://youtu.be/dQw4w9WgXcQ?t=42", "https://youtu.be/dQw4w9WgXcQ?si=abc&t=42")
        check("https://www.youtube.com/watch?v=1", "https://www.youtube.com/watch?v=1&si=abc")
        check("https://m.youtube.com/watch?v=1", "https://m.youtube.com/watch?v=1&si=abc")
        check("https://open.spotify.com/track/1", "https://open.spotify.com/track/1?si=abc")
        check("https://www.instagram.com/reel/x/", "https://www.instagram.com/reel/x/?igsh=abc")
        // `si` is any site's own name elsewhere, and on a name that only ends like one of them.
        check("https://example.com/?si=abc", "https://example.com/?si=abc")
        check("https://notyoutube.com/?si=abc", "https://notyoutube.com/?si=abc")
        // And never on a navigation.
        check("https://youtu.be/x?si=abc", "https://youtu.be/x?si=abc", Use.Navigation)
    }

    /** Marketo's unsubscribe and preference pages need `mkt_tok`. */
    @Test fun marketoTokensStay() {
        val page = "https://go.example.com/index.php/email/emailWebview?mkt_tok=abc"
        check(page, page)
    }

    @Test fun isTrackedSaysWhetherAnythingWouldGo() {
        expect(LinkTracking.isTracked("https://a.example/?fbclid=1", Use.Navigation))
        expect(!LinkTracking.isTracked("https://a.example/?utm_source=1", Use.Navigation))
        expect(LinkTracking.isTracked("https://a.example/?utm_source=1", Use.Sharing))
    }
}
