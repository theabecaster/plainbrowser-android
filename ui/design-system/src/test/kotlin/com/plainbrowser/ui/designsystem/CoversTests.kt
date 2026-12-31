package com.plainbrowser.ui.designsystem

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What lies under the layers of one window, without a view: a sheet over a page, and a menu over both. */
class CoversTests {
    private val hidden = mutableListOf<String>()
    private val given = mutableListOf<String>()
    private val covers = Covers<String, String>({ hidden += it; "$it before" }, { view, before -> hidden -= view; given += before }) { view, top -> view.startsWith("$top.") }

    private fun lay(top: String, under: List<String>, focus: String? = null) = covers.lay(top, under, focus)

    @Test fun oneLayerHidesAndGivesBack() {
        lay("sheet", listOf("page", "bar"))
        assertEquals(listOf("page", "bar"), hidden)
        covers.lift("sheet")
        assertEquals(emptyList<String>(), hidden)
        assertEquals(listOf("page before", "bar before"), given)
    }

    /** The lower one goes first: the page stays hidden under the other, and comes back as it was before both. */
    @Test fun theLowerOneMayGoFirst() {
        lay("sheet", listOf("page"))
        lay("menu", listOf("page", "sheet"))
        covers.lift("sheet")
        assertEquals(listOf("page", "sheet"), hidden)
        assertEquals(listOf(true, false), listOf("page", "menu").map(covers::isHidden))
        assertEquals(emptyList<String>(), given)
        covers.lift("menu")
        assertEquals(emptyList<String>(), hidden)
        assertEquals(listOf("page before", "sheet before"), given)
    }

    @Test fun theUpperOneLeavesTheRestToTheLower() {
        lay("sheet", listOf("page"))
        lay("menu", listOf("page", "sheet"))
        covers.lift("menu")
        assertEquals(listOf("page"), hidden)
        assertEquals(listOf("sheet before"), given)
    }

    @Test fun eachGivesTheFocusBack() {
        lay("sheet", listOf("page"), focus = "page.field")
        lay("menu", listOf("page", "sheet"), focus = "sheet.row")
        assertEquals("sheet.row", covers.lift("menu"))
        assertEquals("page.field", covers.lift("sheet"))
        assertNull(covers.lift("sheet"))
    }

    /** What the menu would give it back to is gone with the sheet: it goes to where the sheet had it from. */
    @Test fun theFocusOfALayerThatIsGoneGoesOnDown() {
        lay("sheet", listOf("page"), focus = "page.field")
        lay("menu", listOf("page", "sheet"), focus = "sheet.row")
        covers.lift("sheet")
        assertEquals("page.field", covers.lift("menu"))
    }

    /** The host's views come and go under an open layer: each is hidden as it comes, and as it was once it is elsewhere. */
    @Test fun whatComesIsHiddenAndWhatGoesIsGivenBack() {
        lay("sheet", listOf("page", "bar"))
        lay("menu", listOf("page", "bar", "sheet"))
        covers.changed("sheet", listOf("page", "toast"))
        covers.changed("menu", listOf("page", "toast", "sheet"))
        assertEquals(setOf("page", "toast", "sheet"), hidden.toSet())
        assertEquals("once", 3, hidden.size)
        assertEquals(listOf("bar before"), given)
        covers.lift("sheet")
        covers.lift("menu")
        assertEquals(emptyList<String>(), hidden)
        assertEquals("not a second time", 1, given.count { it == "bar before" })
        covers.changed("menu", listOf("page"))
        assertEquals("no layer, nothing hidden", emptyList<String>(), hidden)
    }

    @Test fun oneThatLiesTwiceCountsOnce() {
        lay("menu", listOf("page"))
        lay("menu", listOf("page"))
        covers.lift("menu")
        assertEquals(emptyList<String>(), hidden)
        assertEquals("page before", given.last())
    }
}
