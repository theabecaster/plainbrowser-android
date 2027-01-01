package com.plainbrowser.core.browsercore

import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Every value Plain decides instead of asking the user, in one place, each with the reason. Changing one of these is a product
 * decision; a new user-facing setting is not the fix.
 *
 * The names, the values and their order are the iPhone app's: this file and one `FixedChoices<Part>.kt` for each of its Swift
 * files. `tools/parity/fixed-choices.py` compares them with the pinned iOS version, and what differs on purpose is in
 * `parity/fixed-choices-overrides.json` with its reason (docs/plan/01, 2.6).
 *
 * - A size is in points on iOS and the same number of dp here. A length of time is a `Duration`.
 * - The documents and sections that a reason names (`docs/...`, "owner, <date>") are the iPhone repo's, and so are its devices:
 *   the Duo is its folding phone.
 * - A list, a range or another object is built once: here as a value of this object, in another file in a private value directly
 *   behind its property (`listenSpeeds`, `listenSpeedsValue`). The check refuses a getter that builds one.
 */
object FixedChoices {
    // Setting defaults

    /** Most people already search with Google; it is the first-launch default (plan, section 11). */
    val defaultSearchEngine = SearchEngine.google
    /**
     * Tabs above the page, as Safari does on the Duo's inner screen: the strip sits under the top bar, costs 34 pt and leaves the page its
     * full width. It hides with the bar while reading. Left and Right show a rail of site icons instead (`sidebarRailMinimumPageWidth`).
     */
    val defaultTabLayout = TabLayout.Above
    /**
     * A week keeps the tabs people still mean to come back to; the rest waits in the Archive for 30 days and comes back with one tap
     * (owner, 2026-12-23). On the iPhone, installs from before 1.1 were set to it once; a choice made after that stays.
     */
    val defaultArchiveAfter = ArchiveAfter.OneWeek
    /**
     * Follow iOS: people set light or dark once for every app, often on a schedule, and Safari, Chrome and Firefox all start there. Light
     * and Dark are for someone who wants the browser different from the rest of the phone.
     */
    val defaultAppearance = Appearance.System

    // Decided for the user, no setting

    /**
     * Ads, trackers and cookie banners are blocked everywhere, with no global switch: almost nobody wants them, and a page that breaks
     * gets "Turn Off Blocking on This Site" in its page menu, which is remembered for that site.
     */
    const val contentBlockingAlwaysOn = true
    /**
     * The content-blocking list compiled first: the highest-value network rules, third-party ad and tracker domains plus EasyPrivacy,
     * filled to the rule limit. Trackers leak data on every page, so they are blocked after the first compile (about 2 s), not after all
     * of them (about 8 s).
     */
    const val priorityBlocklist = "blocklist-01"
    /**
     * Every cosmetic (element-hiding) rule lives in this one list, compiled second: ads still show until it lands, but hiding is visible
     * polish next to stopping the requests. One list means one `display: none` stylesheet per frame, and cosmetic churn recompiles one
     * list.
     */
    const val cosmeticBlocklist = "blocklist-02"
    /** HTTPS is always tried first; nobody wants plain HTTP when HTTPS works. */
    const val httpsUpgradeAlwaysOn = true
    /**
     * Haptics follow the iOS system setting, so there is no second switch to find. The one exception is the intro's haptic music
     * (`introHaptics…` below), decorative and with its own glyph on the screens it plays on.
     */
    const val hapticsFollowSystem = true
    /** Text size follows Dynamic Type, which people already set once for every app. */
    const val textFollowsDynamicType = true
    /** Reduce Motion swaps zooms and slides for a short crossfade. */
    const val motionFollowsReduceMotion = true
    /** Page zoom and desktop/mobile site are remembered per site, automatically. */
    const val perSiteChoicesRemembered = true
    /**
     * A row of Messages' `history_out` that will not seal at Sign Out is tried again at the next activations, in case the error was
     * passing. One that fails the same way this many times in a row can never be sent, and Sign Out must not wait for it: it is dropped
     * with a log line that holds no content.
     */
    const val unsendableHistoryRowSealAttempts = 3

    /**
     * A new tab's start screen is made in front of the person, and the search sheet comes over it this long after the tap (owner,
     * 2026-12-22), so that it is seen. The keyboard does not wait, and any key, paste, dictation or tap brings
     * the sheet at once.
     */
    val newTabSheetDelay = 500.milliseconds
    /**
     * The start screen into the paper, felt (docs/ui-reference.md, "Haptics", signature motions): the soft generator as the shortcuts
     * sink, a dull press under the sheet.
     */
    const val imprintHapticSoft = 0.45
    /**
     * The light generator as the last shape breaks through on the way back: the clearer of the two, and still softer than a system toggle,
     * since search closes many times a day.
     */
    const val imprintHapticLight = 0.5
    /** Someone who makes tabs in a row wants the field: within this long of the last one made, a new tab opens straight to search. */
    val startMakingRest = 10.seconds

    // Haptics (docs/ui-reference.md, "Haptics"; docs/research/haptics.md)

    /**
     * Two haptics closer than this are one event: the first, synced to the visual, wins. 60 ms is under one tap's duration and over the
     * gap between two calls for the same moment (a profile create's success and the list's tick).
     */
    val hapticMinimumGap = 60.milliseconds
    /** A refusal repeated faster than this stays silent, so a held or repeated press never buzzes. */
    val hapticNothingThereGap = 1.seconds
    /** Hysteresis on a gesture threshold, in points, so a finger resting on the line never chatters. */
    const val hapticThresholdHysteresis = 10.0
    /**
     * The same hysteresis for a threshold measured in progress (0 to 1), such as the swipe up into the switcher: about 10 pt of a bar's
     * travel.
     */
    const val hapticProgressHysteresis = 0.03
    /**
     * A download's start plays its tap this long after it starts, and only while it still runs: most small files are done sooner, and then
     * their success is the one haptic. The start has nothing on screen to keep in sync with, so the wait costs nothing.
     */
    val hapticDownloadStartDelay = 150.milliseconds

    // Launch and return (docs/research/launch.md)

    /**
     * Away this long or longer, Plain opens to a fresh search over the last tab instead of the tab itself. Chrome and Firefox both switch
     * at 4 hours: a short break comes back to the page being read, the next morning is a new errand. It sits well inside the shortest
     * auto-archive interval (12 hours), so the last tab is still there.
     */
    val freshSearchAfter = 4.hours
    /**
     * The longest the first frame waits for the last tab's picture to finish decoding off the main thread. A frame of bare paper where the
     * page should be reads as "empty"; 40 ms is under three frames, and the launch screen is still up meanwhile.
     */
    val launchPictureWait = 40.milliseconds
    /**
     * So long a window has been quiet (no finger, no key, no page that loads) before Plain draws ahead what the search's first opening needs. Reading has pauses
     * of this length all the time, and a start or a page has settled by then.
     */
    val searchAheadQuiet = 3.seconds
    /** Between two of its pieces, so that a finger that comes finds the drawing thread free. */
    val searchAheadPause = 200.milliseconds
    /** From its last piece to the note that says so. Android writes what it made seconds later, and a process that ends before has kept nothing. */
    val searchAheadNote = 10.seconds
    /**
     * A remembered page's picture gives way only once the live page has painted, failed or been left (`LaunchHoldRules`). Past this long
     * it eases back to about half strength over the page's paper, so it reads as the remembered page, not a frozen live one, while the bar
     * shows the load. It used to go at this point, often to a white page.
     */
    val launchPictureMaxHold = 3.seconds
    /**
     * The longest a picked card's face stays over its page while the page has drawn nothing (a tab that was asleep). The person asked for
     * this page a moment ago, so past the first moments its own state is the answer, blank or not. As `launchPictureMaxHold`: the same
     * moment a held picture stops passing for the page.
     */
    val cardFaceMaxHold = 3.seconds
    /**
     * Content-rule compiles after the priority list wait until no touch came for this long: WebKit parses each list on the main thread for
     * 6 to 40 ms, two to five frames at 120 Hz. One second covers a tap, a swipe and most of a scroll's deceleration, and the compiles are
     * seconds of background work anyway.
     */
    val mainThreadQuietAfterTouch = 1.seconds
    /**
     * The longest one of those compiles waits for quiet: blocking stays incomplete meanwhile, so continuous use (a long scroll) delays
     * each remaining list by this much at most.
     */
    val mainThreadQuietLongestWait = 5.seconds

    // Launch splash (docs/decisions.md, "Launch splash: through the P")

    /**
     * A cold launch opens with the chosen icon's world and a dive through the P's counter (the owner's choice, 2026-11-27). The app is
     * built and interactive underneath from its first frame; the splash only covers it.
     */
    const val launchSplashEnabled = true
    /**
     * The mark's width on the splash, in points: a little under half the narrowest phone, so the P reads as the subject with the icon's
     * field around it on every screen.
     */
    const val splashMarkWidth = 152.0
    /**
     * The dive starts no sooner than this after the process started, so the mark is seen for a moment on a fast launch and never lingers
     * on a slow one.
     */
    val splashMinimumTime = 550.milliseconds
    /**
     * ...and no sooner than this after the app's first frame: iOS crossfades from the launch screen to that frame, and a dive begun inside
     * the fade would show both at once.
     */
    val splashHandoff = 300.milliseconds
    /**
     * The whole dive, from the first movement to the app filling the screen. Short: the app is already there, and the dive is the way in,
     * not a show.
     */
    val splashDive = 660.milliseconds
    /**
     * The GPU renderer must be ready this long before the dive starts, or Core Animation plays the plain iris instead. The dive never
     * waits for a shader.
     */
    val splashRendererLead = 80.milliseconds
    /**
     * A touch (or a link from another app) ends the splash with this fade: gone at once, without a hard cut. The touch itself already went
     * to the app underneath.
     */
    val splashSkipFade = 120.milliseconds
    /**
     * A search-first launch focuses the field under the splash from the first frame, but its keyboard stays down until this far into the
     * dive, because the system draws it above every window. 0.45, not 0.6: it shows its first rows 0.1 to 0.25 s after it is asked for, so
     * it comes up as the dive's last edge leaves the screen (captures, 2026-12-07). A touch brings it at once.
     */
    val splashKeyboardAt = 450.milliseconds
    /**
     * The start screen's pictures are made once the launch's keyboard is up, or this long after it was asked for where none comes (a
     * hardware keyboard): a second after the splash has gone. A new tab before that opens with the plain motion.
     */
    val launchReliefDelay = 1300.milliseconds
    /**
     * The status bar turns from the icon field's text color to the app's this far into the dive, as the opening's edge passes the top of
     * the screen (captures, 2026-12-07). Left to the end of the splash, dark text sat over a dark app for about 0.3 s.
     */
    val splashStatusBarAt = 450.milliseconds
    /**
     * The app starts this much larger under the hole and settles to its size as the hole opens, so the page comes up toward the viewer
     * instead of sitting flat behind a growing circle.
     */
    const val splashContentZoom = 1.08
    /** The soft generator as the ink starts to rise or runs out. The same both ways, so the two differ by order and not by strength. */
    const val inkHapticPour = 0.4
    /** The light generator as the ink settles or lets go: lighter still, since it is felt many times a day. */
    const val inkHapticSettle = 0.3
    /** In seconds. The surface crosses the window in about 0.4 s of it, the rest is the ink clearing to the page. */
    val inkPour = 660.milliseconds
    /**
     * Over a page the window fills first, then the ink thins over all of it at once. Clearing from the surface down while it still rises
     * reads as smoke over a white page.
     */
    val inkThins = 180.milliseconds
    /** The whole drain: a touch quicker, nobody waits to leave. */
    val inkDrain = 480.milliseconds
    /** In whole ways a second: off at once under the finger, then a clear ease into the top. */
    val inkPourSpeeds = StartEnd(starts = 3.2, ends = 0.3)
    /** A drain's: it hangs for a frame or two, falls faster and faster, and runs out. */
    val inkDrainSpeeds = StartEnd(starts = 0.1, ends = 3.0)
    /** The main wave's height midway up, in points: higher reads as choppy water, lower as a wipe. */
    const val inkWave = 9.0
    /** A longer, lower one that is never noticed: only that no two crests are alike. */
    const val inkSecondWave = 4.0
    /**
     * The main wave's length in points, on a phone and at most in a wide window: a wide one shows more waves, never a pattern and never one
     * stretched swell.
     */
    val inkWaveLength = 320.0..464.0
    /** How many of its own lengths each wave travels sideways in one change; it slows as the surface does. */
    val inkTravel = MainSecond(main = 0.62, second = 0.35)
    /**
     * The rock's strength in points at the sides, a phone's and a wide window's. At its first turn one side leads by about 26 points on a
     * phone and 36 in a wide window.
     */
    val inkLean = 22.0..31.0
    /** The rock's period and how fast it settles, in seconds: once through level, then level. */
    val inkRock = PeriodSettles(period = 620.milliseconds, settles = 260.milliseconds)
    /**
     * The ink's part of the GPU is made again this long after a memory warning took it: a key or a shortcut changes the mode with no press
     * before it to make it on.
     */
    val inkReturns = 10.seconds
    /**
     * Shares of full: the rim along the crest, the shade on the page over it, the highlight under the crest. More of them reads as chrome
     * or plastic.
     */
    val inkLight = RimShadeHighlight(rim = 0.5, shade = 0.24, highlight = 0.06)

    // Private's fold, felt (docs/ui-reference.md, "Haptics", signature motions)

    /**
     * The sheet starts to turn (in) or lies flat again (out): the soft generator, low, like paper lifted. The same both ways, so the two
     * differ by order and not by strength.
     */
    const val paperHapticSoft = 0.35
    /**
     * The crease lands (in) or opens (out): the rigid generator, the figure's one clear moment, as strong as a card dropped in its place
     * and no stronger, since it is felt many times a day.
     */
    const val paperHapticCrisp = 0.6
    /** Turned back within this share of the way, nothing is felt: nothing was seen to turn. */
    const val paperHapticsMinimumWay = 0.1

    // Launch splash: the fold first (docs/decisions.md, "Launch splash: the fold first")

    /**
     * Every splash folds: the P's corner lies flat as paper on the first frame and turns over to the icon's fold before the dive (owner,
     * 2026-12-07: "All should do this"). When a splash shows is unchanged: cold launches only. Reduce Motion: no fold.
     */
    const val splashFolds = true
    /**
     * Every splash is felt: a tap as the corner lands and a build-up through the dive (owner, 2026-12-07). The haptic music's rules still
     * apply but one: another app's audio or a call does not silence the opening (owner, 2026-12-24, for the opening only). Reduce Motion
     * has none.
     */
    const val splashHaptics = true
    /**
     * The opening's haptic engine is replaced this often when it fails: a call can refuse or reset it. Once, as in the haptic music
     * (`introHapticsEngineRestarts`): the opening lasts two seconds.
     */
    const val splashHapticsEngineRestarts = 1
    /**
     * The wait before that: long enough for the haptic server to be back from a reset, short enough that the burst, 0.55 s after the first
     * frame, is still felt.
     */
    val splashHapticsRestartDelay = 50.milliseconds
    /**
     * The opening's strengths (owner, 2026-12-24: they were too weak). A phone held in the hand takes the edge off a short
     * tap, and below about half strength little is left. The crackle: from clearly there to strong, and always under the burst.
     */
    val splashCrackleHapticIntensity = FromTo(from = 0.55, to = 0.8)
    /**
     * The burst: the motor's full strength and, because a tap alone is over in an instant, a tail that dies away within `body` seconds.
     * Shorter is a click again; longer is heard as a buzz. The length of the music's bass notes (`introHapticsBassDuration`). Duller than
     * the grains.
     */
    val splashBurstHaptic = HapticBurst(intensity = 1.0, sharpness = 0.45, body = 0.06)
    /** The mark lying down after it: about the crackle's middle, so it is noticed and stays an echo. */
    val splashSettleHaptic = Haptic(intensity = 0.65, sharpness = 0.35)
    /**
     * A splash that folds starts turning the corner this long after its first frame: the system's fade from the launch screen took 0.13 to
     * 0.17 s, and the turn starts slowly on its eased curve, so it never shows inside the fade. A longer still mark read as waiting on a
     * launch seen every day (design review, 2026-12-07).
     */
    val splashFoldHandoff = 200.milliseconds
    /**
     * On the first-run launch only, the most the first frame waits for the splash's and the fold's pictures, drawn off the main thread.
     * The intro is up far sooner than the browser, so without it a fresh install had no fold and no haptics (2026-12-05). The launch
     * screen covers the wait; past it the launch goes on without them.
     */
    val splashFirstRunWait = 350.milliseconds
    /**
     * A splash opens with the mark pressed into the icon's paper, and the mark starts to push at it this long after the first frame
     * (owner, 2026-12-23). The system's fade is nearly over by then, so the imprint stands whole for about 0.15 s; at 0.1 s it did for one
     * frame, and the paper was not seen. The dive comes 0.8 s later in all.
     */
    val splashRiseHandoff = 200.milliseconds
    /**
     * The corner's roll over the crease (`SplashFold.curve`): a little quicker than the intro mark's 0.46 s fold (the splash is the way
     * in, and the intro's mark folds again soon after). Long enough to read the paper turning over, coral side up.
     */
    val splashFoldDuration = 360.milliseconds
    /**
     * The beat between the fold landing and the dive's first movement, so the landing reads as one event and the dive as the next. The
     * renderer swaps in here (it needs `splashRendererLead`), so this is never shorter than that. Fold and beat add 0.46 s.
     */
    val splashFoldSettle = 100.milliseconds
    /**
     * The fold lands as one crisp tap: nearly the full motor, a touch under the dive's peak, which is the moment the app arrives. 0.8
     * until 2026-12-24 (owner: the opening felt weak).
     */
    val splashFoldHaptic = Haptic(intensity = 0.95, sharpness = 0.7)
    /**
     * The dive is felt as a build-up: this many taps from its first movement to the opening clearing the screen, closer together each time
     * (at `(i / (n - 1))^spacing`, so the gaps shrink from about 0.15 s to 0.07 s, never under `hapticMinimumGap`), the last and strongest
     * as the zoom completes. The strength rises in even steps from half: from 0.3 the first half of the dive was hardly felt (owner,
     * 2026-12-24).
     */
    const val splashDiveHapticTaps = 7
    const val splashDiveHapticSpacing = 0.75
    val splashDiveHapticIntensity = FromTo(from = 0.5, to = 1.0)
    val splashDiveHapticSharpness = FromTo(from = 0.3, to = 0.9)

