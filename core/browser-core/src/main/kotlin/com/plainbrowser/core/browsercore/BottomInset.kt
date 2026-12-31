package com.plainbrowser.core.browsercore

/**
 * What the system keeps for itself along the window's bottom edge, in dp: [ChromeGeometry.safeBottom]. Read anew whenever the window's insets change, and never a
 * number of Plain's for a phone: phones differ (docs/plan/03, 2.9.1).
 *
 * @property mandatoryGestures where a swipe is the system's, whatever an app asks for (`mandatorySystemGestures`)
 * @property tappable where a tap is the system's: three buttons
 * @property navigationBar what the system draws there
 * @property sideGestures how far in from a side Android's Back begins; 0 without gesture navigation
 */
data class BottomInset(val mandatoryGestures: Double, val tappable: Double, val navigationBar: Double, val sideGestures: Double) {
    val hasButtons: Boolean get() = tappable > 0

    /** 0 where nothing is there: the bar then rests [ChromeGeometry.edgeMargin] above the edge, as on an iPhone without a home indicator. */
    val safeBottom: Double
        get() {
            val told = swiftMax(mandatoryGestures, swiftMax(tappable, navigationBar))
            val hidesItsLine = !hasButtons && sideGestures > 0
            return if (hidesItsLine) swiftMax(told, FixedChoices.hiddenGestureLineInset) else told
        }
}
