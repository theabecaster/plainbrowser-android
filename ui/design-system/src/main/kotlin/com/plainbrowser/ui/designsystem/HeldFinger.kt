package com.plainbrowser.ui.designsystem

import kotlin.math.abs

/**
 * The finger whose long press opened a menu and that is still down, by its places on the screen. Once it has gone further from its press than a touch
 * may waver it points at rows, and lifting chooses the one it is on. A finger that only lifts leaves the menu open, and with a second finger it is no hold.
 * The hold is that one opening's: it ends with it, and a menu that takes its place gets nothing of it.
 */
internal class HeldFinger(private val slop: Float) {
    private var finger = NONE
    private var downX = 0f
    private var downY = 0f
    private var hasMoved = false
    /** A menu has opened under it. */
    var isHolding = false
        private set

    fun down(id: Int, x: Float, y: Float) {
        finger = id
        downX = x
        downY = y
        hasMoved = false
        isHolding = false
    }

    /** A menu opens: it is this finger's, if one is down that has none yet. */
    fun opens() { isHolding = finger != NONE }

    /** A menu goes. The finger for the next may be down already, and is not its own. */
    fun closes() { if (isHolding) end() }

    /** @return whether it points now */
    fun moves(id: Int, x: Float, y: Float): Boolean {
        if (id != finger) return false
        if (abs(x - downX) > slop || abs(y - downY) > slop) hasMoved = true
        return hasMoved && isHolding
    }

    /** It lifts here, which may be elsewhere than its last move. @return whether it chooses */
    fun lifts(id: Int, x: Float, y: Float) = moves(id, x, y).also { end() }

    /** It was taken away, or a second one came. */
    fun end() {
        finger = NONE
        isHolding = false
    }

    private companion object { const val NONE = -1 }
}