    // First run: one logo (docs/decisions.md, "First run: one logo")

    /**
     * On a first run there is no dive: the icon's paper opens outward from under the mark's ring onto the intro, in this long. About the
     * dive's 0.66 s, so the way in takes as long as on every other start.
     */
    val introSheetOpening = 620.milliseconds
    /**
     * The mark starts for its place on the first page, and the dawn out of its window, this long after the paper started to open: the ring
     * of new paper round the mark is seen first, and the mark never leaves it (at once, on the open Duo, it ran out of the hole to the
     * left).
     */
    val introSheetLead = 160.milliseconds
    /** The hole comes out from behind the mark and is past the stem's foot this long after: longer, its edge seems to cut the stem. */
    val introSheetClearsMark = 80.milliseconds
    /** The dawn starts as a narrow band all round the ring, and comes in within two frames. */
    val introDawnFade = 33_333_333.nanoseconds
    /**
     * The hole and the dawn start as large as the ring, which covers them but at its cut corner: there they come in within two frames, so
     * nothing sticks out of the fold by itself.
     */
    val introCornerFade = 33_333_333.nanoseconds
    /**
     * The splash's picture of the mark gives way to the intro's own mark, which differs only in its softer shadow, in this long: done
     * while the mark moves, so the change is not seen.
     */
    val introMarkChange = 400.milliseconds
    /**
     * The opening is felt as a build-up like the dive's, in fewer taps for the shorter way, closing up by the same rule
     * (`splashDiveHapticSpacing`), the last and strongest as the hole's edge passes the screen's farthest edge. Then nothing: no landing
     * follows.
     */
    const val introSheetHapticTaps = 6
    val introSheetHapticIntensity = FromTo(from = 0.45, to = 1.0)
    val introSheetHapticSharpness = FromTo(from = 0.3, to = 0.8)

    // First run

    /**
     * A short intro on first launch only (the owner's choice, docs/ui-reference.md, "First run"), never again after it is finished or
     * skipped. No permission prompts in it: those wait until a site needs them.
     */
    const val introShownOnce = true
    /**
     * The gap between the intro's two columns on a wide screen (`IntroRules.columns`): the intro's 24 pt side margin on each column's
     * inner edge, so the words and the picture read as two pages. On the Duo's crease it is at least the crease plus
     * `chromeCreaseClearance` on each side (40 + 24 = 64 pt).
     */
    const val introColumnGutter = 48.0
    /**
     * The widest the intro's buttons get where the window is regular both ways (the Duo's inner screen, iPads): a button that spans a 440
     * pt column reads as a banner, not a button (Apple's own setup screens keep theirs about this wide). Phones keep the full column.
     */
    const val introButtonMaxWidth = 320.0
    /**
     * The widest the intro's two columns spread on a wide screen with no fold: past it (an iPad Pro 13-inch in landscape, 1376 pt) the
     * words and the picture drift into two islands, so the pair keeps to the middle. The Duo's inner screen (951) and an iPad mini (1133)
     * are near it.
     */
    const val introWideMaxWidth = 1000.0
    /**
     * The tallest the two-column intro grows: past it (an iPad Pro in landscape, about 1000 pt) the picture, the headline and the buttons
     * drift apart over empty paper, so the spread keeps to the middle, about 4:3 with `introWideMaxWidth`. The Duo's inner screen (668) is
     * under it and fills its height.
     */
    const val introWideMaxHeight = 760.0
    /**
     * The two-column intro's outer margin, between the screen's safe edge and the spread (the dawn window on one side, Skip's word on the
     * other). The phone's 24 pt side margin; on an iPad the spread's centering adds to it.
     */
    const val introWideMargin = 24.0

    // Intro soundtrack (docs/research/intro-sound.md)

    /**
     * The first-run intro (and the update intros and Passport's sign-up) play a quiet bossa under their slides (owner, 2026-12-04). It
     * plays whether the ringer is on or off, the volume buttons set its level, and one glyph turns it and the haptic music off or on for
     * the app's session, never saved (owner, 2026-12-05).
     */
    const val soundtrackEnabled = true
    /**
     * The music never starts at full level: it comes in over this long on an equal-power curve (clearly there within 0.2 s), so the
     * engine's warm-up sits in the quiet start. The same fade brings it back after a mute, a lock, another app's audio or a call. Owner,
     * 2026-12-05: longer than expected, not so long it seems gone.
     */
    val soundtrackFadeIn = 1600.milliseconds
    /**
     * The glyph or Settings turning the music Off: out over this long, equal-power. Owner, 2026-12-05: longer than expected, not so long
     * it seems gone.
     */
    val soundtrackMuteFade = 1200.milliseconds
    /** Another app's audio began: out over this long. Owner, 2026-12-05: longer than expected, not so long it seems gone. */
    val soundtrackOtherAudioFade = 800.milliseconds
    /**
     * A link or a page takes over (a command arrived, the intro's scene ended it): out over this long instead of a cut. Owner, 2026-12-05.
     */
    val soundtrackTakeoverFade = 300.milliseconds
    /** A slide change's mix moves over this long: it ends as the new step's parts settle (`IntroMotion.stepSettle`, 0.72 s). */
    val soundtrackSceneFade = 600.milliseconds
    /** The stems fade out over the step's lift (0.22 s) plus the dissolve (0.5 s): silent when the intro is gone. */
    val soundtrackEndFade = 700.milliseconds
    /**
     * Out when Plain is no longer in front (an alert, the app switcher, a lock: iOS may suspend Plain before it ends, which is fine), back
     * with the fade-in's length. Owner, 2026-12-05: longer than expected, not so long it seems gone.
     */
    val soundtrackDuckFade = 500.milliseconds
    /**
     * The music's level while VoiceOver runs: about 8 dB down, so speech sits clearly on top while the music still carries the intro
     * (lead, 2026-12-05, after the owner kept the music on under VoiceOver). Turning VoiceOver on or off mid-intro moves it over
     * `soundtrackVoiceOverFade`, never a jump.
     */
    const val soundtrackVoiceOverLevel = 0.4
    val soundtrackVoiceOverFade = 800.milliseconds
    val soundtrackReturnFade = soundtrackFadeIn
    /**
     * "At once" for sound: short enough to read as a cut, long enough not to click. Also the least time before an ending chord, so a
     * cleared stinger is gone before it lands.
     */
    val soundtrackCutFade = 60.milliseconds
    /**
     * How far ahead the players' shared start is set once the engine runs, so every player is told its first sample before that sample
     * comes.
     */
    val soundtrackStartLead = 50.milliseconds
    /**
     * A one-shot is scheduled two I/O buffers plus this margin ahead (never more than the cut fade), so it is never asked for a moment
     * already rendered.
     */
    val soundtrackSchedulingMargin = 10.milliseconds
    /**
     * Moving levels are stepped this often; the mixer smooths between steps (a 0.4 s ramp stays within -40 dB of the ideal one,
     * SoundtrackGraphTests).
     */
    val soundtrackLevelStep = 5.milliseconds
    /**
     * While an intro is silent for anything but the user's own Off, Plain looks this often whether that is over, so the music comes back
     * when it is. Also how long another app must be reported before the music button shows Off: the system can report an app that has just
     * stopped for about a second (measured, 2026-12-25).
     */
    val soundtrackLook = 2.seconds
    /** The engine is released this long after a fade has ended, so its last buffer is out. */
    val soundtrackReleasePadding = 30.milliseconds
    /**
     * A slide change's figure is skipped when the last one began under this many beats before: tapping Next quickly gives a moving mix,
     * not a pile of figures.
     */
    const val soundtrackStingerGapBeats = 2.0

    // Intro haptic music (docs/research/intro-haptics.md)

    /**
     * The intro's music is also felt: a haptic companion made from the soundtrack's own notes (the owner's ask, 2026-12-04). It plays
     * while the music's clock runs and the music is heard (`introHapticsSilentVolume`), and the music's one glyph turns it off and on with
     * the sound.
     */
    const val introHapticsEnabled = true
    /**
     * The haptic music's strength and definition (owner, on the Duo, 2026-12-05): stronger and crisp, not mushy. A bass note is a sharp
     * tap on its onset with a brief tail under it, so the beat is clearly defined and never a swell. A note held a beat or more gets the
     * longer tail; the short pickup notes between get the shorter one.
     */
    val introHapticsBassDuration = 60.milliseconds
    val introHapticsBassPickupDuration = 40.milliseconds
    /** The tail's strength against its onset's: body under the tap, never louder than it. */
    const val introHapticsBassTailLevel = 0.6
    /** Louder notes are felt a little more: intensity = base + span x velocity (0 to 1). */
    val introHapticsBassIntensity = BaseSpan(base = 0.75, span = 0.25)
    /** The bass line's contour, not its pitch: sharpness from `low` at D2 (MIDI 38) to `high` an octave up. */
    val introHapticsBassSharpness = PitchSharpness(low = 0.25, high = 0.55, lowPitch = 38, octave = 12)
    /** How fast the tail dies away (Core Haptics' decay time): over its own length. */
    val introHapticsBassDecay = 60.milliseconds
    /** The brushes' cross-stick: crisp, clearly not the bass. */
    val introHapticsRhythmIntensity = BaseSpan(base = 0.6, span = 0.2)
    const val introHapticsRhythmSharpness = 0.8
    /** The drum in score.json that is felt (not the shaker or the swirl: constant eighths buzz). */
    const val introHapticsRhythmDrum = "sideStick"
    /** A slide change's figure: four taps rising in sharpness. */
    const val introHapticsStingerIntensity = 0.9
    val introHapticsStingerSharpness = FirstStep(first = 0.6, step = 0.1)
    const val introHapticsStingerNotes = 4
    /** One warm, full close on the ending's chord. */
    val introHapticsEnding = HapticEnding(duration = 0.2, intensity = 1.0, sharpness = 0.1, decay = 0.8)
    /** The loop's notes stay just under the downbeats, the figures and the ending, which may use the full motor. */
    const val introHapticsLoopIntensityCap = 0.95
    const val introHapticsPeakIntensity = 1.0
    /** A pluck, never a buzz. */
    val introHapticsMaxContinuous = 200.milliseconds
    /**
     * The motor is on for at most this share of any 20 s: felt as music, not as a phone that keeps vibrating. A transient counts as
     * `introHapticsTransientLength`.
     */
    const val introHapticsMaxDuty = 0.2
    val introHapticsDutyWindow = 20.seconds
    val introHapticsTransientLength = 30.milliseconds
    /**
     * Two touches this close read as one, as in the UI. A touch also never starts while a pluck still sounds, so two never stack into
     * something stronger than either.
     */
    val introHapticsMinimumGap = hapticMinimumGap
    /**
     * The companion plays as long as the music plays on a slide (owner, 2026-12-05). One pattern covers this far ahead (more than the
     * 16-bar loop's 40 s); a fresh one replaces it a lead before each loop's start, and never later than `introHapticsRefresh`, so the
     * engine never holds an endless pattern and every loop starts from the clock.
     */
    val introHapticsPatternLength = 50.seconds
    val introHapticsRefresh = 45.seconds
    /**
     * The bass note on each bar's first beat is the chord change (one chord a bar, the Rhodes lands there too): it is struck at the full
     * motor and a little crisper, so the bar is felt. Owner, on the Duo, 2026-12-05: more of the music, every hit matching a note.
     */
    val introHapticsDownbeat = Haptic(intensity = 1.0, sharpness = 0.15)
    /**
     * Where the brushes rest, the guitar's comping is the rhythm that is heard: its strums are felt as the rhythm's taps (one tap a strum,
     * its first string). Not where the bass doubles it: the bass's pluck is that note.
     */
    const val introHapticsGuitarStrumBeats = 0.1
    /** After a UI haptic the music is quiet this long: the UI haptic is felt alone, and the music is back on its next note. */
    val introHapticsDuckHold = 180.milliseconds
    /** How long a resolve waits for the ending's clip to be scheduled before it just ends. */
    val introHapticsEndingWait = 500.milliseconds
    /** A new pattern starts this far ahead, so its first touch is never asked for the past. */
    val introHapticsLead = 25.milliseconds
    /**
     * The Taptic Engine's own delay from a scheduled event to the felt hit, taken off every touch's time. Apple publishes no figure, and
     * Core Haptics' clock already includes its output path; 0 until measured on a device.
     */
    val introHapticsTapticLatency = Duration.ZERO
    /** The design target for felt against heard (judged on the device). */
    val introHapticsSyncTarget = 20.milliseconds
    /** One recovery of the haptic engine per run; after that the intro matters more. */
    const val introHapticsEngineRestarts = 1
    /** The user asked the phone to save power: decorative haptics are the first thing to drop. */
    const val introHapticsOffInLowPower = true
    /**
     * The haptic music is felt only while the music is heard (owner, 2026-12-17: a tester with the volume all the way down felt "weird"
     * vibration). It stops at once when the device's volume reaches this level or the sound is lost, and comes back on the music's
     * fade-in. Zero, not a step above: the lowest step is quiet but heard. Until the first reading, the volume counts as not heard. Only
     * the ongoing music is gated: the splash's fold and dive and the intro's opening tap play whatever the volume.
     */
    const val introHapticsSilentVolume = 0.0f
    /**
     * Muted by the device's volume, the music glyph shows Off, and its tap opens the system's own volume slider beside it. Once the volume
     * is up, the slider stays this long after its last change, so it never leaves from under a finger still sliding, then tucks away.
     */
    val introVolumeSliderLinger = 1200.milliseconds
    /** The same for a hot phone: off at `ProcessInfo.ThermalState.serious` and above. */
    const val introHapticsOffAtSeriousThermal = true
    /**
     * iOS cannot tell an app the Silent switch's state (Apple QA1417), so the companion plays along with the music instead of only when it
     * is muted.
     */
    const val introHapticsFollowSilentSwitch = false
    /**
     * Scenes with no companion though their bass plays: typing a handle (the keyboard has its own key haptics, which Plain cannot
     * observe). The splash is the guitar alone, and the mark's landing `tap` is its haptic.
     */
    val introHapticsQuietScenes = setOf("passportHandle", "splash")

    /**
     * The intro's default-browser step and the empty-tab "Set as Default Browser" card. On since Apple granted Plain the default-browser
     * entitlement (2026-12-02): before it the prompts would have pointed at a choice that was not there.
     */
    const val defaultBrowserPromptsEnabled = true
    /**
     * How old the system's "not the default" gets before Plain asks again while an ask can still show: 30 days. Someone who picked Plain
     * in Settings on their own stops seeing the asks within a month, sooner when a link from another app opens Plain. The budget below
     * keeps this from spending the system's answers.
     */
    val defaultBrowserRecheckInterval = 30.days
    /**
     * The scheduled asks (the first, and the recheck above) run only while fewer than 2 answers came in the last year. iOS answers an app
     * at most four times a year, so at least two stay for the return from Settings after an offer's button, the ask that matters most.
     */
    const val defaultBrowserScheduledAnswers = 2
    /**
     * How long "Plain is the default" is believed with no new proof before the system is asked. Every web link from another app is a new
     * proof, so someone whose links open in Plain is hardly ever asked about; five days without one is longer than a quiet weekend, and
     * soon enough to notice another browser within the week.
     */
    val defaultBrowserProofLasts = 5.days
    /**
     * The system said "still the default" after such a silence: few links are normal for this person, so from then on the silence has to
     * last 30 days.
     */
    val defaultBrowserQuietProofLasts = 30.days
    /**
     * Those later checks run only while fewer than 3 answers came in the last year, so one stays for the return from Settings. The first
     * check may use the last answer: a switch nobody notices offers nothing, and then there is no return to keep an answer for.
     */
    const val defaultBrowserQuietAnswers = 3
    /**
     * Someone who had Plain as the default and picked another browser gets the later asks afresh at most twice, ever. Once can be a
     * mistake or a trial; after the second they know the way.
     */
    const val defaultBrowserSwitchRounds = 2
    /**
     * The intro's default page asks the system after at most 2 trips to Settings. With the ask after the splash that is three of the
     * year's four answers, so one is left for later. A third trip still opens Settings; its return only offers the way on.
     */
    const val defaultBrowserIntroTrips = 2
    /**
     * And only while fewer than 3 answers came in the last year: someone who used Plain before the page existed may have spent some, and
     * one of the four still stays for later.
     */
    const val defaultBrowserIntroAnswers = 3
    /**
     * After a rate-limit error without a retry date, or any other failure, Plain waits a day before asking again (meanwhile the last
     * answer, or else the card, stands): failures don't repeat on every return to the app.
     */
    val defaultBrowserRetryFallback = 1.days
    /**
     * The system answers an app at most this many times a year (`UIApplication.isDefault(_:)`): a later ask's trip past them opens
     * Settings and asks nothing.
     */
    const val defaultBrowserYearlyAnswers = 4
    /**
     * The first later ask waits for the calendar day after the intro ended: never twice on the day someone met Plain, and soon enough that
     * they still remember why it matters.
     */
    const val defaultBrowserFirstAskDays = 1
    /** Two weeks of browsing is a new reason to say yes (docs/decisions.md, "Two later asks for the default browser"). */
    const val defaultBrowserSecondAskDays = 14
    /** A reminder: it never stops while Plain is not the default, and once a month in an empty field is easy to pass over. */
    const val defaultBrowserAskEveryDays = 30
    /**
     * The second and last waits 14 calendar days after the first ended: Chrome spaces its own at least that far apart (docs/decisions.md,
     * "Two later asks for the default browser"), and two weeks of browsing is a new reason to say yes.
     */
    const val defaultBrowserLastAskDays = 14
    /** An ask nobody answers ends after 3 different days on screen: seen, and passed over. */
    const val defaultBrowserAskDaysSeen = 3
    /** A day counts once the ask has been in sight for a second, so one that flashes by on the way to a page doesn't use up the days. */
    val defaultBrowserAskInSight = 1.seconds

    // Sign-in (docs/research/sign-in.md)

