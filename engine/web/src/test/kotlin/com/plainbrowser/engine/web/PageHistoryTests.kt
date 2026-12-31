package com.plainbrowser.engine.web

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Each letter is a page. The engine gives no more than titles and addresses, and never says which entry is which. */
class PageHistoryTests {
    private val history = PageHistory()

    private fun read(pages: String, current: Int, isMove: Boolean = false) = history.read(pages.map { PageHistory.Entry("Title $it", "https://$it/") }, current, isMove)
    private fun look(pages: String, current: Int) = history.look(pages.map { PageHistory.Entry("Title $it", "https://$it/") }, current)
    private fun step(offset: Int) = history.steps(forward = offset > 0, limit = 99).single { it.offset == offset }

    @Test fun theNearestComesFirst() {
        read("abcde", 2)
        assertEquals(listOf("-1 Title b https://b/", "-2 Title a https://a/"), history.steps(forward = false, limit = 15).map { "${it.offset} ${it.title} ${it.address}" })
        assertEquals(listOf("1 Title d https://d/", "2 Title e https://e/"), history.steps(forward = true, limit = 15).map { "${it.offset} ${it.title} ${it.address}" })
    }

    @Test fun noMoreThanTheMenuTakes() {
        read("abcde", 4)
        assertEquals(listOf(-1, -2), history.steps(forward = false, limit = 2).map { it.offset })
        read("abcde", 0, isMove = true)
        assertEquals(listOf(1, 2), history.steps(forward = true, limit = 2).map { it.offset })
    }

    @Test fun aViewWithoutAPageHasNone() {
        assertEquals(0, history.steps(forward = false, limit = 15).size)
        read("", -1)
        assertEquals(0, history.steps(forward = false, limit = 15).size + history.steps(forward = true, limit = 15).size)
    }

    @Test fun aRowOfAListThatStaysIsThere() {
        read("abc", 1)
        val (back, forward) = step(-1) to step(1)
        look("abc", 1)
        assertTrue(history.has(back) && history.has(forward))
    }

    @Test fun aMoveInTheListLeavesNoRowInItsPlace() {
        read("abc", 2)
        val row = step(-1)
        read("abc", 1, isMove = true)
        assertFalse(history.has(row))
        read("abc", 2, isMove = true)
        assertTrue(history.has(row), "the same page, and as far away as it was")
    }

    @Test fun aNewPageMovesThemAll() {
        read("ab", 1)
        val row = step(-1)
        read("abc", 2)
        assertFalse(history.has(row))
        assertFalse(history.has(HistoryStep("Title a", "https://a/", -2, step(-1).entry)))
    }

    @Test fun aStepForwardKeepsThePagesAhead() {
        read("abc", 0)
        val row = step(2)
        read("abc", 1, isMove = true)
        assertEquals(row.entry, step(1).entry)
    }

    @Test fun aLinkKeepsThePageItWasOn() {
        read("ab", 1)
        val row = step(-1)
        read("ab", 0, isMove = true)
        read("ac", 1)
        assertTrue(history.has(row), "one step back, as before")
    }

    @Test fun aShortListIsNeverFull() {
        read("aaa", 2)
        val row = step(-2)
        read("aax", 2)
        assertTrue(history.has(row))
    }

    /** A frame may have gone back and on to another page, with no word and nothing to see in the list. */
    @Test fun aRowThatMayHaveBecomeAnotherIsNotOffered() {
        read("zaaa", 3)
        assertEquals(listOf(-2, -3), history.steps(forward = false, limit = 99).map { it.offset }, "the first of them cannot be replaced from inside")
        assertEquals(listOf(-2), history.steps(forward = false, limit = 1).map { it.offset }, "the menu is filled with those that can be opened")
        read("zaaa", 1, isMove = true)
        assertEquals(emptyList<Int>(), history.steps(forward = true, limit = 99).map { it.offset })
        read("zaab", 1)
        assertEquals(listOf(1, 2), history.steps(forward = true, limit = 99).map { it.offset }, "a new page would have cut b off")
    }

