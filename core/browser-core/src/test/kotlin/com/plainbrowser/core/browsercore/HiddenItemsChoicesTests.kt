package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

private const val X = "x.example"

/** BrowserCoreTests/HiddenItemsChoicesTests.swift: Hide Distracting Items' stored lists stay small, per site, per selector and in all. */
class HiddenItemsChoicesTests {
    @Test fun keepsTheOrderAndDropsDuplicatesAndEmptyLists() {
        val choices = HiddenItemsChoices().with(listOf("#a", " #b ", "#a", ""), X)
        assertEquals(listOf("#a", "#b"), choices.sites[X])
        assertEquals(2, choices.count(X))
        assertEquals(HiddenItemsChoices(), choices.with(emptyList(), X))
    }

    @Test fun theScrollMarkIsNotAnItemAndGoesWithThem() {
        val choices = HiddenItemsChoices().with(listOf(HiddenItemsChoices.UNLOCK_SCROLL, "#a"), X)
        assertEquals(1, choices.count(X))
        assertEquals(listOf("#a", HiddenItemsChoices.UNLOCK_SCROLL), choices.sites[X])
        assertEquals(null, choices.with(listOf(HiddenItemsChoices.UNLOCK_SCROLL), X).sites[X], "no items, no mark")
    }

    @Test fun capsPerSiteAndSelectorLength() {
        val longest = "x".repeat(FixedChoices.hiddenItemSelectorLimit)
        val many = List(FixedChoices.hiddenItemsPerSite + 5) { "#item$it" }
        val choices = HiddenItemsChoices().with(many + "x$longest", X)
        assertEquals(FixedChoices.hiddenItemsPerSite, choices.count(X))
        assertEquals("#item5", choices.sites[X]?.first(), "the oldest go first")
        assertEquals(1, choices.with(listOf(longest), X).count(X))
    }

    @Test fun theSiteChangedLongestAgoGoesPastTheTotal() {
        val big = List(FixedChoices.hiddenItemsPerSite) { "#" + "a".repeat(200) + it }
        var choices = HiddenItemsChoices()
        var site = 0
        while (choices.bytes < FixedChoices.hiddenItemsTotalLimit - 2000) choices = choices.with(big, "s${site++}.example")
        // Changed once more, it is the newest, and the next one is the oldest.
        choices = choices.with(big, "s0.example").with(big, "new.example")
        expect(choices.bytes <= FixedChoices.hiddenItemsTotalLimit)
        expect("new.example" in choices.sites && "s0.example" in choices.sites && "s1.example" !in choices.sites)
        assertEquals("new.example", choices.order.last())
    }

    /** One site alone may be larger than all may be together. It stays: the person has just hidden something there. */
    @Test fun theSiteJustChangedStays() {
        val large = List(FixedChoices.hiddenItemsPerSite) { "é".repeat(FixedChoices.hiddenItemSelectorLimit - 2) + (it + 10) }
        val choices = HiddenItemsChoices().with(listOf("#a"), "old.example").with(large, X).with(large + "#more", X)
        assertEquals(listOf(X), choices.order.filter { it == X })
        expect(choices.bytes > large.sumOf { it.length }, "bytes, not characters")
    }

    @Test fun rebuildsFromStoredOrder() {
        val sites = mapOf("b.example" to listOf("#b"), "a.example" to listOf("#a"), "d.example" to listOf("#d"), "c.example" to listOf("#c"))
        val choices = HiddenItemsChoices.of(sites, listOf("b.example", "gone.example", "a.example"))
        assertEquals(listOf("b.example", "a.example", "c.example", "d.example"), choices.order, "a site that the order leaves out comes last")
        assertEquals(sites, choices.sites)
    }

    /** Hidden once more, a site is the newest: that alone is a change, for whoever watches. */
    @Test fun anotherOrderIsAnotherValue() {
        val before = HiddenItemsChoices().with(listOf("#a"), X).with(listOf("#b"), "b.example")
        val after = before.with(listOf("#a"), X)
        assertEquals(before.sites, after.sites)
        assertNotEquals(before, after)
    }
}
