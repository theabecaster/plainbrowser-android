package com.plainbrowser.ui.shell

import com.plainbrowser.core.browsercore.CloseAllWording
import com.plainbrowser.core.browsercore.CloseOthersWording
import com.plainbrowser.core.browsercore.ControlRules
import com.plainbrowser.core.browsercore.ControlVisibility
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.platform.strings.R.string
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.Menu
import com.plainbrowser.ui.designsystem.MenuItem
import com.plainbrowser.ui.designsystem.MenuSection
import com.plainbrowser.ui.designsystem.closeQuestion

private enum class Side { Previous, Next }

/**
 * What a long press on More opens where the bar has no button for the tabs (`tabsMenuElements` in the iPhone's shell).
 *
 * A row comes with the step that builds what it opens. So do the second lines, which name a gesture of the bar: "Or swipe up on the bar" with P3-22.
 *
 * @param ask opens a question in the menu's place
 */
internal fun tabsMenu(words: MenuWords, rules: ControlRules, actions: BrowserActions, ask: (Menu) -> Unit): Menu {
    fun row(name: Int, glyph: Glyph, id: String, isEnabled: Boolean = true, act: () -> Unit) = MenuItem.Action(words.text(name), glyph = glyph, id = id, isEnabled = isEnabled, action = act)
    fun neighbour(rule: ControlVisibility, name: Int, glyph: Glyph, id: String, side: Side, go: () -> Unit) = if (!rule.isVisible) null else {
        row(name, glyph, id, rule.isEnabled) {
            Signposter.event(Signposts.tabsMenuSwitch, side)
            go()
        }
    }
    val opening = listOfNotNull(if (rules.menuNewTab) row(string.s_new_tab_b2f8fd63, Glyph.NewTab, "menu.newTab", act = actions::newTab) else null)
    val moves = listOfNotNull(
        neighbour(rules.menuPreviousTab, string.s_previous_tab_80f06bdc, Glyph.PreviousTab, "menu.previousTab", Side.Previous, actions::previousTab),
        neighbour(rules.menuNextTab, string.s_next_tab_a9426fb3, Glyph.NextTab, "menu.nextTab", Side.Next, actions::nextTab),
        if (rules.menuShowAllTabs) row(string.s_show_all_tabs_45ba8865, Glyph.AllTabs, "menu.allTabs", act = actions::showAllTabs) else null,
    )
    val later = listOfNotNull(if (rules.menuReopenClosedTab) row(string.s_reopen_closed_tab_c5a521a2, Glyph.ReopenTab, "menu.reopenClosedTab", act = actions::reopenClosedTab) else null)
    return Menu(listOf(opening, moves, later, closingRows(words, rules, actions.closes(), ask)).filter { it.isNotEmpty() }.map { MenuSection(it) })
}

private fun closingRows(words: MenuWords, rules: ControlRules, closes: TabCloses?, ask: (Menu) -> Unit): List<MenuItem> {
    if (closes == null) return emptyList()
    fun row(name: String, glyph: Glyph, id: String, act: () -> Unit) = MenuItem.Action(name, glyph = glyph, id = id, isDestructive = true, action = act)
    val isPrivate = rules.state.isPrivate
    return listOfNotNull(
        if (rules.menuCloseTab) row(words.text(string.s_close_tab_f271892d), Glyph.Close, "menu.closeTab", closes.tab) else null,
        if (rules.menuCloseOtherTabs && closes.others > 0) {
            val name = words.read(CloseOthersWording.title(closes.others, isPrivate))
            row(name, Glyph.CloseOtherTabs, "menu.closeOtherTabs") {
                if (CloseOthersWording.asks(closes.others)) ask(closeQuestion(name, "confirm.closeOtherTabs", closes.theOthers)) else closes.theOthers()
            }
        } else null,
        if (if (isPrivate) rules.menuCloseAllPrivateTabs else rules.menuCloseAllTabs) {
            val name = words.read(CloseAllWording.title(closes.everyOne, isPrivate))
            row(name, if (isPrivate) Glyph.LeavePrivate else Glyph.CloseAllTabs, if (isPrivate) "menu.closeAllPrivateTabs" else "menu.closeAllTabs") {
                ask(closeQuestion(name, "confirm.closeAllTabs", closes.all))
            }
        } else null,
    )
}
