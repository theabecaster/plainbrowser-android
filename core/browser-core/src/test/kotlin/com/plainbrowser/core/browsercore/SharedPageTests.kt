package com.plainbrowser.core.browsercore

import kotlin.time.Duration.Companion.microseconds
import kotlin.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** What iOS's `ShareSavesTests` says of the address, the title and the time. */
class SharedPageTests {
    private val at = Instant.fromEpochMilliseconds(1_765_000_000_123)
    private fun page(address: String, title: String? = null) = SharedPage.of(address, title, at)

    @Test fun onlyAWebPageIsKept() {
        for (address in listOf("https://example.com/a", "HTTP://example.com", "http://127.0.0.1:8080/x?y#z")) assertEquals(address, page(address)?.url)
        for (address in listOf("mailto:a@b.c", "file:///etc/hosts", "ftp://example.com/", "https:///path", "https:", "example.com", "just words", "")) assertNull(page(address), address)
        // As the iPhone writes it out.
        assertEquals("https://example.com/a%20b", page("https://example.com/a b")?.url)
    }

    @Test fun anAddressHas64KilobytesAtMost() {
        val start = "https://example.com/?q="
        val longest = start + "a".repeat(64 * 1024 - start.length)
        assertEquals(longest, page(longest)?.url)
        assertNull(page(longest + "a"))
        // Written out it is three times as long.
        assertNull(page(start + " ".repeat(30_000) + "a"))
    }

    @Test fun aTitleIsTrimmedAndAnEmptyOneIsNone() {
        assertEquals(listOf("The long way home", null, null), listOf("  The long way home \n", " \n", null).map { page("https://example.com/", it)!!.title })
    }

    /** A screen that is made anew has whole milliseconds, and the same page. */
    @Test fun aPageComesBackAsItWas() {
        val page = SharedPage.of("https://example.com/a b", " A ", at + 700.microseconds)!!
        assertEquals(at, page.at)
        val again = SharedPage.of(page.url, page.title, Instant.fromEpochMilliseconds(page.at.toEpochMilliseconds()), page.share)!!
        assertEquals(page.run { listOf(share, url, title, at) }, again.run { listOf(share, url, title, at) })
        assertNotEquals(page.share, SharedPage.of("https://example.com/a b", " A ", at)!!.share, "each share is its own")
    }
}
