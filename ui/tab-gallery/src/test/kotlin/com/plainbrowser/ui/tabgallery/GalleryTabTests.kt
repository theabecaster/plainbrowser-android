package com.plainbrowser.ui.tabgallery

import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GalleryTabTests {
    private fun tab(url: String?, title: String = "") = GalleryTab(UUID.randomUUID(), url, title, isPrivate = false, picture = null)

    @Test fun aCardIsCalledByItsTitleElseItsHostElseNothing() {
        assertEquals("Apple", tab("https://www.apple.com/", "  Apple \n").name)
        assertEquals("apple.com", tab("https://www.apple.com/", "  ").name)
        assertEquals("en.wikipedia.org", tab("https://en.wikipedia.org/wiki/Browser").host)
        assertNull(tab(null).name)
        assertNull(tab(null).host)
    }

    @Test fun theNextOneIsTheNextThatIsLeft() {
        val (one, two, three, four, five) = List(5) { tab("https://site$it.example/") }.also { all = it }
        fun next(after: GalleryTab, vararg gone: GalleryTab) = all.nextOf(after.id) { id -> id != after.id && gone.none { it.id == id } }
        assertEquals(four.id, next(three))
        assertEquals("whatever went before it", four.id, next(three, one))
        assertEquals(five.id, next(three, four))
        assertEquals("the nearest before the end", two.id, next(five, four, three))
        assertNull(next(three, one, two, four, five))
    }
    private var all = emptyList<GalleryTab>()

    /** SiteIconViewTests and TabGalleryItem.siteName. */
    @Test fun theLetterIsTheSitesNameNotItsHosts() {
        val letters = mapOf(
            "en.wikipedia.org" to "W", "bbc.co.uk" to "B", "news.ycombinator.com" to "Y", "x.com" to "X", "localhost" to "L", "abc.com.au" to "A", "192.168.1.1" to "1",
        )
        assertEquals(letters, letters.mapValues { siteLetter(it.key) })
        assertNull(siteLetter(null))
        assertNull(siteLetter(""))
    }
}
