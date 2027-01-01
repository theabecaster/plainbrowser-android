package com.plainbrowser.ui.tabgallery

import com.plainbrowser.core.browsercore.GalleryRules
import com.plainbrowser.core.browsercore.GalleryState
import com.plainbrowser.platform.strings.R.string
import com.plainbrowser.ui.designsystem.MenuItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What stands behind the gallery's More. When a row stands there is `GalleryRules`. */
class GalleryMenuTests {
    private val done = mutableListOf<String>()
    private fun rows(state: GalleryState) =
        galleryMenu(GalleryRules(state), { "$it" }, { done += "reopen" }) { done += "ask" }.sections.map { section -> section.items.map { it as MenuItem.Action } }

    @Test fun rows() {
        val (reopen, close) = rows(GalleryState(listCount = 3, closableCount = 3, hasClosed = true)).map { it.single() }
        assertEquals("gallery.reopenClosedTab" to "${string.s_reopen_closed_tab_c5a521a2}", reopen.id to reopen.title)
        assertEquals("gallery.closeAll" to "${string.s_close_all_tabs_8ef6db6d}", close.id to close.title)
        assertTrue(close.isDestructive && !reopen.isDestructive)
        reopen.action()
        close.action()
        assertEquals(listOf("reopen", "ask"), done)
    }

    @Test fun inPrivateNothingComesBack() {
        val rows = rows(GalleryState(listCount = 1, closableCount = 1, hasClosed = true, isPrivateList = true))
        assertEquals(listOf("${string.s_close_all_private_tabs_fff31364}"), rows.flatten().map { it.title })
    }

    /** And then the bar has no More. */
    @Test fun aTabAloneHasNothing() = assertEquals(0, rows(GalleryState(listCount = 1, closableCount = 1)).size)
}
