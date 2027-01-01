package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.LaunchHint
import com.plainbrowser.core.browsercore.diskWatch
import com.plainbrowser.core.browsercore.launchWindows
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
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

    /** No address, no title and no picture. */
    @Test fun ofAPrivateWindowOnlyTheWordStays() {
        memory.write(window, heron)
        memory.write(window, LaunchRecord.Private)
        assertEquals(LaunchRecord.Private, memory.read(window))
        assertEquals(LaunchRecord.Private, memory.read(null))
        assertEquals(mapOf("$window" to "1\nprivate\nend", "last" to "1\n$window\nend"), folder.walk().filter { it.isFile }.associate { it.name to it.readText() })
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
        assertEquals(LaunchRecord.Search, memory.read(null))
        assertFalse(folder.resolve("$window.new").exists())
    }

    /** An older record would show another page than the one that was left. */
    @Test fun whatCannotBeWrittenLeavesNothing() {
        memory.write(window, heron)
        // The text is prepared in a file beside it: a folder of that name is in its way.
        val inTheWay = listOf("$window.new", "last.new").map(folder::resolve).onEach { assertTrue(it.mkdir()) }
        memory.write(window, heron.copy(hint = heron.hint.copy(url = "https://egret.example/")))
        inTheWay.forEach { it.delete() }
        assertEquals(LaunchRecord.Search to LaunchRecord.Search, memory.read(window) to memory.read(null))
    }

    @Test fun aWindowThatTurnedPrivateLosesItsPage() {
        val other = UUID.randomUUID()
        val egret = LaunchRecord.LastTab(heron.hint.copy(windowID = other))
        memory.write(window, heron)
        memory.write(other, egret)
        memory.turnedPrivate(window)
        assertEquals(listOf(LaunchRecord.Private, LaunchRecord.Private, egret), listOf(window, null, other).map(memory::read))
    }

    /** What a start would read, had the process ended after any step on the disk: for the window, and for one that nobody can name. */
    private fun moments(work: LaunchMemory.() -> Unit): List<Pair<LaunchRecord, LaunchRecord>> {
        val seen = mutableListOf<Pair<LaunchRecord, LaunchRecord>>()
        diskWatch = { _, file -> if (file.startsWith(folder) || file == folder) seen += memory.read(window) to memory.read(null) }
        try { memory.work() } finally { diskWatch = null }
        assertTrue(seen.size > 2, "$seen")
        return seen + (memory.read(window) to memory.read(null))
    }

    /** The process may end between any two steps. */
    @Test fun noPageOfBeforeComesBackOncePrivateIsWritten() {
        val egret = LaunchRecord.LastTab(heron.hint.copy(windowID = UUID.randomUUID()))
        for (isLast in listOf(true, false)) for (turn in listOf<LaunchMemory.() -> Unit>({ turnedPrivate(window) }, { write(window, LaunchRecord.Private) })) {
            memory.write(window, heron)
            if (!isLast) memory.write(egret.hint.windowID, egret)
            val seen = moments(turn)
            for ((own, last) in seen) if (own == LaunchRecord.Private) assertFalse(last is LaunchRecord.LastTab, "was last: $isLast")
            assertEquals(LaunchRecord.Private to LaunchRecord.Private, seen.last())
        }
    }

    /** Neither the page of another window nor the one that this window showed before. */
    @Test fun whoeverCannotBeNamedGetsTheNewestPageOrNone() {
        val egret = LaunchRecord.LastTab(heron.hint.copy(windowID = UUID.randomUUID()))
        memory.write(egret.hint.windowID, egret)
        for ((own, last) in moments { write(window, heron) }) if (own == heron) assertTrue(last == heron || last == LaunchRecord.Search)
        assertEquals(heron, memory.read(null))
    }

    @Test fun aClosedTabIsInNoRecord() {
        val other = UUID.randomUUID()
        val egret = LaunchRecord.LastTab(heron.hint.copy(tabID = UUID.randomUUID(), windowID = other))
        memory.write(other, egret)
        memory.write(window, heron)
        memory.forget { it == heron.hint.tabID }
        assertEquals(listOf(LaunchRecord.Search, LaunchRecord.Search, egret), listOf(window, null, other).map(memory::read))
        assertFalse(folder.walk().filter { it.isFile && it.name != "$other" }.any { "heron" in it.readText() })
    }

    @Test fun theOldestWindowsGo() {
        val windows = List(FixedChoices.launchWindows + 2) { UUID.randomUUID() }
        for ((at, id) in windows.withIndex()) {
            memory.write(id, LaunchRecord.LastTab(heron.hint.copy(windowID = id)))
            assertTrue(folder.resolve("$id").setLastModified(1_000_000_000L + at * 1_000))
        }
        memory.write(windows.last(), LaunchRecord.LastTab(heron.hint.copy(windowID = windows.last())))
        assertEquals(windows.drop(2).toSet(), windows.filter { memory.read(it) is LaunchRecord.LastTab }.toSet())
    }

    /** A clock that was set back makes the newest file look like the oldest. */
    @Test fun thoseJustWrittenStay() {
        for (at in 0 until FixedChoices.launchWindows) {
            val id = UUID.randomUUID()
            memory.write(id, LaunchRecord.LastTab(heron.hint.copy(windowID = id)))
            assertTrue(folder.resolve("$id").setLastModified(4_000_000_000_000L + at * 1_000))
        }
        val next = List(3) { UUID.randomUUID() }
        for (id in next) memory.write(id, LaunchRecord.LastTab(heron.hint.copy(windowID = id)))
        assertEquals(next, next.filter { memory.read(it) is LaunchRecord.LastTab }, "each that was written since")
        assertEquals(FixedChoices.launchWindows, folder.list().orEmpty().count { it != "last" })
    }

    @Test fun afterClearingNothingIsThere() {
        memory.clear()
        memory.write(window, heron)
        memory.picture(heron.hint)!!.writeText("a picture")
        memory.clear()
        assertEquals(emptyList<String>(), folder.list().orEmpty().toList())
        folder.delete()
        memory.clear()
    }

    /** Whoever clears hears of it, and comes again. */
    @Test fun whatCannotBeClearedIsSaid() {
        memory.write(window, heron)
        folder.resolve("held").mkdir()
        folder.resolve("held/inside").writeText("x")
        assertThrows<IOException> { memory.clear() }
        folder.resolve("held/inside").delete()
        memory.clear()
        assertEquals(emptyList<String>(), folder.list().orEmpty().toList())
    }
}
