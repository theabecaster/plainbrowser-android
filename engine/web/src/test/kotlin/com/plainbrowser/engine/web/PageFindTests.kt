package com.plainbrowser.engine.web

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Find on Page between the engine's search and the bar. */
class PageFindTests {
    private val said = mutableListOf<String>()
    private val finds = PageFinds(object : PageSearch {
        override fun seek(words: String) { said += "seek $words" }
        override fun step(isForward: Boolean) { said += if (isForward) "next" else "previous" }
        override fun clear() { said += "clear" }
    })
    private fun open(name: String = "") = finds.open({ said += "$name${it?.run { "$at of $of" } ?: "no number"}" }, { said += "${name}ended" })
    private fun heard() = said.toList().also { said.clear() }

    @Test fun `the number is that of a finished search, from one`() {
        val find = open()
        find.seek("paper")
        finds.answered(0, 3, isFinished = false)
        assertEquals(listOf("seek paper"), heard(), "a part of the page is not the page")
        finds.answered(0, 12, isFinished = true)
        finds.answered(0, 12, isFinished = true)
        find.step(isForward = true)
        finds.answered(1, 12, isFinished = true)
        find.step(isForward = false)
        finds.answered(0, 12, isFinished = true)
        assertEquals(listOf("1 of 12", "next", "2 of 12", "previous", "1 of 12"), heard(), "each once")
    }

    @Test fun `nothing found is said only at the end`() {
        open().seek("papyrus")
        finds.answered(0, 0, isFinished = false)
        assertEquals(listOf("seek papyrus"), heard())
        finds.answered(0, 0, isFinished = true)
        assertEquals(listOf("seek papyrus"), heard(), "the first time it is asked again")
        finds.answered(0, 0, isFinished = true)
        assertEquals(listOf("0 of 0"), heard())
        finds.answered(0, 0, isFinished = true)
        assertEquals(emptyList<String>(), heard())
    }

    @Test fun `the first answer for each words is doubted, and no other`() {
        val find = open()
        find.seek("paper")
        finds.answered(0, 0, isFinished = true)
        finds.answered(0, 3, isFinished = true)
        find.seek("papers")
        finds.answered(0, 0, isFinished = true)
        assertEquals(listOf("seek paper", "seek paper", "1 of 3", "seek papers", "seek papers"), heard())
        finds.answered(0, 0, isFinished = true)
        assertEquals(listOf("0 of 0"), heard())
        find.close()
        open().seek("pulp")
        finds.answered(0, 1, isFinished = true)
        finds.answered(0, 0, isFinished = true)
        assertEquals(listOf("clear", "seek pulp", "1 of 1", "0 of 0"), heard())
    }

    @Test fun `without words there is no search and no number`() {
        val find = open()
        find.step(isForward = true)
        assertEquals(emptyList<String>(), heard(), "nothing to seek")
        find.seek("paper")
        finds.answered(0, 2, isFinished = true)
        find.seek("")
        finds.answered(0, 2, isFinished = true)
        find.step(isForward = true)
        assertEquals(listOf("seek paper", "1 of 2", "clear", "no number"), heard(), "a late answer is for words that are gone")
    }

    @Test fun `the same words are sought once`() {
        val find = open()
        find.seek("paper")
        find.seek("paper")
        assertEquals(listOf("seek paper"), heard())
    }

    @Test fun `other words with the same number are told of`() {
        val find = open()
        find.seek("pap")
        finds.answered(0, 1, isFinished = true)
        find.seek("pape")
        finds.answered(0, 1, isFinished = true)
        finds.answered(0, 1, isFinished = true)
        assertEquals(listOf("seek pap", "1 of 1", "seek pape", "1 of 1"), heard())
    }

    @Test fun `another document ends it, once`() {
        val find = open()
        find.seek("paper")
        finds.pageHasGone()
        finds.pageHasGone()
        finds.answered(0, 2, isFinished = true)
        find.seek("pulp")
        find.step(isForward = true)
        find.close()
        assertTrue(find.isOver)
        assertEquals(listOf("seek paper", "clear", "ended"), heard())
    }

    @Test fun `who closes it is not told of an end`() {
        val find = open()
        find.seek("paper")
        find.close()
        finds.answered(0, 0, isFinished = true)
        finds.answered(0, 2, isFinished = true)
        finds.pageHasGone()
        assertEquals(listOf("seek paper", "clear"), heard())
    }

    @Test fun `a second one ends the first and has its own numbers`() {
        val first = open("first ")
        first.seek("paper")
        val second = open("second ")
        finds.answered(0, 2, isFinished = true)
        assertEquals(listOf("seek paper", "clear", "first ended"), heard(), "an answer for the first one is not the second's")
        second.seek("pulp")
        finds.answered(0, 1, isFinished = true)
        assertEquals(listOf("seek pulp", "second 1 of 1"), heard())
    }
}
