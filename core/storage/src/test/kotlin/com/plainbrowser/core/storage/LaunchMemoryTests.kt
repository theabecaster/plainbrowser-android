package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.LaunchHint
import java.io.File
import java.util.UUID
import kotlin.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class LaunchMemoryTests {
    @TempDir lateinit var folder: File
    private val memory get() = LaunchMemory(folder)
    private val window = UUID.randomUUID()
    private val heron = LaunchRecord.LastTab(
        LaunchHint(
            UUID.randomUUID(), window, picture = "$window-1.webp", url = "https://heron.example/wading?a=b c&ñ", leftAt = Instant.fromEpochMilliseconds(1_798_000_000_123),
            canGoBack = true, canGoForward = false, others = 7, notSecure = true,
        ),
    )

    @Test fun whatAWindowShowedComesBackWhole() {
        memory.write(window, heron)
        assertEquals(heron, memory.read(window))
        val other = heron.copy(hint = heron.hint.copy(picture = "", canGoBack = false, canGoForward = true, others = 0, notSecure = false))
        memory.write(window, other)
        assertEquals(other, memory.read(window))
    }

    @Test fun nothingWasWritten() = assertEquals(LaunchRecord.Search, memory.read(window)).also { assertEquals(LaunchRecord.Search, memory.read(null)) }

    @Test fun aWindowOfAnUnknownNameGetsWhatWasLeftLast() {
        memory.write(window, heron)
        memory.write(UUID.randomUUID(), LaunchRecord.Search)
        assertEquals(LaunchRecord.Search, memory.read(null))
        memory.write(window, heron)
        assertEquals(heron, memory.read(null))
    }

    /** It opens to search, never to another window's page. */
    @Test fun aKnownWindowGetsItsOwnAlone() {
        memory.write(window, heron)
        assertEquals(LaunchRecord.Search, memory.read(UUID.randomUUID()))
    }

    /** No address, no title, no picture, and not even which window it was. */
    @Test fun ofAPrivateWindowOnlyTheWordStays() {
        memory.write(window, heron)
        memory.write(window, LaunchRecord.Private)
        assertEquals(LaunchRecord.Private, memory.read(window))
        assertEquals(LaunchRecord.Private, memory.read(null))
        val texts = folder.walk().filter { it.isFile }.map { it.readText() }.toList()
        assertEquals(setOf("1\nprivate\nend"), texts.toSet())
        assertEquals(2, texts.size)
    }

    @Test fun aRecordThatIsDamagedOpensToSearch() {
        memory.write(window, heron)
        val file = folder.resolve("$window")
        val whole = file.readText()
        for (end in 0 until whole.length) {
            file.writeText(whole.take(end))
            assertEquals(LaunchRecord.Search, memory.read(window), "the first $end characters")
        }
        val lines = whole.lines()
        for (line in lines.indices) {
            file.writeText(lines.toMutableList().also { it[line] = "?/" }.joinToString("\n"))
            // An address may be any text.
            if (lines[line] != heron.hint.url) assertEquals(LaunchRecord.Search, memory.read(window), "line $line")
        }
        file.writeText((lines.dropLast(1) + "more" + "end").joinToString("\n"))
        assertEquals(LaunchRecord.Search, memory.read(window), "a line too many")
        file.delete()
        file.mkdir()
        assertEquals(LaunchRecord.Search, memory.read(window), "no file at all")
    }

    /** One line is one value. */
    @Test fun anAddressOfTwoLinesIsNotKept() {
        memory.write(window, heron)
        memory.write(window, LaunchRecord.LastTab(heron.hint.copy(url = "https://a.example/\nprivate")))
        assertEquals(LaunchRecord.Search, memory.read(window))
    }

    @Test fun aPictureLiesInTheFolderAndNowhereElse() {
        assertEquals(folder.resolve("$window-1.webp"), memory.picture(heron.hint))
        for (name in listOf("", "..", "../secret", "/etc/hosts", "a/b", "$window")) assertNull(memory.picture(heron.hint.copy(picture = name)), name)
    }

    @Test fun aRecordOfAnotherWindowIsNotThisOnes() {
        memory.write(window, LaunchRecord.LastTab(heron.hint.copy(windowID = UUID.randomUUID())))
        assertEquals(LaunchRecord.Search, memory.read(window))
        assertTrue(memory.read(null) is LaunchRecord.LastTab)
        assertFalse(folder.resolve("$window.new").exists())
    }
}
