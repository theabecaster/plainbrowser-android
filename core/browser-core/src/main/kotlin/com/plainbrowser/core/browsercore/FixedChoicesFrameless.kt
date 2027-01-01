package com.plainbrowser.core.browsercore

import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

// Frameless mode (docs/research/frameless-plan.md).

/**
 * A page that has drawn nothing yet is asked again after this long: it answers at once as long as the next document is not there, and a
 * tenth is not seen.
 */
val FixedChoices.framelessPaintWait get() = 100.milliseconds
/**
 * The address pushed this far off its own edge goes frameless when it is let go, in points from where the finger landed: past a slipping
 * tap (about 10 pt), and the smallest phone has 32 under the address.
 */
val FixedChoices.framelessPushDistance get() = 24.0
/**
 * The small pill and the slim band stand nearer the edge: there this share of the room between the finger and the edge is enough, where
 * that is less, so a push that begins low on the pill can still end on the screen.
 */
val FixedChoices.framelessPushRoomShare get() = 0.7
/** But never less than this, in points: a slipping tap moves about 10. */
val FixedChoices.framelessPushLeast get() = 12.0
/** The paper is made once nobody has touched the window for this long, in seconds: after a lift, and before the next thing done. */
val FixedChoices.framelessPaperRest get() = 500.milliseconds
/**
 * The moment is looked for this often, in seconds, and so many times: 20 s. After that whatever ends (a load, a scroll, a field's focus)
 * asks again, and nothing wakes up for a page that never comes to rest.
 */
val FixedChoices.framelessPaperLook get() = 250.milliseconds
val FixedChoices.framelessPaperLooks get() = 80
/** Memory was short: the paper is made again after this long at the earliest, in seconds, when whatever needed the memory has had it. */
val FixedChoices.framelessPaperAfterWarning get() = 5.seconds
/** Or let go this fast that way, in points per second; the same speed back cancels. The bar's other flick, the switcher's. */
val FixedChoices.framelessPushFlick get() = galleryFlickSpeed
/**
 * The lesson of the push comes this often in all, and once in a launch: once can be missed, more than three times is a nag. As the taught
 * swipe up.
 */
val FixedChoices.framelessTipShows get() = 3
/** So often in one launch at most, where it was gone before it could be read. */
val FixedChoices.framelessTipTries get() = 3
/** It comes once the bar and the page have been still this long: after the glance a new page gets. */
val FixedChoices.framelessTipRest get() = 1.seconds
/** How long it stays: both dips and time to read eight words twice. */
val FixedChoices.framelessTipStay get() = 5.seconds
/** Up this long, it could be read, and counts. */
val FixedChoices.framelessTipRead get() = 2.seconds
/** The page scrolls by more than this many screens: a shorter one gains nothing from being alone. */
val FixedChoices.framelessTipPage get() = 0.5
/** The screen is looked at this often while the lesson waits or stands: a quarter of its rest. */
val FixedChoices.framelessTipLook get() = 250.milliseconds
/** How far the address dips, in points: half the push, so the way is plain and nothing is hidden. */
val FixedChoices.framelessDip get() = framelessPushDistance / 2
/** The dip begins this long after the words: they are there to say what it means. */
val FixedChoices.framelessDipDelay get() = 350.milliseconds
/**
 * The strip along the bottom edge whose tap brings the bars back, in points, on every screen: Apple's smallest target, since it is the one
 * way back that is always there. The page's bottom inset matches it, so no footer of the page sits under it.
 */
val FixedChoices.framelessEdgeHeight get() = 44.0
/**
 * How much further than its own height a top bar goes off the screen, in points: the glass's soft shadow reaches about 27 pt below it, and
 * hung over the page's first lines on the Duo's inner screen with the bar's bottom just off the edge.
 */
val FixedChoices.framelessBandClearance get() = 32.0
/**
 * The tap that brings the bars back is lifted within this time and this many points: a finger that stays longer or moves further is
 * scrolling, selecting or swiping home.
 */
val FixedChoices.framelessEdgeTapTime get() = 350.milliseconds
val FixedChoices.framelessEdgeTapReach get() = 10.0
/**
 * A second tap on the strip within this time of the one that brought the bars back belongs to it: on a phone with a Home button the
 * address pill comes up under that finger. Later ones are the bar's.
 */
val FixedChoices.framelessEdgeSecondTap get() = 300.milliseconds
/**
 * Back on the closed Duo, the clock fades in this much later: its place is known once the column is there, and asked for sooner it flies
 * over the page from where a window without one has it.
 */
val FixedChoices.framelessClockWait get() = 100.milliseconds
/**
 * The closed Duo's page shows its new lines after this long at most, also where the page is too busy to say that they are at their place:
 * longer reads as a page that hangs.
 */
val FixedChoices.framelessPageWait get() = 400.milliseconds
/**
 * Back on a Duo's outer screen that Plain never saw with its bars, the system says that it has a column only during the way back. The page
 * keeps its lines for a new width that comes within this long: the way back and as much again.
 */
val FixedChoices.framelessColumnWait get() = 1.seconds
/** How long the hint stays at least, before the next scroll may take it: time to read seven words twice. */
val FixedChoices.framelessHintMinimum get() = 4.seconds
/**
 * The hint counts as read after this long on screen: seven words once, at an unhurried pace. Someone who comes back sooner sees it again
 * next time.
 */
val FixedChoices.framelessHintRead get() = 2.seconds
/**
 * After a field, a question or the reader the page must be quiet for this long before it is alone again: moving on to the next field or a
 * page that starts to load comes well inside it.
 */
val FixedChoices.framelessReturnWait get() = 400.milliseconds
/**
 * After this long without a quiet page, it is looked at only every so often: a page that moves all the time, or a load that hangs. The
 * bars still go once it is quiet: only the person ends frameless.
 */
val FixedChoices.framelessReturnPatience get() = 10.seconds
val FixedChoices.framelessReturnSlowLook get() = 2.seconds
/**
 * The bars come for a field of one page this often within this time, and then stay until that time is over: a page that takes and leaves
 * the keys by itself must not make them flicker.
 */
val FixedChoices.framelessPauseLimit get() = 3
val FixedChoices.framelessPauseWindow get() = 30.seconds
/**
 * A page that was under a sheet, or got a new size, says within this long whether a field has the keys; of one that does not, what it said
 * last holds. A page at rest answers in a few milliseconds.
 */
val FixedChoices.framelessFieldWait get() = 1.seconds
/**
 * A focus this soon after a finger came down on the page is that finger's: a tap and what a slow page makes of it. Any other the page took
 * by itself.
 */
val FixedChoices.framelessFieldTouch get() = 1.seconds
/**
 * A keyboard is one from this height on, in points: a keyboard on a desk leaves a bar of shortcuts of about 70 on screen, and the lowest
 * real one, on a phone on its side, takes about 160.
 */
val FixedChoices.framelessKeyboardLeast get() = 120.0
/**
 * The tab a page opens is empty for a moment before its load begins. After this long it is a page that shows nothing, and the bars come.
 */
val FixedChoices.framelessNewTabWait get() = 1.seconds
