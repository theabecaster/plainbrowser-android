package com.plainbrowser.core.browsercore

// What the tests of the bars share. The rules give one number at a time, so a frame makes no garbage; the iPhone's tests ask for a pair, and
// get it here.

/** The Duo's inner screen as measured on the device: 951 pt wide, an 81 pt safe area, the clock and the battery in the top right corner. */
internal fun device(strip: Double = 0.0): TopChromeGeometry =
    TopChromeGeometry(width = 951.0, safeTop = 81.0, corner = LayoutRect(x = 828.0, y = 24.0, width = 100.0, height = 45.0), stripHeight = strip)

/** The simulator's window: a status bar across the width. */
internal fun simulator(strip: Double = 0.0): TopChromeGeometry = TopChromeGeometry(width = 951.0, safeTop = 24.0, corner = null, stripHeight = strip)

internal data class PillMove(val translationY: Double, val scale: Double)

internal fun ChromeGeometry.pillTransform(progress: Double) = PillMove(pillTranslation(progress), pillScale(progress))

internal fun TopChromeGeometry.pillTransform(progress: Double) = PillMove(pillTranslation(progress), TopChromeGeometry.pillScale(progress))

internal fun hostShellSize(progress: Double, pill: LayoutSize, host: LayoutSize) =
    LayoutSize(
        TopChromeGeometry.hostShellWidth(progress, pill.width, host.width), TopChromeGeometry.hostShellHeight(progress, pill.height, host.height)
    )

/** Where a point of the buttons beside the pill goes: scaled about the button's own center, then moved. */
internal class ButtonsMove(private val x: Double, private val y: Double, private val scale: Double) {
    fun of(point: LayoutPoint) = LayoutPoint(point.x * scale + x, point.y * scale + y)
}

internal fun TopChromeGeometry.buttonsTransform(progress: Double, pillOffset: LayoutPoint) = ButtonsMove(
    TopChromeGeometry.buttonsTranslationX(progress, pillOffset.x), buttonsTranslationY(progress, pillOffset.y), TopChromeGeometry.pillScale(progress)
)
