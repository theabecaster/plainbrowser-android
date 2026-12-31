package com.plainbrowser.core.browsercore

import kotlin.time.Duration.Companion.milliseconds

// The paper frame that opens as the page goes frameless, and closes on the way back (docs/decisions.md, "Frameless: the frame opens").

/**
 * The way in, as a spring without bounce: the sides are off the screen about 0.25 s after the tap. At the bar's own 0.35 the four sides
 * read as one flash on a 60 fps film.
 */
val FixedChoices.framelessFoldIn get() = 450.milliseconds
/** The way back: shorter, since the person asked for the bars. */
val FixedChoices.framelessFoldBack get() = 350.milliseconds
/**
 * The paper's width, as a share of the window's shorter side, and its limits in points: inside a usual page margin, so no letter is ever
 * under it. 11 on an iPhone 17, 16 on an iPad.
 */
val FixedChoices.framelessFoldWidth get() = 0.028
val FixedChoices.framelessFoldWidths get() = framelessFoldWidthsValue
private val framelessFoldWidthsValue = 10.0..16.0
/**
 * Each side lets go this much of the way after the one before it: about 20 ms apart at the spring's start, so they are four sheets and not
 * one plate.
 */
val FixedChoices.framelessFoldStagger get() = 0.04
/**
 * The sides slide in from the window's edges over this part of the way, and out of it on the way back: a movement at both ends, never a
 * fade. It ends short of 0, so the spring's slow last points are not paper creeping over the page.
 */
val FixedChoices.framelessFoldArrives get() = framelessFoldArrivesValue
private val framelessFoldArrivesValue = 0.04..0.2
/**
 * The first side starts to turn here, before it has come all the way in, so arriving and opening are one movement. On the way back the
 * last side lies flat here.
 */
val FixedChoices.framelessFoldLifts get() = 0.13
/** A finger down on the control brings the sides this far: in, and the first one just lifting. */
val FixedChoices.framelessFoldPressed get() = 0.2
/** How fast they come under the finger: a usual tap lasts 60 to 100 ms. */
val FixedChoices.framelessFoldPress get() = 200.milliseconds
/** The way in is over for the hand here: the last side has left the screen. */
val FixedChoices.framelessFoldClears get() = 0.86
/**
 * The frame's strengths. Owner, 2026-12-24: the soft taps at 0.4 to 0.6 were too weak, since below about half strength little is left in a
 * held hand. This one is the paper letting go: medium, a push and not a click, above a gesture's threshold (0.7), which answers a finger
 * that is still down.
 */
val FixedChoices.framelessHapticLift get() = 0.85
/**
 * The last side clears the screen: the rigid generator, whose edge tells it from the lift. As strong as the lift, since a crisp tap alone
 * is over in an instant.
 */
val FixedChoices.framelessHapticClear get() = 0.9
/** The way back's one tap, the frame lying down: medium at its full strength, because it has to say alone what the way in says in two. */
val FixedChoices.framelessHapticLand get() = 1.0