    @Test fun anotherEntryWithTheSameAddressIsAnotherPage() {
        read("aab", 0)
        val forward = step(1)
        look("aaa", 0)
        assertFalse(history.has(forward), "b is gone, so somebody went on from here")
        read("aab", 2)
        read("aab", 0, isMove = true)
        assertFalse(history.has(forward), "the page in its place is another one")
    }

    @Test fun aLinkToThePageAheadIsANewPage() {
        read("ab", 0)
        val forward = step(1)
        read("ab", 1)
        read("ab", 0, isMove = true)
        assertFalse(history.has(forward))
    }

    @Test fun anEntryThatWasAnotherPageMeanwhileIsNew() {
        read("abc", 2)
        val row = step(-1)
        read("abc", 1, isMove = true)
        read("axc", 1)
        read("abc", 1)
        read("abc", 2, isMove = true)
        assertFalse(history.has(row))
    }

    /** A step tells of itself alone, and not of what a frame did before it. */
    @Test fun aStepDoesNotVouchForAFramesEntries() {
        read("aab", 0)
        val forward = step(1)
        read("aaa", 1, isMove = true)
        read("aab", 2)
        read("aab", 0, isMove = true)
        assertFalse(history.has(forward))
    }

    @Test fun aRowThatIsNotSureAnyMoreOpensNothing() {
        read("bbc", 2)
        val row = step(-1)
        read("bbb", 2)
        assertFalse(history.has(row))
    }

    @Test fun aRowIsOfItsOwnListAlone() {
        read("ab", 1)
        val row = step(-1)
        val other = PageHistory()
        for ((pages, current) in listOf("b" to 0, "bc" to 1)) other.read(pages.map { PageHistory.Entry("Title $it", "https://$it/") }, current)
        assertFalse(other.has(row), "a new view of the same tab")
        val same = PageHistory()
        for ((pages, current) in listOf("a" to 0, "ab" to 1)) same.read(pages.map { PageHistory.Entry("Title $it", "https://$it/") }, current)
        assertFalse(same.has(row), "even with the same pages in it")
    }

    @Test fun aRowOpensNoOtherAddress() {
        read("ab", 1)
        assertFalse(history.has(HistoryStep("Title a", "https://c/", -1, step(-1).entry)))
    }

    @Test fun aReplacedPageIsNotTheOneThatWasNamed() {
        read("ab", 1)
        read("ab", 0, isMove = true)
        val forward = step(1)
        read("ab", 1, isMove = true)
        read("ac", 1)
        read("ac", 0, isMove = true)
        assertFalse(history.has(forward))
    }

    @Test fun aPageThatRewritesItsOwnAddressLeavesTheOthers() {
        read("abc", 1)
        val rows = listOf(step(-1), step(1))
        read("axc", 1)
        assertTrue(rows.all(history::has))
    }

    @Test fun aFramesOwnStepIsSeenAtTheNextLook() {
        read("ab", 1)
        val row = step(-1)
        look("abb", 2)
        assertFalse(history.has(row))
        assertEquals("https://b/", step(-1).address)
    }

    @Test fun aTitleThatChangesIsNoOtherPage() {
        history.read(listOf(PageHistory.Entry("", "https://a/"), PageHistory.Entry("", "https://b/")), 1)
        val row = step(-1)
        history.look(listOf(PageHistory.Entry("Late", "https://a/"), PageHistory.Entry("", "https://b/")), 1)
        assertTrue(history.has(row))
        assertEquals("Late", step(-1).title)
    }

    /** A frame's own steps are entries too, and no word comes of them. */
    @Test fun aStepBackThatNobodyToldKeepsTheRest() {
        read("abbc", 2)
        val row = step(-2)
        look("abbc", 1)
        assertFalse(history.has(row))
        assertEquals(row.entry, step(-1).entry)
    }

    /** The engine keeps 50: each new page drops the first one, and the list looks as long as before. How many went is not told. */
    @Test fun aFullListThatMovedUpIsAllNew() {
        val pages = ('A'..'Z').joinToString("") + ('a'..'x').joinToString("")
        read(pages, 49)
        val row = step(-3)
        read(pages.drop(1) + "y", 49)
        assertFalse(history.has(row))
        read(pages.drop(1) + "y", 48, isMove = true)
        assertFalse(history.has(row))
        assertEquals("https://v/", step(-2).address)
    }

