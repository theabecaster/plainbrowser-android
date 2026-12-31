package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** What `:core:storage`'s `FavoritesTests` ask of whole searches, here for the rule alone. */
class FavoriteQueryTests {
    private fun query(typed: String) = FavoriteQuery(HistoryQuery(typed))

    @Test fun everyWordIsSomewhere() {
        assertTrue(query("menu CAFE").matches("https://www.shop.example/caf%C3%A9", "Menü"))
        assertFalse(query("menu tea").matches("https://shop.example/", "Menu"))
        assertTrue(query("xamp").matches("https://shop.example/", null), "inside a word too")
    }

    @Test fun oneLetterFindsTheBeginningOfAnAddress() {
        assertTrue(query("S").matches("https://www.shop.example/", null))
        assertFalse(query("m").matches("https://shop.example/", "Menu"))
        assertFalse(query("").matches("https://shop.example/", "Menu"))
    }

    @Test fun theSiteOfTheTopHitWhileItIsAHost() {
        val typed = query("https://www.tide")
        assertTrue(typed.isLead("tides.example/charts"))
        assertFalse(typed.isLead("charts.example/tide"))
        assertEquals("tides.example", typed.site("tides.example/charts"))
        assertNull(typed.site("tides.example"), "it is the hit itself")
        assertNull(query("tides.example/ch").site("tides.example/charts"))
    }
}
