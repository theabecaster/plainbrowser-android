package com.plainbrowser.engine.web.scripts

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FormWordsTests {
    private val heard = mutableListOf<Pair<FrameDocument, String>>()
    private val words = FormWords { document, json -> heard += document to json }
    private val page = document()

    private fun document() = FrameDocument("https://heron.test", isMainFrame = true, number = 1)
    private fun say(json: String, document: FrameDocument = page) = words.received(document, FormWords.HANDLER, json)
    private fun word(kind: String, name: String, how: String = "hide", key: String = "k") = """{"t":"$kind","doc":"d","key":"$key","how":"$how","vals":{"0":"$name"}}"""

    private fun setsOut(vararg names: String) {
        say("""{"t":"setsOut"}""")
        for ((at, name) in names.withIndex()) say(word("leaving", name, key = "k$at"))
    }

    @Test fun whatAFormHeldCountsOnceItsPageHasGone() {
        setsOut("zoe", "ann")
        assertEquals(0, heard.size)
        words.ended(page)
        assertEquals(listOf(page to word("sent", "zoe", key = "k0"), page to word("sent", "ann", key = "k1")), heard)
        assertEquals(0, words.heldCount)
    }

    @Test fun aPageThatStaysHasSentNothing() {
        setsOut("zoe")
        words.drop()
        assertEquals(0, words.heldCount)
        words.ended(page)
        assertEquals(0, heard.size)
    }

    @Test fun ofTwoTriesTheLastCounts() {
        setsOut("zoe")
        setsOut("ann")
        words.ended(page)
        assertEquals(listOf(word("sent", "ann", key = "k0")), heard.map { it.second })
        heard.clear()
        val next = document()
        say(word("leaving", "zoe"), next)
        say("""{"t":"setsOut"}""", next)
        words.ended(next)
        assertEquals(0, heard.size, "by then it held nothing")
    }

    @Test fun aPageThatSpeaksAtItsEndIsHeardOnce() {
        setsOut("zoe")
        say(word("sent", "zoe"))
        words.ended(page)
        assertEquals(listOf(word("sent", "zoe")), heard.map { it.second })

        heard.clear()
        val next = document()
        words.received(next, FormWords.HANDLER, word("leaving", "ann"))
        words.ended(next)
        say(word("sent", "ann"), next)
        assertEquals(listOf(next to word("sent", "ann")), heard)
    }

    /** The engine's word that a page has gone and the script's last one come by two ways. */
    @Test fun aLateWordOfAPageThatHasGoneIsToldAndNotKept() {
        setsOut("zoe")
        words.ended(page)
        say(word("leaving", "zoe", key = "k0"))
        say(word("leaving", "ann", key = "k1"))
        assertEquals(2, heard.size)
        say(word("sent", "ann", key = "k1"))
        say("""{"t":"typed"}""")
        assertEquals(listOf(word("sent", "zoe", key = "k0"), word("sent", "ann", key = "k1")), heard.map { it.second })
        assertEquals(0, words.heldCount)
        assertEquals(emptyList<FrameDocument>(), words.ask().frames)
    }

    @Test fun otherWordsPassAtOnce() {
        for (json in listOf(word("sent", "zoe", how = "submit"), """{"t":"focus","key":"k"}""")) say(json)
        assertEquals(2, heard.size)
    }

    @Test fun aFrameInWhichSomebodyTypedIsAskedAndToldOnceItHasGone() {
        val frame = document()
        assertEquals(emptyList<FrameDocument>(), words.ask().frames)
        say("""{"t":"typed"}""", frame)
        say("""{"t":"typed"}""", frame)
        words.answered(words.ask(), frame, listOf(word("leaving", "zoe")))
        // The load came to nothing, and another begins: it is asked again.
        words.drop()
        val again = words.ask()
        assertEquals(listOf(frame), again.frames)
        words.answered(again, frame, listOf(word("leaving", "eva"), "something else"))
        assertEquals(0, heard.size)
        words.ended(frame)
        assertEquals(listOf(frame to word("sent", "eva")), heard)
        assertEquals(emptyList<FrameDocument>(), words.ask().frames)
    }

    /** The number in one frame, the date in another. */
    @Test fun framesThatGoTogetherAreEachToldOnce() {
        val frames = listOf(document(), document())
        for (frame in frames) say("""{"t":"typed"}""", frame)
        val load = words.ask()
        for (frame in frames) words.answered(load, frame, listOf(word("leaving", "zoe")))
        frames.forEach(words::ended)
        for (frame in frames) say(word("sent", "zoe"), frame)
        assertEquals(frames, heard.map { it.first })
    }

    @Test fun anAnswerAfterTheFrameHasGoneIsNobodys() {
        val frame = document()
        say("""{"t":"typed"}""", frame)
        val load = words.ask()
        words.ended(frame)
        words.answered(load, frame, listOf(word("leaving", "zoe")))
        assertEquals(0, words.heldCount)
        assertEquals(0, heard.size)
    }

    private fun typedIn() = document().also { say("""{"t":"typed"}""", it) }

    /** The load came to a download, and the frame stays. Another word is typed, and the next page is there before the frame can say it. */
    @Test fun anAnswerAfterItsLoadCameToNothingIsNobodys() {
        val frame = typedIn()
        val load = words.ask()
        words.drop()
        words.answered(load, frame, listOf(word("leaving", "zoe")))
        assertEquals(0, words.heldCount)
        words.ask()
        words.ended(frame)
        assertEquals(0, heard.size)
    }

    /** The load before it ends with nothing while the app's own is on its way out, or one of the page begins meanwhile: the frames are to be asked again. */
    @Test fun onlyTheLoadThatHasAskedGoesWithoutAQuestion() {
        typedIn()
        assertFalse(words.isOpen(null))
        val app = words.ask()
        assertTrue(words.isOpen(app))
        val page = words.ask()
        assertEquals(listOf(false, true), listOf(app, page).map(words::isOpen))
        words.drop()
        assertEquals(listOf(false, false, false), listOf(app, page, null).map(words::isOpen))
    }

    /** The first one is not over when the second begins, so nobody drops anything. */
    @Test fun ofTwoLoadsOnlyTheAnswerToTheNewerCounts() {
        for (isEarly in listOf(true, false)) {
            val frame = typedIn()
            val first = words.ask()
            if (isEarly) words.answered(first, frame, listOf(word("leaving", "zoe")))
            val second = words.ask()
            assertEquals(0, words.heldCount)
            if (!isEarly) words.answered(first, frame, listOf(word("leaving", "zoe")))
            assertEquals(0, words.heldCount)
            words.answered(second, frame, listOf(word("leaving", "ann")))
            words.ended(frame)
            assertEquals(listOf(frame to word("sent", "ann")), heard)
            heard.clear()
        }
    }

    /** A page's own word is no answer: it may come before its load begins or after. */
    @Test fun aLoadThatBeginsLeavesWhatThePageSaidItself() {
        setsOut("zoe")
        words.ask()
        words.ended(page)
        assertEquals(1, heard.size)
    }

    /** While the page leaves, its frame sends one of its two forms. That one is told at once, and the script tells nothing twice. */
    @Test fun aFormThatIsSentWhileThePageLeavesIsToldOnce() {
        for (how in listOf("submit", "gone")) for (isEarly in listOf(true, false)) {
            val frame = typedIn()
            val load = words.ask()
            val answer = listOf(word("leaving", "zoe"), word("leaving", "ann", key = "other"))
            if (isEarly) words.answered(load, frame, answer)
            say(word("sent", "zoe", how), frame)
            if (!isEarly) words.answered(load, frame, answer)
            words.ended(frame)
            assertEquals(listOf(word("sent", "zoe", how), word("sent", "ann", key = "other")), heard.map { it.second })
            heard.clear()
        }
    }

    /** Sent, and the page stayed: what the frame still says at its very end is new. */
    @Test fun afterAFormWasSentItsNextWordCounts() {
        val frame = typedIn()
        words.answered(words.ask(), frame, listOf(word("leaving", "zoe")))
        say(word("sent", "zoe", how = "submit"), frame)
        words.ended(frame)
        say(word("sent", "ann"), frame)
        assertEquals(listOf("submit", "hide"), heard.map { if ("submit" in it.second) "submit" else "hide" })
    }

    @Test fun anotherPageKeepsWhatItHolds() {
        setsOut("zoe")
        words.ended(document())
        assertEquals(0, heard.size)
        assertEquals(1, words.heldCount)
    }
}