    /**
     * Passkeys (WebAuthn) in web pages. On since the iPhone app signs with the web-browser entitlement (2026-12-02): the web view handles
     * them for every site itself. Off, pages are told this browser has no passkey authenticator, so sites offer their password sign-in
     * instead of a button that can only fail.
     */
    const val passkeysEnabled = true
    /**
     * Passwords come from the system's AutoFill (every password manager the user turned on in Settings), in the keyboard's suggestion bar,
     * as in Safari. Plain keeps no password store of its own: a second place for passwords is one more to keep in sync.
     */
    const val passwordsFromSystemAutoFill = true

    // Page

    /**
     * Page zoom steps, Safari's set: fine steps near 100% where people adjust, bigger ones past 150% where they only want "much larger".
     * Every zoom lands on one of these, so a site's remembered zoom always matches a step.
     */
    val pageZoomSteps = listOf(0.5, 0.75, 0.85, 1.0, 1.15, 1.25, 1.5, 1.75, 2.0, 2.5, 3.0)

    /** The most UTF-16 units of a page dialog's text, and of its default answer: several screens of text, far above any honest dialog. */
    const val dialogTextLimit = 10_000

    // Desktop or mobile across the fold (docs/research/content-mode.md)

    /**
     * The page on screen follows the fold: open, it switches to the desktop site; closed, to the mobile site, by reloading in place when
     * nothing would be lost. Otherwise it keeps its mode until the next navigation, without asking. A per-site choice from Desktop Site
     * always wins. No setting: the wrong site for the screen looks broken, and nobody wants to pick per fold.
     */
    const val contentModeFollowsFold = true
    /**
     * The check waits this long after a fold, unfold or pane change settles, so a fold then a quick unfold (or a rotation's several
     * passes) reloads nothing, and the reload never competes with the fold's own animation. Longer feels like the page ignored the fold.
     */
    val contentModeSettleDelay = 450.milliseconds
    /**
     * A tab coming on screen in the other mode (a background tab after a fold) is checked this long after it is attached: after the layout
     * pass that sizes its pane.
     */
    val contentModeAttachDelay = 150.milliseconds
    /**
     * The page's picture stays over it for at most this long while it reloads in the new mode, then fades: a slow network must not leave a
     * frozen page. Its place is still put back when the page finishes, unless the user has scrolled since.
     */
    val contentModeCoverLimit = 2500.milliseconds
    /**
     * The page's answer before a switch (does it hold typed text, a focused field?) may take this long. Nothing waits on it (the fold has
     * settled), and a page that misses it keeps its mode, so it is longer than the engine's usual 400 ms reply limit.
     */
    val contentModeProbeTimeout = 1.seconds
    /**
     * The picture's crossfade to the reloaded page: short enough to read as the same page, long enough that the change of layout is not a
     * jump cut.
     */
    val contentModeCrossfade = 200.milliseconds
    /**
     * No skipping the reload for pages that look responsive: many big sites serve another page to a desktop user agent at the same
     * address. A needless reload costs a second behind the picture; a missed one leaves the phone site on the big screen, which is the
     * complaint.
     */
    const val contentModeSkipsResponsivePages = false

    // Dark pages (docs/research/dark-mode.md)

    /**
     * Page appearance starts unchosen, which shows every site as it was made (owner, 2026-11-27). Every converting engine gets some pages
     * wrong, and a user who chose Dark or Light forgives a broken page and knows where the control is. The first page that could use it
     * suggests it once; the first pick from the page's control becomes the default.
     */
    val defaultPageAppearance: PageAppearance? = null
    /**
     * The light check on a page dark pages doesn't apply to waits this long after the page's load event, so it never competes with the
     * page's own first work.
     */
    val darkPagesCheckDelay = 250.milliseconds
    /**
     * The light check's slices of script: the rule scan resumes in the next task, so a page with tens of thousands of rules never holds a
     * frame for it.
     */
    val darkPagesCheckSlice = 4.milliseconds
    /**
     * Points of the viewport the light check samples: the center and the four quarter points, each the first opaque background up its
     * ancestors. A picture, video or canvas leaves the vote. A page is mostly light when at least this many of the others are light (all
     * of them when fewer are left, and at least two), so a white root under a dark app shell is not offered, while a full-width picture on
     * a wide screen is.
     */
    const val darkPagesLightSamplesNeeded = 3
    /**
     * Toward dark, the site's own text on a surface it made dark or mid-toned stands when the pair reads at least this well (WCAG's 3:1
     * for large text and controls): white on a brand blue at 4.2:1 is the site's design, and "fixing" it to 4.5 can only flip it dark.
     * Under it the text is fixed as before.
     */
    const val darkPagesAsMadeContrast = 3.0
    /**
     * A gallery goes on: two pictures over the check points are one when a third of their size follows within their own gap plus this
     * share of a picture's height (room for a caption). A third one further off (after an article's prose) is another illustration.
     */
    const val lightPagesGalleryGap = 0.25
    /**
     * The suggestion waits this long after the page was checked, so it never shows during a load, and the page has a moment to be read
     * first.
     */
    val darkPagesSuggestionDelay = 2.seconds
    /**
     * How long the suggestion stays: twice the toast's 4 s, since it asks a question with two answers. While VoiceOver runs it stays until
     * answered or the page changes.
     */
    val darkPagesSuggestionDuration = 8.seconds
    /**
     * The crossfade between a page's light and dark rendering when the user switches it: long enough to read as one change, as short as
     * the app's theme crossfade allows (0.3 s).
     */
    val darkPagesCrossfade = 250.milliseconds
    /** The longest the crossfade waits for the page to say it changed before fading anyway. */
    val darkPagesCrossfadeTimeout = 600.milliseconds
    /**
     * A page counts as light, and is darkened, when its background's relative luminance (0 black, 1 white) is at least this: about
     * #BCBCBC. Mid greys and every dark or colored background stay as they are; a page with no background of its own counts as white.
     */
    const val darkPagesLightBackground = 0.5
    /**
     * Style rules read per page when looking for `prefers-color-scheme: dark`. Large sites have 10–30 thousand; a dark design's rules sit
     * in any of them, but reading more than this costs more than a frame on a slow phone, and the background check catches the rest.
     */
    const val darkPagesMaxRulesRead = 20_000
    /**
     * Darkening works per color, by its role, in OKLab lightness (0 black to 1 white), keeping hue and as much chroma as fits. Backgrounds
     * lighter than `darkPagesBackgroundThreshold` turn dark, white landing on this; darker ones stay exactly as made. 0.21 is about
     * #181818, a step off black so cards and shadows still read. 0.62 keeps mid-tone brand colors (Apple's blue button is 0.57) and
     * catches every light grey section, card and tint.
     */
    const val darkPagesBackgroundLightness = 0.21
    const val darkPagesBackgroundThreshold = 0.62
    /**
     * Text darker than `darkPagesTextThreshold` turns light, black landing on this; lighter text stays. The line between is continuous
     * (0.66 maps to itself), so greys keep their order. 0.94 is Dark Reader's text (#e8e6e3): bright, short of glaring white.
     */
    const val darkPagesTextLightness = 0.94
    const val darkPagesTextThreshold = 0.66
    /**
     * Borders and rules: light ones turn into a grey that still shows on the dark page (white becomes 0.30, a typical #d2d2d7 hairline
     * 0.37); dark ones stay.
     */
    const val darkPagesBorderLightness = 0.3
    const val darkPagesBorderThreshold = 0.55
    /**
     * A dark box on a light section that Plain darkened would melt into it: when the two differ by less than this contrast ratio, the box
     * is lifted to the section's lightness plus `darkPagesLift` (OKLab L). 1.15 lifts a #1d1d1f card on a #f5f5f7 section (1.03 once
     * darkened) and leaves a black hero on a white page (1.19) black.
     */
    const val darkPagesLiftBelowContrast = 1.15
    const val darkPagesLift = 0.05
    /**
     * Text whose contrast with what is behind it falls under this (WCAG AA for body text, the target Safari's Adaptive Dark Mode states)
     * is made lighter or darker until it passes.
     */
    const val darkPagesMinimumContrast = 4.5
    /**
     * Script time spent in the first frame on elements the style sheets can't reach (inline styles, sheets from another origin, icons,
     * contrast fixes). The page's top is first in the document, so this covers the visible area; the rest is done in idle slices of
     * `darkPagesSliceBudget`, which never hold a frame.
     */
    val darkPagesFirstFrameBudget = 4.milliseconds
    val darkPagesSliceBudget = 5.milliseconds
    /**
     * An inline SVG with a fill or stroke at least this colorful (0 grey, 1 a pure hue) is a logo or an illustration and keeps its colors;
     * one in greys is an icon that flips with the text so it stays visible. 0.25 keeps brand colors and leaves near-greys to flip.
     */
    const val darkPagesColoredSVGChroma = 0.25
    /** Shapes read per inline SVG for that check: a logo shows its colors in its first few shapes. */
    const val darkPagesSVGShapesChecked = 24
    /**
     * A black-and-white logo picture (a dark mark on a transparent ground) is inverted on a darkened page, as Safari does, when it is at
     * most this big on the page (CSS pixels): a wordmark or an icon, never a photo or an illustration.
     */
    const val darkPagesLogoMaxWidth = 640
    const val darkPagesLogoMaxHeight = 240
    /**
     * Pictures read per page for that check, each from a copy this many pixels across: a page has a few logos, and 64 pixels show whether
     * a mark is grey on clear in well under 1 ms.
     */
    const val darkPagesLogosRead = 16
    const val darkPagesLogoSample = 64
    /** How far the mark is inverted: black lands near the darkened text's light grey, not on pure white, which would glare next to it. */
    const val darkPagesLogoInvert = 0.92
    /**
     * What counts as such a mark: at least this share of the picture see-through, of the rest at most these shares colored or white (a
     * two-tone or colored picture is a design, not a wordmark), and showing under this contrast against what is behind it (it would
     * vanish).
     */
    const val darkPagesLogoClearShare = 0.15
    const val darkPagesLogoColoredShare = 0.04
    const val darkPagesLogoWhiteShare = 0.15
    const val darkPagesLogoVanishingContrast = 3.0
    /**
     * Custom elements defined after the page's walk met them attach their shadow roots late; they are looked for again this long after
     * load (and on every batch and scroll), covering components that load with the page and the slow ones after.
     */
    val darkPagesLateComponentChecks = listOf(300.milliseconds, 1500.milliseconds, 4.seconds)
    /**
     * Content and style sheets a page adds after load are darkened in batches at most this far apart, so an infinite-scroll page costs one
     * pass per burst, not one per node. While the page is still loading, batches run every frame instead.
     */
    val darkPagesWatchDelay = 100.milliseconds
    /**
     * A page that drops Plain's style sheets without touching its DOM gets them back on the next scroll or touch, checked at most this far
     * apart (and once more after a burst): a few microseconds of work twice a second at most, back before a line is read.
     */
    val darkPagesSheetCheckInterval = 500.milliseconds
    /**
     * Cached CSS value rewrites kept per page. Sites repeat the same few hundred colors and tokens across tens of thousands of rules;
     * 20,000 covers large style sheets without letting dynamic pages grow memory without bound.
     */
    const val darkPagesScanCacheLimit = 20_000
    /**
     * Longest CSS value (UTF-16 code units) and most unknown variable names a `var()` scan cache entry may retain. Only outermost `var()`
     * scans under both limits are cached, keeping per-entry memory bounded and preventing deeply nested fallbacks from retaining quadratic
     * copies.
     */
    const val darkPagesVarScanCacheMaxLength = 512
    const val darkPagesVarScanCacheMaxUnknowns = 16

    // Page appearance, toward light (docs/research/notes.md, "Page appearance, both ways")

    /**
     * Light lightens a page made only in dark with the same engine, mirrored. A page counts as dark when its background's relative
     * luminance is under this: about #505050. Mid greys and colored backgrounds are a design, not a dark theme, and stay; the gap up to
     * `darkPagesLightBackground` is neither.
     */
    const val lightPagesDarkBackground = 0.08
    /**
     * Backgrounds darker than `lightPagesBackgroundThreshold` (OKLab L) turn light, black landing on this: about #F0F0F0, a soft paper, as
     * far off white as Dark's #181818 is off black. 0.5 keeps mid-tone brand colors and catches every dark surface.
     */
    const val lightPagesBackgroundLightness = 0.955
    const val lightPagesBackgroundThreshold = 0.5
    /**
     * Dark surfaces keep their order: a dark design raises a card by making it lighter than the page, and so does a light one. From
     * black's soft paper they rise to this (nearly white) at `lightPagesRaisedAt` (about #353535, the lightest surface dark designs use):
     * a soft page with whiter cards on it. Mirrored instead, every raised card came out greyer than the page (design review, 2026-11-28).
     */
    const val lightPagesRaisedLightness = 0.995
    const val lightPagesRaisedAt = 0.34
    /**
     * The ease of the curves' far ends: backgrounds between `lightPagesRaisedAt` and the threshold (mid greys) come back down to meet it,
     * and dark borders spread up from it, both by this power, so the usual values land near the light end.
     */
    const val lightPagesCurvePower = 4.0
    /**
     * A dark shadow keeps its color toward light and this share of its opacity: one drawn to show on a dark page (black at 50%) is a heavy
     * grey smear on a light one; at 15% it is the soft elevation light designs use.
     */
    const val lightPagesShadowAlpha = 0.3
    /**
     * Text lighter than `lightPagesTextThreshold` turns dark, white landing on `lightPagesTextLightness`: about #1B1B1B, Dark Reader's
     * light-scheme text, short of pure black. Greys keep their order: body text near black, secondary grey a softer dark grey.
     */
    const val lightPagesTextLightness = 0.22
    const val lightPagesTextThreshold = 0.5
    /**
     * Borders and rules: dark ones turn into a grey that still shows on the light page (black becomes 0.90, a typical #30363d hairline
     * 0.87); light ones stay.
     */
    const val lightPagesBorderLightness = 0.9
    const val lightPagesBorderThreshold = 0.6
    /**
     * A dark background this see-through or more is a scrim over a picture or the dimmer behind a dialog, not a surface: it stays dark.
     * Lightened, a scrim would wash out the photo and the white caption on it.
     */
    const val lightPagesScrimAlpha = 0.75
    /**
     * A page is dark for what it shows, not by design, and is left as made, when one video, canvas, embedded object or code editor covers
     * this share of the screen, or pictures show at `lightPagesPicturePoints` of the five points the checks look at. Four, not three: a
     * hero across the Duo's inner screen covers three on an ordinary article. One picture at those points is a viewer only on a page that
     * doesn't scroll; a gallery shows three or more. The first `lightPagesContentRead` such elements are measured.
     */
    const val lightPagesContentShare = 1.0 / 3
    const val lightPagesPicturePoints = 4
    const val lightPagesContentRead = 300

    // Translate Page (docs/research/translate.md)

    /**
     * Pages are translated on the device with Apple's Translation framework, never on a server: the page's text stays on the phone, and it
     * works offline once a language is downloaded.
     */
    const val translationOnDevice = true
    /**
     * "Translate Page" shows in the page menu only on a page in a language the user doesn't read; there is no "always translate" setting.
     * Once a tab is translated, its next pages in the same language translate by themselves, until Show Original: someone reading a site
     * in another language wants all of it.
     */
    const val translationFollowsTab = true
    /**
     * A foreign page gets one quiet hint, once ever: a toast naming the page's language with a Translate button. After that, the page menu
     * is the only way (no banners, ui-reference).
     */
    const val translateHintShownOnce = true
    /**
     * Characters of the page's text the language check reads: enough for the recognizer to be sure (it is reliable from a few hundred),
     * small enough to cost nothing per page.
     */
    const val translateSampleLength = 2000
    /**
     * The recognizer's answer is used at this confidence or more; below it the page's own `<html lang>` decides, and with neither the page
     * isn't offered for translation.
     */
    const val translateDetectionConfidence = 0.6
    /**
     * One request to the translator holds at most this many characters and text pieces: a screenful of text comes back in one or two
     * answers, and the first lands quickly.
     */
    const val translateBatchCharacters = 1500
    const val translateBatchCount = 40
    /**
     * Requests waiting on the translator at once: enough to keep it busy, few enough that text near the screen is never stuck behind text
     * far below it.
     */
    const val translateBatchesInFlight = 2
    /**
     * Text a translated page adds (infinite scroll, a chat, a live score) is translated in batches at most this far apart, not once per
     * change.
     */
    val translateMutationDelay = 250.milliseconds
    /**
     * Text is translated once it is within this distance of the screen (a CSS margin): one and a half screens ahead, so scrolling at
     * reading speed never shows the original.
     */
    const val translateLookahead = "150%"
    /**
     * Translate Page gives up when the first screen of text has not come back this long after the translator started: the page shows its
     * own text again and the tab says it couldn't translate. On-device translation answers a screenful in a second or two, so only a page
     * that will never report waits this long.
     */
    val translateFirstPassTimeout = 20.seconds

    // Print and Save as PDF (docs/research/print-pdf.md)

    /**
     * Regions whose standard paper is US Letter (ISO 3166 codes); everywhere else gets A4. A saved PDF should print on the paper in the
     * drawer, and nobody wants to pick a size.
     */
    val letterPaperRegions = setOf("US", "CA", "MX", "PH", "CL", "CO", "VE", "GT", "CR", "PR")
    /** Half an inch: what Safari and most printers leave, enough that no printer clips text. */
    const val exportMargin = 36.0
    /**
     * How long Print and Save as PDF wait for lazily loaded pictures before going ahead without the stragglers: long enough for a page's
     * pictures on a normal connection, short enough that the sheet still feels immediate.
     */
    val exportImageWait = 800.milliseconds
    /**
     * A saved PDF's name is the page title cut to this many characters: long titles stay recognizable in Files without becoming a
     * paragraph.
     */
    const val exportFileNameLength = 100
    /**
     * A PDF longer than this many pages says "Saving as PDF…" while it is made: about here the whole export passes 150 ms, the wait a
     * person starts to notice. No delay before the cue: the page count is known 10 ms in, before the long hold of the main thread, and the
     * cue is put on screen before it.
     */
    const val exportProgressPages = 20

    // Cookie banners (docs/research/cookie-banners.md)

