package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.downloadNameFrames
import com.plainbrowser.core.browsercore.downloadNameLetters
import com.plainbrowser.engine.web.scripts.FrameDocument
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class LinkNamesTests {
    @Test fun anAddressHasItsLengthAndBothItsEnds() {
        assertEquals("15 https://a.com/b", LinkNames.mark("https://a.com/b"))
        val (front, back) = "a".repeat(2048) to "b".repeat(2048)
        assertEquals("4096 $front$back", LinkNames.mark(front + back))
        assertEquals("4099 $front$back", LinkNames.mark(front + "ccc" + back))
    }

    private val page = FrameDocument("https://a.com", isMainFrame = true, 1)
    private val own = FrameDocument("https://a.com", isMainFrame = false, 1)
    private val other = FrameDocument("https://b.com", isMainFrame = false, 1)
    private val sandboxed = FrameDocument("null", isMainFrame = false, 1)
    private val all = listOf(page, own, other, sandboxed)

    @Test fun onlyWhoMayHaveAskedForAFileIsAsked() {
        fun asked(address: String, isMainFrames: Boolean? = null) = LinkNames.asked(all, address, isMainFrames)
        assertEquals(listOf(page, own), asked("https://a.com/x"))
        assertEquals(listOf(page), asked("https://a.com/x", isMainFrames = true), "the page's file")
        assertEquals(listOf(own), asked("https://a.com/x", isMainFrames = false), "a frame's")
        assertEquals(listOf(emptyList(), listOf(other), listOf(other)), listOf(true, false, null).map { asked("https://b.com/x", it) }, "another site's")
        assertEquals(List(2) { emptyList<FrameDocument>() }, listOf("https://sub.a.com/x", "http://a.com/x").map { asked(it) })
        assertEquals(listOf(listOf(page, own), emptyList(), emptyList()), listOf("blob:https://a.com/1", "blob:https://a.com.b.com/1", "blob:null/1").map { asked(it) })
        assertEquals(all, asked("data:,a"), "it may be anybody's")
    }

    /** A page may have hundreds of frames, and each question is a turn of the main thread. */
    @Test fun notMoreThanSoManyAreAsked() {
        val frames = List(FixedChoices.downloadNameFrames + 1) { FrameDocument("https://a.com", isMainFrame = false, 1) }
        assertEquals(listOf(page) + frames.dropLast(2), LinkNames.asked(frames + page, "data:,a", isMainFrames = null))
    }

    @Test fun ofALongAddressNobodySaysThatItIsTheSame() {
        assertEquals(listOf(true, false), listOf(0, 1).map { LinkNames.isWhole("a".repeat(FixedChoices.downloadNameLetters + it)) })
    }

    @Test fun whereTwoMayBeMeantThereIsNoName() {
        assertEquals("x", LinkNames.name(listOf(page to "x", own to null, sandboxed to null)))
        assertEquals("x", LinkNames.name(listOf(page to "x", own to "x")))
        for (said in listOf(emptyList(), listOf(page to null), listOf(page to ""), listOf(page to "x", other to "y"), listOf(page to "", other to "y"), listOf(sandboxed to "x"), listOf(sandboxed to "x", other to "x"))) assertEquals(null, LinkNames.name(said), "$said")
    }
}
