package com.plainbrowser.ui.designsystem

import kotlin.time.Duration
import kotlin.time.Duration.Companion.ZERO
import kotlin.time.Duration.Companion.seconds

/** A change of opacity or colour with a length and a [Curve]. It moves nothing, so it is the same where the person asked for less movement. */
class Fade(val duration: Duration, val curve: Curve) {
    override fun equals(other: Any?) = other is Fade && duration == other.duration && curve == other.curve
    override fun hashCode() = 31 * duration.hashCode() + curve.hashCode()
    override fun toString() = "Fade($duration, $curve)"
}

/**
 * Plain's one vocabulary of motion: the iPhone's `Motion`, with its names and its numbers (contract/docs/ui-motion.md, section 3, says which one a
 * change takes). `MotionTests` holds each against the pinned Swift. No other file writes a spring, a length or an easing (`sourceRules`); if no kind
 * here fits, one is added here with its reason.
 *
 * The iPhone has most springs twice, `content` for SwiftUI and `contentSpring` for its driver. Here one value serves both, under the short name.
 *
 * No bounce unless a finger's flick or a moment that was earned drives it. Nothing blocks input. What a finger moves has no token: its place is set
 * from the finger, and the release begins a spring at the finger's speed.
 */
object Motion {
    // --- Kinds of change: what a new screen picks from ---

    /** A small change of state: a highlight, an armed mark. It answers in the next frames; too short to watch. */
    val quick = Spring(0.15.seconds, bounce = 0.15)
    /** Content that changes size or place in a screen. No bounce: nothing threw it. */
    val content = Spring(0.32.seconds)
    /** How far a new message rises as it comes from the composer, in dp: under a line's height. */
    const val rowRise = 18.0
    /** Many things that make room or close a gap. */
    val reflow = Spring(0.3.seconds, bounce = 0.15)
    /** A part that opens in place in a form, together with the keyboard. */
    val reveal = Spring(0.36.seconds)
    /** A pill of selection on its way to the new choice: content that changes place in a control. */
    val selection = content
    /** The word that leaves the pill goes first and fast, so its shrinking part never cuts it. */
    val selectionLabelOut = 0.06.seconds
    /** The word that arrives waits until the pill has nearly its width, and is never seen on the track ahead of it. */
    val selectionLabelInDelay = 0.2.seconds
    val selectionLabelIn = 0.12.seconds
    /** A screen that rises over the page: a touch longer than a sheet, since it covers the whole window. */
    val surfaceArrive = Spring(0.38.seconds)
    /** The same screen going. Leaving never keeps anyone waiting. */
    val surfaceLeave = Spring(0.32.seconds)
    /** A moment that was earned: the one bounce that no flick drives, at most once in a flow. */
    val celebrate = Spring(0.5.seconds, bounce = 0.15)
    /** What a thing gives under a finger when it answers on release. On [quick], both ways. */
    const val pressScale = 0.97
    /** One pulse of the thing that the screen went to: out on [quick], back on [cardReturn]. */
    const val pulseScale = 1.04
    /** Everything that is closed shrinks to this share as it fades; smaller would read as a zoom. */
    const val closeScale = 0.9

    // --- The address and the search sheet ---

    val urlFocus = Spring(0.3.seconds)
    /** The pill that grows into the search sheet, and back. */
    val searchSheet = Spring(0.28.seconds)
    /** The sheet starts with the keyboard, or this long after the first frame that follows the tap. */
    val searchSheetLongestWait = 0.012.seconds
    /** The field's border on its way from the finger to both ends. Its own time: the field itself is there too soon for the border to be seen. */
    val fieldBorder = 0.58.seconds
    /** It gathers for a tenth of a second, while the glass springs back from the finger, and slows as it arrives. */
    val fieldBorderCurve = Curve(0.4, 0.1, 0.6, 0.95)
    /** An option of the field: its circle grows out of the glyph. No bounce, so it never passes the field's edge. */
    val optionTurn = Spring(0.35.seconds)
    /** The circle's edge passes the glyph's: the haptic is felt then. At its full size it would come too late to be an answer. */
    val optionTurnFelt = optionTurn.timeToReach(0.5)
    /** Suggestions that change while someone types: a linear crossfade in place, so two texts always add up to one. */
    val suggestionFade = 0.12.seconds
    /** The start screen under a finger that pulls the sheet down. */
    val startStandsFade = 0.12.seconds
    /** The start screen steps back for suggestions: to this share of its size, and this far up, in dp. */
    const val startRecedeScale = 0.94
    const val startRecedeDrift = Spacing.l.toDouble()
    /** The one swell of the microphone that heard nothing: slow enough to be a breath and no alert. */
    val micNudgeDuration = 0.7.seconds

