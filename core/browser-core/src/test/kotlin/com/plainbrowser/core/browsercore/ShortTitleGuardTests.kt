package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** Short titles: the guard of the model. */
class ShortTitleGuardTests {
    private val title = "Amazon.com: Apple AirPods Pro (2nd Generation) Wireless Ear Buds with USB-C Charging"
    private val rules = TitleShortener.shorten(title, host = "www.amazon.com")

    private fun accept(answer: String) = ShortTitleGuard.accept(answer, title, rules)

    @Test fun acceptsACleanCut() {
        assertEquals("AirPods Pro", accept("AirPods Pro"))
        assertEquals("AirPods Pro", accept("\"AirPods Pro.\""))
        assertEquals("AirPods Pro", accept("Title: AirPods Pro"))
    }

    @Test fun refusesInventedWords() {
        assertNull(accept("Apple Earbuds"))
        assertNull(accept("AirPods Pro review"))
        assertNull(accept("the product article subject"))
    }

    @Test fun refusesTwoLinesLongerAndEmpty() {
        assertNull(accept("AirPods\nPro"))
        assertNull(accept(""))
        assertNull(accept(rules.core + " with USB-C"))
    }

    @Test fun refusesTelegraphStyleAndReordering() {
        val headline = "Why cities should ban cars from downtown - The Washington Post"
        assertNull(ShortTitleGuard.accept("Ban cars downtown", headline, TitleShortener.shorten(headline, host = "www.washingtonpost.com")))
        val science = "Scientists map the entire brain of a fruit fly | Science | The Guardian"
        assertNull(ShortTitleGuard.accept("Fruit fly brain map", science, TitleShortener.shorten(science, host = "www.theguardian.com")))
        val index = "Index of /pub/ files and more"
        assertNull(ShortTitleGuard.accept("Index of", index, ShortTitle(index, null)))
    }

    @Test fun allowsOneSkip() {
        val lego = "LEGO Star Wars Millennium Falcon 75375 Building Set : Target"
        val rules = TitleShortener.shorten(lego, host = "www.target.com")
        assertEquals("LEGO Millennium Falcon", ShortTitleGuard.accept("LEGO Millennium Falcon", lego, rules))
        // Three pieces is a rewrite.
        assertNull(ShortTitleGuard.accept("LEGO Falcon Set", lego, rules))
    }

    @Test fun keepsALeadingNumberAndTheSiteAloneIsNothing() {
        val address = "123 Main St, Springfield, IL 62701 | MLS #12345 | Zillow"
        val rules = TitleShortener.shorten(address, host = "www.zillow.com")
        assertNull(ShortTitleGuard.accept("Main St, Springfield", address, rules))
        assertNull(ShortTitleGuard.accept("Zillow", address, rules))
    }

    @Test fun punctuationInNamesCounts() {
        val title = "C programming language reference manual"
        assertNull(ShortTitleGuard.accept("C++ reference", title, ShortTitle(title, null)))
    }

    @Test fun runsFindTheFewestPieces() {
        val source = ShortTitleGuard.words("iPhone 17 Pro and iPhone 17 Pro Max")
        assertEquals(emptyList<List<String>>(), ShortTitleGuard.gaps(listOf("iphone", "17", "pro", "max"), source))
        assertNull(ShortTitleGuard.gaps(listOf("max", "iphone"), source))
    }

    // Android's own.

    @Test fun theLongestAnswer() {
        val words = List(60) { "word$it" }
        val long = words.joinToString(" ")
        fun ofLength(length: Int) = "w".repeat(length)
        assertEquals(ofLength(48), ShortTitleGuard.accept(ofLength(48), ofLength(48) + " " + long, ShortTitle(ofLength(48) + " " + long, null)))
        assertNull(ShortTitleGuard.accept(ofLength(49), ofLength(49) + " " + long, ShortTitle(ofLength(49) + " " + long, null)))
    }

    @Test fun theSitesNameAloneSaysNothing() {
        val rules = ShortTitle("YouTube Music tops the charts everywhere", "YouTube")
        assertNull(ShortTitleGuard.accept("YouTube", "YouTube Music tops the charts everywhere - YouTube", rules))
        assertEquals("YouTube Music", ShortTitleGuard.accept("YouTube Music", "YouTube Music tops the charts everywhere - YouTube", rules))
    }
}
