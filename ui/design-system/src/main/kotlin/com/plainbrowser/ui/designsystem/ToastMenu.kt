package com.plainbrowser.ui.designsystem

/**
 * The menu of a toast's button opens in [menu], the window's one menu, asked for at the first touch. A choice goes through the toast, which
 * leaves with it. The finger that opened it with a long press may go on to a row and lift there.
 */
fun PaperToastView.opensMenusIn(menu: () -> PlainMenu) {
    stillHeld = { menu().follow(it) }
    openMenu = { button, choices, closed ->
        menu().open(Menu(listOf(MenuSection(choices.map { choice -> MenuItem.Action(choice.title, choice.subtitle, glyph = choice.symbol, id = choice.identifier) { choose(choice) } }))), button, closed = closed)
    }
}
