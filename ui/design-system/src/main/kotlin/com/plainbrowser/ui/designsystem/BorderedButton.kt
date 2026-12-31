package com.plainbrowser.ui.designsystem

/**
 * The colours of the iPhone's bordered button (`passportSecondButton`): a word in a colour, on that colour thinned.
 *
 * Someone who turned higher contrast on needs 4.5 to 1 for the red on itself, thinned, so there the word goes a quarter of
 * the way to black, by night to white. Its ground stays the iPhone's.
 */
object BorderedButton {
    /** How strong the ground is: measured on the iPhone's own Delete (docs/research/img/add-friends-redesign at the pin, the requests). */
    const val GROUND = 0.18f

    /** The word of an answer that deletes, there and on plain paper. */
    val destructive = PlainColor.each { look ->
        val red = Palette.destructive[look]
        if (look.isHighContrast) towards(red, if (look.isDark) 0xFF else 0) else red
    }

    private fun towards(color: Int, end: Int): Int {
        fun part(shift: Int) = (color shr shift and 0xFF).let { it + ((end - it) * FIRMER).toInt() } shl shift
        return (0xFF shl 24) or part(16) or part(8) or part(0)
    }

    private const val FIRMER = 0.25f
}
