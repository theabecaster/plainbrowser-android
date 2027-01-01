package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.downloadFormGrace
import com.plainbrowser.core.browsercore.downloadFormsKept
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PageRequestsTests {
    private val clock = TestTimeSource()
    private val requests = PageRequests(clock)

    @Test fun theLastRequestOfAnAddressCountsAndOnce() {
        requests.requested("https://a/f#x", "https://a/", isMainFrame = true)
        requests.requested("https://a/f", null, isMainFrame = false)
        val asked = requests.came("https://a/f#y")!!
        assertEquals("" to false, asked.referrer to asked.isMainFrame, "none was named")
        assertNull(requests.came("https://a/f"))
        assertNull(requests.came("https://a/other"))
    }

    /** Its next file under the same address is one that nobody saw. Another frame's is still to come. */
    @Test fun aFramesDocumentWasNoFile() {
        requests.requested("https://b/f", "", isMainFrame = false)
        requests.requested("https://b/odd", "", isMainFrame = false)
        requests.requested("https://b/g", "", isMainFrame = true)
        assertTrue(requests.mayBeAsked("https://b"))
        assertFalse(requests.mayBeAsked("https://c"))
        requests.frameHasNoFile("https://b/f#x")
        requests.frameHasNoFile("https://b/g")
        assertNull(requests.came("https://b/f"))
        assertNotNull(requests.came("https://b/odd"))
        assertFalse(requests.mayBeAsked("https://b"), "the page's own is none")
        assertNotNull(requests.came("https://b/g"))
    }

    /** The next document may say that nobody hears of it, and its link to the same address is a click of its own. */
    @Test fun theyGoWithTheirDocument() {
        fun asks() {
            requests.requested("https://a/frame", "https://old/", isMainFrame = false)
            requests.requested("https://a/page", "https://old/", isMainFrame = true)
        }
        asks()
        requests.pageCame("https://a/page#x")
        assertNull(requests.came("https://a/page"))
        assertNull(requests.came("https://a/frame"))
        asks()
        requests.endedWithoutPage()
        clock += FixedChoices.downloadFormGrace - 1.milliseconds
        assertNotNull(requests.came("https://a/page"), "the engine tells of the file after the end")
        requests.requested("https://a/page", "", isMainFrame = true)
        requests.endedWithoutPage()
        clock += FixedChoices.downloadFormGrace / 2
        requests.endedWithoutPage()
        clock += FixedChoices.downloadFormGrace / 2
        assertNull(requests.came("https://a/page"), "the end of another load gives it no more time")
        assertNotNull(requests.came("https://a/frame"), "the page is the same")
    }

    private fun referrer(address: String) = requests.came(address)?.run { referrer.takeUnless { isMainFrame } ?: "the page's: $referrer" }

    /** The word that a page is there comes later than what the page itself asks for. */
    @Test fun whatThePageItselfAskedForStays() {
        requests.requested("https://a/old", "https://old/", isMainFrame = false)
        requests.requested("https://a/page", "https://old/", isMainFrame = true)
        requests.requested("https://a/frame", "https://a/page", isMainFrame = false)
        requests.requested("https://a/file", "https://a/page", isMainFrame = true)
        requests.pageCame("https://a/page")
        assertEquals(listOf(null, null, "https://a/page", "the page's: https://a/page"), listOf("old", "page", "frame", "file").map { referrer("https://a/$it") })
    }

    /** A page that a server led to, one that was asked of nobody, and one that asked for itself once more: a frame's file stays a frame's, and names no page. */
    @Test fun aFrameStaysOneWhereThePagesOwnRequestIsNotKnown() {
        fun asks() {
            requests.requested("https://a/frame", "https://old/", isMainFrame = false)
            requests.requested("https://a/first", "https://old/", isMainFrame = true)
        }
        asks()
        requests.pageCame("https://a/page")
        assertEquals("" to null, referrer("https://a/frame") to referrer("https://a/first"))
        requests.requested("https://a/page", "https://old/", isMainFrame = true)
        requests.requested("https://a/frame", "https://a/page", isMainFrame = false)
        requests.requested("https://a/page", "https://a/page", isMainFrame = true)
        requests.pageCame("https://a/page")
        assertEquals("" to null, referrer("https://a/frame") to referrer("https://a/page"))
        // One whose load had ended says nothing of a second.
        asks()
        requests.requested("https://a/page", "https://old/", isMainFrame = true)
        requests.endedWithoutPage()
        requests.requested("https://a/page", "https://old/", isMainFrame = true)
        requests.pageCame("https://a/page")
        assertNull(referrer("https://a/frame"))
    }

    /** Scripts ask for answers all the time, and no file comes of it. */
    @Test fun aFrameAsksForADocumentWithBothMarks() {
        fun isOne(vararg headers: Pair<String, String>) = PageRequests.isOfADocument(headers.toMap()::get)
        val (upgrade, accept) = Pair("Upgrade-Insecure-Requests" to "1", "Accept" to "text/html,application/xhtml+xml,*/*;q=0.8")
        assertTrue(isOne(upgrade, accept))
        assertFalse(isOne(accept), "a script may say so too")
        assertFalse(isOne(upgrade))
        assertFalse(isOne(upgrade, "Accept" to "*/*, text/html"))
        assertFalse(isOne())
    }

    @Test fun theyAreNotKeptWithoutEnd() {
        repeat(FixedChoices.downloadFormsKept + 1) { requests.requested("https://a/$it", "", isMainFrame = true) }
        assertNull(requests.came("https://a/0"))
        assertNotNull(requests.came("https://a/1"))
    }
}
