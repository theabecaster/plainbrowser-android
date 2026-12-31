package com.plainbrowser.spike.engine

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TabPagesTest {
    private val pages = TabPages()
    private val a = "https://a.example/story"
    private val b = "https://b.example/listed"
    private fun source(vararg headers: Pair<String, String>) = pages.sourceOf(headers.toMap()).address

    private fun commit(address: String): Boolean {
        pages.began(address)
        return pages.committed(address)
    }

    /** The review's first case: page A is on screen, B is on its way, and A still loads things. */
    @Test fun `loads belong to the page on screen until the next one is there`() {
        commit(a)
        pages.began(b)
        assertEquals("https://a.example/", source())
        assertEquals("https://a.example/", source("Referer" to "https://a.example/"))
        pages.ended()
        assertEquals("https://a.example/", source("Referer" to "https://b.example/"), "B never came")
        commit(b)
        assertEquals("https://b.example/", source())
    }

    /** Seen on a phone: the first loads of a page may come before WebView tells of its commit. */
    @Test fun `a load that names the page on its way belongs to that one`() {
        commit(a)
        pages.began(b)
        assertEquals("https://b.example/", source("referer" to "https://b.example/listed"))
        assertEquals("https://b.example/", source("Origin" to "https://b.example"))
        assertEquals("https://a.example/", source("Referer" to "https://c.example/"), "a frame's own loads")
    }

    /** The review's second case: a refused link to B, then a form whose answer sends to B. */
    @Test fun `what was asked counts for its own navigation alone`() {
        commit(a)
        pages.began(b)
        pages.ended()
        pages.requested("https://a.example/form")
        assertTrue(pages.committed(b), "nobody asked about this hop")
        assertFalse(commit(b))
        pages.began(b)
        pages.requested("https://a.example/form")
        assertTrue(pages.committed(b), "another navigation took its place")
    }

    @Test fun `a hop that was asked is not asked again`() {
        pages.began(a)
        pages.requested(a)
        pages.hop(b)
        assertFalse(pages.committed(b))
        assertTrue(pages.committed(b), "the record ends with the commit")
    }

    @Test fun `an answer for a navigation that is over is dropped`() {
        val first = pages.began(a)
        assertTrue(pages.isCurrent(first))
        val second = pages.began(b)
        assertFalse(pages.isCurrent(first))
        assertTrue(pages.isCurrent(second))
        pages.ended()
        assertFalse(pages.isCurrent(second))
    }
}
