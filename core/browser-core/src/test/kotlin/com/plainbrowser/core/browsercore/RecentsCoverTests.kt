package com.plainbrowser.core.browsercore

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import org.junit.jupiter.api.Test

/** The signs in the order and with the times that an emulator with Android 17 and a Pixel gave them (docs/decisions.md, "The cover of a private window"). */
class RecentsCoverTests {
    private var now = Duration.ZERO
    private val waiting = mutableListOf<Pair<Duration, () -> Unit>>()
    private val told = mutableListOf<Boolean>()
    private val cover = RecentsCover({ time, act -> waiting += now + time to act }, told::add).apply {
        resumed()
        topmost(true)
        focus(true)
    }

    /** Time goes on, and what is due by then runs. */
    private fun pass(milliseconds: Int) {
        val end = now + milliseconds.milliseconds
        while (true) {
            val next = waiting.filter { it.first <= end }.minByOrNull { it.first } ?: break
            waiting -= next
            now = next.first
            next.second()
        }
        now = end
    }

    private fun RecentsCover.leavesFor(another: String = "recentapps") {
        dialogsClose(another)
        expect(isUp, "at the word, half a second before the pause")
        pass(38)
        focus(false)
        pass(500)
        topmost(false)
        paused()
        pass(20)
        stopped()
    }

    // --- Recents ---

    /** Pixel: the focus went 22 to 24 ms after the word. */
    @Test fun aSwipeToRecentsAndBack() {
        cover.dialogsClose("recentapps")
        expect(cover.isUp, "at the word, before the focus has gone")
        pass(24)
        cover.focus(false)
        pass(60_000)
        expect(cover.isUp, "as long as Recents is open")
        cover.focus(true)
        expect(told == listOf(true, false), "$told")
    }

    /** The button gives the word three times, and the focus goes 100 ms after the first. */
    @Test fun theButtonOfRecents() {
        repeat(3) {
            cover.dialogsClose("recentapps")
            pass(14)
        }
        pass(58)
        cover.focus(false)
        pass(5_000)
        expect(told == listOf(true), "$told")
    }

    @Test fun aShortSwipeUpAndBack() {
        cover.dialogsClose("recentapps")
        pass(20)
        cover.focus(false)
        pass(335)
        cover.focus(true)
        pass(5_000)
        expect(told == listOf(true, false), "$told")
    }

    @Test fun homeAndBack() {
        cover.leavesFor("homekey")
        pass(60_000)
        expect(told == listOf(true), "it stays up all the way: $told")
        cover.resumed()
        cover.topmost(true)
        cover.focus(true)
        expect(told == listOf(true, false), "$told")
    }

    /** From another app to Recents: this window is stopped by then. */
    @Test fun recentsFromAnotherApp() {
        cover.leavesFor()
        cover.dialogsClose("recentapps")
        pass(5_000)
        expect(told == listOf(true), "$told")
    }

    // --- The word comes to nothing, or nothing comes ---

    @Test fun aWordThatNothingFollows() {
        cover.dialogsClose("recentapps")
        pass(499)
        expect(cover.isUp)
        pass(1)
        expect(!cover.isUp, "the person stays")
        pass(1_000)
        cover.dialogsClose("recentapps")
        expect(cover.isUp, "the next word counts anew")
        pass(300)
        cover.dialogsClose("recentapps")
        pass(499)
        expect(cover.isUp, "and has all its time")
        pass(1)
        expect(!cover.isUp)
    }

    @Test fun aSlowPhoneLosesTheFocusLate() {
        cover.dialogsClose("recentapps")
        pass(1_999)
        expect(!cover.isUp)
        cover.focus(false)
        expect(cover.isUp)
        pass(5_000)
        expect(cover.isUp)
        cover.focus(true)
        expect(!cover.isUp)
    }

    @Test fun afterTwoSecondsTheFocusSaysNothing() {
        cover.dialogsClose("recentapps")
        pass(2_000)
        cover.focus(false)
        expect(told == listOf(true, false), "$told")
    }

    /** A maker whose Recents gives no word. */
    @Test fun withoutAWordThePauseCovers() {
        cover.focus(false)
        pass(5_000)
        expect(!cover.isUp)
        cover.topmost(false)
        cover.paused()
        expect(cover.isUp)
    }

    /** The assistant, the power menu, a dream. */
    @Test fun otherReasonsDoNotCover() {
        for (reason in listOf(null, "", "assist", "globalactions", "dream", "lock", "voiceinteraction")) cover.dialogsClose(reason)
        cover.focus(false)
        pass(5_000)
        expect(told.isEmpty(), "$told")
    }

