package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.PageEntry
import com.plainbrowser.core.browsercore.PageEntry.Kind
import com.plainbrowser.engine.web.TabHistory.Step
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Each letter is a page. A capital one answered a form, and a digit has an address that nobody can load. */
class TabHistoryTests {
    private fun address(page: Char) = if (page.isDigit()) "blob:https://a/$page" else "https://$page/"
    private fun kind(page: Char) = when { page.isDigit() -> Kind.Local; page.isUpperCase() -> Kind.Form; else -> Kind.Page }
    private fun stored(pages: String, current: Int) = TabHistory(pages.map { PageEntry(address(it), "Title $it", kind(it)) }, current)

    /** The engine's list, without a word of what a page is. */
    private fun TabHistory.has(pages: String, index: Int) = engineHas(told(pages), index)
    private fun told(pages: String) = pages.map { PageHistory.Entry("Title $it", address(it)) }

    private val TabHistory.pages get() = entries.joinToString("") { it.address.trimEnd('/').takeLast(1) } + " $current"
    private val TabHistory.kinds get() = entries.map { it.kind }

    /** The page that was loaded by its address is there, and the engine has let go of all but it. */
    private fun TabHistory.lands(page: Char) {
        assertTrue(landed(told("$page"), 0), "the engine is told to empty its list")
        has("$page", 0)
    }

    @Test fun theEnginesOwnListIsAllThereIsAtFirst() {
        val list = TabHistory()
        assertFalse(list.canGoBack || list.canGoForward)
        list.has("a", 0)
        list.has("ab", 1)
        assertEquals("ab 1", list.pages)
        assertEquals(Step.Engine(-1), list.step(-1))
        assertEquals("ab 1", list.pages, "the engine says when it is there")
        list.has("ab", 0)
        assertTrue(list.canGoForward && !list.canGoBack)
        assertNull(list.step(-1))
        assertNull(list.step(2))
    }

    @Test fun aNewPageCutsOffWhatWasAhead() {
        val list = TabHistory()
        list.has("abc", 2)
        list.has("abc", 0)
        list.has("ax", 1)
        assertEquals("ax 1", list.pages)
    }

    @Test fun afterARestoreOnlyThePageItselfIsTheEngines() {
        val list = stored("abcde", 4)
        assertEquals(Step.Load("https://e/"), list.step(0))
        list.lands('e')
        assertEquals("abcde 4", list.pages)
        assertEquals(Step.Load("https://d/"), list.step(-1))
        assertEquals("abcde 3", list.pages, "the place moves at once, also if the load comes to nothing")
        list.lands('d')
        assertEquals(Step.Load("https://e/"), list.step(1))
    }

    /** The engine has not let go of an older page, and goes back to it. Nobody tells what that was. */
    @Test fun whatCannotBePlacedCountsAsAForms() {
        for ((older, pages) in listOf('b' to "abc 1", 'x' to "abcx 3")) {
            val list = stored("abc", 2)
            list.step(0)
            assertTrue(list.landed(told("${older}c"), 1))
            list.has("${older}c", 1)
            list.has("${older}c", 0)
            assertEquals(pages, list.pages)
            assertEquals(Kind.Form, list.kinds[list.current])
        }
    }

    @Test fun aPageOfAFormIsNeverLoaded() {
        val list = stored("abCde", 4)
        list.step(0)
        list.lands('e')
        assertEquals(Step.Form, list.step(-2))
        assertEquals("abCde 2", list.pages)
        assertFalse(list.landed(told("b"), 0), "nothing was asked of the engine")
        assertEquals(Step.Load("https://b/"), list.step(-1))
        list.lands('b')
        list.has("bx", 1)
        assertEquals("abx 2", list.pages)
    }

    @Test fun aPageWithoutAnAddressIsGone() {
        val list = stored("a1c", 2)
        assertEquals(Step.Gone, list.step(-1))
        assertEquals(Step.Load("https://c/"), list.step(1))
    }

    @Test fun aNewPageFromTheMiddleCutsOffWhatIsPastTheEnginesList() {
        val list = stored("abcde", 1)
        list.step(0)
        list.lands('b')
        assertTrue(list.canGoForward)
        list.has("bx", 1)
        assertEquals("abx 2", list.pages)
        assertEquals(Step.Engine(-1), list.step(-1))
        assertEquals(Step.Load("https://a/"), list.step(-2))
    }

