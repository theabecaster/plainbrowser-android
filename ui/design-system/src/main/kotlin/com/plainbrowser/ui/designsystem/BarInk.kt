package com.plainbrowser.ui.designsystem

/** The inks on the bar's glass, one role each: the surface's [Look] picks the regular colour or the private one. */
object BarInk {
    /** A glyph that can act. */
    val glyph = PlainColor.outside(Palette.textPrimary, Palette.privateGlyph)

    /** One that cannot right now. */
    val glyphDimmed = PlainColor.outside(Palette.inkDisabled, Palette.privateGlyphDimmed)

    /** The line at the pill's top that a finger pulls. */
    val grabber = PlainColor.outside(Palette.sheetGrabber, Palette.privateGlyphDimmed)

    /** The private mark and its word. */
    val privateMark = Palette.privateAccent
}