    /** Two pages in turn: moved up by two they stand where they stood. */
    @Test fun aFullListThatMovedByTwoIsNoneOfTheOld() {
        read("z" + "ab".repeat(24) + "c", 49)
        val row = step(-5)
        look("b" + "ab".repeat(23) + "ccc", 49)
        assertFalse(history.has(row))
        assertEquals(row.address, step(-5).address)
    }

    @Test fun aFullListOfOnePageOffersNothing() {
        read("a".repeat(50), 49)
        assertEquals(0, history.steps(forward = false, limit = 99).size)
        read("a".repeat(49), 48)
        assertEquals(listOf(-48), history.steps(forward = false, limit = 99).map { it.offset }, "one more would drop none")
    }

    @Test fun aRowOfAListThatFilledUpOpensNothing() {
        read("a".repeat(49), 48)
        val first = step(-48)
        look("a".repeat(50), 48)
        assertFalse(history.has(first))
    }

    /** Its frame filled the list, and nobody can tell how many went. */
    @Test fun aFullListThatBeganWithThisPageKeepsNone() {
        val pages = "a" + "b".repeat(49)
        read(pages, 49)
        val row = step(-49)
        read(pages, 0, isMove = true)
        look("a".repeat(50), 49)
        read("a".repeat(49) + "c", 49)
        assertFalse(history.has(row))
    }

    @Test fun aLookAtAFullListChangesNothing() {
        val pages = "a" + "b".repeat(49)
        read(pages, 0)
        val row = step(1)
        look(pages, 0)
        assertTrue(history.has(row))
    }

    @Test fun aFullListWhosePageRewritesItselfStays() {
        val pages = ('A'..'Z').joinToString("") + ('a'..'x').joinToString("")
        read(pages, 49)
        val row = step(-3)
        read(pages.dropLast(1) + "y", 49)
        assertTrue(history.has(row))
    }

    @Test fun anotherEntryIsTold() {
        assertTrue(read("a", 0), "the first page")
        assertTrue(read("aa", 1), "a new entry with the same address")
        assertTrue(read("aa", 0, isMove = true), "Back")
        assertTrue(read("ab", 1), "another in the place of the one ahead")
        assertTrue(read("ab", 1, isMove = true), "a step to where the list was already")
    }

    @Test fun aPageThatRewritesItsEntryHasTheSameOne() {
        read("ab", 1)
        assertFalse(read("ab", 1))
        assertFalse(read("ac", 1), "with another address")
    }

    @Test fun aLookBeforeTheWordTakesNothingFromIt() {
        read("a", 0)
        look("aa", 1)
        assertTrue(read("aa", 1))
        assertFalse(read("aa", 1))
    }

    /** A page that rewrites its entry in a full list adds none, and one that goes on does. */
    @Test fun inAFullListTheOtherPagesTell() {
        val pages = ('A'..'Z').joinToString("") + ('a'..'x').joinToString("")
        read(pages, 49)
        val here = history.here
        assertFalse(read(pages.dropLast(1) + "y", 49))
        assertTrue(read(pages.dropLast(1).drop(1) + "yz", 49))
        assertTrue(history.here !== here)
        look(pages.drop(3) + "123", 49)
        assertTrue(read(pages.drop(3) + "123", 49), "seen before its word came")
    }

    @Test fun inAFullListADoubtCounts() {
        read("a".repeat(50), 49)
        assertTrue(read("a".repeat(50), 49))
    }

    /** The engine calls its own error page by a sentence of its own. */
    @Test fun theEntryOfAPageThatFailedHasNoTitle() {
        read("a", 0)
        val _ = history.read(listOf("a", "b").map { PageHistory.Entry("Title $it", "https://$it/") }, 1, isFailed = true)
        read("abc", 2)
        assertEquals(listOf("", "Title a"), history.steps(forward = false, limit = 9).map { it.title })
        read("abc", 1, isMove = true)
        read("abc", 2, isMove = true)
        assertEquals(listOf("Title b", "Title a"), history.steps(forward = false, limit = 9).map { it.title }, "it has come since")
    }
}