    /**
     * Cookie banners are answered automatically, rejecting wherever the banner offers it: nobody reads them, "reject" is what a
     * privacy-first browser should say, and a banner covering the page is the opposite of "the page gets the screen". A site that breaks
     * gets "Turn Off Cookie Banner Blocking" in Site Settings, remembered for it.
     */
    const val cookieBannersHandled = true
    /**
     * How many times the engine looks for a banner on a page (autoconsent's default): banners that load late are still found, and a page
     * without one stops costing anything after it.
     */
    const val cookieBannerDetectRetries = 20
    /**
     * How many generic rules the engine checks before it lets the page run. Autoconsent's own 25 makes about 40 pauses: a page that locks
     * scrolling under its banner stayed locked for 797 ms, against 561 ms with 100, with no longer page block (13 ms against 15 ms;
     * everything at once 19 ms). Medians of 12 loads, iPhone 17 simulator, 2026-12-21.
     */
    const val cookieBannerDetectionBatchSize = 100
    /**
     * Known banners are hidden from the first frame while they are judged, so they never flash; after this long a banner the engine could
     * not answer shows again.
     */
    val cookieBannerPrehideTimeout = 2.seconds
    /**
     * A page is watched for signs of a consent manager until this long after it loads; only then does the engine go into it. Consent
     * managers load with the page or soon after, and the EasyList Cookie List still hides a banner that comes later.
     */
    val cookieBannerWatchMilliseconds = 5.seconds
    /**
     * A banner answered this many times on one site within `cookieBannerLoopWindow` (a page that reloads itself after each answer) means
     * the answer doesn't stick: the site is left alone for the rest of the launch instead of reloading forever.
     */
    const val cookieBannerLoopLimit = 3
    val cookieBannerLoopWindow = 1.minutes

    // Address bar

    /** Suggestions older than this are useless while typing; give up and show what we have. */
    val suggestionTimeout = 1.seconds
    /**
     * The most that one answer of a suggestion service may hold. The services send ten or so short texts, a few KB. Android's own: the iPhone
     * reads whatever comes.
     */
    const val suggestionAnswerMaxBytes = 1 shl 20
    /**
     * When no cached answer fits a keystroke, the previous one's engine rows stay this long while the new answer is on its way, so they
     * change in one step instead of leaving and coming back. Long enough for a warm connection's answer (about 90 ms), short enough that
     * old rows never linger where anyone reads them.
     */
    val suggestionHoldWindow = 120.milliseconds
    /** Engine suggestions kept per keystroke: enough to choose from, few enough to scan at a glance. */
    const val maxSearchSuggestions = 6
    /** History and favorite rows per keystroke, so pages never push search suggestions off screen. */
    const val maxPageSuggestions = 4
    /**
     * One typed character means a site ("g" for github.com), not a word in a page title, so shorter input matches only addresses that
     * start with it.
     */
    const val minTitleSearchLength = 2
    /**
     * The address field completes a site from the first typed character ("g" + "ithub.com"), as Safari, Chrome and Firefox do: one letter
     * already picks the top row, and the field and that row name the same page (`InlineCompletion`). Backspace takes a completion away.
     */
    const val inlineCompletionMinLength = 1
    /**
     * The drawn completion's highlight: the field's tint at this strength, as UIKit draws a text selection, so it reads as selected text
     * that the next key replaces.
     */
    const val inlineCompletionHighlightAlpha = 0.25
    /**
     * How far (pt) the text's start may sit from the field's edge and still count as unscrolled and laid out from the leading edge: the
     * caret's own width and rounding, never a scroll.
     */
    const val inlineCompletionEdgeSlack = 4.0
    /** Total rows in the suggestion list; fits above the keyboard on the Duo's outer screen. */
    const val maxAddressBarSuggestions = 8
    /**
     * Open tabs the address bar offers as "Switch to Tab" rows while typing, nearest the field. They take page rows' places
     * (`maxPageSuggestions`), so two leave room for the two best pages; four rows show above the keyboard on the Duo's outer screen
     * (docs/decisions.md, "Find an open tab").
     */
    const val maxTabSuggestions = 2
    /**
     * Open tabs the Search Tabs sheet lists for one query: more than a screen, and past it the section says to type more (an hour of
     * matches nobody scrolls through).
     */
    const val tabSearchOpenLimit = 50

    /**
     * Recently visited pages the focused address bar shows before typing (Arc shows one, Safari a row of Frequently Visited). Four read at
     * a glance and leave room for favorites, the page itself and a copied link above the keyboard on the Duo's outer screen.
     */
    const val focusRecentPages = 4
    /**
     * How many of the newest visits `recentPages` reads to find that many distinct pages: enough for a few reloads and back-and-forth,
     * bounded so the read stays an index scan.
     */
    const val recentPagesScan = 64
    /** Recently closed tabs the focused address bar offers to reopen: the last two batches, the ones people still remember closing. */
    const val focusClosedTabs = 2
    /** Unread Reading List pages the focused address bar offers: the two saved last, the ones still meant for "later today". */
    const val focusReadingList = 2
    /** How long the copy button in the address bar shows its check mark: long enough to read, short enough to copy again. */
    val copiedConfirmation = 1200.milliseconds
    /**
     * The open search sheet's top edge, as a share of the screen's height: Arc Search's place (127 of 678 pt), high enough for rows over
     * the keyboard, low enough that the page above stays a place to tap back to (docs/research/arc-address-expand.md).
     */
    const val searchSheetTopShare = 0.187
    /**
     * Under this height in points (a phone on its side) the search sheet starts right under the safe area: the keyboard takes more than
     * half the screen there, and the rows need the rest.
     */
    const val searchSheetShortScreen = 560.0
    /**
     * A drag released with the search sheet less open than this collapses it; more springs back. A little over a quarter of the way down:
     * a deliberate pull, not a brush.
     */
    const val searchSheetCollapseProgress = 0.72
    /**
     * A flick down this fast (points per second) collapses the search sheet from anywhere, and a flick up this fast keeps it: the tab
     * cards' flick, so one hand speed means "throw" everywhere.
     */
    const val searchSheetFlickVelocity = 500.0
    /**
     * Dictation in the search field stops after this long without a new word, before or after speech: the limit Apple documents for the
     * keyboard's own dictation. A pause to think never ends it, and a forgotten microphone does not stay open. Was 2 s (until 2026-12-21).
     */
    val dictationQuietEnd = 30.seconds
    /**
     * Nothing heard at all for this long after the tap: the microphone swells once, to say that it still listens. About when people expect
     * something to happen (Chrome's voice search gives up at 8 s), and over twice the slowest pause Apple measured in people who stutter
     * (3.84 s).
     */
    val dictationNudge = 8.seconds
    /** A result this long after the one before it can start a new utterance; a correction of the words on screen comes sooner. */
    val dictationPause = 1.seconds
    /**
     * A recogniser that ends by itself is followed by a new one on the same microphone; two in a row that lasted less than this mean it
     * cannot run.
     */
    val dictationShortRun = 1.seconds
    /** How long haptics are let through the open microphone for the nudge's one. */
    val dictationHapticWindow = 400.milliseconds
    /**
     * Dictation that was stopped says when its recogniser and microphone are free; a summary loads its model then. Without word from the
     * system Plain goes on after this long: the pages are still being read, so nobody waits for it.
     */
    val dictationReleaseLimit = 1.seconds
    /**
     * A web address on the pasteboard is offered ("Open Copied Link") only this long after Plain first sees it, as Chrome does: an old
     * copy is no longer an intention.
     */
    val copiedLinkFreshness = 10.minutes
    /**
     * Private tabs never send what is typed to the search engine: a private tab should leave no trace anywhere, and Firefox makes the same
     * call (`browser.search.suggest.enabled.private` is false). History and favorites still suggest, from the device only.
     */
    const val remoteSuggestionsInPrivateTabs = false
    /**
     * Engine answers kept in memory, newest used first. Enough for the keystrokes of a few queries, so backspacing and retyping never wait
     * on the network; small enough to ignore.
     */
    const val suggestionCacheSize = 64
    /** A cached answer older than this is asked for again: suggestions follow the news. */
    val suggestionCacheLifetime = 10.minutes
    /**
     * Focusing the address bar warms the connection to the suggestion host at most this often. iOS keeps an idle HTTP/2 connection for
     * about a minute, so a shorter wait would only add requests, and a longer one would let the connection go cold between focuses.
     */
    val suggestionPreconnectInterval = 45.seconds

    // History

    /** Frecency halves every 30 days: last month's habits still count, last year's fade out. */
    val frecencyHalfLife = 30.days
    /**
     * Visits are buffered and written in one transaction at most this often, so page loads never wait on the database and SQLite does one
     * write instead of many.
     */
    val historyFlushInterval = 2.seconds
    /** A buffer this full is written right away, so a burst of loads stays bounded. */
    const val historyFlushBatchSize = 64
    /**
     * Visits the History screen loads at a time; more load as the list scrolls to the end. A few days of browsing for most people, and
     * cheap to group and show.
     */
    const val historyPageSize = 300
    /** Pause after the last keystroke before History searches, so fast typing runs one query. */
    val historySearchDelay = 150.milliseconds
    /**
     * A visit to an address the user typed (or picked in the address bar) counts this many link clicks in frecency: typing is intent,
     * following a link is often incidental. Firefox weighs it 20x in another kind of score; in Plain's decayed sum, 4x lets a site typed
     * weekly outrank pages clicked daily without letting one typed visit bury a month of habit.
     */
    const val typedVisitWeight = 4.0
    /**
     * Address-bar picks remembered per typed prefix decay by this factor every day, and a pick whose weight drops under
     * `inputHistoryMinimumUse` is forgotten (about six months unused). Firefox's values for `moz_inputhistory`.
     */
    const val inputHistoryDailyDecay = 0.975
    const val inputHistoryMinimumUse = 0.01
    /**
     * Each new pick keeps this share of a page's earlier picks, then adds one (Firefox's update), so repeated picks approach 10 and a new
     * habit overtakes an old one in a few picks.
     */
    const val inputHistoryPickRetention = 0.9
    /** Remembered picks offered per keystroke: the strongest becomes the top hit, and a second keeps a close runner-up in the list. */
    const val inputHistoryMatches = 2

    // Reading list (docs/research/bookmarks.md)

    /**
     * No bookmark folders: Favorites are the one list of kept pages, History and the archive find the rest, and the reading list holds
     * pages saved to read once. Folder use was never shown to be common, and Arc proved a browser works without bookmarks.
     */
    const val bookmarkFolders = false
    /**
     * Saving for later keeps a reader copy of the article (Readability), as Chrome does, not a web archive: it is small, opens instantly
     * in Plain's reader, and an article is what people save to read later. A page with no article is saved as its link only.
     */
    const val readingListKeepsReaderCopy = true
    /**
     * A saved page opens live; when the network fails it (offline, the site gone or slow to answer), its saved copy opens in the reader on
     * its own, with no setting or extra tap.
     */
    const val readingListOpensCopyWhenOffline = true
    /** Opening a page from the reading list marks it read, as in Safari and Chrome; a swipe marks it unread again. */
    const val readingListMarksReadOnOpen = true
    /**
     * Reading speed for the "6 min" estimate: about 230 words a minute of about 5.5 characters with the space (adult silent reading,
     * Brysbaert 2019).
     */
    const val readingCharactersPerMinute = 1250
    /** Unread saved pages that match the typed text rank right after favorites in the address bar: the user saved them to come back to. */
    const val readingListRanksInSuggestions = true
    /** Rows the Reading List screen reads at most: years of saving for most people, and one cheap indexed read. */
    const val readingListLimit = 1000

    // Storage maintenance

    /**
     * Pages kept in history; the least frecent go first beyond this. Firefox's expiration targets a page cap derived from the device (tens
     * of thousands to about 150k on desktop); 100k is the size the address bar's 16 ms p95 budget is tested on, so it holds for everyone.
     */
    const val historyMaxPlaces = 100_000
    /**
     * Visits older than this are deleted. Safari's default is one year too, and with a 30-day frecency half-life a year-old visit weighs
     * 1/4096 of a fresh one, so ranking never misses it.
     */
    val historyMaxAge = 365.days
    /** Site icons not refreshed in this long belong to sites no longer visited; a visit fetches the icon again. */
    val faviconMaxAge = 90.days
    /**
     * A stored icon is fetched again on a visit once it is this old, so a site's new icon shows within two weeks and a site still visited
     * never reaches `faviconMaxAge`.
     */
    val faviconRefreshAge = 14.days
    /** A site that gave no icon is asked again after this long (kept in memory only, so also on the next launch). */
    val faviconRetryAge = 1.days
    /**
     * The side, in pixels, a tab's tile shows a site icon at: 20 pt at 3x. Icons are picked for it (`FaviconRules.ranked`) and decoded at
     * exactly the size a view shows.
     */
    const val faviconPixelSize = 60
    /** Icons are stored no larger than this, as PNG: the largest tile (28 pt at 3x) with room to spare, a few kilobytes a site. */
    const val faviconStoredPixelSize = 96
    /**
     * The margin around a site icon of its plate (a one-tone mark's contrast plate, a letter's faint one), as a share of the icon's side:
     * 2 pt around a 16 pt icon, so the plate is a small rounded square close to the mark, not a box around it.
     */
    const val siteIconPlateMargin = 0.125
    /**
     * The corner radius of a square site icon and of its plate, as a share of the side: about an app icon's rounding, so a full square
     * reads as an icon, not a cut photo.
     */
    const val siteIconCornerShare = 0.22
    /**
     * The switcher keeps how each site icon sits on its ground for at most this many icons (under 100 bytes each). Far past any real
     * session's, so a style is never dropped while its image is still cached: a dark mark would draw without its plate until the icon is
     * read again.
     */
    const val galleryIconStyleLimit = 4096
    /** An icon download stops past this size: real icons are a few kilobytes, a multi-size .ico a few hundred. */
    const val faviconMaxBytes = 768L * 1024
    /** How many of a page's icons are tried before giving up (`/favicon.ico` is always the last). */
    const val faviconAttempts = 4
    /** An icon request gives up after this long; the tile keeps the site's letter. */
    val faviconTimeout = 8.seconds
    /** Decoded icons kept in memory: about 300 at 60 px. The rest decode again from the database, off the main thread. */
    const val faviconMemoryBytes = 4L * 1024 * 1024
    /** Private tabs' icons live in memory only, for this many sites at most. */
    const val faviconPrivateSites = 64
    /**
     * Hosts bound per `IN (?, ...)` lookup when batch-reading cached favicons: well below SQLite's parameter limit (999 on older builds,
     * 32,766 on iOS) while reading thousands of imported favorites' hosts in a handful of queries inside one read transaction.
     */
    const val faviconHostQueryChunkSize = 500
    /** Daily maintenance (pruning, FTS and SQLite `optimize`) runs at most this often. */
    val maintenanceInterval = 1.days
    /**
     * After a clear, compaction (VACUUM) waits this long, so Clear History and Data (history, then icons, then website data) compacts once
     * at the end instead of after each step.
     */
    val compactionDelay = 500.milliseconds
    /** Maintenance waits this long after launch, so it never competes with the first page load. */
    val maintenanceLaunchDelay = 20.seconds
    /**
     * A history this small moves into the frecency-ordered index inside its migration, at launch: a few tens of milliseconds off the main
     * thread. A larger one moves in the background after launch, so opening the database never waits on it.
     */
    const val searchIndexInlineLimit = 2000
    /**
     * Pages moved into the frecency-ordered index per write when it happens in the background: each write stays short, so a visit or a tab
     * change never waits long behind one.
     */
    const val searchIndexBatch = 500
    /**
     * The address bar's walk for addresses that start with the typed text reads at most this many matches per row it wants (8 rows: 64
     * matches) before it reads them from the address index instead. Real typing keeps nearly every match; only punctuation the full-text
     * index ignores makes it skip many.
     */
    const val addressWalkScan = 8
    /**
     * A walk that fills its window reads at most this many more rows from its last row's frecency quantum (pages within about 0.06 s of
     * visit time of each other), so a page a hair more frecent still makes the list. Past this many the pages are as good as tied.
     */
    const val quantumTailScan = 64

    // Tabs

    /** Tabs kept fully live besides the visible ones (plan, section 4, tab tiers). */
    const val extraLiveTabs = 3
    /**
     * Tab thumbnails are this wide in points: a phone's switcher card (two-thirds of a 393 pt page), so the card shows them at their own
     * size, never upscaled and blurred. Full-size snapshots cost 70+ MiB (research notes).
     */
    const val thumbnailWidth = 260.0
    /**
     * How long after a change an empty tab's card shows (appearance, text size, a profile's name, shortcuts) its picture is drawn again,
     * at idle: a burst of changes draws once and never inside the change's own frames.
     */
    val startPictureIdleDelay = 1.seconds
    /**
     * Panes per window: one, or two side by side on the Duo's inner screen. A third would leave each page narrower than the outer screen.
     */
    const val maxPanesPerWindow = 2
    /**
     * Close actions Reopen Closed Tab can undo, newest first. Chrome keeps 25 entries (`TabRestoreService`); more is never reached by
     * hand, fewer loses a Close All Tabs.
     */
    const val recentlyClosedLimit = 25
    /**
     * A page's links and popups open right after it, after the tabs it already opened, so a reading session stays together (Chrome and
     * Firefox do the same).
     */
    const val childTabsOpenNextToOpener = true
    /**
     * Closing a tab another tab opened goes back to that opener when it is still open, so a quick look at a link returns where it started.
     */
    const val closingChildSelectsOpener = true
    /** New tabs without an opener go at the end of the list, like Safari, so the order reads as the order they were opened. */
    const val newTabsOpenAtEnd = true
    /** Pinned means kept: Close All Tabs leaves pinned tabs open. */
    const val closeAllKeepsPinnedTabs = true
    /**
     * Close Other Tabs on a split's half keeps the other half: the split is one thing to the user (tab model principle 6), and its partner
     * is a pane the user did not pick out.
     */
    const val closeOthersKeepsSplitPartner = true
    /**
     * Close Other Tabs asks first from this many tabs, in Close All's style: a single close never asks (docs/ui-reference.md,
     * "Confirmations"), and two or more is a lot to lose to a mis-tap.
     */
    const val closeOthersAsksFrom = 2
    /** A closed private tab leaves no trace, not even in Reopen Closed Tab. */
    const val privateTabsSkipRecentlyClosed = true
    /**
     * Tab changes are written this long after the last one, so a drag or a page's title changes cost one write. A crash loses at most this
     * much; the app also writes on going to the background.
     */
    val tabSaveDelay = 500.milliseconds
    /**
     * A tab write that fails (disk full, a locked file) is tried this many times, a short pause apart, before it is dropped; later writes
     * wait behind it so they never land first. Three rides out a passing lock without holding later saves for long.
     */
    const val tabWriteAttempts = 3
    val tabWriteRetryDelay = 100.milliseconds
    /**
     * A write that failed (a full disk, an I/O error) and must not be lost (a per-site choice, iCloud's copy after a reset) goes again
     * after this rest, until it lands: long enough not to spin while the disk stays full, short enough that a freed disk keeps it before
     * most people quit.
     */
    val storeWriteRetryDelay = 15.seconds
    /**
     * A launch read of what the person keeps (per-site choices, settings, the Downloads list) that failed goes again after this rest,
     * until it works; the store stays unloaded meanwhile, never "nothing chosen". Shorter than a write's rest, since what was chosen does
     * not apply until the read works.
     */
    val storeReadRetryDelay = 5.seconds
    /**
     * How long a tab stays in the archive before it clears itself, with its state file; the page stays in History. One archive that tidies
     * itself, not a second place for stale tabs to learn. Past Safari's longest Close Tabs choice (a month, and its tabs close outright);
     * Arc's archive kept everything, which is the pile this avoids.
     */
    val archivedTabLifetime = 30.days
    /**
     * The archive's safety net beside its 30 days: past this many tabs the oldest go, with their state files (a few KB each). Far more
     * than 30 days of ordinary browsing, the size the archive search and the Archive screen are tested on, and what bounds every pruning
     * pass.
     */
    const val archivedTabLimit = 1000
    /** Archive search results shown per query: more than fits on screen, cheap to fetch. */
    const val archiveSearchLimit = 200

