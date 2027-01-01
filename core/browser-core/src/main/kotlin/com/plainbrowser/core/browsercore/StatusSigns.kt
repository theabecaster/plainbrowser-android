package com.plainbrowser.core.browsercore

/**
 * Whether the signs of the status bar have something dark behind them: a ground, and over it the veils of the open address field, of a sheet and of a held row's
 * menu, each as strong as it is open.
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
    private var menu = 0f

    /** The veils are 0xAArrggbb, as strong as they get. A held row's menu has the sheet's. */
    fun over(ground: Int, sheetVeil: Int, fieldVeil: Int) {
        this.ground = ground
        this.sheetVeil = sheetVeil
        this.fieldVeil = fieldVeil
        tell()
    }

    /** How much of its veil each of them has over the ground now, 0 to 1. */
    fun veiled(sheet: Float, field: Float, menu: Float = 0f) {
        if (sheet == this.sheet && field == this.field && menu == this.menu) return
        this.sheet = sheet
        this.field = field
        this.menu = menu
        tell()
    }

    private fun tell() {
        fun under(veil: Int, share: Float, color: Int) = if (share == 0f) color else PageGround.under(veil, (veil ushr 24) / 255.0 * share, color)
        // A sheet lies over the field, and a menu over both.
        val isDark = PageGround.isDark(under(sheetVeil, menu, under(sheetVeil, sheet, under(fieldVeil, field, ground ?: return))))
        if (isDark == isOverDark) return
        isOverDark = isDark
        changed?.invoke(isDark)
    }
}
