package com.plainbrowser.engine.web

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SiteListsTests {
    private val stored = mutableSetOf("a.com", "b.com")
    private val lists = SiteLists(object : SiteList {
        override fun contains(site: String) = site in stored
        override fun set(site: String, isIn: Boolean) { if (isIn) stored += site else stored -= site }
    })
    private fun has(isPrivate: Boolean) = listOf("a.com", "b.com", "c.com").filter { it in lists.of(isPrivate) }

    @Test fun aPrivateChoiceGoesOverTheStoredOneAndIsNotKept() {
        assertEquals(listOf("a.com", "b.com"), has(isPrivate = true), "it begins with the stored ones")
        lists.of(isPrivate = true).set("a.com", false)
        lists.of(isPrivate = true).set("c.com", true)
        assertEquals(listOf("b.com", "c.com"), has(isPrivate = true))
        assertEquals(listOf("a.com", "b.com"), has(isPrivate = false), "nothing of it is written")
        lists.of(isPrivate = false).set("b.com", false)
        assertEquals(listOf("c.com"), has(isPrivate = true), "of a site without a choice of its own the stored one holds")
        lists.privateSessionEnded()
        assertEquals(listOf("a.com"), has(isPrivate = true))
    }
}