    // Profiles (docs/decisions.md, "Profiles, no tab groups")

    /**
     * Profiles a person can have, Personal included. Each is a row in the switcher's menu and a website data store on the phone; six fit
     * the menu on the Duo's outer screen without scrolling, and work, personal and a few side projects fit with room to spare.
     */
    const val maxProfiles = 6
    /** A profile's name is a menu row and the switcher's title: about two short words. */
    const val profileNameLimit = 24

    // Tab gallery

    /**
     * Tab gallery width, in points, from which it shows the wide grid. Below it the gallery is a phone-sized card list; above it there is
     * room for twice the columns.
     */
    const val tabGalleryWideWidth = 640.0
    /**
     * Tab gallery columns below and above `tabGalleryWideWidth`. Always even, so on the Duo's inner screen no card straddles the fold
     * (docs/plan.md, section 6).
     */
    val tabGalleryColumns = NarrowWide(narrow = 2, wide = 4)
    /**
     * A grid card is never narrower than this: smaller, a page is hard to recognise and a title shows a word or two (UX audit,
     * 2026-11-27). Where the wide count would go under it, the grid keeps the narrow count: the inner screen gets two columns, one each
     * side of the fold.
     */
    const val tabGalleryMinGridCardWidth = 300.0
    /**
     * A grid card's height over its width stays inside these bounds, whatever the page's shape (about 0.6 on the Duo's inner screen in
     * landscape). Wider than 0.55 a card is a strip; taller than 1.1 a portrait grid fits only one row.
     */
    val tabGalleryGridAspect = AspectRange(min = 0.55, max = 1.1)
    /**
     * A wide grid with this few tabs or fewer shows them as the narrow grid does, larger and centered: four small cards in the top left
     * corner of a 13-inch screen read as a nearly empty page. Four is what the narrow grid's two rows hold, so nothing scrolls either way.
     */
    const val tabGallerySparseCount = 4
    /**
     * The widest card of that sparse grid, in points: one and a half thumbnails (`thumbnailWidth`, captured at 3x), which a 2x screen
     * still shows pixel for pixel, never upscaled and soft. A bound, so two cards do not grow to fill a 13-inch screen.
     */
    const val tabGallerySparseCardWidth = 390.0
    /**
     * Decoded card previews kept in memory, in bytes. 100 phone-size previews at 3x are about 60 MB; the cache evicts under pressure, and
     * the rest decode again in about a frame each.
     */
    const val tabGalleryPreviewCacheBytes = 64L * 1024 * 1024

    // Duo layouts (docs/plan.md, section 6)

    /**
     * The narrowest page side tabs may leave: a sidebar is docked only when the page beside it keeps at least this width, measured in
     * layout after the sidebar and the system's bars. Below it a page beside a sidebar reads as cramped, and sites switch to their mobile
     * layout anyway.
     */
    const val sideTabsMinimumPageWidth = 640.0
    /**
     * The narrowest page the sidebar's rail may leave. Lower than `sideTabsMinimumPageWidth`, so the rail stays in the inner screen's
     * portrait (a 617 pt page beside it) and Left or Right means the same in both orientations. Only the rail docks there; Expanded
     * floats.
     */
    const val sidebarRailMinimumPageWidth = 600.0
    /**
     * A drag on the sidebar ticks once when the titles come in and once when they go: in past 0.6 of the way from the rail to the titled
     * width, where the titles become readable, out under 0.4. The band between keeps a finger resting at the edge from ticking again and
     * again.
     */
    val sidebarTitlesTick = OnOff(on = 0.6, off = 0.4)
    /**
     * The narrowest lane the top bar keeps beside a floating expanded sidebar. With less (the inner screen's portrait would leave 409 pt,
     * and the status corner takes more) the sidebar opens over the bar's leading end instead, as a drawer does, until a tab is picked.
     */
    const val topBarMinimumLane = 520.0
    /**
     * The longest the bar's changes wait for a press on the bar or one of its menus to end: a press or a menu that never reports its end
     * costs at most this. Long enough for a menu read at leisure, short enough that a stale bar is never seen long.
     */
    val barChangeHoldLimit = 8.seconds
    /**
     * How long the bar's changes stay held after the system cancels a press on a bar: a context menu's lift starts with that cancel, and
     * the menu reports itself only once the lift has ended (about 0.3 s). Set at once, the bar rebuilt the lifting item and dissolved its
     * menu (2026-12-20). A cancel that starts no menu costs the bar at most this.
     */
    val barMenuLiftGrace = 500.milliseconds
    /**
     * The sidebar's rail: site tiles only, one 44 pt target plus a 4 pt margin each side, close to Safari's vertical-tab strip. It is
     * forced while a split shows or the screen is partly folded, where a wider sidebar would squeeze the pages.
     */
    const val sidebarRailWidth = 52.0
    /**
     * The expanded sidebar: favicon and title. Wide enough for about 25 characters of a title; where the page would drop under
     * `sideTabsMinimumPageWidth` it floats over the page instead.
     */
    const val sidebarExpandedWidth = 260.0
    /**
     * The tab strip under the top bar (Tab Layout: Above): 30 pt tabs, Safari's compact tab height on iPad, with 2 pt above and below.
     * Each tab still takes a 44 pt touch.
     */
    const val tabStripHeight = 34.0
    /**
     * The narrowest a tab in the row gets. The tabs share the row's whole width equally, as Safari's Separate Tab Bar does (one tab spans
     * the row; no widest), and shrink to this, about 14 characters of a title; past it the row scrolls sideways.
     */
    const val tabStripItemWidth = 140.0
    /**
     * How long the tabs keep their width after a close by × (touch), so the next tab slides under the finger and a run of × taps closes
     * tab after tab in place. Each × starts it again, a touch outside the row ends it, and with a pointer it lasts until the pointer
     * leaves the row.
     */
    val tabStripCloseHold = 1500.milliseconds
    /**
     * A tab's site tile and title sit centered in the tab while the title fits, as Safari's do on the Mac and iPad, so a wide tab does not
     * read as a left-aligned label with empty glass after it.
     */
    const val tabStripTitlesCentered = true
    /**
     * A 0.5 pt hairline between two flat tabs (none beside the lifted plate), so equal shares with no plate still read as separate tabs on
     * the band. Confirm on device: whether Safari 27 draws one (the recording, 1.5).
     */
    const val tabStripDividers = true
    /**
     * The tab on screen is a solid card (Paper's surface) ringed in Lagoon, not Safari's faint glass lift, which Safari's own users find
     * too faint to see (1.2). Confirm on device: the plate's fill against Safari 27's (the recording, 1.5); false gives the veil the
     * sidebar's rows use.
     */
    const val tabStripPlateSolid = true
    /**
     * A flat tab's title in the strip (not on screen, a regular tab): the label's ink at this opacity, light and dark. One step over the
     * system's secondary ink (0.6), which read faint on the band, most in dark (design review, 2026-11-30). Dark is close to Coal's
     * inactive title (0.8), so the two modes scan alike.
     */
    val tabStripFlatTitleInk = LightDark(light = 0.62, dark = 0.78)
    /**
     * The hairlines that tell flat tabs apart in the strip and the sidebar, and a parked split's joined icons and row. Ink at this opacity
     * (light, dark), a step over a plate's own edge (0.12, 0.14), which nearly disappeared on the band and on light paper (design reviews,
     * 2026-11-29 and 2026-11-30).
     */
    val tabListHairlineInk = LightDark(light = 0.2, dark = 0.24)
    /**
     * On a wide screen with Tab Layout Above the tab row always shows, one tab too (owner, 2026-11-30). The row is part of the bar, and it
     * never appears or vanishes as tabs open and close. The sidebar layouts keep `tabListStaysOnceShown`. False brings back the second-tab
     * rule.
     */
    const val tabRowShowsWithOneTab = true
    /**
     * Tab Layout Left or Right: the sidebar shows from the first tab (owner, 2026-12-01). The bar there holds no New Tab, Tabs or More, so
     * the sidebar is the bar's tab half, and it never comes or goes as tabs open and close. Its toggle on the bar hides it. False brings
     * back the second-tab rule (`tabListStaysOnceShown`).
     */
    const val sidebarShowsWithOneTab = true
    /**
     * The skinny bar's pill, drawn (owner, 2026-12-01): 36 pt of glass centered in the row's 44 pt, which stays the pill's frame and touch
     * target. 36 is iPadOS Safari's compact field and leaves the host a line with room above and below at the largest ordinary text sizes.
     */
    const val compactPillHeight = 36.0
    /**
     * The compact pill's host inset at each end (16 pt on the full pill): the capsule's radius is 18, so 12 keeps the text inside its
     * straight run.
     */
    const val compactPillEndInset = 12.0
    /**
     * Between the status items' bottom and the strip under them (owner, on the Duo: "The tabs bar should be below the status indicators").
     * The items' backing reaches about 6 pt below the region the system reports for them, so the 4 pt used before let the strip's edge
     * slide under it.
     */
    const val tabStripStatusGap = 10.0
    /**
     * The Duo outer screen's side bar: how much of the theme's color its ground is, over the page's own edge color (owner, 2026-11-29:
     * "more translucent in the color it currently shows"). High enough that the column keeps the theme's hue and the status items their
     * contrast over any page, low enough that the page still tints it. Coal's is the densest: at 0.9 a white page would wash it to a grey,
     * and private has to read as black paper at arm's length.
     */
    val verticalBarVeil = LightDarkCoal(light = 0.86, dark = 0.86, coal = 0.96)
    /**
     * Beside the page the ground lets this much more of the page's color through, fading out over this width, so the page meets a short
     * ramp rather than a hard step. Kept faint and narrow: at 28 pt and 30% it read as a shadow along the bar, a bevel (design review).
     */
    val verticalBarSeam = Seam(width = 16.0, bleed = 0.12)
    /**
     * Beside the private start screen the same ramp starts at the start screen's own Coal (all of it) and eases into the column's lifted
     * Coal: one surface turning into the column, where the page's faint bleed left a hard vertical line (design review, 2026-11-30).
     */
    const val verticalBarStartSeamBleed = 1.0
    /**
     * The top bar on a wide screen (the Duo's inner screen, iPad-size windows): one row of 44 pt controls under the status bar, as Safari
     * puts it there. The page gets the full width and height under it, and the bar shrinks to the address while reading.
     */
    const val topBarHeight = 44.0
    /**
     * The page sheet's popover arrow on a wide screen: height and base (UIKit's classic arrow is about 13 by 37; a little narrower suits
     * the 44 pt More button it points at), then the rounding of its shoulders and tip. Plain draws the arrow and card as one paper
     * surface: the system's glass arrow read as a grey outline around the paper (owner).
     */
    val pageSheetPopoverArrow = PopoverArrow(height = 13.0, base = 30.0, shoulder = 4.0, tip = 3.0)
    /**
     * The page sheet's spacing in a popover too short for its rows: the space above the first row and under the last, and the narrowest
     * gap between rows (the widest that fits is used, up to the regular 12). The tallest page menu needs 611 pt, and the Duo's inner
     * screen in landscape gives 565. Closer rows keep every item in view at once; 4 pt still parts the cards.
     */
    val pageSheetTightSpacing = SheetSpacing(top = 16.0, bottom = 12.0, minimumRows = 4.0)
    /**
     * How far the page sheet's host shrinks before its front is cut: "en.wikipedia.org" is a few points wider than its room between the
     * header's buttons on a wide screen's popover. Under 0.8 it would be smaller than the "Not Secure" line under it reads beside it.
     */
    const val pageSheetHostScale = 0.8
    /**
     * How far beside a sheet's card a swipe back may start, in points: twice the 8 pt of page the closed Duo keeps beside the card, still
     * far less than the margin beside a centered sheet.
     */
    const val sheetEdgeSwipeReach = 16.0
    /**
     * The most a content-sized sheet takes of its room on a phone on its side: the page stays visible above, so it reads as a sheet over
     * the page, and a tap there closes it (lead, 2026-12-11). The sheet's rows scroll inside it instead. Upright it is not used.
     */
    const val compactHeightSheetFraction = 0.8
    /**
     * The room a content-sized sheet leaves free above it upright, when its content would fill the screen (the largest text sizes). On an
     * iPhone SE iOS takes a drag that starts above about y 40 as its own pull-down (measured, 2026-12-21), so a handle there did not work.
     * With 12 the sheet's top was at y 32 and the handle still failed; with 28 it is at y 48 or lower, clear of that line. One rule for
     * all phones is simpler.
     */
    const val fittedSheetTopGap = 28.0
    /**
     * How far above the window's bottom edge UIKit floats a bottom sheet (measured on the Duo's outer screen, 2026-12-21: a 461 pt detent
     * over a 34 pt safe area has its top at y 175 of 678). A sheet that must start below the system's clock and battery ring counts it.
     */
    const val floatingSheetInset = 8.0
    /**
     * The top bar's address pill at its widest: about Safari's address field there. Wider, an address reads as a sentence across the
     * screen and the buttons drift from it.
     */
    const val topBarPillMaxWidth = 560.0
    /**
     * Beside a status corner (the Duo's inner screen) the address keeps at least this much before the row's air goes. Narrower, a name of
     * ten letters loses Reload. Upright and alone it is 217 pt; upright beside the side pane the buttons leave it 119.
     */
    const val topBarPillCenteredMinWidth = 200.0
    /**
     * Between Forward and Messages, and between Messages and Tabs by the pill. With them the pill stands in the middle of the Duo's
     * screen. All 32 before Messages looked like a missing button; 20 and 12 make 40 and 28 pt between the glyphs, against 35 between
     * Back's and Forward's. They stay beside a side pane, so no button there moves.
     */
    const val topBarPairLead = 20.0
    const val topBarPairGap = 12.0
    /**
     * How small the resting placeholder may draw in that pill before it is cut. Upright, "Search or enter address" after the private mark
     * draws at about 0.91. Never under 0.9: smaller, the private bar would look like another bar (design lead, 2026-12-23).
     */
    const val topBarPlaceholderMinScale = 0.9
    /**
     * `topBarPillCenteredMinWidth` for the open field: at least this wide before the sheet around it and Cancel leaves the middle. Only
     * the narrow page feels it (the Duo upright, where the field is 320); on its side the field has its full 560. At the accessibility
     * text sizes the field's full width comes first instead.
     */
    const val topBarFieldCenteredMinWidth = 280.0
    /**
     * The top bar's address while reading, relative to its resting size: the pill's text (17 pt by default) shrinks into the collapsed
     * band's host (13 pt), about Safari's host on the Duo's inner screen. The host's font is the pill's times this, so the two match at
     * every text size.
     */
    const val topBarCollapsedScale = 13.0 / 17
    /**
     * The collapsed top band's height under a status bar that spans the width (iPad-size windows, the simulator's window): the host's row.
     * Safari's collapsed band on the inner screen is 45 pt with the status bar hidden, its host 23 pt high at 15 to 38 (owner's
     * recording).
     */
    const val topBandHostRow = 30.0
    /**
     * Where the status items keep to a corner of the bar's own row (the Duo's inner screen), they fade out as the bar collapses and come
     * back as it expands, so the collapsed band can shrink to the host alone, as Safari's does (owner, 2026-12-01). Under a status bar
     * that spans the width they stay.
     */
    const val topBarHidesStatusItemsWhileReading = true
    /**
     * The collapsed band's bottom with the status items hidden: Safari's 45 pt on the inner screen, its host centered at about 26
     * (docs/research/safari-duo-top.md). Confirm on device.
     */
    const val topBandCollapsedWithoutStatus = 45.0
    /**
     * The collapse's progress at which the status items fade out (and back in below it): early, so they are gone before the band's bottom
     * rises past them (it passes their 69 pt bottom at about 0.14). The system's own status bar fade carries it.
     */
    const val topBarStatusItemsHideAt = 0.06
    /**
     * The room Plain leaves for the status bar's time beside a camera the status items wrap, used only where the system reports the camera
     * but not how far the items reach. An allowance for the time's text: on the Duo's inner screen "11:08" starts 53 pt before the camera,
     * plus 4 pt for a wider time. The bar's trailing capsule then ends `statusItemsGap` before that. It was 64, which the owner saw as the
     * buttons stopping too far from the clock.
     */
    const val statusItemsReach = 57.0
    /**
     * How far inside the status items' own region their left edge is taken to be, where the region's margins don't say more. On the Duo's
     * inner screen the region starts at x 807 and the time at 831: 24 less 4 pt for a wider time. Taking the region's edge itself left
     * Tabs, Share and More 32 pt from the clock.
     */
    const val statusRegionPadding = 20.0
    /**
     * How far above the bottom of the status items' own region the top bar's row ends, where the region's margins don't place the items:
     * they sit low in it (Duo inner screen: region 0 to 82, items 27 to 69), so a 44 pt row ending 12 pt above the bottom is centered on
     * them. Centered on the region, the row sat 7 pt above the clock (design review).
     */
    const val statusRegionBottomPadding = 12.0
    /**
     * How far past the safe area's top a status-zone region may end and still count as inside it: rounding, since the Duo's inner screen
     * reports a safe area of 81 or 82 pt against a region ending at 82. Used where the corner is read and where the lanes skip its
     * regions, so both agree.
     */
    const val statusZoneRounding = 2.0
    /**
     * The shortest top safe area that holds the status items in a corner of the bar's own row, not in a status bar across the width:
     * taller than any status bar that spans a wide window (iPad 24 to 32 pt); the Duo's inner screen has 81 or 82. Where it is this tall
     * and the system reports no status region yet (launch, a rotation), the bar assumes the region (`statusRegionAssumedWidth`) rather
     * than dropping its row under the safe area, which made the top area 132 pt (owner, 2026-12-02).
     */
    const val statusZoneAssumedMinimumTop = 64.0
    /**
     * The status items' region assumed where the system has not reported it (`statusZoneAssumedMinimumTop`): at the top-right, as wide as
     * the region the Duo's inner screen reports in both orientations, the safe area's height. The reported region replaces it as soon as
     * it arrives; both give the same row.
     */
    const val statusRegionAssumedWidth = 144.0
    /**
     * The most the page's top may move down to clear an iPad window's controls in the phone's layout, and the tab sidebar's first row
     * under them: the controls are a 44 pt row at most, so anything past this is a reading gone wrong, not a corner to clear.
     */
    const val windowControlsInsetLimit = 60.0
    /**
     * Between the top bar's end (Tabs, Share and More) and the status items' left edge (the clock) on the Duo's inner screen: snug beside
     * them without touching, at the bar's own spacing (its capsules sit 6 pt from the address). Owner: "spaced properly next to the status
     * bar Wi-Fi and all the other indicators".
     */
    const val statusItemsGap = 8.0
    /**
     * The narrowest pane of a split: the narrowest current iPhone. Narrower panes get cramped mobile layouts, so the Duo's inner portrait
     * (669 pt) shows one pane.
     */
    const val splitMinimumPaneWidth = 375.0
    /**
     * The side pane (Reader, Find, History next to the page) takes this share of the pages' width (docs/plan.md, section 6: about 30%):
     * 285 pt in the Duo's inner landscape leaves the page 666 pt, still a desktop-width page.
     */
    const val sidePaneFraction = 0.3
    /**
     * The side pane's narrowest width: a history row's title and address, or a reader line of about 30 characters, still read at the
     * system's text size. In the Duo's inner portrait (669 pt) 30% would be 200 pt, so it takes 250 and leaves the page 419, wider than
     * the outer screen's 382.
     */
    const val sidePaneMinimumWidth = 250.0
    /**
     * A list narrower than this puts a row's time after its address instead of beside its title. Under the narrowest phone's 320 pt, so
     * only a side pane does: there the time left the title about 12 letters ("Web brows…" in the iPad mini's pane).
     */
    const val timedRowOneLineWidth = 320.0
    /**
     * Find in the side pane lists at most this many matches (the count says how many there are): past a few hundred a list stops helping,
     * and each match keeps a DOM range in the page.
     */
    const val findResultLimit = 300
    /**
     * Characters of context before a match in the side pane's Find (twice this after it): about a line of the pane either side, enough to
     * tell matches apart.
     */
    const val findResultContext = 40
    /** Find in the side pane waits this long after a keystroke before it searches, so typing a word searches once, not per letter. */
    val findDebounce = 150.milliseconds
    /**
     * Find in the side pane walks this many text nodes between pauses that hand the page's main thread back (a few milliseconds of walking
     * on a phone), so a huge page keeps scrolling and a newer query stops the older one at the next pause.
     */
    const val findChunkNodes = 2000
    /**
     * The edge swipe opens the side pane past this share of its width, as the sidebar's drag settles past a third: less is a touch that
     * strayed in from the edge.
     */
    const val sidePaneOpenFraction = 1.0 / 3
    /**
     * A swipe this fast (pt/s) opens the side pane however short it was; a swipe back half as fast cancels it. The sidebar's drag reads
     * the same value for its flick (the bounce on its settle), so both edges feel the same.
     */
    const val sidePaneFlickVelocity = 500.0
    /**
     * Past the pane's width the edge swipe moves it at this share of the finger's travel: it gives, so the end of the pane reads as an
     * end.
     */
    const val sidePaneOverdragFactor = 0.25