    @Test fun aLoadWhileAPageWithoutAViewStandsThereCutsOffTheRest() {
        val list = stored("abCde", 2)
        assertEquals(Step.Form, list.step(0))
        list.goesOn()
        assertEquals("abCde 2", list.pages, "until the page is there")
        list.lands('x')
        assertEquals("abCx 3", list.pages)
    }

    @Test fun aPageThatRewritesItsEntryKeepsWhatIsAhead() {
        val list = stored("abc", 1)
        list.step(0)
        list.lands('b')
        list.has("x", 0)
        assertEquals("axc 1", list.pages)
    }

    @Test fun theEnginesWordBeforeThePageIsThereCountsForNothing() {
        val list = stored("abc", 1)
        list.step(0)
        list.has("z", 0)
        list.has("zy", 1)
        assertEquals("abc 1", list.pages)
        assertTrue(list.landed(told("zb"), 1))
        list.has("zb", 1)
        assertEquals("abc 1", list.pages, "the engine still has more than that page")
        list.has("b", 0)
        assertEquals(Step.Load("https://a/"), list.step(-1))
    }

    @Test fun whatIsAFormStaysOne() {
        val list = TabHistory()
        list.has("ab", 1)
        list.cameIn("https://a/", isForm = true)
        assertEquals(listOf(Kind.Page, Kind.Page), list.kinds, "that is not the page that is there")
        list.cameIn("https://b/", isForm = true)
        list.has("abc", 2)
        list.has("abc", 1)
        assertEquals(listOf(Kind.Page, Kind.Form, Kind.Page), list.kinds)
        assertEquals(Step.Engine(0), list.step(0), "while the engine has the page it is the engine's")
    }

    @Test fun anOrdinaryPageInThePlaceOfAFormsIsNoForm() {
        val list = TabHistory()
        list.has("ab", 1)
        list.cameIn("https://b/", isForm = true)
        list.has("ab", 1)
        assertEquals(listOf(Kind.Page, Kind.Form), list.kinds, "no page came")
        list.cameIn("https://b/", isForm = false)
        assertEquals(listOf(Kind.Page, Kind.Page), list.kinds)
    }

    @Test fun aFormWithoutItsAnswerStaysThatWhereverItMovesTo() {
        val list = stored("a".repeat(100), 99)
        list.step(0)
        list.lands('a')
        list.has("ab", 1)
        list.cameIn("https://b/", isForm = true, hasFailed = true)
        assertTrue(list.isUnanswered(0))
        list.has("abc", 2)
        assertEquals(100, list.entries.size, "the first ones went")
        assertTrue(list.isUnanswered(-1))
        assertFalse(list.isUnanswered(0))
    }

    /** One that the page before adds inside itself. */
    @Test fun whatTakesThePlaceOfAFormLacksNoAnswer() {
        val list = TabHistory()
        list.has("ab", 1)
        list.cameIn("https://b/", isForm = true, hasFailed = true)
        list.has("ab", 0)
        assertTrue(list.isUnanswered(1))
        list.has("ad", 1)
        assertFalse(list.isUnanswered(0))
    }

    @Test fun aFormThatRewritesItsAddressStaysOneAndThePageItAddsIsNone() {
        val list = TabHistory()
        list.has("ab", 1)
        list.cameIn("https://b/", isForm = true)
        list.has("ax", 1)
        assertEquals(listOf(Kind.Page, Kind.Form), list.kinds)
        list.has("axy", 2)
        assertEquals(listOf(Kind.Page, Kind.Form, Kind.Page), list.kinds)
        list.has("axy", 0)
        list.has("az", 1)
        assertEquals(listOf(Kind.Page, Kind.Page), list.kinds, "another page in its place")
    }

    @Test fun aLoadThatComesToNothingLeavesNoPlaceForTheNext() {
        val list = stored("aBc", 1)
        list.goesOn()
        assertTrue(list.cameToNothing())
        assertFalse(list.isNext)
        assertFalse(list.cameToNothing(), "it was told already")
        list.goesOn()
        list.engineHasGone()
        assertFalse(list.isNext, "it went with its view")
    }

    @Test fun aSecondPageOfTheSameAddressIsNoForm() {
        val list = TabHistory()
        list.has("b", 0)
        list.cameIn("https://b/", isForm = true)
        list.has("bb", 1)
        assertEquals(listOf(Kind.Form, Kind.Page), list.kinds)
        list.has("bab", 2)
        list.cameIn("https://b/", isForm = true)
        assertEquals(listOf(Kind.Form, Kind.Page, Kind.Form), list.kinds)
        val other = TabHistory()
        other.has("bab", 2)
        other.cameIn("https://b/", isForm = true)
        assertEquals(listOf(Kind.Page, Kind.Page, Kind.Form), other.kinds)
    }

