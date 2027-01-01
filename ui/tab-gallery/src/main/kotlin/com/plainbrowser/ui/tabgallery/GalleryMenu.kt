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

/**
 * What a held card offers. A row for the other pane comes with the panes.
 *
 * @param others the name of Close Other Tabs; null: there is nothing else to close
 */
internal fun cardMenu(hasPage: Boolean, others: String?, text: (Int) -> String, acts: CardActs) = Menu(
    listOfNotNull(
        if (hasPage) {
            MenuSection(
                listOf(
                    MenuItem.Action(text(string.s_copy_link_724e78a3), glyph = Glyph.CopyLink, id = "card.copyLink", action = acts.copyLink),
                    MenuItem.Action(text(string.s_share_29887a5f), glyph = Glyph.Share, id = "card.share", action = acts.share),
                ),
            )
        } else null,
        MenuSection(
            listOfNotNull(
                MenuItem.Action(text(string.s_close_tab_f271892d), text(string.s_or_swipe_the_card_up_078faeb5), Glyph.Close, "card.closeTab", isDestructive = true, action = acts.close),
                others?.let { MenuItem.Action(it, glyph = Glyph.CloseOtherTabs, id = "menu.closeOtherTabs", isDestructive = true, action = acts.closeOthers) },
            ),
        ),
    ),
)

internal class CardActs(val copyLink: () -> Unit, val share: () -> Unit, val close: () -> Unit, val closeOthers: () -> Unit)