    // The side pane's divider (docs/research/resizable-pane.md)

    /**
     * The widths the divider rests at, as a share of the pages' width: Narrow (`sidePaneFraction`), Half and Two Thirds. A rest shows only
     * where it leaves the page `sidePanePageMinimumWidth` and sits `sidePaneSnapSpacing` past the one before it, so the inner screen gets
     * Narrow and Half, a wide window all three. No free widths: the divider always rests where a page and a pane both read, and a width
     * survives a rotation.
     */
    const val sidePaneHalfFraction = 0.5
    const val sidePaneWideFraction = 2.0 / 3
    /**
     * The narrowest page beside the pane: a split pane's minimum (the narrowest current iPhone). Narrower, pages get cramped mobile
     * layouts, so the divider offers no rest there and a drag on toward the edge hands the screen to the pane.
     */
    const val sidePanePageMinimumWidth = splitMinimumPaneWidth
    /** Two rests closer than this are one: a rest that moves the page by less than a thumb's width is not worth a stop. */
    const val sidePaneSnapSpacing = 64.0
    /**
     * Dragged until the pane is this share of its minimum width, letting go closes it; dragged until the page is this share of its
     * minimum, the pane takes the whole width. AppKit's split view collapses a pane halfway between its minimum and zero, and so does
     * Plain, both ways.
     */
    const val sidePaneDismissShare = 0.5
    /**
     * A release faster than this (pt/s) goes on to the next rest in its direction, as Android's split screen does past 400 dp/s; slower,
     * the divider settles on the rest nearest its projected stop. The edge swipe's flick speed, so the pane's two drags feel the same.
     */
    const val sidePaneDividerFlick = sidePaneFlickVelocity
    /**
     * A release this fast (pt/s) past the last rest, moving outward, closes the pane or hands it the width without reaching the line
     * (Android's 600 dp/s).
     */
    const val sidePaneDividerDismissFlick = 600.0
    /**
     * How far ahead in time a slow release is carried before the nearest rest is picked (WWDC18, "Designing Fluid Interfaces": the
     * projected stop, not the finger): the sidebar's drag beside it projects the same 0.18 s, so both edges agree.
     */
    val sidePaneProjection = 180.milliseconds
    /**
     * A finger still for this long before it lifts throws nothing: the divider settles on the nearest rest, however fast it last moved
     * (UIKit's pan reports the last move's speed).
     */
    val sidePaneReleaseStillness = 60.milliseconds
    /**
     * The divider takes touches this wide, centered on the seam (Apple's 44 pt target; Android's split divider takes 48 dp). The seam
     * itself stays a hairline.
     */
    const val sidePaneDividerTarget = 44.0
    /**
     * The divider ticks when it passes a rest, not again until it has moved this far from it, so a finger resting on a rest never
     * chatters.
     */
    const val sidePaneSnapTickHysteresis = 4.0

    // Tab switching and toasts

    /**
     * A bar swipe past the last tab shows a New Tab card; pulled this far, letting go opens a new tab (docs/plan.md, motion table). Far
     * enough not to happen by accident.
     */
    const val newTabSwipeThreshold = 80.0
    /**
     * A swipe up from the address bar opens the gallery once it has covered this share of the screen's height, or at any speed upward past
     * `galleryFlickSpeed` points per second.
     */
    const val gallerySwipeCommit = 0.3
    const val galleryFlickSpeed = 600.0
    /**
     * How fast a flick through the switcher's cascade slows down, per millisecond: UIKit's `.fast` (`.normal` is 0.998). A medium flick
     * moves one card, a hard one two or three, and the stack is still within about half a second, as in the iOS app switcher. `.normal`
     * carried a medium flick three cards and crawled for 1.5 s, which read as fabricated (owner, 2026-11-28). The grid keeps `.normal`:
     * its pages move one at a time.
     */
    const val galleryCascadeDeceleration = 0.99
    /**
     * A short toast (Reopen Tab after a close, a finished download) stays this long: time to read a few words and reach the button, gone
     * before it is in the way. The gallery's Reopen toast uses it too.
     */
    val toastDuration = 4.seconds
    /**
     * A toast that says what to do ("Tap the mic on the keyboard to turn it on.") stays twice as long: two lines to read and a thing to
     * find. A question has its own time (`autoFillSaveOfferDuration`).
     */
    val toastInstructionDuration = 8.seconds
    /**
     * "3 tabs archived" stays twice a toast's time too: Plain did it unasked and it took things out of view, and this is the only word of
     * it, once per pass. The same for anything like it.
     */
    val toastUnaskedDuration = 8.seconds
    /** The widest toast: a line longer than this is slower to read than two shorter ones. */
    const val toastWidth = 420.0
    /**
     * Good news that waited behind a sheet or the switcher longer than this is not said any more: what it tells is over, and its place
     * (Downloads, the page) shows it. A failure always is.
     */
    val toastStaleAfter = 2.minutes
    /**
     * A bar gesture with nothing to do (a sideways swipe with one tab, a swipe up with nothing to switch to) moves the page at most this
     * far, rubber-banded, then springs back with the "nothing there" haptic: enough to read as an answer to the finger, never as a page
     * moving.
     */
    const val nothingThereBumpTravel = 24.0
    /**
     * The edge swipe back to a link-opened tab's opener commits past this share of the page's width, or at `openerSwipeFlickSpeed` toward
     * the edge: a third, like the side pane's edge swipe (`sidePaneOpenFraction`), so the screen's two edges feel the same; the flick
     * speed is the gallery's.
     */
    const val openerSwipeCommit = 1.0 / 3
    const val openerSwipeFlickSpeed = galleryFlickSpeed
    /**
     * Reader's swipe back starts within this many points of the leading edge: the width of the system's own edge for its swipe back, kept
     * as a zone of a plain pan so a slow, deliberate swipe answers too (the screen-edge recognizer let a slow one pass, tested
     * 2026-12-07).
     */
    const val readerSwipeEdgeZone = 24.0
    /**
     * A finger held this long at Reader's edge without moving is a press: the swipe steps aside before a long press is due (0.5 s), so
     * text selection and link menus there still work.
     */
    val readerSwipeHoldLimit = 300.milliseconds

    // Chrome while reading (docs/state-rules.md, "Chrome while reading")

    /**
     * Page scroll that takes the bottom bar from expanded to the pill, 1:1 with the finger: about the pill's height plus the gap, so the
     * bar shrinks as fast as the page moves under it.
     */
    const val chromeCollapseDistance = 56.0
    /**
     * Further downward travel past the pill, in one drag or several, before the bar hides: about five lines of body text more, so a reader
     * who keeps going gets the whole screen and a short scroll to look something up keeps the pill.
     */
    const val chromeHideDistance = 120.0
    /**
     * Upward travel in one drag that brings a hidden bar back: a deliberate move, not a nudge to reread a line or a finger's jitter
     * (Firefox uses 20 pt, Chrome 10 pt).
     */
    const val chromeRevealDistance = 24.0
    /**
     * An upward drag at least this fast (points per millisecond) brings it back sooner, after `chromeRevealMinimumTravel` points: a flick
     * up means "show me the bar".
     */
    const val chromeRevealVelocity = 0.3
    const val chromeRevealMinimumTravel = 8.0
    /**
     * Upward travel in one drag, mid-page under the top bar, after which the tucked tab strip joins the address coming back, as Safari's
     * does on a small move up (owner, 2026-12-18). The address follows the finger from the first point; the strip waits this long so a
     * finger's jitter never pulls the tabs over the page, then rides the address's own progress. The same 8 pt as
     * `chromeRevealMinimumTravel`, the smallest move Plain reads as intent.
     */
    const val stripRevealDragTravel = 8.0
    /**
     * The collapsed pill's size against the expanded one: Safari's compact bar, small enough to get out of the reading, large enough that
     * its host still reads.
     */
    const val compactPillScale = 0.75
    /**
     * A release faster than this (points per millisecond) picks the snap's direction (pill or expanded); slower, the bar settles toward
     * the nearer rest. About a slow, deliberate flick.
     */
    const val chromeSnapClearVelocity = 0.2
    /** The fastest the snap starts (progress per second): a hard flick still eases into place instead of slamming into the end. */
    const val chromeSnapMaxVelocity = 8.0
    /**
     * How close the pill and button bar glass come before they merge: under the 6 pt gap, so at rest they stay two shapes and only flow
     * together while they pass each other in a collapse.
     */
    const val chromeGlassMergeSpacing = 4.0
    /**
     * Pull to refresh arms at this pull (docs/plan.md, motion table), with the selection haptic; it disarms `hapticThresholdHysteresis`
     * back. Far enough not to happen while scrolling up to the top, short enough for one thumb movement.
     */
    const val pullToRefreshThreshold = 80.0
    /**
     * The paper glow under the floating controls' glass (`ChromeScrim`): softened over this many points at the glass edge, drawn this far
     * inside it. Two design review rounds: any wider glow read as a cream halo joining the capsules over a colored page.
     */
    const val chromeGlowFeather = 2.0
    const val chromeGlowInset = 1.0
    /**
     * The glow's opacity, light and dark: at 82% body text still ghosted under the host; 92% leaves the glass its light and the page a
     * hint, no words. Denser in dark mode, where light text under the dark ground showed through more than dark text on paper.
     */
    val chromeGlowOpacity = LightDark(light = 0.92, dark = 0.95)
    /**
     * The progress bar moves on its own while the engine reports nothing, so a page waiting on its server never looks stuck: checked every
     * `interval` seconds, after the engine has been quiet `quiet` seconds, each step `step` of the way to `ceiling`. A third of the bar at
     * most, eased, so real progress always has room.
     */
    val progressCreep = ProgressCreep(interval = 0.25, quiet = 0.5, ceiling = 0.35, step = 0.12)
    /**
     * Between the bar's lane and an active fold (book pose), on top of the lane's own 12 pt margin: with 12 alone the crease's slope makes
     * the pill's end read as running into it. 24 pt in all, so the pill clearly keeps to its own half.
     */
    const val chromeCreaseClearance = 12.0

    // Frames

    /**
     * The longest image address (UTF-16 units) an iframe sends with a press, so its link menu offers Save Image and Copy Image: any web
     * address, and a small inline picture (64 KB). A larger `data:` picture would copy its bytes to the app on every finger down in the
     * frame, so its menu has no image items.
     */
    const val subframeImageSourceLimit = 65_536
    /**
     * The iframes Plain remembers per document, to run a script in the ones already loaded when a system switch changes: the most recent
     * 32; past it the oldest go first (an ad-heavy page makes and drops dozens of frames, and a real page's own frames are a handful).
     */
    const val subframesKept = 32

    // Privacy Report

    /**
     * The report covers the last 30 days, as Safari's Privacy Report does: long enough to show a pattern, short enough that it is about
     * how you browse now. Older days are deleted.
     */
    const val privacyReportDays = 30
    /**
     * The failed loads one page reports at most: a real page's blocked trackers are a few dozen addresses; past this a page can't make the
     * app do more work.
     */
    const val blockedLoadsPerPage = 100
    /**
     * The back-forward entries per tab whose Privacy Report count is kept, so a page back from the back-forward cache shows its count
     * again: WebKit keeps a handful of cached pages per view, so 20 covers every one it can restore. Memory only.
     */
    const val trackerPagesKept = 20
    /**
     * The longest address a page reports: tracker pixels carry long queries, but an address longer than this is not worth matching (it is
     * left out, never cut: a cut address could match a rule the real one doesn't).
     */
    const val blockedLoadAddressLimit = 4096
    /**
     * A page's failed loads are sent together this long after the first one: one message for a burst instead of one per load, and time for
     * a Content Security Policy report about the same load to arrive first (a load the page's own policy refused is not Plain's to count).
     */
    val blockedLoadBatchDelay = 500.milliseconds

    // Search sheet, find bar and tips

    /**
     * The favorites strip fades its edge over this width where more favorites wait, so a cut tile reads as "scrolls": about half a tile,
     * enough to see the cut without losing the tile.
     */
    const val favoritesEdgeFade = 28.0
    /**
     * UIKit tells no one when the system find bar closes, so while it is open Plain checks this often: under a quarter second reads as the
     * bar coming back with the find bar's going, and one check is a property read.
     */
    val findBarCloseCheck = 250.milliseconds
    /**
     * The find bar rides in with the keyboard and can take a moment to show: the chrome stays hidden for it this long at most, then comes
     * back if it never showed.
     */
    val findBarShowWait = 2.seconds
    /**
     * The tabs button's long-press tip shows once someone has opened the switcher by tapping Tabs this many times: they use the button, so
     * the shortcut on it is worth a sentence. Once is too soon (a first look around); later, the habit is set.
     */
    const val tabsTipOpens = 2
    /**
     * A private page in the phone bar's narrow pill keeps the word Private only while at least this many characters of the host fit beside
     * it; with fewer the site would be unreadable ("Private …com"). The mark and the Coal glass still say private. The same floor holds
     * the Page Appearance glyph in the narrow pill: the host is cut at its head first, and the glyph yields only below this.
     */
    const val privatePillKeepsHostCharacters = 10
    /**
     * The pill asks for a host's site and subdomain on every chrome update, so the answers are kept (`HostDisplay`): this many hosts, far
     * more than a session's open tabs, then the store starts over. An answer is a few short strings.
     */
    const val hostDisplayCacheLimit = 512
    /**
     * A site's name that does not fit the resting pill, once every glyph has given it its room, is drawn smaller, down to this share of
     * the text size: 90% still reads as the same text and buys a character or two, enough for "wikipedia.org" on a 375 pt phone. Smaller,
     * the address would read as a caption.
     */
    const val pillHostMinimumScale = 0.9
    /**
     * A host still wider than its room fades at its head over this many points instead of an ellipsis: about two characters, so the fade
     * reads as the text going on, and what is left of the name stays sharp. Brave uses 20 pt, Firefox 40 pt on wider bars.
     */
    const val pillHostFadeWidth = 18.0
    /**
     * The width of a strip of the small pill's host as its head is revealed at the glass's leading edge through the widening: the fade
     * moves with the glass in steps this wide, well below what the eye sees on moving text. A strip is a layer, and a point keeps a long
     * host's head under 200.
     */
    const val pillHostRevealStrip = 1.0
    /**
     * The phone bar keeps Forward in its row only from this window width: narrower (375 pt), Back, the pill, Messages, Tabs and More
     * already fill it, and with Forward too the pill was about 119 pt, a host cut to a few letters. There Forward is in Back's long press
     * and the page sheet's address row (lead, 2026-12-07).
     */
    const val phoneBarForwardMinWidth = 390.0