    @Test fun aPageThatFailedKeepsItsTitle() {
        val list = TabHistory()
        list.has("ab", 1)
        list.engineHas(listOf(PageHistory.Entry("Title a", "https://a/"), PageHistory.Entry("", "https://b/")), 1)
        assertEquals("Title b", list.here!!.title)
        list.engineHas(listOf(PageHistory.Entry("Title a", "https://a/"), PageHistory.Entry("", "https://c/")), 1)
        assertNull(list.here!!.title?.ifEmpty { null }, "that was another page's")
    }

    @Test fun anAddressThatNobodyCanLoadIsLocal() {
        val list = TabHistory()
        list.has("a1", 1)
        assertEquals(listOf(Kind.Page, Kind.Local), list.kinds)
    }

    @Test fun aFullListOfTheEnginesHandsItsFirstPageOver() {
        val list = TabHistory()
        val pages = (0 until 50).map { 'a' + it % 26 }.joinToString("")
        list.has(pages, 49)
        list.cameIn(address(pages[49]), isForm = true)
        list.has(pages.drop(1) + "z", 49)
        assertEquals(51, list.entries.size)
        assertEquals("https://a/", list.entries[0].address)
        assertEquals(Kind.Form, list.entries[49].kind)
        assertEquals(50, list.current)
        assertEquals(Step.Load("https://a/"), list.step(-50))
    }

    /** Nobody can tell whether the first page was dropped for the new one, or the new one took the place of the last. */
    @Test fun inAFullListOfOneAddressAFormIsNeverAPage() {
        val list = TabHistory()
        val pages = "b".repeat(50)
        list.has(pages, 49)
        list.cameIn(address('b'), isForm = true)
        assertEquals(listOf(49), list.forms)
        list.has(pages, 49)
        list.cameIn(address('b'), isForm = false)
        assertEquals(listOf(48), list.forms)
        list.has(pages, 49)
        list.cameIn(address('b'), isForm = false)
        assertEquals(listOf(47, 48), list.forms)
        list.has(pages, 48)
        assertEquals(listOf(47, 48), list.forms, "a step back drops nothing")
        assertEquals(50, list.entries.size)
    }

    @Test fun onlyAFullListOfOneAddressIsInDoubt() {
        for (pages in listOf("b".repeat(49), "a" + "b".repeat(49))) {
            val list = TabHistory()
            list.has(pages, pages.lastIndex)
            list.cameIn(address('b'), isForm = true)
            list.has(pages, pages.lastIndex)
            assertEquals(listOf(pages.lastIndex), list.forms)
        }
    }

    private val TabHistory.forms get() = kinds.indices.filter { kinds[it] == Kind.Form }

    @Test fun theListEndsAtAHundred() {
        val list = stored("a".repeat(100), 99)
        list.step(0)
        list.lands('a')
        list.has("ab", 1)
        assertEquals(100, list.entries.size)
        assertEquals("https://b/", list.entries[99].address)
        assertEquals(99, list.current)
        assertEquals(Step.Engine(-1), list.step(-1))
        assertEquals(Step.Load("https://a/"), list.step(-2))
    }

    @Test fun aStoredPlaceThatIsNoneIsTheLast() {
        assertEquals("ab 1", stored("ab", 7).pages)
        assertEquals(" -1", stored("", 0).pages)
    }

    @Test fun aStepThatComesToNothingLeavesTheTabWhereItWas() {
        val list = stored("abcde", 4)
        list.step(0)
        list.lands('e')
        list.step(-1)
        list.step(-1)
        assertEquals("abcde 2", list.pages)
        assertTrue(list.cameToNothing())
        assertEquals("abcde 4", list.pages)
        assertFalse(list.cameToNothing(), "it was told already")
        list.has("ex", 1)
        assertEquals("abcdex 5", list.pages, "the engine still has its page")
    }

    @Test fun anotherPageInPlaceOfAStepComesBehindTheOneOnScreen() {
        val list = stored("abc", 2)
        list.step(0)
        list.lands('c')
        list.step(-2)
        list.goesOn()
        list.has("cx", 1)
        assertEquals("abcx 3", list.pages)
    }

