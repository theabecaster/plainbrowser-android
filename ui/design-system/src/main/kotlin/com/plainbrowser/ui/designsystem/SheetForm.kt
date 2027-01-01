package com.plainbrowser.ui.designsystem

import com.plainbrowser.core.browsercore.FixedChoices

/**
 * How a sheet from below is cut, in dp, as measured on the iPhone. A card in a wide window and a popover have a form of their own.
 *
 * @param gap what it keeps free at both sides and at the foot; 0: it stands on the window's edges
 * @param give the most it goes past an end, however far the finger goes
 * @param stiffness how little it gives at first: a pull of [give] times this moves it by half of [give]
 */
enum class SheetForm(val corner: Float, val gap: Float, internal val grabber: Grabber, internal val give: Float, internal val stiffness: Float) {
    Edge(28f, 0f, Grabber(36f, 5f, 5f), 96f, 2f),
    Share(20f, 0f, Grabber(36f, 5f, 6f), 96f, 2f),
    /** All four corners are seen. Pulled past its height it grows, and its foot stays. */
    Floating(20f, FixedChoices.floatingSheetInset.toFloat(), Grabber(57.4f, 3.7f, 5.7f), 113f, 1.6f),
    ;

    internal class Grabber(val width: Float, val height: Float, val top: Float)
}