    // --- What takes the focus and leaves the page in sight ---

    @Test fun theShadePulledDownAndLetGo() {
        cover.focus(false)
        pass(270)
        cover.focus(true)
        cover.focus(false)
        pass(60_000)
        expect(told.isEmpty(), "$told")
    }

    /** The question for a PIN is a window of the system's; it pauses nothing. */
    @Test fun theQuestionForAPin() {
        cover.ourSheetOpens()
        pass(100)
        cover.focus(false)
        pass(3_000)
        cover.focus(true)
        expect(told.isEmpty(), "$told")
    }

    /** The dialog has the keys: they are still ours until Recents takes them, and the way back gives them to the dialog. */
    @Test fun recentsOverADialogOfOurs() {
        cover.focus(true)
        expect(told.isEmpty())
        cover.dialogsClose("recentapps")
        pass(131)
        cover.focus(false)
        pass(3_000)
        expect(told == listOf(true), "$told")
        cover.focus(true)
        expect(told == listOf(true, false), "$told")
    }

    /** The word comes after the keys have gone. */
    @Test fun aWordThatComesLate() {
        cover.focus(false)
        cover.dialogsClose("recentapps")
        pass(5_000)
        expect(cover.isUp)
        cover.focus(true)
        expect(!cover.isUp)
    }

    // --- A sheet that Plain opened ---

    @Test fun aSheetOfOursLeavesThePageInSight() {
        cover.ourSheetOpens()
        cover.topmost(false)
        cover.paused()
        pass(205)
        cover.focus(false)
        pass(5_000)
        expect(told.isEmpty(), "$told")
        cover.resumed()
        expect(told.isEmpty(), "$told")
        cover.topmost(false)
        cover.paused()
        expect(cover.isUp, "the next one is not ours")
    }

    /** Android may answer without showing anything, and then pauses nothing. */
    @Test fun aSheetOfOursThatWasNeverSeen() {
        cover.ourSheetOpens()
        cover.ourSheetIsOver()
        cover.topmost(false)
        cover.paused()
        expect(cover.isUp, "what comes next is not ours")
    }

    /** The answer comes before the way back, and the page stays in sight until then. */
    @Test fun theAnswerOfASheetOfOursCoversNothing() {
        cover.ourSheetOpens()
        cover.topmost(false)
        cover.paused()
        cover.ourSheetIsOver()
        pass(300)
        cover.topmost(false)
        expect(told.isEmpty(), "$told")
        cover.resumed()
        expect(told.isEmpty(), "$told")
    }

    @Test fun recentsOverASheetOfOurs() {
        cover.ourSheetOpens()
        cover.topmost(false)
        cover.paused()
        cover.focus(false)
        cover.dialogsClose("recentapps")
        pass(5_000)
        expect(cover.isUp)
        cover.resumed()
        expect(!cover.isUp)
    }

    /** The swipe came first, and the sheet is only now on the screen. */
    @Test fun recentsWhileASheetOfOursOpens() {
        cover.ourSheetOpens()
        cover.dialogsClose("recentapps")
        pass(40)
        cover.focus(false)
        cover.topmost(false)
        cover.paused()
        pass(5_000)
        expect(told == listOf(true), "$told")
    }

    @Test fun theAppThatWasChosenInASheetOfOurs() {
        cover.ourSheetOpens()
        cover.topmost(false)
        cover.paused()
        cover.stopped()
        expect(cover.isUp)
    }

    // --- Split screen ---

    @Test fun aTapIntoTheOtherHalf() {
        cover.topmost(false)
        pass(147)
        cover.focus(false)
        pass(60_000)
        expect(told.isEmpty(), "$told")
    }

    @Test fun recentsWithThisHalfInUse() {
        cover.dialogsClose("recentapps")
        pass(40)
        cover.focus(false)
        pass(3_000)
        expect(told == listOf(true), "$told")
    }

    /** Recents closes with a tap into the other half: nothing gives the focus back here. */
    @Test fun theOtherHalfIsInUseAfterRecents() {
        recentsWithThisHalfInUse()
        cover.topmost(false)
        pass(499)
        expect(cover.isUp)
        pass(1)
        expect(!cover.isUp, "a page that is being read does not stay dark")
    }

    /** The known limit. */
    @Test fun recentsWithTheOtherHalfInUse() {
        cover.topmost(false)
        cover.focus(false)
        pass(800)
        cover.dialogsClose("recentapps")
        pass(5_000)
        expect(told.isEmpty(), "$told")
    }
}