    // The phone bar's grabber (owner, 2026-12-11; docs/decisions.md, "The phone bar's grabber")

    /**
     * The grabber inside the pill's glass (lead, 2026-12-11, variant B): a sheet grabber's form, a step smaller than the search sheet's
     * (36 by 5) so it sits above the host without crowding it.
     */
    const val pillGrabberWidth = 36.0
    const val pillGrabberHeight = 4.0
    /**
     * From the glass's top edge to the grabber: inside the surface, as a sheet's grabber is, clear of the glass's curved rim. 4 pt keeps
     * it at every text size (lead, 2026-12-11): the host's font stops growing at XXXL, where its line's top is 2.3 pt below the grabber.
     */
    const val pillGrabberInset = 4.0
    /**
     * The least room between the grabber and the top of the host's line. Tighter, the two read as one crowded mark: the grabber hides
     * instead. With the 4 pt inset and the host's font capped at XXXL no size on the phone bar reaches it; it guards a taller font.
     */
    const val pillGrabberClearance = 2.0
    /**
     * A finger moving up from the bar starts the page toward its card after this much travel, before the pan's own start (about 10 pt):
     * enough to ignore a tap's jitter, small enough that the first movement is answered.
     */
    const val barPreLiftStart = 3.0
    /**
     * The taught motion (the switcher's own first points, then back): at most this many times in all, once per launch, never again once a
     * swipe up has opened the switcher. Three: one glimpse can be missed; more would be a nag.
     */
    const val switcherHintMaxShows = 3
    /**
     * How far along toward its card the taught motion takes the page: the switcher's ground and the cards' edges show behind it (lead,
     * 2026-12-11: a bare gap teaches nothing), well short of the swipe's commit line (`gallerySwipeCommit`, 0.3), so it never arms and
     * never plays the threshold haptic.
     */
    const val switcherHintProgress = 0.16
    /** The lift's rise, from rest to the top, on an ease out: a finger's pace, not a jump. */
    val switcherHintRise = 320.milliseconds
    /**
     * The taught motion's one moment: this long after the menu that carried the act (Open in Background) has gone, or the tab the act
     * brought to the front has settled, so the screen is still for a beat first and the motion reads as the answer to that act (lead,
     * 2026-12-11).
     */
    val switcherHintSettle = 300.milliseconds
    /**
     * The longest the act's menu may take to go before the moment is lost (its dismissal takes about 0.4 s): later than this the motion
     * would come from nowhere, so it skips.
     */
    val switcherHintWindow = 1500.milliseconds
    /**
     * The top bar's collapse hands the address from the pill to the slim band's host, which sits under the pill at its place and size. The
     * host is whole by this share of the collapse, and the pill fades over `addressHandoffPillFade` above it, so the capsule never reads
     * empty mid-collapse. Mirrored fades left it nearly empty for a frame or two (design review).
     */
    const val addressHandoffHostWhole = 0.2
    /**
     * The pill's fade through the collapse: whole until 0.39, gone by 0.4, so in effect a swap in one frame. While the pill's glass fades
     * it still covers the host under it, so any longer fade thins the address (four thin frames over 0.25 to 0.4). The host has the pill's
     * place and size at every step, so the swap reads as one pill shrinking.
     */
    val addressHandoffPillFade = 0.39..0.4
    /**
     * The tab strip's fade as it goes under the row band's line, by the share of it still below the line: gone with a sixth of it left,
     * whole from three fifths. Faded later, the last tabs showed as cut fragments under the pill (design review). The clip still does the
     * hiding; this only softens the edge.
     */
    val stripTuckFade = 1.0 / 6..0.6
    /**
     * The tip shows this many times at most: it teaches one gesture, and every item in that menu is also in More, so nobody is stuck
     * without it.
     */
    const val tabsTipDisplays = 1
    /**
     * The link preview beside or above the link menu: kept this far from the screen's edges and the menu, never shorter than
     * `linkPreviewMinimumHeight` (less is a sliver, and the menu needs the room more), and never taller than `linkPreviewMaximumAspect`
     * times its width (about a page's shape; UIKit's default pushed the menu's last item off the screen).
     */
    const val linkPreviewMargin = 16.0
    const val linkPreviewMinimumHeight = 120.0
    const val linkPreviewMaximumAspect = 1.3

    // On-device AI (docs/research/browse-for-me.md)

    /**
     * Summaries are written by Apple's on-device model only, never Private Cloud Compute or any server: the pages read stay on the phone.
     * Where the model can't run, the entries are not there at all (docs/state-rules.md §4, §6), and they appear by themselves once it is
     * ready.
     */
    const val summariesOnDeviceOnly = true
    /**
     * While the on-device model is still downloading or preparing, Plain looks again this often while it is on screen, besides each return
     * to the app, so Browse for Me and Summarize Page appear soon after the model is ready. The check is one cheap read off the main
     * thread.
     */
    val aiNotReadyRecheck = 30.seconds
    /**
     * The button of the line that says a feature is off for Plain (a site's camera, microphone or location request while the system has it
     * off). The line shows once per site until the switch changes, in memory only. "Settings" is short enough for the narrowest toast; the
     * error page, which has room, says "Open Settings".
     */
    val switchedOffToastButton = Localized("Settings")
    /**
     * Browse for Me reads this many results, as Arc Search does: enough points of view to cross-check, few enough to read in a few seconds
     * and to fit the model's context.
     */
    const val browseSources = 5
    /**
     * Results kept beyond those five: a page that fails or is too slow early is replaced by the next result while the time budget lasts.
     */
    const val browseCandidates = 8
    /**
     * The results page gets this long to load and show its results before Plain tries the next one (DuckDuckGo's lite page) or gives up.
     * Results pages answer in well under a second on a good connection; four seconds covers a slow one without a long wait on a broken
     * engine.
     */
    val browseResultsTimeout = 4.seconds
    /**
     * The sources are read in parallel within this budget, from the results arriving. Whatever was read by then is summarized; slower
     * pages are skipped, and the screen says so.
     */
    val browseReadBudget = 7.seconds
    /** Past the budget with nothing read, Plain waits this much longer for the first page before saying none could be read. */
    val browseFirstSourceGrace = 3.seconds
    /**
     * No replacement for a skipped source starts this close to the end of the read budget: it would not finish in time, and would only
     * cost a page load.
     */
    val browseReplacementCutoff = 1.seconds
    /**
     * A results page whose list comes from script and is still empty when its HTML has parsed gets this long more, until its load event,
     * before Plain reads it again.
     */
    val browseResultsScriptWait = 2.seconds
    /**
     * How often a hidden page is asked whether its HTML has parsed. Each answer is immediate (no promise a navigation could leave
     * hanging); 50 ms is under the time a parse takes.
     */
    val hiddenPageReadyPoll = 50.milliseconds
    /** Links read from a results page at most: far more than the eight results kept, enough to get past ads and the engine's own links. */
    const val browseResultsLinksRead = 40
    /**
     * Summarize Page reads the page's text within this time; a page that takes longer (a script stuck in WebKit) says it has no text
     * instead of leaving "Writing…" up.
     */
    val summaryPageReadTimeout = 5.seconds
    /**
     * A source with less readable text than this (characters) is a page without an article: a login wall, a video, an app shell. It is
     * skipped.
     */
    const val browseMinimumText = 400
    /**
     * Text read from one page at most (characters), before fitting: bounds memory and the work of the fit, and is more than any page's
     * share of the context.
     */
    const val summaryMaxPageText = 24_000
    /**
     * Sites whose result pages hold no article text, or only behind a login: videos and social posts. Skipped, so a source slot goes to a
     * page that can be read.
     */
    val browseSkippedSites = listOf(
        "youtube.com", "youtu.be", "tiktok.com", "instagram.com", "facebook.com", "x.com", "twitter.com", "pinterest.com", "linkedin.com",
        "maps.google.com",
    )
    /**
     * Source pages load with their JavaScript off: an article's text is in its HTML, the page's own scripts never run, nothing they would
     * send leaves the phone, and each hidden page costs a fraction of the memory. A results page that may build its list with script
     * (Bing) keeps it on.
     */
    const val browseSourcesWithoutJavaScript = true
    /**
     * Tokens kept for the instructions and a margin (measured: about 520 with the old answer schema in the prompt; the plain-text answer
     * since 2026-12-03 needs less, the margin stays).
     */
    const val summaryReservedTokens = 700
    /** The answer's room in tokens: a title and up to four sections of up to four points, with citations, is about 600. */
    const val summaryResponseTokens = 800
    /**
     * Characters per token for the first fit, before the model counts the real prompt: English runs about 4, other languages less; 3
     * leaves room for both.
     */
    const val summaryCharactersPerToken = 3.0
    /**
     * A prompt the model counts over its room is cut to this share of the room it would need: a tenth below the count, since cutting at
     * paragraph ends removes less than asked.
     */
    const val summaryRefitMargin = 0.9
    /**
     * The model still says the prompt is over its room: the text is fitted again to these shares of it, in turn, before the page counts as
     * too long. Each step costs one more model start (about a second), and a quarter of a page's share still holds its opening and a
     * spread of its paragraphs.
     */
    val summaryContextRetryScales = listOf(0.5, 0.25)
    /** A result's title read from a results page at most (characters): a long headline, never a whole snippet. */
    const val browseResultTitleLength = 300
    /**
     * Summarize Page on a page longer than the context: this share of the room goes to the page's opening, the rest to paragraphs spread
     * over the remainder.
     */
    const val summaryOpeningShare = 0.6
    /**
     * A summary has at most this many sections, each with at most this many points: the instructions ask for it, and the parser holds to
     * it (the answer is plain text, not a schema; 2026-12-03). Four of four fits the answer's room with citations.
     */
    const val summaryMaxSections = 4
    const val summaryMaxPoints = 4
    /**
     * What the model writes, alone, when it won't summarize: the instructions define it, and Plain then says "This page can't be
     * summarized." in its own words, so it works in every language. Measured (2026-12-03): with it, every refusal was exactly this;
     * without it, refusals were English prose, even for a Spanish page.
     */
    const val summaryDeclineMark = "[[NO SUMMARY]]"
    /**
     * Summarize Page on a page still loading whose text is too thin to summarize: Plain waits this long for the load to finish, then reads
     * once more (2026-12-03). Inside `summaryPageReadTimeout`, so the sheet never waits longer than before.
     */
    val summaryLoadWait = 3.seconds
    /**
     * The model was busy (rate limited, another request running) or ran out of time before writing a point: Plain waits this long and asks
     * once more, before saying so. A second is enough for a concurrent request to end and short enough to stay inside "Writing…".
     */
    val summaryRetryBackoff = 1.seconds
    /**
     * A model that sends nothing for this long is stuck: the run counts it as out of time (asked once more, then its line with Try Again)
     * instead of leaving "Writing…" up for good. Over twice the slowest start expected: about 5 s to read a full 8,192-token context, at
     * Apple's published 0.6 ms a token.
     */
    val summaryModelSilence = 12.seconds
    /**
     * The one retry starts only within this time from the run's start: past it, the user has waited long enough and the line shows, with
     * Try Again.
     */
    val summaryRecoveryWindow = 20.seconds
    /**
     * The summary screen redraws the streaming text at most this often: smooth to the eye at a fraction of the layout work of a redraw per
     * token.
     */
    val summaryRedrawInterval = 66.milliseconds
    /**
     * Browse for Me and Summarize Page write nothing to disk: no history, no tab, no website data. Hidden pages load in a non-persistent
     * store made for each run and dropped after it, for regular and private tabs alike, so the user's cookies and logins are never sent to
     * pages they didn't choose to open.
     */
    const val summariesLeaveNoTrace = true

    // System integration (docs/research/system-integration.md)

    /**
     * Plain puts no page in the phone's own search or suggestions: no favorite, tab, history entry or Reading List page, by title, address
     * or text (owner, 2026-12-18: "Spotlight exclusion: yes"). What someone browses stays in the browser; one look at a shared or borrowed
     * phone should not show it. Plain's actions (Search, New Tab) still show: they carry no browsing data.
     */
    const val spotlightGetsNoPages = true
    /**
     * The page on screen is offered to the user's other devices (Handoff), except in a private tab: a private page leaves no trace, on
     * this phone or another.
     */
    const val handoffInPrivateTabs = false
    /**
     * Private tabs lock when the app leaves the screen or the window leaves private, and Face ID, Touch ID, Optic ID or the passcode opens
     * them again, as Safari does. No setting: a private page is worth one glance or touch, and few would look for a switch to turn the
     * protection off (owner, 2026-12-02).
     */
    const val privateTabsLock = true
    /**
     * While a private tab plays audio or video, leaving doesn't lock, as in Safari (owner, 2026-12-02): the podcast keeps going and the
     * user comes back to it. The lock closes at the next return or leave once nothing plays. Only playback the user hears holds it, or a
     * video in picture in picture: a muted autoplay left private open on every return (owner, 2026-12-03).
     */
    const val privateLockWaitsForMedia = true
    /**
     * Private tabs come back after a relaunch, locked, as tabs only: address, title and back/forward history, in one fully protected file.
     * The sites' data never touches the disk, so pages come back signed out. The launch is still regular (owner, 2026-12-03).
     */
    const val privateTabsSurviveRelaunch = true
    /**
     * A private tab's change is written this long after the first one that is not written, so a burst of changes (a page that redirects twice,
     * closing three tabs) writes once, and no two saves are closer. Leaving the app writes at once.
     */
    val privateTabsSaveDelay = 2.seconds
    /**
     * The locked screen asks for Face ID (Touch ID, Optic ID) by itself, once per appearance, when it comes up in the active window. A
     * cancel or a failure never asks again by itself; the button is the retry (owner, 2026-12-03).
     */
    const val privateUnlockAsksByItself = true
    /**
     * The locked screen's column at most this wide: the Unlock capsule reads as one wide button on a phone and stays a button, not a bar,
     * on the Duo's inner screen and an iPad.
     */
    const val privateLockColumnWidth = 360.0
    /**
     * The locked screen's mark sits this far down the window's height (its centre), in the upper middle where the eye lands, leaving the
     * lower part to the buttons in thumb reach.
     */
    const val privateLockMarkHeight = 0.36
    /**
     * While the app is not active (the app switcher, Control Center, a call), a window showing private tabs is covered with the private
     * Coal and the mark: the system's snapshot of the app shows nothing of them, locked or not.
     */
    const val privateCoverInSwitcher = true
    /**
     * Search from Shortcuts, Siri and the widget uses the engine chosen in Settings, with no per-shortcut engine: one choice, made once.
     */
    const val intentsUseSettingsEngine = true
    /**
     * The widget sync (and the one-time Spotlight clear) starts this long after launch, at background priority, so it never competes with
     * the first frame or the first page load. Favorites rarely change; a few seconds late costs nothing.
     */
    val systemSyncLaunchDelay = 5.seconds
    /**
     * Simultaneous network icon fetches across `SystemSync` for never-visited favorites: six keeps imports responsive without saturating
     * the network or spawning unbounded task groups.
     */
    const val favoriteIconFetchConcurrency = 6
    /**
     * Fetched favorite icons persisted per SQLite write and shared-file refresh: commits progress incrementally and bounds in-memory PNG
     * retention even for 5,000 imported favorites.
     */
    const val favoriteIconSaveBatchSize = 16

    // Gestures and keys (docs/research/gestures.md)

    /**
     * A long press on Back or Forward lists this many pages of the tab's history, nearest first, as Safari's does. More scrolls off a
     * phone's menu and is never reached by hand.
     */
    const val historyMenuLimit = 15
    /**
     * A pinch in on a page already at its smallest zoom summarizes it, as Arc Search's does (owner, 2026-12-02: on every screen): the
     * fingers must close to this share of their start, where a tick says it is armed. Less is the engine's own zoom bounce, which a reader
     * makes all the time.
     */
    const val pagePinchArmScale = 0.7
    /**
     * An armed pinch opened back past this share is disarmed (a lighter tick). The gap to `pagePinchArmScale` keeps fingers resting near
     * the line from ticking again and again.
     */
    const val pagePinchDisarmScale = 0.78
    /**
     * The pinch-to-summarize tip shows in the summary sheet when Summarize Page was chosen from the menu after this many earlier times:
     * the user wants summaries, and the gesture saves the trip to the menu. Not the first time: they are still finding the feature.
     */
    const val pinchTipMenuSummaries = 2
    /**
     * The drag-to-split tip shows after this many tab drags in the strip or the sidebar on a screen where a split can show: the user moves
     * tabs there, so dropping one on another is the next thing worth knowing. Three, so a single tidy-up doesn't bring it.
     */
    const val splitTipDrags = 3
    /**
     * The trailing edge swipe on the Duo's inner screen goes forward while the page has somewhere forward, as every browser's does, and
     * opens the side pane only where forward has nothing to do. Back's edge already works this way, so each edge keeps one meaning: the
     * page's own history first.
     */
    const val forwardSwipeBeforeSidePane = true
    /**
     * A tab closed by hand can be undone the system's way too: shake, three-finger swipe or ⌘Z ("Undo Close Tab"), as in Safari. One step,
     * the last close, as the Reopen toast.
     */
    const val undoReopensClosedTab = true
    /**
     * Pull to refresh's arrow runs through the brand's colors as the pull nears the threshold, faster the closer it gets, then rests on
     * Lagoon once armed. Two turns of the cycle over the full pull: enough to read as alive, not a strobe.
     */
    const val pullTintTurns = 2.0
    /**
     * After an armed release the arrow spins until the page's load ends, at most this long: the progress bar in the pill carries a slow
     * load from there.
     */
    val pullSpinnerLongest = 1500.milliseconds
    /**
     * Opening or leaving the tab switcher, the cards later than the page's stand aside past the full-size page's right edge by this much
     * of a card's width: they and the page move on one spring, so the margin clears them off the page well before it is full size. With a
     * third, no sliver shows in the 60 fps captures.
     */
    const val switcherStandAsideClearance = 1.0 / 3

