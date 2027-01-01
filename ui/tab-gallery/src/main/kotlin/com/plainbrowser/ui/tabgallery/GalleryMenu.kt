package com.plainbrowser.ui.tabgallery

import com.plainbrowser.core.browsercore.GalleryRules
import com.plainbrowser.platform.strings.R.string
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.Menu
import com.plainbrowser.ui.designsystem.MenuItem
import com.plainbrowser.ui.designsystem.MenuSection

/** What More holds (`galleryMenuItems`). A row comes with the step that builds what it opens: the search, the archive, other devices and profiles. */
internal fun galleryMenu(rules: GalleryRules, text: (Int) -> String, reopen: () -> Unit, askToCloseAll: () -> Unit) = Menu(
    listOfNotNull(
        if (rules.reopenClosedTab) MenuSection(listOf(MenuItem.Action(text(string.s_reopen_closed_tab_c5a521a2), glyph = Glyph.ReopenTab, id = "gallery.reopenClosedTab", action = reopen))) else null,
        if (rules.closeAllTabs) {
            val name = if (rules.state.isPrivateList) string.s_close_all_private_tabs_fff31364 else string.s_close_all_tabs_8ef6db6d
            MenuSection(listOf(MenuItem.Action(text(name), glyph = Glyph.Close, id = "gallery.closeAll", isDestructive = true, action = askToCloseAll)))
        } else null,
    ),
)
