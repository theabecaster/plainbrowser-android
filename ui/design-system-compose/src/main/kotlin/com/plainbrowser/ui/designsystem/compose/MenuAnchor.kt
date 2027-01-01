package com.plainbrowser.ui.designsystem.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import com.plainbrowser.ui.designsystem.Menu
import com.plainbrowser.ui.designsystem.MenuSection
import com.plainbrowser.ui.designsystem.PlainMenu

/** The part of a screen that the window's menu opens at, and that takes it along when it goes. */
class MenuAnchor internal constructor(private val menu: PlainMenu?) {
    internal var there: LayoutCoordinates? = null
    private var opening: PlainMenu.Opening? = null

    /** @param name what TalkBack calls it */
    fun open(sections: List<MenuSection>, name: String) {
        opening = menu?.open(Menu(sections), name) { place -> there?.takeIf { it.isAttached }?.boundsInWindow()?.run { place.set(left, top, right, bottom) } != null }
    }

    internal fun close() { opening?.close() }
}

/** @param keys what the menu is of: when one changes, the menu goes */
@Composable fun rememberMenuAnchor(vararg keys: Any?): MenuAnchor {
    val menu = LocalPlainMenu.current
    val anchor = remember(menu, *keys) { MenuAnchor(menu) }
    DisposableEffect(anchor) { onDispose(anchor::close) }
    return anchor
}

fun Modifier.anchors(anchor: MenuAnchor) = onGloballyPositioned { anchor.there = it }
