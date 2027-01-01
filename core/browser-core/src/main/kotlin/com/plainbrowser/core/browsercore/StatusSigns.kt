package com.plainbrowser.core.browsercore

/**
 * Whether the signs of the status bar have something dark behind them: a ground, and over it the veils of the open address field and of a sheet, each as strong as it is open.
 */
class StatusSigns {
    /** Whoever sets it hears at once how it is: a screen knows its ground before anybody listens. */
    var changed: ((isOverDark: Boolean) -> Unit)? = null
        set(value) {
            field = value
            isOverDark?.let { value?.invoke(it) }
        }
    private var isOverDark: Boolean? = null

    private var ground: Int? = null
    private var sheetVeil = 0
    private var fieldVeil = 0
    private var sheet = 0f
    private var field = 0f

    /** The veils are 0xAArrggbb, as strong as they get. */
    fun over(ground: Int, sheetVeil: Int, fieldVeil: Int) {
        this.ground = ground
        this.sheetVeil = sheetVeil
        this.fieldVeil = fieldVeil
        tell()
    }

    /** How much of its veil each of the two has over the ground now, 0 to 1. */
    fun veiled(sheet: Float, field: Float) {
        if (sheet == this.sheet && field == this.field) return
        this.sheet = sheet
        this.field = field
        tell()
    }

    private fun tell() {
        fun under(veil: Int, share: Float, color: Int) = if (share == 0f) color else PageGround.under(veil, (veil ushr 24) / 255.0 * share, color)
        // A sheet lies over the field.
        val isDark = PageGround.isDark(under(sheetVeil, sheet, under(fieldVeil, field, ground ?: return)))
        if (isDark == isOverDark) return
        isOverDark = isDark
        changed?.invoke(isDark)
    }
}
