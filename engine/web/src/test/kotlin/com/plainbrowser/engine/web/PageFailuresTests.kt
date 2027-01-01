package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.LoadFailure
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** docs/plan/02, "Certificate errors: what shows" and WE-023. What WebView says in each case, and in which order: `WebViewLoadFailureTests`. */
class PageFailuresTests {
    private val failures = PageFailures<String>()
    private val bad = "https://bad.example/"

    /** No page came. @param status 0: nobody answered */
    private fun endsWithout(navigation: String = "one", address: String = bad, status: Int = 0) = failures.ended(navigation, address, status, didCommit = false, isErrorPage = false)
    private fun reason() = failures.shown?.reason

    private fun failsWithAPage() {
        failures.started("one")
        failures.error("http://down.example/", LoadFailure.Refused)
        failures.ended("one", "http://down.example/", 0, didCommit = true, isErrorPage = true)
    }

    @Test fun anErrorPageSaysWhy() {
        failsWithAPage()
        assertEquals(PageFailure("http://down.example/", LoadFailure.Refused, isOverPage = false, number = 1), failures.shown)
    }

    /** One that never came lies over the page before. One that came has an entry of its own. */
    @Test fun aPageThatTheRulesStopped() {
        failures.refused(bad, isThere = false)
        assertEquals(PageFailure(bad, LoadFailure.BlockedByPlain, isOverPage = true, number = 1), failures.shown)
        assertTrue(failures.leave())
        assertNull(failures.shown)
        failures.started("one")
        failures.ended("one", bad, 403, didCommit = true, isErrorPage = false)
        failures.refused(bad, isThere = true)
        assertFalse(failures.leave())
        assertFalse(failures.error(bad, LoadFailure.Other), "it breaks off, and that is no news")
        assertEquals(LoadFailure.BlockedByPlain, reason())
    }

    /** A picture of the page before has a bad certificate meanwhile, and the stopped address had one too. */
    @Test fun theEndOfALoadThatWasStoppedSaysNothingElse() {
        failures.started("one")
        failures.certificate("https://picture.example/")
        failures.certificate(bad)
        failures.refused(bad, isThere = false)
        endsWithout(status = 302)
        assertEquals(PageFailure(bad, LoadFailure.BlockedByPlain, isOverPage = true, number = 1), failures.shown)
    }

    /** The engine may tell of the stopped one only now. */
    @Test fun aStartThatNobodyAnnouncedLeavesWhatIsSaidOfAStop() {
        for (isThere in listOf(true, false)) {
            failures.refused(bad, isThere)
            assertTrue(failures.isQuiet)
            failures.started("one")
            endsWithout()
            assertEquals(LoadFailure.BlockedByPlain, reason())
            assertTrue(failures.isQuiet)
        }
        assertTrue(failures.leave())
        assertFalse(failures.isQuiet)
    }

    /** The page under what is said has sent a form, or has loaded itself again. */
    @Test fun whatComesAfterAStopTakesItsPlace() {
        failures.refused(bad, isThere = false)
        failures.started("one")
        failures.ended("one", "https://a.example/", 200, didCommit = true, isErrorPage = false)
        assertNull(failures.shown)
        failures.refused(bad, isThere = false)
        failures.started("two")
        failures.certificate("https://shop.example/")
        endsWithout("two", "https://shop.example/")
        assertEquals(LoadFailure.NotPrivate, reason())
        assertFalse(failures.isQuiet)
    }

    @Test fun aBadPictureAfterAStopSaysNothing() {
        failures.refused(bad, isThere = false)
        failures.started("late")
        failures.certificate("https://picture.example/")
        endsWithout("late")
        assertEquals(LoadFailure.BlockedByPlain, reason())
    }

    /** What came in the place of an error page had a bad certificate. */
    @Test fun whatStandsForAnEntryIsNotLeft() {
        failures.started("one")
        failures.certificate(bad)
        endsWithout()
        assertFalse(failures.isOfPage, "the page before is whole")
        failures.standsForEntry()
        assertFalse(failures.leave())
        assertEquals(LoadFailure.NotPrivate, reason())
        assertTrue(failures.isOfPage)
    }

    /** The engine brought the page after all, in the moment in which Plain stopped it. */
    @Test fun nothingSaidStandsForNoEntry() {
        failures.started("one")
        failures.ended("one", bad, 200, didCommit = true, isErrorPage = false)
        failures.standsForEntry()
        assertNull(failures.shown)
        assertFalse(failures.isOfPage)
    }

    @Test fun anotherFailureIsNotQuiet() {
        failsWithAPage()
        assertFalse(failures.isQuiet)
    }

    /** The engine makes one of an error status without a page, and says no reason. */
    @Test fun anErrorPageWithoutAReason() {
        failures.started("one")
        failures.ended("one", bad, 404, didCommit = true, isErrorPage = true)
        assertEquals(LoadFailure.BadResponse, reason())
        failures.started("two")
        failures.error("https://other.example/", LoadFailure.Refused)
        failures.ended("two", bad, 0, didCommit = true, isErrorPage = true)
        assertEquals(LoadFailure.Other, reason(), "the reason of another address is none")
    }

