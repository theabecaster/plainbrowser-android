package com.plainbrowser.engine.web.scripts

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.documentsPerView
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FrameBookTests {
    private val site = "https://example.com"
    private val ended = mutableListOf<FrameDocument>()
    private val began = mutableListOf<FrameDocument>()
    private val book = book(ScriptView.TAB)

    private fun book(view: ScriptView) = FrameBook<String>(view, { began += it }, { ended += it })
    private fun FrameBook<String>.anchor(token: String, isMain: Boolean = false, origin: String = site, key: String? = token) = hello(ScriptWorld.ENGINE, token, origin, isMain, "engine $token", key)

    @Test fun aClosedViewKeepsNothingAndTakesNothing() {
        book.anchor("gone")
        book.goodbye("gone")
        val here = book.anchor("here")!!
        book.close()
        assertTrue(here in ended)
        assertNull(book.left("gone", ScriptWorld.ENGINE))
        assertNull(book.left("here", ScriptWorld.ENGINE))
        assertNull(book.anchor("late"))
        assertEquals(emptyList<FrameDocument>(), book.documents)
    }

    @Test fun aWorldJoinsTheDocumentOfItsToken() {
        val yes = book.anchor("yes")!!
        val no = book.anchor("no")!!
        assertSame(yes, book.hello(ScriptWorld.PAGE, "yes", site, false, "page yes"))
        assertSame(no, book.hello(ScriptWorld.PAGE, "no", site, false, "page no"))
        assertEquals("page yes", book.channel(yes, ScriptWorld.PAGE))
        assertEquals("page no", book.channel(no, ScriptWorld.PAGE))
        assertNull(book.channel(yes, ScriptWorld.AUTO_FILL))
        assertEquals(listOf(yes, no), began)
    }

    @Test fun aWorldThatTheViewHasNotGotNeverJoins() {
        val book = book(ScriptView.READER)
        val document = book.hello(ScriptWorld.TRANSLATE, "a", site, true, "translate")!!
        assertNull(book.hello(ScriptWorld.AUTO_FILL, "a", site, true, "fill"))
        assertNull(book.channel(document, ScriptWorld.AUTO_FILL))
    }

    @Test fun thePagesWorldJoinsWithItsKeyOnceAndNeverWithTheToken() {
        val document = book.anchor("a", key = "k")!!
        assertNull(book.hello(ScriptWorld.PAGE, "a", site, false, "with the token"))
        assertNull(book.hello(ScriptWorld.AUTO_FILL, "k", site, false, "with the key"))
        assertNull(book.hello(ScriptWorld.PAGE, "k", "https://other.example", false, "from elsewhere"))
        assertSame(document, book.hello(ScriptWorld.PAGE, "k", site, false, "page"))
        assertNull(book.hello(ScriptWorld.PAGE, "k", site, false, "again"))
        assertEquals("page", book.channel(document, ScriptWorld.PAGE))
        book.anchor("a", key = "k2")
        assertNull(book.hello(ScriptWorld.PAGE, "k", site, false, "an old key"))
        assertSame(document, book.hello(ScriptWorld.PAGE, "k2", site, false, "page 2"))
        // A key that was never used ends with the next one too.
        book.anchor("a", key = "k3")
        book.anchor("a", key = "k4")
        assertNull(book.hello(ScriptWorld.PAGE, "k3", site, false, "an unused key"))
    }

    @Test fun aKeyEndsWithItsDocument() {
        book.anchor("a", key = "k")
        book.goodbye("a")
        assertNull(book.hello(ScriptWorld.PAGE, "k", site, false, "page"))
        val again = book.anchor("a", key = "k")!!
        assertNull(book.channel(again, ScriptWorld.PAGE), "a hello without a document is forgotten")
        assertSame(again, book.hello(ScriptWorld.PAGE, "k", site, false, "page"))
    }

    @Test fun aDocumentWithoutOurScriptInThePagesWorldHasNoKey() {
        val without = book.anchor("a", key = null)!!
        assertFalse(book.hasPage(without))
        assertNull(book.hello(ScriptWorld.PAGE, "a", site, false, "page"))
        val with = book.anchor("b", key = "k")!!
        assertTrue(book.hasPage(with))
        book.goodbye("b")
        assertFalse(book.hasPage(with))
    }

    @Test fun onlyTheAnchorOpensADocument() {
        assertNull(book.hello(ScriptWorld.PAGE, "made up", site, true, "page"))
        assertNull(book.hello(ScriptWorld.AUTO_FILL, "made up", site, true, "fill"))
        assertEquals(emptyList<Any>(), book.documents)
        assertEquals(0, book.number)
    }

    @Test fun nobodyJoinsFromAnotherOriginOrFrame() {
        val document = book.anchor("a")!!
        assertNull(book.hello(ScriptWorld.PAGE, "a", "https://other.example", false, "x"))
        assertNull(book.hello(ScriptWorld.PAGE, "a", site, true, "x"))
        assertNull(book.channel(document, ScriptWorld.PAGE))
        book.hello(ScriptWorld.PAGE, "a", site, false, "page")
        assertSame(document, book.document("a", ScriptWorld.PAGE, site, false))
        assertNull(book.document("a", ScriptWorld.PAGE, "https://other.example", false))
        assertNull(book.document("a", ScriptWorld.PAGE, site, true))
        assertNull(book.document("a", ScriptWorld.READER, site, false), "a world that has not joined")
        assertNull(book.document("b", ScriptWorld.PAGE, site, false))
    }

    @Test fun aWorldThatTheViewHasNotGotIsNobody() {
        val hidden = book(ScriptView.HIDDEN)
        assertNull(hidden.anchor("a"))
        assertNotNull(hidden.hello(ScriptWorld.BROWSE, "a", site, true, "browse"))
        assertNull(hidden.hello(ScriptWorld.PAGE, "a", site, true, "page"))
        assertNull(book(ScriptView.PREVIEW).anchor("a"))
        assertNull(book.anchor(""))
    }

    @Test fun aNewDocumentCountsOnceWhenTheEngineSpeaksFirst() {
        val first = book.also { it.started(); it.committed() }.anchor("a", isMain = true)!!
        val frame = book.anchor("f")!!
        assertEquals(1, book.number)
        book.started()
        assertSame(first, book.mainFrame, "it may still end with no document")
        book.committed()
        assertNull(book.mainFrame)
        assertEquals(listOf(first, frame), ended)
        val second = book.anchor("b", isMain = true)!!
        assertEquals(2, book.number)
        assertEquals(2, second.number)
        assertEquals(1, first.number)
        assertSame(second, book.mainFrame)
    }

    @Test fun aNewDocumentCountsOnceWhenItSpeaksFirst() {
        book.started()
        book.anchor("a", isMain = true)
        book.committed()
        book.anchor("f")
        assertEquals(1, book.number)
        book.started()
        val second = book.anchor("b", isMain = true)!!
        assertEquals(2, ended.size)
        val frame = book.anchor("g")!!
        book.committed()
        assertEquals(listOf(second, frame), book.documents, "what joined for the new document stays")
        assertEquals(2, book.number)
    }

    @Test fun framesThatSpokeBeforeTheirPageStay() {
        book.committed()
        val frame = book.anchor("f")!!
        val main = book.anchor("a", isMain = true)!!
        assertEquals(listOf(main, frame), book.documents, "the main one first")
    }

    @Test fun aPageWithoutScriptsDoesNotMixUpTheNext() {
        // A PDF: the engine says that it is in, and no anchor speaks.
        book.started()
        book.committed()
        book.started()
        val next = book.anchor("a", isMain = true)!!
        book.committed()
        assertSame(next, book.mainFrame)
        assertEquals(2, book.number)
    }

    @Test fun aNavigationThatEndedWithNothingLeavesNoTrace() {
        book.anchor("a", isMain = true)
        book.started()
        book.started()
        book.committed()
        assertNull(book.mainFrame)
        assertEquals(2, book.number)
    }

    /** The page sets out for another address at once, before the engine said that the page itself is in; the second load ends with nothing. */
    @Test fun aPageThatSetOutAgainAtOnceAndStayedKeepsItsDocuments() {
        book.started("page")
        val main = book.anchor("a", isMain = true)!!
        val frame = book.anchor("f")!!
        book.started("download")
        book.committed("page")
        book.cancelled("download")
        assertSame(main, book.mainFrame)
        assertEquals(listOf(main, frame), book.documents)
        assertEquals(1, book.number)
        book.started("next")
        book.committed("next")
        assertNull(book.mainFrame)
        assertEquals(2, book.number)
    }

    @Test fun aPageThatSetOutAgainAtOnceAndWentIsGone() {
        book.started("page")
        book.anchor("a", isMain = true)
        book.started("next")
        book.committed("page")
        book.committed("next")
        assertNull(book.mainFrame)
        val next = book.anchor("b", isMain = true)!!
        assertEquals(2, next.number)
    }

    /** The page is in and a frame of it spoke; it sets out again before its own anchor spoke. */
    private fun setsOutAgainBeforeItSpoke(): FrameDocument {
        book.started("page")
        book.committed("page")
        val frame = book.anchor("f")!!
        book.started("next")
        return frame
    }

    @Test fun aPageThatSpeaksAfterASecondLoadEndedKeepsItsFrames() {
        val frame = setsOutAgainBeforeItSpoke()
        book.cancelled("next")
        val main = book.anchor("a", isMain = true)!!
        assertEquals(listOf(main, frame), book.documents)
        assertEquals(1, book.number)
    }

    @Test fun aPageThatSpeaksDuringASecondLoadThatEndsKeepsItsFrames() {
        val frame = setsOutAgainBeforeItSpoke()
        val main = book.anchor("a", isMain = true)!!
        assertEquals(listOf(main, frame), book.documents)
        book.cancelled("next")
        val later = book.anchor("g")!!
        assertEquals(listOf(main, frame, later), book.documents)
        assertEquals(emptyList<FrameDocument>(), ended)
        book.started("third")
        val third = book.anchor("b", isMain = true)!!
        book.committed("third")
        assertEquals(listOf(third), book.documents)
    }

    /** The page went into the cache and is back with the same names: the doubt was about another moment. */
    @Test fun aFrameThatWasInDoubtOnceIsNotSoForEver() {
        setsOutAgainBeforeItSpoke()
        book.anchor("a", isMain = true)
        book.cancelled("next")
        book.started("third")
        book.anchor("b", isMain = true)
        book.committed("third")
        book.started("back")
        val main = book.anchor("a", isMain = true)!!
        val frame = book.anchor("f")!!
        book.committed("back")
        assertEquals(listOf(main, frame), book.documents)
    }

    /** Nothing came in between that would have ended the doubt. */
    @Test fun aFrameThatWasInDoubtMayComeBackInTheNextLoad() {
        setsOutAgainBeforeItSpoke()
        book.anchor("a", isMain = true)
        book.cancelled("next")
        book.goodbye("f")
        book.goodbye("a")
        book.started("back")
        val main = book.anchor("a", isMain = true)!!
        val frame = book.anchor("f")!!
        book.committed("back")
        assertEquals(listOf(main, frame), book.documents)
    }

    @Test fun aSecondLoadThatComesInTakesTheFramesOfAPageThatNeverSpoke() {
        val frame = setsOutAgainBeforeItSpoke()
        val main = book.anchor("b", isMain = true)!!
        val own = book.anchor("g")!!
        book.committed("next")
        assertEquals(listOf(main, own), book.documents)
        assertEquals(listOf(frame), ended)
        assertTrue(main.number > frame.number)
    }

    @Test fun aSecondLoadThatComesInBeforeAnybodySpokeTakesTheFrames() {
        val frame = setsOutAgainBeforeItSpoke()
        book.committed("next")
        assertEquals(listOf(frame), ended)
        val own = book.anchor("g")!!
        val main = book.anchor("b", isMain = true)!!
        assertEquals(listOf(main, own), book.documents)
        assertEquals(2, book.number)
    }

    /** Two loads set out, and only one of them ends with nothing. */
    @Test fun aFrameStaysInDoubtUntilTheLastLoadIsOver() {
        val frame = setsOutAgainBeforeItSpoke()
        book.started("third")
        val main = book.anchor("b", isMain = true)!!
        book.cancelled("next")
        book.committed("third")
        assertEquals(listOf(main), book.documents)
        assertEquals(listOf(frame), ended)
    }

    @Test fun aLoadThatEndedWithNothingBringsNoPage() {
        book.started("download")
        book.cancelled("download")
        book.anchor("a", isMain = true)
        book.committed("download")
        assertNull(book.mainFrame, "whatever this is, it did not bring that page")
    }

    @Test fun aPageThatComesBackIsAnotherDocument() {
        val first = book.anchor("a", isMain = true)!!
        book.goodbye("a")
        assertEquals(listOf(first), ended)
        assertFalse(first in book)
        assertNull(book.token(first))
        book.committed()
        val again = book.anchor("a", isMain = true)!!
        assertNotSame(first, again)
        assertTrue(again in book)
        assertEquals("a", book.token(again))
        assertNotNull(book.hello(ScriptWorld.PAGE, "a", site, true, "page"))
    }

    @Test fun goodbyeAndDropEndOneDocument() {
        val main = book.anchor("a", isMain = true)!!
        val frame = book.anchor("f")!!
        book.goodbye("nobody")
        book.drop(frame)
        book.drop(frame)
        assertEquals(listOf(frame), ended)
        assertEquals(listOf(main), book.documents)
        book.gone()
        assertEquals(listOf(frame, main), ended)
        assertNull(book.left("a", ScriptWorld.ENGINE), "nothing comes of it any more")
        assertNotNull(book.anchor("next", isMain = true), "the view goes on")
    }

    /** The page before said goodbye by itself, and the frames of the next one may speak before it does. */
    @Test fun framesThatComeBackBeforeTheirPageStay() {
        book.anchor("old", isMain = true)
        book.goodbye("old")
        book.started()
        book.committed()
        val frame = book.anchor("frame")!!
        val main = book.anchor("back", isMain = true)!!
        assertEquals(listOf(main, frame), book.documents)
        assertEquals(main.number, frame.number)
    }

    /** The page before spoke only when the next one had set out, and that one has no scripts. */
    @Test fun anAnchorThatDoesNotFitTheLoadIsOver() {
        for ((address, isIn) in listOf("https://other.example/file.pdf" to false, "$site/next" to true, "about:blank" to true)) {
            val book = book(ScriptView.TAB)
            book.started("page")
            book.committed("page", "$site/")
            book.started("next")
            val main = book.anchor("a", isMain = true)
            book.committed("next", address)
            assertSame(if (isIn) main else null, book.mainFrame, address)
        }
    }

    @Test fun theLastWordsOfADocumentStillFindIt() {
        val main = book.anchor("a", isMain = true)!!
        assertNull(book.left("a", ScriptWorld.ENGINE), "it is there")
        book.goodbye("a")
        assertSame(main, book.left("a", ScriptWorld.ENGINE))
        assertNull(book.left("a", ScriptWorld.AUTO_FILL), "a world that never joined")
        val again = book.anchor("a", isMain = true)!!
        assertNull(book.left("a", ScriptWorld.ENGINE), "it is back")
        book.goodbye("a")
        assertSame(again, book.left("a", ScriptWorld.ENGINE))
        for (number in 1..FixedChoices.documentsPerView) { book.anchor("t$number"); book.goodbye("t$number") }
        assertNull(book.left("a", ScriptWorld.ENGINE), "only the last ones are kept")
        assertNotNull(book.left("t1", ScriptWorld.ENGINE))
    }

    @Test fun aViewKeepsAThousandDocuments() {
        for (number in 1..FixedChoices.documentsPerView) assertNotNull(book.anchor("t$number"))
        assertNull(book.anchor("one more"))
        assertNotNull(book.anchor("t1"), "one that is there may speak again")
        assertNotNull(book.anchor("new", isMain = true), "the next page starts empty")
    }

    @Test fun aDocumentTellsOfAHundredWindows() {
        val main = book.anchor("a", isMain = true)!!
        val frame = book.anchor("f")!!
        assertEquals(100, (1..150).count { book.countsPopup(main) })
        assertTrue(book.countsPopup(frame))
        book.goodbye("f")
        assertFalse(book.countsPopup(frame))
    }
}
