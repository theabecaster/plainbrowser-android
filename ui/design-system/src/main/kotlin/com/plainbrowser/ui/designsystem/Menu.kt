package com.plainbrowser.ui.designsystem

/**
 * What a [PlainMenu] offers. It is made as the menu opens, so it says what is true then.
 *
 * @property startsAtFoot its last row is the nearest one: where they do not all fit, the first ones are scrolled away
 * @property hasAccentSigns its signs have the accent, also the one of a red row: the menus of a sheet's rows
 * @property asks it is a question ([asking])
 */
class Menu private constructor(val sections: List<MenuSection>, val title: String?, val startsAtFoot: Boolean, val hasAccentSigns: Boolean, internal val asks: Asked?) {
    constructor(sections: List<MenuSection>, title: String? = null, startsAtFoot: Boolean = false, hasAccentSigns: Boolean = false) : this(sections, title, startsAtFoot, hasAccentSigns, null)

    /** What a question says under its title. */
    internal class Asked(val message: String?)

    companion object {
        /** A question (`confirmationDialog`): a smaller card that points at what asked, its words, and each answer on a capsule. A touch beside it is the way out. */
        fun asking(title: String?, message: String?, answers: List<MenuItem.Action>) = Menu(listOf(MenuSection(answers)), title, false, false, Asked(message))
    }
}

/**
 * Rows with a line between them and the next section's.
 *
 * @property isSideBySide its items share one row, each a glyph over a word or two: the steps of a zoom
 */
class MenuSection(val items: List<MenuItem>, val title: String? = null, val isSideBySide: Boolean = false)

/**
 * @property id how a test and a place mark find it
 * @property spoken what TalkBack says for it, where that is not the words on it
 */
sealed class MenuItem(val title: String, val subtitle: String?, val glyph: Glyph?, val id: String?, val spoken: String?, val isEnabled: Boolean) {
    /**
     * @property isOn it is the choice that holds, or a switch that is on; null for a row that is neither
     * @property keepsOpen the menu stays, for the next step of a zoom
     */
    class Action(
        title: String, subtitle: String? = null, glyph: Glyph? = null, id: String? = null, spoken: String? = null, isEnabled: Boolean = true,
        val isOn: Boolean? = null, val isDestructive: Boolean = false, val keepsOpen: Boolean = false, val action: () -> Unit,
    ) : MenuItem(title, subtitle, glyph, id, spoken, isEnabled)

    /** Leads to a page of its own in the same menu. With an [id] that page stays open when the menu's choices change. */
    class More(
        title: String, val sections: List<MenuSection>, subtitle: String? = null, glyph: Glyph? = null, id: String? = null, spoken: String? = null, isEnabled: Boolean = true,
    ) : MenuItem(title, subtitle, glyph, id, spoken, isEnabled)
}

/** What the menu shows now. [leadsBack]: its title is the way back to the page above. */
internal class MenuPage(
    val title: String?, val sections: List<MenuSection>, val leadsBack: Boolean, val startsAtFoot: Boolean = false, val hasAccentSigns: Boolean = false, val asks: Menu.Asked? = null,
)

/** How a page comes: with the menu, from the one above it, back to that, or in the place of itself. */
internal enum class MenuChange { Fresh, Deeper, Back, Same }

/** What a menu is drawn on. */
internal interface MenuPaper {
    fun arrive()
    fun show(page: MenuPage, change: MenuChange)
    /** Takes no finger from now on, and calls [gone] once nobody sees it. */
    fun leave(gone: () -> Unit)
}

/**
 * What a menu does from its opening to its end. A row does something only while it is on the page that shows, and a choice counts once: on its way out
 * the menu takes nothing. It counts as open for [MenuPresence] until it is gone.
 */
internal class MenuTurns(private val paper: MenuPaper, private val closed: () -> Unit) {
    /** One opening. */
    private class Opening(var menu: Menu) {
        val path = mutableListOf<MenuItem.More>()
        var isLeaving = false
        val sections get() = path.lastOrNull()?.sections ?: menu.sections
        fun page() = MenuPage(path.lastOrNull()?.title ?: menu.title, sections.filter { it.items.isNotEmpty() }, path.isNotEmpty(), menu.startsAtFoot && path.isEmpty(), menu.hasAccentSigns, menu.asks)
    }

    private var now: Opening? = null

    /** It takes choices. */
    val isOpen get() = now?.isLeaving == false

    /**
     * One that is still there ends first, and so does one that opened as that ended.
     *
     * @param begins sets what this opening needs, once nothing of another is left
     */
    fun open(menu: Menu, begins: () -> Unit = {}) {
        val opening = Opening(menu)
        // Before the end of the last: who waits for a moment without a menu has none here.
        MenuPresence.opened(opening)
        while (now != null) end()
        begins()
        if (opening.page().sections.isEmpty()) {
            closed()
            return MenuPresence.ended(opening)
        }
        now = opening
        paper.show(opening.page(), MenuChange.Fresh)
        paper.arrive()
    }

    fun choose(item: MenuItem) {
        val opening = now?.takeIf { isOpen && item.isEnabled } ?: return
        if (opening.sections.none { section -> section.items.any { it === item } }) return
        when (item) {
            is MenuItem.More -> {
                opening.path += item
                paper.show(opening.page(), MenuChange.Deeper)
            }
            is MenuItem.Action -> {
                if (!item.keepsOpen) close()
                item.action()
            }
        }
    }

    /** To the page above; false on the first one. */
    fun back(): Boolean {
        val opening = now?.takeIf { isOpen && it.path.isNotEmpty() } ?: return false
        opening.path.removeAt(opening.path.lastIndex)
        paper.show(opening.page(), MenuChange.Back)
        return true
    }

    /** Other choices in the open menu. The page that shows stays, found by its id, or gives way to the nearest above it that is still there. */
    fun change(menu: Menu) {
        val opening = now?.takeIf { isOpen } ?: return
        val before = opening.path.toList()
        opening.menu = menu
        opening.path.clear()
        for (step in before) opening.path += opening.sections.flatMap { it.items }.firstNotNullOfOrNull { (it as? MenuItem.More)?.takeIf { more -> more.id != null && more.id == step.id } } ?: break
        if (opening.page().sections.isEmpty()) return close()
        paper.show(opening.page(), if (opening.path.size < before.size) MenuChange.Back else MenuChange.Same)
    }

    /** The row [id] of the page that shows. */
    fun found(id: String): MenuItem? = now?.takeIf { isOpen }?.sections?.flatMap { it.items }?.firstOrNull { it.id == id }

    fun close() {
        val opening = now?.takeIf { isOpen } ?: return
        opening.isLeaving = true
        paper.leave { if (now === opening) end() }
    }

    /** Gone at once: its window went, or another opens. */
    fun end() {
        val opening = now ?: return
        now = null
        // First all of it is put away: who waits for the end may open the next menu at once.
        closed()
        MenuPresence.ended(opening)
    }
}
