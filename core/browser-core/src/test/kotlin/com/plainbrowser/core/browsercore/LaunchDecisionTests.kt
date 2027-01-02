package com.plainbrowser.core.browsercore

import com.plainbrowser.core.browsercore.LaunchDecision.FirstFrame
import com.plainbrowser.core.browsercore.LaunchDecision.Keyboard
import com.plainbrowser.core.browsercore.LaunchDecision.Launch
import com.plainbrowser.core.browsercore.LaunchDecision.Pictures
import com.plainbrowser.core.browsercore.LaunchDecision.Splash
import com.plainbrowser.core.browsercore.LaunchDecision.SystemSplash
import com.plainbrowser.core.browsercore.LaunchKeyboardHolds.Hold
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import org.junit.jupiter.api.Test

/** The launch table with its five answers (docs/plan/03, 2.9.5), every row, and what keeps the keyboard down. */
class LaunchDecisionTests {
    private val start = Launch(isFromLauncher = true, frame = 8.milliseconds)
    private val search = start.copy(opensToSearch = true)

    private fun of(launch: Launch) = LaunchDecision.of(launch)

    /** A link, a tile, a second window: nothing plays and nothing is waited for, whatever else is true. */
    @Test fun aStartFromElsewhereGoesStraightOn() {
        for (firstRun in listOf(false, true)) for (pictures in Pictures.entries) for (tab in listOf(false, true)) for (intro in listOf(false, true)) {
            val launch = Launch(
                isFromLauncher = false, isFirstRun = firstRun, splashPictures = pictures, hasLastTabPicture = tab, updateIntroMayShow = intro,
                frame = 8.milliseconds
            )
            expect(of(launch) == LaunchDecision(Splash.None, SystemSplash.AtFirstFrame, Duration.ZERO, null, FirstFrame.Page), "$launch")
            val field = LaunchDecision(Splash.None, SystemSplash.AtFirstFrame, Duration.ZERO, Keyboard.AtFirstFrame, FirstFrame.Field)
            expect(of(launch.copy(opensToSearch = true)) == field, "$launch")
        }
    }

    @Test fun aFirstRunPlaysIntoTheIntro() {
        for (launch in listOf(start, search)) {
            val ready = of(launch.copy(isFirstRun = true, splashPictures = Pictures.Ready))
            expect(ready == LaunchDecision(Splash.Intro, SystemSplash.AtFirstFrame, Duration.ZERO, Keyboard.AfterIntro, FirstFrame.Splash))
        }
    }

    @Test fun aFirstRunWaitsForItsPicturesUntilTheDeadline() {
        val launch = start.copy(isFirstRun = true, age = 180.milliseconds)
        val waits = of(launch)
        expect(waits.systemSplash == SystemSplash.ForPictures(112.milliseconds), "300 less 180 less a frame: ${waits.systemSplash}")
        expect(waits.splash == Splash.Intro && waits.firstFrame == FirstFrame.Splash && waits.keyboard == Keyboard.AfterIntro)
        val atRest = LaunchDecision(Splash.IntroAtRest, SystemSplash.AtFirstFrame, Duration.ZERO, Keyboard.AfterIntro, FirstFrame.Intro)
        expect(of(launch.copy(splashPictures = Pictures.TooLate)) == atRest, "they did not come")
        expect(of(launch.copy(age = 292.milliseconds)) == atRest, "nothing is left to wait")
        expect(of(launch.copy(age = 291.milliseconds)).systemSplash == SystemSplash.ForPictures(1.milliseconds))
        expect(of(launch.copy(removesAnimations = true)) == atRest, "with animations removed it never waits")
    }

    @Test fun theDeadlineIsTheShorterOfTwo() {
        fun wait(age: Int) = LaunchDecision.firstRunWait(age = age.milliseconds, frame = 10.milliseconds)
        expect(wait(0) == 290.milliseconds)
        expect(wait(-100) == 350.milliseconds, "never longer than the iPhone's own")
        expect(wait(289) == 1.milliseconds && wait(290) == Duration.ZERO && wait(900) == Duration.ZERO)
    }

    /** Splash pictures in the cache: the last tab's picture is never waited for, there or not. */
    @Test fun aReturningStartDives() {
        for (tab in listOf(false, true)) for (intro in listOf(false, true)) {
            val launch = start.copy(splashPictures = Pictures.Ready, hasLastTabPicture = tab, updateIntroMayShow = intro)
            expect(of(launch) == LaunchDecision(Splash.Dive, SystemSplash.AtFirstFrame, Duration.ZERO, null, FirstFrame.Splash), "$launch")
            val field = of(launch.copy(opensToSearch = true))
            expect(field.splash == Splash.Dive && field.keyboard == Keyboard.WhenHoldsGo && field.firstFrame == FirstFrame.Splash)
            expect(field.holds == if (intro) setOf(Hold.Splash, Hold.UpdateIntro) else setOf(Hold.Splash), "$launch")
        }
        for (launch in listOf(start, search)) {
            val still = of(launch.copy(splashPictures = Pictures.Ready, removesAnimations = true))
            expect(still.splash == Splash.Still && still.firstFrame == FirstFrame.Splash && still.systemSplash == SystemSplash.AtFirstFrame)
        }
    }

