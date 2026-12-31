package com.plainbrowser.ui.designsystem

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The download toasts: one line where it fits, else the file's name on the first line and the outcome on the second, never a break inside "didn't
 * download"; a name too long for its line is cut in its middle, keeping its extension. (DesignSystemTests/ToastTests.swift, ToastLinesTests)
 */
class ToastTests {
    /** 10 for each character: easy to reason about. */
    private val width: (String) -> Float = { it.length * 10f }

    private fun lines(name: String, sentence: String, room: Float) = Toast.lines(name, sentence, room, width)

    @Test fun fitsOnOneLine() = assertEquals(listOf("flaky.zip didn't download"), lines("flaky.zip", "flaky.zip didn't download", 400f))

    @Test fun fitsExactly() = assertEquals(listOf("a.txt downloaded"), lines("a.txt", "a.txt downloaded", 160f))

    @Test fun breaksBetweenTheNameAndTheOutcome() = assertEquals(listOf("flaky.zip", "didn't download"), lines("flaky.zip", "flaky.zip didn't download", 200f))

    @Test fun keepsTheWordsBeforeTheNameOnTheirOwnLine() = assertEquals(listOf("No se descargó", "flaky.zip"), lines("flaky.zip", "No se descargó flaky.zip", 200f))

    @Test fun cutsALongNameInItsMiddle() {
        val lines = lines("a-very-long-file-name-report.pdf", "a-very-long-file-name-report.pdf downloaded", 150f)
        assertEquals(listOf("a-very-…ort.pdf", "downloaded"), lines)
        assertEquals("as much of the name as fits", 150f, width(lines[0]), 0f)
    }

    @Test fun noRoomYetIsOneLine() = assertEquals(listOf("a.txt downloaded"), lines("a.txt", "a.txt downloaded", 0f))

    @Test fun aNameTheSentenceDoesNotSayIsNoBreak() = assertEquals(listOf("The file didn't download"), lines("a.txt", "The file didn't download", 50f))

    /** One character of a person's is several of Kotlin's: a cut in the middle of one drew half a family. */
    @Test fun aCutNeverSplitsWhatAPersonSeesAsOneCharacter() {
        val family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67"
        val name = family.repeat(6) + ".zip"
        for (room in 20..500 step 10) {
            val cut = lines(name, "$name downloaded", room.toFloat()).first()
            val rest = cut.replace(family, "")
            assertTrue("$cut in $room", rest.all { it == '…' || it in ".zip" })
        }
    }

    @Test fun oneSentenceHasNoFullStop() {
        assertEquals("You're offline", Toast.line("You're offline."))
        assertEquals("That didn't go through. Try again.", Toast.line("That didn't go through. Try again."))
        assertEquals("Really? Yes.", Toast.line("Really? Yes."))
        assertEquals("Saving as PDF…", Toast.line("Saving as PDF…"))
        assertEquals("", Toast.line("."))
    }
}
