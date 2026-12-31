package com.plainbrowser.ui.designsystem

/** One role of [Palette]: a colour for each [Look], made once. Asking it is a read of an array. The number is Android's: alpha, red, green, blue. */
class PlainColor internal constructor(private val argb: IntArray) {
    operator fun get(look: Look): Int = argb[look.index]

    /** The same colours, thinned to [alpha]. */
    internal fun thinned(alpha: Double) = PlainColor(IntArray(argb.size) { withAlpha(argb[it], alpha) })

    internal companion object {
        fun each(pick: (Look) -> Int) = PlainColor(
            IntArray(Look.COUNT) { pick(Look(isDark = it and 1 != 0, isPrivate = it and 2 != 0, isHighContrast = it and 4 != 0)) },
        )

        /** [rgb] in every look. */
        fun of(rgb: Int, alpha: Double = 1.0) = rgb(rgb, alpha).let { color -> each { color } }

        fun of(light: PlainColor, dark: PlainColor) = each { (if (it.isDark) dark else light)[it] }

        /** One colour on Paper and another inside what is private. */
        fun outside(regular: PlainColor, inside: PlainColor) = each { (if (it.isPrivate) inside else regular)[it] }

        fun rgb(rgb: Int, alpha: Double = 1.0) = withAlpha(rgb, alpha)

        private fun withAlpha(color: Int, alpha: Double) = color.withAlpha(alpha)
    }
}

/** This colour, letting through what [alpha] leaves. */
internal fun Int.withAlpha(alpha: Double) = (Math.round(alpha * 255).toInt() shl 24) or (this and 0xFFFFFF)