    /** Not in the cache: none this time, and the start is never held for them. */
    @Test fun aStartWithoutSplashPicturesShowsTheLastTab() {
        for (pictures in listOf(Pictures.Missing, Pictures.TooLate)) for (removes in listOf(false, true)) {
            val launch = start.copy(splashPictures = pictures, removesAnimations = removes)
            fun answer(wait: Duration, keyboard: Keyboard?, first: FirstFrame, holds: Set<Hold> = emptySet()) =
                LaunchDecision(Splash.None, SystemSplash.AtFirstFrame, wait, keyboard, first, holds)
            expect(of(launch.copy(hasLastTabPicture = true)) == answer(40.milliseconds, null, FirstFrame.LastTabPicture), "$launch")
            expect(of(launch) == answer(Duration.ZERO, null, FirstFrame.LastTabPaper), "no picture to wait for")
            for (tab in listOf(false, true)) {
                val field = launch.copy(opensToSearch = true, hasLastTabPicture = tab)
                expect(of(field) == answer(Duration.ZERO, Keyboard.AtFirstFrame, FirstFrame.Field), "$field")
                expect(
                    of(field.copy(updateIntroMayShow = true)) ==
                        answer(Duration.ZERO, Keyboard.WhenHoldsGo, FirstFrame.Field, setOf(Hold.UpdateIntro)), "$field"
                )
            }
        }
    }

    /** The system's splash is held for one thing only. */
    @Test fun onlyAFirstRunHoldsTheSystemsSplash() {
        for (firstRun in listOf(false, true)) for (pictures in Pictures.entries) for (toSearch in listOf(false, true)) {
            val launch = start.copy(isFirstRun = firstRun, splashPictures = pictures, opensToSearch = toSearch)
            expect((of(launch).systemSplash != SystemSplash.AtFirstFrame) == (firstRun && pictures == Pictures.Missing), "$launch")
        }
    }

    // MARK: The keyboard

    private fun holds(vararg held: Hold) = LaunchKeyboardHolds().apply { held.forEach { take(it) } }

    @Test fun theKeyboardComesOnceWithTheLastHold() {
        for ((first, last) in listOf(Hold.Splash to Hold.UpdateIntro, Hold.UpdateIntro to Hold.Splash)) {
            val holds = holds(Hold.Splash, Hold.UpdateIntro)
            expect(!holds.release(first, fieldHasFocus = true) && holds.isHeld, "$first")
            expect(!holds.release(first, fieldHasFocus = true), "one that is not held does nothing")
            expect(holds.release(last, fieldHasFocus = true) && !holds.isHeld, "$last")
            for (hold in Hold.entries) expect(!holds.release(hold, fieldHasFocus = true), "asked for once")
        }
    }

    @Test fun aFieldThatLostTheFocusAsksForNothing() {
        val holds = holds(Hold.Splash)
        expect(!holds.release(Hold.Splash, fieldHasFocus = false) && !holds.isHeld)
        expect(!holds.release(Hold.Splash, fieldHasFocus = true))
    }

    /** An intro that comes late takes the keyboard down, and its close brings it back. */
    @Test fun aLateIntroTakesItsHoldAgain() {
        val holds = holds(Hold.Splash, Hold.UpdateIntro)
        holds.release(Hold.UpdateIntro, fieldHasFocus = true)
        expect(holds.release(Hold.Splash, fieldHasFocus = true))
        expect(holds.take(Hold.UpdateIntro), "the keyboard goes down")
        expect(!holds.take(Hold.UpdateIntro) && !holds.take(Hold.Splash), "it is down already")
        expect(!holds.release(Hold.Splash, fieldHasFocus = true))
        expect(holds.release(Hold.UpdateIntro, fieldHasFocus = true))
    }

    /** Android grants none to a window that is not in front: the wish waits for the window, not the other way round. */
    @Test fun aKeyboardIsOwedUntilTheWindowHasTheFocus() {
        val owed = OwedKeyboard()
        expect(!owed.give(isWanted = true, isHeld = false, hasWindowFocus = true), "nobody asked")
        owed.ask()
        expect(!owed.give(isWanted = true, isHeld = true, hasWindowFocus = true), "held")
        expect(!owed.give(isWanted = true, isHeld = false, hasWindowFocus = false), "behind another window")
        expect(owed.give(isWanted = true, isHeld = false, hasWindowFocus = true))
        expect(!owed.give(isWanted = true, isHeld = false, hasWindowFocus = true), "once")
        owed.ask()
        expect(!owed.give(isWanted = false, isHeld = true, hasWindowFocus = false), "the field was closed meanwhile")
        expect(!owed.give(isWanted = true, isHeld = false, hasWindowFocus = true), "an old wish")
    }

    @Test fun theFirstKeyEndsTheSplashAndOnlyALetterGoesOn() {
        var isOn = true
        val key = SplashKey()
        fun takes(code: Int, isDown: Boolean, isText: Boolean = false) = key.takes(code, isDown, isText) { isOn.also { isOn = false } }
        expect(!takes(1, isDown = false) && isOn, "a release from before")
        expect(!takes(1, isDown = true, isText = true) && !isOn, "a letter")
        expect(!takes(1, isDown = false, isText = true))
        isOn = true
        expect(takes(2, isDown = true) && !isOn, "Escape")
        expect(takes(2, isDown = true), "held down")
        expect(!takes(1, isDown = true, isText = true), "another key meanwhile")
        expect(takes(2, isDown = false), "its release")
        expect(!takes(2, isDown = true) && !takes(2, isDown = false), "the next one is the app's")
    }
}