    @Test fun backWhereTheEngineWillNotGoLoadsItsFirstPage() {
        val list = stored("abc", 2)
        list.step(0)
        list.lands('c')
        assertNull(list.toFirstOfTheEngine())
        list.has("cde", 2)
        assertEquals(Step.Load("https://c/"), list.toFirstOfTheEngine())
        assertEquals("abcde 2", list.pages)
    }

    @Test fun whatTheEngineDoesNotHaveIsListedNearestFirst() {
        val list = stored("abcde", 2)
        fun rows(forward: Boolean, limit: Int = 9) = list.beyond(forward, limit).map { "${it.offset} ${it.title}" }
        assertEquals(listOf("-1 Title b", "-2 Title a"), rows(forward = false))
        list.step(0)
        list.lands('c')
        assertEquals(listOf("1 Title d", "2 Title e"), rows(forward = true))
        assertEquals(listOf("1 Title d"), rows(forward = true, limit = 1))
        val row = list.beyond(forward = false, 9).last()
        assertTrue(list.has(row))
        list.has("cx", 1)
        assertEquals(listOf("-2 Title b", "-3 Title a"), rows(forward = false), "the engine has the one between")
        assertEquals(emptyList<String>(), rows(forward = true))
        assertFalse(list.has(row), "another page is two steps back now")
    }

    /** Such an address brings nothing back, so it is no page to ask for. */
    @Test fun aPageThatAFormsPagePutInItsPlaceIsNoFormAndNoAddress() {
        val list = TabHistory()
        list.engineHas(listOf(PageHistory.Entry("", "https://a/")), 0)
        list.cameIn("https://a/", isForm = true)
        for ((address, kind) in listOf("blob:https://a/1" to PageEntry.Kind.Local, "https://b/" to PageEntry.Kind.Page)) {
            list.engineHas(listOf(PageHistory.Entry("", address)), 0)
            list.cameIn(address, isForm = false)
            assertEquals(kind, list.here?.kind)
        }
    }

    /** The list is as long as before, and another page stands where the form's was. */
    @Test fun aPageAfterTheOneBeforeAFormIsNoForm() {
        val list = TabHistory()
        list.has("ab", 1)
        list.cameIn(address('b'), isForm = true)
        list.has("ab", 0)
        list.has("ac", 1)
        assertEquals(listOf(Kind.Page, Kind.Page), list.kinds)
    }

    @Test fun aLoadThatHadLandedEndsWithItsView() {
        val list = stored("ab", 1)
        list.goesOn()
        list.lands('x')
        list.engineHasGone()
        assertFalse(list.isNext)
        list.step(0)
        list.lands('x')
        assertEquals("abx 2", list.pages)
    }

    @Test fun anEngineThatDiedLeavesTheList() {
        val list = TabHistory()
        list.has("abc", 1)
        list.engineHasGone()
        assertEquals("abc 1", list.pages)
        assertEquals(Step.Load("https://b/"), list.step(0))
        list.lands('b')
        assertEquals(Step.Load("https://c/"), list.step(1))
    }

    @Test fun whatComesBeforeThePageOfAStepGoesToTheListAsItStands() {
        val list = stored("abcd", 3)
        list.step(0)
        list.lands('d')
        assertEquals(Step.Load("https://c/"), list.step(-1))
        list.has("dx", 1)
        list.cameIn(address('x'), isForm = true)
        assertEquals("abcdx 2", list.pages, "the step is still on its way")
        assertEquals(4, list.place)
        assertTrue(list.cameToNothing())
        assertEquals("abcdx 4", list.pages)
        assertEquals(listOf(4), list.forms)
    }

    @Test fun aStepToAPageThatWasCutOffMeanwhileBringsANewOne() {
        val list = stored("abcd", 1)
        list.step(0)
        list.lands('b')
        list.step(2)
        val mark = list.mark(0)
        list.has("bx", 1)
        assertEquals("abx 2", list.pages)
        assertFalse(list.lands(mark, told("bxd"), 2), "it is none of the list any more")
        list.has("bxd", 2)
        assertEquals("abxd 3", list.pages)
    }

    /** The place of an entry and its address are those of a neighbour once the list was cut. */
    @Test fun aStepIsToOneEntryAlsoWhenTheListIsCutAtItsFront() {
        for ((by, place) in listOf(-99 to null, -98 to 0)) {
            val list = stored("a".repeat(100), 99)
            list.step(0)
            list.lands('a')
            list.step(by)
            list.has("ab", 1)
            assertEquals(place ?: 99, list.current, "$by")
        }
    }
}
