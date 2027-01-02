package com.plainbrowser.ui.designsystem

/** The colours of the arrow over a pulled page, one role each: the surface's [Look] picks the regular one or the private one. */
object PullInk {
    /** The disc once it is armed. */
    val fill = PlainColor.outside(Palette.accent, Palette.privatePullFill)

    /** The arrow's one colour without motion. */
    val rest = PlainColor.outside(Palette.accentOnGlass, Palette.privatePullRest)

    /** Those that it goes through with the finger. */
    fun cycle(look: Look): List<PlainColor> = if (look.isPrivate) Palette.privatePullCycle else Palette.pullCycle
}
