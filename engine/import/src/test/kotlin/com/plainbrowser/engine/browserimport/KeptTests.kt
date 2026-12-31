package com.plainbrowser.engine.browserimport

import com.plainbrowser.core.storage.ImportedPage
import java.io.File
import kotlin.time.Duration.Companion.days
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** What a file costs once it is read: what it gives, and nothing that was dropped on the way. */
class KeptTests {
    private fun cost(texts: List<List<String?>>) = Kept().also { kept -> texts.forEach { kept.add(*it.toTypedArray()) } }.now()

    private fun <T> reading(text: String, read: (Bytes, Kept) -> List<T>, texts: (T) -> List<String?>) = inFolder { folder ->
        val file = File(folder, "0").also { it.writeText(text) }
        val kept = Kept()
        val found = Bytes(file).use { read(it, kept) }
        assertTrue(found.isNotEmpty())
        assertEquals(cost(found.map(texts)), kept.now())
    }

    @Test fun foldersThatNeverCloseCostNothingInTheEnd() =
        reading("<DL>".repeat(100) + "<A HREF=https://a.example/>A</A>" + "</DL>".repeat(30), { bytes, kept -> NetscapeBookmarks(bytes, now, kept).links() }) { listOf(it.url, it.title) }

    @Test fun theNamesInOneTagCostNothingInTheEnd() = reading(
        "<DL><DT><H3 " + (1..50).joinToString("") { "a$it=com.apple.ReadingList " } + "a1=x>F</H3><DL><A HREF=https://a.example/>A</A>",
        { bytes, kept -> NetscapeBookmarks(bytes, now, kept).links().also { assertTrue(it.single().inReadingList) } },
    ) { listOf(it.url, it.title) }

    @Test fun pagesThatAreDroppedCostNothing() {
        val counted = Kept()
        val pages = CountedPages(counted, mostPages = 2)
        val single = Kept()
        val visits = SingleVisits(single, mostPages = 2)
        for (day in 1..5) {
            pages.add(ImportedPage("https://$day.example/", "t$day", now - day.days, 1))
            val _ = visits.add("https://$day.example/", "t$day", now - day.days)
        }
        val two = cost(listOf(listOf("https://1.example/", "t1"), listOf("https://2.example/", "t2")))
        assertEquals(2, pages.newest().size)
        assertEquals(two, counted.now())
        assertEquals(2, visits.newest().size)
        assertEquals(two, single.now())
    }
}
