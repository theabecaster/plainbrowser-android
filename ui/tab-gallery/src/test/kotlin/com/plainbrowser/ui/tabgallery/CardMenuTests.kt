package com.plainbrowser.ui.tabgallery

import com.plainbrowser.platform.strings.R.string
import com.plainbrowser.ui.designsystem.MenuItem
import org.junit.Assert.assertEquals
import org.junit.Test

/** What a held card offers. */
class CardMenuTests {
    private val done = mutableListOf<String>()
    private fun rows(hasPage: Boolean = true, others: String? = null) =
        cardMenu(hasPage, others, { "$it" }, CardActs({ done += "copy" }, { done += "share" }, { done += "close" }, { done += "others" })).sections.map { section -> section.items.map { it as MenuItem.Action } }

    @Test fun aPageAmongOthers() {
        val rows = rows(others = "Close 2 Other Tabs")
        val words = listOf(listOf(string.s_copy_link_724e78a3, string.s_share_29887a5f).map { "$it" }, listOf("${string.s_close_tab_f271892d}", "Close 2 Other Tabs"))
        assertEquals(words, rows.map { section -> section.map { it.title } })
        assertEquals("only closing is red", listOf(listOf(false, false), listOf(true, true)), rows.map { section -> section.map { it.isDestructive } })
        rows.flatten().forEach { it.action() }
        assertEquals(listOf("copy", "share", "close", "others"), done)
    }

    @Test fun closeTellsOfTheSwipe() = assertEquals("${string.s_or_swipe_the_card_up_078faeb5}", rows().last().first().subtitle)

    @Test fun anEmptyTabAloneOnlyCloses() = assertEquals(listOf("${string.s_close_tab_f271892d}"), rows(hasPage = false).flatten().map { it.title })
}
