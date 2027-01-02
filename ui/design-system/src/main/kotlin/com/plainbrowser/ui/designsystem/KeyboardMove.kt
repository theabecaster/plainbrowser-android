package com.plainbrowser.ui.designsystem

/**
 * The way of a sheet or a bar with one move of the keyboard, in pixels. The bars' own moves run beside it and say the same things of themselves, so only what the
 * keyboard's says counts. A second move of the keyboard takes the place of the first, whose end may come later.
 *
 * @param Move what the system calls a move
 */
class KeyboardMove<Move : Any> {
    private var move: Move? = null
    private var from = 0f
    private var to = 0f

    val isMoving get() = move != null

    fun begins(move: Move, from: Float) {
        this.move = move
        this.from = from
        to = from
    }

    /** The layout before its first frame has found the new place. */
    fun starts(move: Move, to: Float) { if (move == this.move) this.to = to }

    /** @return where the sheet is now; null: nothing moves it */
    fun at(running: List<Move>, share: (Move) -> Float): Float? {
        val move = running.firstOrNull { it == move } ?: return null
        return from + (to - from) * share(move)
    }

    /** @return whether this was the sheet's */
    fun ends(move: Move): Boolean = (move == this.move).also { if (it) end() }

    fun end() { move = null }
}
