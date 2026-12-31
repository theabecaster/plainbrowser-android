package com.plainbrowser.core.browsercore

import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

// Messages' entry points (owner, 2026-12-07: "messages are too hidden"; docs/decisions.md, "Messages, easy to find"). Sizes are dp.

/** The start screen's count stops at this and reads "99+": a badge stays one short capsule, as the system's do. */
val FixedChoices.messagesBadgeCap get() = 99
/**
 * The red dot on the pill's glyph and on More: the size of the system's indicator badge on a bar button
 * (`UIBarButtonItem.Badge.indicator()`), so it reads as the iOS dot it is.
 */
val FixedChoices.messagesDotDiameter get() = 8.0
/**
 * A link opened from a thread while the side pane is wider than Narrow (or has the whole width): the pane steps down to Narrow, so the
 * page that just opened is plainly in sight (owner, 2026-12-07: "if I'm full screen chat I don't even realize it went"). The user's own
 * resize is the undo.
 */
val FixedChoices.messagesLinkNarrowsPane get() = true
/**
 * Already Narrow, the page that opened comes out from under the pane by this much, from this opacity: enough to catch the eye beside a
 * thread, short of a page change's motion.
 */
val FixedChoices.messagesPageArrivalTravel get() = 28.0
val FixedChoices.messagesPageArrivalDim get() = 0.6

// Plain Team's places (docs/research/team-friend-design.md §6.3).

/**
 * How long a place's screen takes to come to rest before its mark goes out (the switcher's zoom, a sheet's rise, a menu's opening, a
 * push): `Motion.surfaceArrive` (0.38 s) and a few frames. A mark that pulses under a screen still moving is lost in the motion.
 */
val FixedChoices.helpPlaceSettle get() = 450.milliseconds
/**
 * A mark's target wider than this share of the window keeps the tint and does not scale: a full-width row grown by `Motion.pulseScale`
 * would push past its card's margins.
 */
val FixedChoices.helpPlaceMarkScalesBelow get() = 0.6
/**
 * How long an Open to a sheet's row may take before it ends as missing: a sheet's rise, a scroll the length of the list and the pulse take
 * under 2 s on the slowest phone. Past 8 s the row was never built, and a later mark would land on a screen the person has moved on from.
 */
val FixedChoices.helpPlaceGivesUpAfter get() = 8.seconds