    /** It stays under what loads next, or the engine's own page would show. */
    @Test fun anErrorPageStaysUntilAnotherPageComes() {
        failsWithAPage()
        failures.started("two")
        assertEquals(LoadFailure.Refused, reason())
        endsWithout("two", status = 204)
        assertEquals(LoadFailure.Refused, reason())
        failures.started("three")
        failures.ended("three", "http://down.example/", 200, didCommit = true, isErrorPage = false)
        assertNull(failures.shown)
    }

    /** As on the iPhone (`didFail`): the page that broke off is covered. The engine says so before the page is there or after it. */
    @Test fun aPageThatBreaksOffHasFailed() {
        failures.started("one")
        assertEquals(false, failures.error(bad, LoadFailure.BadResponse), "while it is on its way its end tells it")
        failures.ended("one", bad, 200, didCommit = true, isErrorPage = false)
        assertEquals(PageFailure(bad, LoadFailure.BadResponse, isOverPage = false, number = 1), failures.shown)
        failures.started("two")
        failures.ended("two", bad, 200, didCommit = true, isErrorPage = false)
        assertNull(failures.shown)
        assertEquals(false, failures.error("https://other.example/", LoadFailure.BadResponse))
        assertEquals(true, failures.error(bad, LoadFailure.NotAnswering))
        assertEquals(PageFailure(bad, LoadFailure.NotAnswering, isOverPage = false, number = 2), failures.shown)
    }

    /** What is said of the next load takes the place of what was said of the page, which has failed all the same. */
    @Test fun aPageThatFailedStaysOneUntilAnotherComes() {
        for (way in listOf("broke off", "an error page", "stopped")) {
            failures.started("one")
            failures.ended("one", bad, 200, didCommit = true, isErrorPage = way == "an error page")
            if (way == "broke off") assertTrue(failures.error(bad, LoadFailure.NotAnswering))
            if (way == "stopped") failures.refused(bad, isThere = true)
            assertTrue(failures.isOfPage, way)
            failures.started("two")
            failures.certificate("https://other.example/")
            endsWithout("two", "https://other.example/")
            assertEquals(true, failures.shown?.isOverPage, way)
            assertTrue(failures.isOfPage, "$way: and another load after it")
            failures.started("three")
            assertTrue(failures.isOfPage, "$way: while the next one comes")
            failures.ended("three", bad, 200, didCommit = true, isErrorPage = false)
            assertFalse(failures.isOfPage, "$way: another page is there")
        }
        failures.refused(bad, isThere = false)
        assertFalse(failures.isOfPage, "the page before is as it was")
    }

    @Test fun aPageWithEverythingOnItFailsNoMore() {
        failures.started("one")
        failures.ended("one", bad, 200, didCommit = true, isErrorPage = false)
        failures.read()
        assertEquals(false, failures.error(bad, LoadFailure.NotAnswering))
        assertNull(failures.shown)
    }

    @Test fun aBadCertificateIsToldOverThePageBefore() {
        failures.started("one")
        failures.certificate(bad)
        assertNull(failures.shown, "while it is open nothing is decided")
        endsWithout()
        assertEquals(PageFailure(bad, LoadFailure.NotPrivate, isOverPage = true, number = 1), failures.shown)
        failures.started("two")
        assertNull(failures.shown, "the page before is there while the next one comes")
    }

    @Test fun aRedirectToABadCertificate() {
        failures.started("one")
        failures.certificate(bad)
        endsWithout(status = 302)
        assertEquals(LoadFailure.NotPrivate, reason())
    }

    /** Somebody at another address had a bad certificate, and the main frame came to nothing: no word about its connection. */
    @Test fun aBadCertificateElsewhere() {
        failures.started("one")
        failures.certificate("https://picture.example/a.png")
        endsWithout()
        assertEquals(LoadFailure.Other, reason())
        failures.started("two")
        failures.certificate("https://picture.example/a.png")
        failures.certificate(bad)
        failures.certificate("https://picture.example/b.png")
        endsWithout("two")
        assertEquals(LoadFailure.NotPrivate, reason(), "its own is one of them")
    }

    @Test fun anAnswerWithoutAPageIsNoFailure() {
        for (status in listOf(204, 200)) {
            failures.started("one")
            failures.certificate(bad)
            endsWithout(status = status)
            assertNull(failures.shown, "$status")
        }
    }

    @Test fun aLoadThatWasStoppedOrReplacedIsNoFailure() {
        failures.started("one")
        failures.certificate(bad)
        failures.command()
        endsWithout()
        assertNull(failures.shown, "stopped")
        failures.started("two")
        failures.certificate(bad)
        failures.started("three")
        endsWithout("two")
        assertNull(failures.shown, "another one is on its way")
        endsWithout("three")
        assertNull(failures.shown, "and the note was not of that one")
    }

    @Test fun aPictureOnAPageThatIsThere() {
        failures.certificate(bad)
        failures.started("one")
        endsWithout()
        assertNull(failures.shown)
    }

    /** Back, as after a stop: the page that is still there shows again. */
    @Test fun thePersonLeavesIt() {
        failures.started("one")
        failures.certificate(bad)
        endsWithout()
        assertEquals(true, failures.leave())
        assertNull(failures.shown)
        failsWithAPage()
        assertEquals(false, failures.leave(), "that page is an entry of its own")
        assertEquals(LoadFailure.Refused, reason())
        assertEquals(2, failures.shown?.number, "each one counts: tried again, the same comes out")
    }
}
