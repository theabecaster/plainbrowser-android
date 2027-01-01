package com.plainbrowser.ui.shell

import com.plainbrowser.core.browsercore.ControlRules
import com.plainbrowser.core.browsercore.ControlVisibility
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.platform.strings.R.string
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.Menu
import com.plainbrowser.ui.designsystem.MenuItem
import com.plainbrowser.ui.designsystem.MenuSection

private enum class Side { Previous, Next }

/**
 * What a long press on More opens where the bar has no button for the tabs (`tabsMenuElements` in the iPhone's shell).
 *
 * A row comes with the step that builds what it opens. So do the second lines, which name a gesture of the bar: "Or swipe up on the bar" with P3-22.
 */
internal fun tabsMenu(words: MenuWords, rules: ControlRules, actions: BrowserActions): Menu {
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
    return Menu(listOf(opening, moves).filter { it.isNotEmpty() }.map { MenuSection(it) })
}
