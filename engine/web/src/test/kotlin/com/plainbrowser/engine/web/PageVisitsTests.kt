package com.plainbrowser.engine.web

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The cases of the iPhone's `PoolTests`, and what WebView does otherwise: an entry for a page that failed. */
class PageVisitsTests {
    private val told = mutableListOf<String>()
    private val visits = PageVisits({ address, title -> told += "$address [$title]" }, { address, title -> told += "$address is now [$title]" })
    private val entries = HashMap<String, Any>()

    /** Each [entry] is one of the list. */
    private fun came(entry: String, address: String = entry, isAnother: Boolean = true, isInside: Boolean = false, isLoading: Boolean = false, hasFailed: Boolean = false) =
        visits.came(entries.getOrPut(entry) { Any() }, address, isAnother, isInside, isLoading, hasFailed)

    private fun look(title: String = "", isLoading: Boolean = false, isLeaving: Boolean = false) = visits.look(title, isLoading, isLeaving)

    private fun heard() = told.toList().also { told.clear() }

    /** A page that comes and is all there. */
    private fun opens(entry: String, title: String = "") {
        came(entry)
        look(title)
    }

    @Test fun aPageIsToldOnceWhenItsLoadEnds() {
        came("a")
        look("A", isLoading = true)
        assertEquals(emptyList<String>(), heard())
        repeat(2) { look("A") }
        assertEquals(listOf("a [A]"), heard())
    }

    @Test fun aLaterTitleNamesIt() {
        opens("a")
        look("A")
        look("A")
        look("")
        assertEquals(listOf("a []", "a is now [A]"), heard())
        look("B", isLeaving = true)
        assertEquals(emptyList<String>(), heard(), "it may be the next page's")
    }

    @Test fun aPageLeftBeforeItWasThereIsNone() {
        came("a")
        look("A", isLoading = true)
        opens("b", "B")
        assertEquals(listOf("b [B]"), heard())
    }

    @Test fun anotherAddressInsideAPageIsAVisit() {
        opens("a", "A")
        came("two", "a?two", isInside = true)
        look("A")
        assertEquals(listOf("a [A]", "a?two [A]"), heard())
    }

    /** As on the iPhone, where the load of the page speaks for it. */
    @Test fun aPageThatMovesOnWhileItLoadsIsOneVisit() {
        came("a")
        came("two", "a?two", isInside = true, isLoading = true)
        came("part", "a?two#part", isInside = true, isLoading = true)
        look("A")
        assertEquals(listOf("a?two#part [A]"), heard())
    }

    @Test fun aRewrittenEntryAPlaceInThePageAndAReloadAreNone() {
        opens("a")
        came("a", "a?three", isAnother = false, isInside = true)
        look()
        came("part", "a?three#here", isInside = true)
        look()
        came("part", "a?four", isAnother = false, isInside = true)
        look()
        came("part", "a?four", isAnother = false)
        look()
        assertEquals(listOf("a []"), heard())
    }

    @Test fun backIsAVisitAgain() {
        opens("a")
        opens("b")
        opens("a")
        assertEquals(listOf("a []", "b []", "a []"), heard())
    }

    @Test fun aPageThatFailedIsNoneUntilItComes() {
        opens("a", "A")
        came("b", hasFailed = true)
        look("Webpage not available")
        assertEquals(listOf("a [A]"), heard())
        came("b", isAnother = false)
        look("B")
        assertEquals(listOf("b [B]"), heard())
    }

    /** On the iPhone the page before never left. */
    @Test fun backFromAPageThatFailedIsNone() {
        opens("a", "A")
        came("b", hasFailed = true)
        look()
        opens("a", "A")
        assertEquals(listOf("a [A]"), heard())
    }

    @Test fun aReloadThatFailedAndThenWorksIsNone() {
        opens("a", "A")
        came("a", isAnother = false, hasFailed = true)
        look("Webpage not available")
        came("a", isAnother = false)
        look("A")
        assertEquals(listOf("a [A]"), heard())
    }

    @Test fun aPageThatIsBroughtBackIsNone() {
        visits.asked(isReturn = true)
        came("a", hasFailed = true)
        look()
        came("a", isAnother = false)
        look("A")
        assertEquals(emptyList<String>(), heard().filter { "is now" !in it })
        opens("b")
        assertEquals(listOf("b []"), heard(), "and what follows is")
    }

    @Test fun aPageThatWasToComeBackAndIsReplacedIsAVisit() {
        visits.asked(isReturn = true)
        visits.asked(isReturn = false)
        opens("b")
        assertEquals(listOf("b []"), heard())
    }
}