    // B4: split panes (the focus cue)

    /**
     * A split's focus cue: the pane that is not focused dims under a black veil at this alpha (owner, 2026-11-29: "just dim a little bit,
     * too much will defeat the purpose of the feature"). 0.10 leaves a white page 90% of its brightness: seen at a glance, and the page
     * stays as readable as it was.
     */
    const val paneUnfocusedDim = 0.1
    /**
     * The veil in dark mode. A dark page moves less under the same veil, so it is a step stronger, yet a site that stays white at night
     * still keeps 86%.
     */
    const val paneUnfocusedDimDark = 0.14
    /**
     * Under Increase Contrast or Reduce Transparency the veil is a clearer step (80%), and the focused pane also keeps a hairline in the
     * accent (`PaneSlot`).
     */
    const val paneUnfocusedDimHighContrast = 0.2
    /**
     * The focused pane's accent hairline under Increase Contrast or Reduce Transparency (pt): the thinnest line that reads on every
     * display, since there it backs the dim up, not replaces it.
     */
    const val paneFocusHairline = 1.0
    /**
     * A change of focus eases the veil from one pane to the other over this long. Short: it answers the tap, and the page tapped is
     * already the one being read.
     */
    val paneFocusFade = 150.milliseconds
    /**
     * The accent's share in the wash over the pane a dragged tab would land in: a tint that says "here" over any page without hiding it
     * (the wash's 2 pt accent edge carries the shape).
     */
    const val paneDropTint = 0.12
    /** The wash's edge in the accent (pt): the weight of the system's own drop and focus outlines. */
    const val paneDropEdge = 2.0
    /**
     * How far the lift of the strip's tab on screen reaches past its Lagoon ring. UIKit cuts a lifted view to its own rounding of the
     * path, which at the strip's 30 pt plate is not the layer's (measured: the ring a pixel thinner around each corner). One point clears
     * that; the room is clear, so nothing shows in it.
     */
    const val liftedTabRingRoom = 1.0

    // B4: the side pane's measures

    /**
     * From the side pane's edges to its header, its search fields, Clear… and its cards (pt): one margin, the lists' own. They were 12,
     * 12, 12 and the list's 16–20, so nothing lined up.
     */
    const val sidePaneMargin = 16.0
    /**
     * Between the side pane's header (its close button's 44 pt target) and the status items where the header shares their row on the Duo's
     * inner screen. Twice the top bar's `statusItemsGap`: the pane's × right beside the clock read as one of the system's items (design
     * review, 2026-12-09). The close symbol then sits about 30 pt from the time.
     */
    const val sidePaneStatusItemsGap = 16.0
    /**
     * From the pane's trailing edge to the close button's 44 pt target (pt): its symbol, centered in the target, then ends on
     * `sidePaneMargin`.
     */
    const val sidePaneHeaderTrailing = 1.0
    /**
     * The expand and close targets overlap by this much (pt): each stays 44 pt to the finger, their symbols sit as one group, and the
     * picker gets the room (at Narrow, 250 pt, it was packed tight beside a wide gap).
     */
    const val sidePaneHeaderButtonOverlap = 8.0
    /**
     * The picker runs this far into the next button's target (pt), whose symbol sits about 13 pt inside it: the gap between the picker and
     * the symbol reads as the gap between the symbols.
     */
    const val sidePanePickerOverlap = 4.0
    /**
     * The pane's search fields (Find's and History's are one field): the capsule's least height, its padding and the gap after the
     * magnifying glass (pt), the system search field's own.
     */
    const val sidePaneFieldHeight = 36.0
    const val sidePaneFieldPadding = 10.0
    const val sidePaneFieldSymbolGap = 6.0

    // Split tab entry (docs/research/split-tab-entry.md)

    /**
     * Two tabs side by side are one entry in the strip and the sidebar, and stay one while another tab is on screen (owner, 2026-11-29:
     * "the tabs on top should mix into one tab"). Chrome and Arc do the same; a pair that vanished when a third tab was tapped was the old
     * behavior.
     */
    const val splitIsOneTabEntry = true
    /**
     * The half of the entry on screen that does not have the focus: its tile and title at this opacity, the same language as the dim over
     * the unfocused pane. Enough to tell the halves apart at a glance, with the title still readable.
     */
    const val splitEntryUnfocusedAlpha = 0.55
    /**
     * The same in dark: a dimmed tile over a dark plate loses its letter much sooner than over a light one, and the sidebar's rail has no
     * title to name the half (design review, 2026-11-29). Still a clear step back from the focused half's full tile.
     */
    const val splitEntryUnfocusedAlphaDark = 0.78

    /**
     * Characters of a page's title in the entry's Close "<title>" items: two fit a menu's width on the Duo's inner screen without
     * wrapping.
     */
    const val splitEntryMenuTitleLimit = 24

    // Sidebar: drag to split, pinch apart to separate (owner, 2026-12-02)
    // The strip uses the same values along its row (`TabStripCombine`, 2026-12-02).

    /**
     * A tab dragged over another row combines onto it (one split) while the finger is in the middle of the row: this share of its height
     * (22 of 44 pt). The quarters above and below are the gap between rows, where the drag reorders as before. iOS Reminders draws the
     * same line.
     */
    const val sidebarCombineBand = 0.5
    /**
     * The finger rests this long in a row's middle before the row arms to combine: a sweep across the list never arms a row on its way,
     * and the wait is short enough not to feel like one. iPadOS's folder-on-hold waits longer (about half a second) because it then also
     * opens.
     */
    val sidebarCombineDwell = 200.milliseconds
    /**
     * A pinch apart on a split's row arms to separate it once the fingers are this many points further apart than they started: clearly
     * more than a two-finger touch's wobble, and in points, so fingers that land close and fingers that land wide need the same travel. It
     * disarms `hapticThresholdHysteresis` back.
     */
    const val sidebarSeparateTravel = 28.0
    /** A trackpad's pinch reports no fingers, only a scale: it arms past this one and disarms 0.1 back. */
    const val sidebarSeparateTrackpadScale = 1.35
    /**
     * A split takes one entry's space on every wide surface (owner, 2026-12-01: "One card wide, same scale"): one card in the switcher,
     * its panes side by side at a whole page's scale; one tab's width in the strip and one row's height in the sidebar, its sites' icons
     * joined. Phones and the outer screen keep two cards: a split cannot show there.
     */
    const val switcherSplitIsOneCard = true
    /**
     * The gap between the two halves of a split card, in points: a hairline seam, so the pair reads as one card with two pages rather than
     * two cards (the grid's gap is 16).
     */
    const val switcherSplitSeam = 4.0
    /**
     * Closing a half of a split ends the split: the page left takes the whole window, and no empty pane or empty tab stands where the
     * closed one was (owner, 2026-11-29: "the one left should become a single view, not give me an empty tab on the closed one").
     */
    const val closingAHalfEndsTheSplit = true
    /**
     * The tab list (the strip, the sidebar) comes with a mode's second tab and then stays while that mode has a tab, so closing tabs never
     * takes the bar away under the finger (owner, 2026-11-29). A window that never had two tabs still shows none (owner, 2026-11-27: one
     * tab with a whole bar "looks weird").
     */
    const val tabListStaysOnceShown = true
    /**
     * The longest a page resting at its top is held there after its pane or window changed width, when the engine's relayout never shows
     * as landed. A relayout lands within a few frames, and a page's own scroll at its top is never undone for longer than this. Only a
     * backstop: the hold ends on the relayout itself or the reader's move.
     */
    val pageTopHoldLimit = 1.seconds
    /**
     * Under the top bar a move that lands on the engine's top from at most this far below is the last frame of a page's smooth scroll to
     * its top, and goes on to the page's rest under the bar in an animated move rather than one 72.5 pt step. A load, a history restore or
     * an anchor jump moves farther and still lands at once.
     */
    const val pageTopEaseReach = 120.0
    /**
     * The longest gap between two scroll callbacks for the earlier one's step to count as the same move under way (`pageTopEaseReach`): a
     * smooth scroll reports every frame, about 8 to 17 ms apart, so 0.1 s leaves room for a dropped frame or two, and a page that rested
     * and then jumped to its top is never taken for one.
     */
    val pageTopEaseFrameGap = 100.milliseconds

    // Hide Distracting Items

    /**
     * The largest share of the viewport an item may cover and still be hidden: past it the tap is refused, so the page itself is never
     * what goes. 0.8 leaves a full-width banner, a sidebar or a bottom sheet hideable on a phone, and stops at what is effectively the
     * whole screen.
     */
    const val hiddenItemMaxViewportShare = 0.8
    /**
     * How long the pick bar says "This item can't be hidden" after a refused tap before it reads what to do again: long enough to read
     * four words, short enough for the next tap.
     */
    val hiddenItemRefusalNote = 1600.milliseconds
    /**
     * The most items kept per site: more than anyone hides by hand on one site; past it the oldest goes, so a site's rule stays small to
     * parse at every page start.
     */
    const val hiddenItemsPerSite = 24
    /**
     * The longest selector kept (characters). A robust one is a short id or class path; a longer one is a brittle position path that would
     * hide something else on the next visit.
     */
    const val hiddenItemSelectorLimit = 300
    /**
     * The most stored data (UTF-8 bytes of the sites' selectors) every page's start script carries: 16 KB parses in well under a
     * millisecond. Past it the site changed longest ago is forgotten.
     */
    const val hiddenItemsTotalLimit = 16 * 1024
    /**
     * How many ancestor steps a position path (`:nth-of-type`) may take from a stable id: farther and it depends on layout that changes
     * between pages of a site, so the tap is refused.
     */
    const val hiddenItemPathSteps = 4

    // Import from another browser (docs/research/import.md)

    /**
     * An imported page stands for the visits the other browser counted; its weight in frecency is that count (a site visited daily ranks
     * like one), but no more than this, so one page visited thousands of times can't bury everything Plain sees later. 30: a month of
     * daily visits.
     */
    const val importVisitWeightCap = 30
    /**
     * Rows written per import transaction: short writes, so a page's visits and the address bar never wait long behind an import (about
     * 10-30 ms each on the device).
     */
    const val importBatchSize = 500
    /**
     * An import or a read shows its progress only after this long: a quick one shows no bar at all (state rules: a local read shows no
     * spinner).
     */
    val importProgressDelay = 500.milliseconds
    /**
     * Favorites one import adds at most. Plain's favorites are one flat list (`bookmarkFolders`); a few thousand still search in under a
     * millisecond per keystroke.
     */
    const val importMaxFavorites = 5000
    /**
     * Uncompressed bytes Plain reads from one file in a zip, and from everything picked at once: far above any real export (a year of
     * Safari history is a few MB), low enough that a hostile zip can't fill memory.
     */
    const val importMaxEntryBytes = 256L * 1024 * 1024
    const val importMaxTotalBytes = 512L * 1024 * 1024
    /** Files read from one zip at most; an export has five or so per profile. */
    const val importMaxZipEntries = 64
    /**
     * Favorites one keystroke matches at most, best first: the address bar shows a handful, and with an import's thousands a one-letter
     * input would otherwise read them all. Far above what the bar shows, so variants of one page collapsing in the merge never empty it.
     */
    const val favoriteMatchLimit = 64
    /**
     * Most typed ASCII words whose favorites-search SQL shape is kept in SQLite's statement cache: almost every address-bar query is one
     * to four words, so four covers normal typing without letting rare multi-word queries grow the cache with one-off shapes.
     */
    const val favoriteSearchCachedWordLimit = 4
    /**
     * A page's visit count from another browser is held to this: past it, the number means nothing more (the weight is capped at
     * `importVisitWeightCap` anyway) and sums stay safe.
     */
    const val importMaxVisitCount = 1_000_000L
    /** Records parsed from one file at most (history entries, bookmarks): beyond any real export. */
    const val importMaxRecords = 1_000_000
    /** Titles longer than this are cut; addresses longer than this are skipped (no real page has one). */
    const val importMaxTitleLength = 1000
    const val importMaxURLLength = 8192

    // iCloud sync (docs/decisions.md, "iCloud sync")

    /**
     * Sync starts this long after the database opens, at background priority: never on launch's critical path, after the system sync (5 s)
     * so the two never start in the same moment.
     */
    val cloudSyncLaunchDelay = 8.seconds
    /**
     * History visits newer than this sync; older ones stay on the device that made them. A month covers "the page I saw on my phone last
     * week" (the reason people sync history) and keeps a first sync of a year of history to about a twelfth of it.
     */
    val historySyncWindow = 30.days
    /**
     * The newest visits of one page that its record carries: frecency weighs recent visits most, and a page visited hundreds of times a
     * month stays one small record.
     */
    const val historySyncVisitsPerPage = 50
    /**
     * This device's open tabs are sent at most this often while they change: tabs change with every page load, other devices only need
     * them when someone looks. Going to the background sends at once.
     */
    val deviceTabsPublishInterval = 1.minutes
    /** The most recent regular tabs a device shares; more would never be read from a menu. */
    const val deviceTabsLimit = 100
    /**
     * A device that has not sent its tabs for this long is hidden (an old phone, a device signed out), as in Chrome. No phone deletes
     * another phone's record; one that nothing refreshes stays there unseen (a few KB), and its local cache row is pruned once it is past
     * this lifetime.
     */
    val otherDeviceLifetime = 14.days
    /**
     * A device in use sends its record at least this often, even with no tab changed, so `otherDeviceLifetime` only ever hides a device
     * that is gone (an install deleted from its phone never sends again). Daily: one small save per day of use.
     */
    val otherDeviceRefreshInterval = 1.days
    /**
     * Caps how far past the last confirmed server time this phone's clock may count when hiding other devices, so a fast clock hides
     * nothing early. Two days covers a day of use between refreshes plus clock drift.
     */
    val otherDeviceClockMargin = 2.days
    /**
     * A record from a build before each install kept its record across reinstalls is hidden after this: those builds never refresh it, so
     * most such entries are deleted installs, and a device still on such a build shows again when it next sends its tabs. Two days: an old
     * entry is gone soon after the update, and a device used every day or two never blinks out. It is recognised by an uppercase record
     * name (new installs use lowercase), since a new field would need a change of the CloudKit schema.
     */
    val legacyOtherDeviceLifetime = 2.days
    /** Records per batch sent to iCloud: CloudKit takes at most 400 per request. */
    const val syncBatchSize = 300
    /**
     * After a lost round nothing on the page answers for this long: the last tap was still meant for the plane, and must press neither
     * Reload nor Play Again.
     */
    val lostPageRestDelay = 400.milliseconds
    /** A change of light, not something to wait for. The sentence and its buttons never fade with it. */
    val lostPageWorldFade = 120.milliseconds
    /** The hill's part of the ground's speed: far away, so it only just moves. */
    const val lostPageHillSpeed = 0.1

    // Messages

    /**
     * Measured gallery header and status heights kept in memory: about 2 widths x 2 categories x 60 months, enough for one screen's life,
     * small in memory.
     */
    const val messagesGalleryHeightCacheLimit = 256
    /**
     * Idle main-run-loop slices that warm up `MediaViewerController`'s first-use UIKit caches (glyphs, button configuration, fonts, paper
     * backdrop, viewer collection view and page cell) once per Info visit so the first viewer open stays under a frame.
     */
    const val messagesViewerWarmUpSlices = 5
    /**
     * Main-thread CPU budget per idle viewer warm-up slice: a quarter of a 120 Hz frame (8.3 ms), so running at most one slice per idle
     * turn never contends with scrolling or taps.
     */
    val messagesViewerWarmUpSliceBudget = 2.milliseconds

    // Two types that iOS declares in FixedChoices+MessagesEngine.swift and FixedChoices+PlainTeam.swift. Kotlin nests a type only here.

    /**
     * Which Messages server a build talks to. Decided by the build, never by a runtime switch (owner, 2026-12-05): the dev app and
     * every debug build use the dev server, the store's app uses production. The two keep separate keys and stores on a device, so
     * a dev account never touches production.
     */
    enum class MessagesServer(val key: String) {
        Dev("dev"),
        Prod("prod");

        val apiBaseURL: String
            get() = when (this) {
                Dev -> "https://api.dev.plainbrowser.com"
                Prod -> "https://api.plainbrowser.com"
            }

        /** The web host of links and codes (`/@handle`, `/join/<code>`). */
        val webHost: String
            get() = when (this) {
                Dev -> "dev.plainbrowser.com"
                Prod -> "plainbrowser.com"
            }

        /** The folder of the store, and the suffix of its keys: one per server, because a debug build of the store's id shares its data. */
        val storeName: String
            get() = when (this) {
                Dev -> "Messages.dev"
                Prod -> "Messages"
            }

        companion object {
            /**
             * The server of this build by its name (`BuildConfig.SERVER_HOST`), the one place where the build says which it is. The iPhone reads it
             * from the app's id, and an id has endings that such a reading does not know. A name of no server of ours ends the start.
             */
            fun of(host: String): MessagesServer = requireNotNull(entries.find { it.apiBaseURL == "https://$host" }) { "no server of Plain's has this name" }
        }
    }

    /**
     * The Plain Team account a server runs, and its account key: the trust anchor of §6.2. A card, a place or a byline on a message
     * counts only when the envelope's verified sender is this account and its pinned account key is this one; if the key ever
     * differs, its messages show as plain text and nothing is sent to it (fail closed).
     *
     * @property accountID a lowercase UUID
     * @property accountKey the account's Ed25519 public key, base64url without padding (protocol §4)
     */
    data class PlainTeamAnchor(val accountID: String, val accountKey: String)
}
