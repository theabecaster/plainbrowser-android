package com.plainbrowser.core.browsercore

/**
 * Whether the signs of the status bar have something dark behind them: a ground, and a veil over it that a sheet and the open address field each bring as far as they are open.
 *
 * At which strength of the veil the signs turn is worked out once for each ground. A frame of a sheet's motion compares a number.
 */
class StatusSigns {
    /** Whoever sets it hears at once how it is: a screen knows its ground before anybody listens. */
    var changed: ((isOverDark: Boolean) -> Unit)? = null
        set(value) {
            field = value
            isOverDark?.let { value?.invoke(it) }
        }
    private var isOverDark: Boolean? = null

    private var ground = 0
    private var veil = 0
    private var turnsAt: Double? = null
    private var sheet = 0f
    private var field = 0f

    /** @param veil 0xAArrggbb, as strong as it gets */
    fun over(ground: Int, veil: Int) {
        if (turnsAt != null && ground == this.ground && veil == this.veil) return
        this.ground = ground
        this.veil = veil
        turnsAt = PageGround.turnsAt(veil, ground)
        tell()
    }

    /** How much of the veil each of the two has over the ground now, 0 to 1. */
    fun veiled(sheet: Float, field: Float) {
        this.sheet = sheet
        this.field = field
        tell()
    }

    private fun tell() {
        val whole = (veil ushr 24) / 255.0
        val isDark = 1 - (1 - whole * sheet) * (1 - whole * field) >= (turnsAt ?: return)
        if (isDark == isOverDark) return
        isOverDark = isDark
        changed?.invoke(isDark)
    }
}