    // --- The bars ---

    /** The bar goes to its nearer rest when a finger lets go. */
    val toolbarSnap = Spring(0.25.seconds)
    /** The pill sinks away as someone reads on: calmer than the snap, so it draws no eye. */
    val toolbarHide = Spring(0.35.seconds)
    /** The tab strip comes the rest of the way out from under the bar's band. */
    val stripRelease = Spring(0.35.seconds)
    /** The bar's glass takes the width of what it holds after a control came or went. */
    val barGlide = Spring(0.3.seconds)
    /** The status bar's marks go before the top band's edge rises past them. */
    val statusItemsFade = 0.2.seconds

    /** One round of the arrow over a pulled page while it loads again, at one speed. */
    val pullTurn = 0.8.seconds

    // --- Tabs and pages ---

    /** From tab to tab by a swipe on the bar, at the finger's speed. Its overshoot stays under half a dp. */
    val tabSwitch = Spring(0.28.seconds, bounce = 0.08)
    /** Back on the first page of a tab that a link opened: the tab slides off its opener. A button drives it, so no bounce. */
    val backToOpener = Spring(0.3.seconds)
    /** How far behind the page the opener begins, as a share of the width. */
    const val backToOpenerParallax = 0.3
    /** A page into its card in the switcher, and a card into its page: a soft landing with less than a dp of give. */
    val galleryZoom = Spring(0.3.seconds, bounce = 0.1)
    /** One thing that grows into its full view and back: the switcher's zoom, so every zoom lands the same way. */
    val zoom = galleryZoom
    /** The card's edge comes as the page is nearly there, so the page never reads as a tile on its way. */
    val galleryEdgeDelay = 0.16.seconds
    val galleryEdgeIn = 0.12.seconds
    val galleryEdgeOut = 0.08.seconds
    /** The bar that leaves in a zoom goes first, and the other comes only then: two sets of controls never share the place. */
    val galleryChromeLeave = Spring(0.1.seconds)
    val galleryChromeArrive = Spring(0.2.seconds)
    val galleryChromeArriveDelay = 0.12.seconds
    /** The switcher's ground stays whole until the card covers two thirds of the way. */
    val galleryBackdropLeave = Spring(0.15.seconds)
    val galleryBackdropLeaveDelay = 0.11.seconds
    /** The most that a page held by the swipe up goes above its place, in dp. */
    const val galleryHeldTopOvershoot = 12.0
    /** A floating card swells under a finger, and goes back once it is dragged or let go. Measured on the iPhone. */
    val sheetSwell = 0.1.seconds
    val sheetSwellReturn = 0.45.seconds
    /** After a pick in a sheet over the switcher the card's zoom begins when the sheet is mostly gone. */
    val sheetToZoomHandoff = 0.28.seconds
    /** Cards that close a gap: the faintest give. */
    val cardReflow = Spring(0.3.seconds, bounce = 0.1)
    /** A card that a finger lifted and that stays, back at the speed of the release. The finger earned its bounce. */
    val cardReturn = Spring(0.32.seconds, bounce = 0.12)
    /** A swipe to dismiss that was not enough. */
    val zoomReturn = cardReturn
    /** A card thrown away. It ends off the screen, so no bounce. */
    val cardThrow = Spring(0.3.seconds)

    // --- The sides ---

    /** The sidebar on its way to a rest, with a bounce only when a flick drove it. */
    fun sidebarSettle(flicked: Boolean) = if (flicked) sidebarFlicked else sidebarStill
    private val sidebarStill = Spring(0.35.seconds)
    private val sidebarFlicked = Spring(0.35.seconds, bounce = 0.12)
    /** The side pane's divider on its way to a rest: a touch shorter than the sidebar, since it often travels less. */
    fun sidePaneSettle(flicked: Boolean) = if (flicked) sidePaneFlicked else sidePaneStill
    private val sidePaneStill = Spring(0.32.seconds)
    private val sidePaneFlicked = Spring(0.32.seconds, bounce = 0.1)
    /** The side that would go answers as the finger crosses the line. */
    val sidePaneArm = Spring(0.2.seconds)

    // --- The page menu's popover ---

