package com.plainbrowser.ui.designsystem

import org.junit.Assert.assertEquals
import org.junit.Test

/** What is private in the gallery looks private in every look, and the card on the screen has the app's own blue elsewhere. */
class GalleryInkTests {
    private val looks = listOf(false, true).flatMap { dark -> listOf(false, true).map { high -> Look(isDark = dark, isHighContrast = high) } }.let { all -> all + all.map { it.inPrivate } }

    @Test fun whatIsPrivateHasThePrivateAccent() {
        for (look in looks) for (color in listOf(GalleryInk.privateMark, GalleryInk.selectedPrivateEdge)) assertEquals("$look", Palette.privateAccent[look], color[look])
    }

    @Test fun theEdgeOfTheCardOnTheScreenIsTheAppsBlue() {
        for (look in looks) assertEquals("$look", Palette.lagoon[look], GalleryInk.selectedEdge[look])
    }
}
