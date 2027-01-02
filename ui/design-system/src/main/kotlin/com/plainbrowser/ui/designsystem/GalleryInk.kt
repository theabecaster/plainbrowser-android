package com.plainbrowser.ui.designsystem

/** What the tab gallery draws with beside [Palette]'s roles (TabCardView.swift, GalleryChrome.swift). */
object GalleryInk {
    /** The round plate under a card's ×: a veil, and the private bar's Coal on a private card. */
    val closePlate = PlainColor.outside(PlainColor.of(light = PlainColor.of(0x000000, 0.07), dark = PlainColor.of(0xFFFFFF, 0.16)), Palette.privateGlassTint)
    val closeGlyph = Palette.textPrimary.thinned(0.7)

    /** The edge of the card whose page is on the screen, by its tab and not by what lies around it. */
    val selectedEdge = Palette.lagoon
    val selectedPrivateEdge = Palette.privateAccent

    /** The private mark: in a card's title, on a private tab without a page, and where there are no private tabs. */
    val privateMark = Palette.privateAccent

    /** Under a card. By night it is deeper, so that dark pages in a stack stay apart. */
    val cardShadow = PlainColor.of(light = Palette.floatingShadow.thinned(0.16), dark = Palette.floatingShadow.thinned(0.5))

    /** The shade over the ground, from clear to this at the lower edge. */
    val shade = Palette.floatingShadow.thinned(0.45)
    val shadeBegins = Palette.floatingShadow.thinned(0.0)

    /** Done while a question of the gallery is open: its blue without the colour. */
    val doneAside = PlainColor.of(0x9E9E9E)

    /** The page dots: this page, and the others. */
    val dot = PlainColor.of(0xFFFFFF, 0.9)
    val dotAside = PlainColor.of(0xFFFFFF, 0.3)
}