    /** It grows out of its button, about the tip of its arrow. */
    val popoverOpen = Spring(0.28.seconds)
    /** It is over for the eye here; the spring's own end comes long after. */
    val popoverOpenRest = 0.36.seconds
    val popoverClose = Spring(0.18.seconds)
    const val popoverStartScale = 0.8
    const val popoverEndScale = 0.8
    /** The card is solid within its first frames, so what grows is paper and no ghost. */
    val popoverCardFade = 0.1.seconds
    val popoverContentDelay = ZERO
    val popoverContentFade = 0.12.seconds
    /** The last dp that the content moves away from the button. */
    const val popoverContentSettle = 6.0
    val popoverLeaveFade = 0.12.seconds

    // --- Fades, and changes of the whole screen ---

    /** What stands for any movement where the person asked for less. */
    val crossfadeDuration = 0.2.seconds
    val crossfade = Fade(crossfadeDuration, Curve.EaseInOut)
    /** The rows of a step go before the next step's come, so two steps are never read at once. */
    val stepFadeOut = 0.08.seconds
    /** The private cover goes: a short fade, no movement, so the page is where it was. */
    val privateUncoverDuration = 0.25.seconds
    val privateUncover = Fade(privateUncoverDuration, Curve.EaseOut)
    /** A fallback for a completion that never comes waits this long past the end. Drivers here always end; the shield's leaving counts with it. */
    val ensuredMargin = 0.25.seconds
    val privateShieldLeaving = privateUncoverDuration + ensuredMargin
    /** The colours of the whole window, when Appearance changes them. */
    val appearanceCrossfadeDuration = 0.3.seconds
    /** Into private or out of it, where the paper does not fold: one crossfade of the whole screen. */
    val modeChangeDuration = 0.35.seconds
    val modeChange = Fade(modeChangeDuration, Curve.EaseInOut)
    /** How long the new mode's colour lies on the field's glass. */
    val modeCoverHold = 0.7.seconds
    /** The fold into private and the turn to another profile: half a second at most, and it holds nobody up. */
    val paperDuration = 0.5.seconds

    // --- Hide Distracting Items ---

    /** The item fades, shrinks and blurs: long enough to see where it went. */
    val hideItemDissolve = 0.3.seconds
    const val hideItemDissolveScale = 0.96
    /** In CSS pixels. */
    const val hideItemDissolveBlur = 6.0

    // --- Waiting ---

    /** Three dots while someone types: one wave each period, slow enough to read as a person writing. They stand still under less movement. */
    val typingDotPeriod = 1.2.seconds
    val typingDotStagger = 0.16.seconds
    val typingDotActive = 0.56.seconds
    /** In dp. */
    const val typingDotLift = 3.0
    const val typingDotRest = 0.35
    const val typingDotStill = 0.6
    /** An answer that is on its way breathes at the dots' pace, and the others step back. */
    val answerWaitPeriod = typingDotPeriod
    const val answerWaitRest = typingDotRest
    const val answerWaitCalm = 0.45
}

// --- What the iPhone's system moves by itself. Its `Motion` has no names for these, so they stand beside ours. ---

/**
 * How the card of a page's question comes and goes: the numbers fit a film of the iPhone's. One spring moves the size, the ink and
 * the dimming; on its way out the card keeps its size.
 */
internal object DialogMotion {
    val spring = Spring(0.26.seconds)
    const val START_SCALE = 1.2
}

/** How the card of a question that points at what asked comes and goes: the numbers fit a film of the iPhone's. */
internal object AskMotion {
    /** It grows out of the tip of its pointer from nearly nothing. */
    val open = Spring(0.2.seconds)
    /** Its size on the way out. Nobody sees the end of it: the ink has gone before. */
    val close = Spring(0.25.seconds)
    const val START_SCALE = 0.2
    const val END_SCALE = 0.1
    val leaveFade = 0.15.seconds
}

/** The menu of a held row. */
internal object RowMenuMotion {
    /** The window around the row steps back while the menu grows: over soon after it stands. */
    val dimming = 0.2.seconds
}

/** The gallery's bar as its controls change. */
object BarTurnMotion {
    /** The glass and what comes wait until what leaves has mostly faded, so the glass never closes on a glyph that still shows. */
    val glideDelay = 0.1.seconds
}

/** How long what is felt and heard takes, for [SpeechFloor]. No motion, and here because no other file writes a time. */
internal object SpeechTime {
    /** A haptic's moment. */
    val moment = 0.4.seconds

    /** TalkBack reading this many characters. */
    fun reading(characters: Int) = 1.seconds + 0.07.seconds * characters
}
