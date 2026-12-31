package com.plainbrowser.core.browsercore

import kotlin.math.abs
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import org.junit.jupiter.api.Test

/** The lesson of the push: how often, when, and the way the address goes (iPhone: docs/state-rules.md, "Frameless"). */
class FramelessTipTests {
    @Test fun threeTimesInAllAndNeverOnceItWasPushed() {
        var record = FramelessTipRecord()
        repeat(2) {
            record = record.didShow()
            expect(!record.isRetired)
        }
        // Written down and read again.
        record = FramelessTipRecord(shows = record.shows, isRetired = record.isRetired)
        record = record.didShow()
        expect(record.shows == 3 && record.isRetired, "kept from launch to launch")
        expect(FramelessTipRecord(shows = 3, isRetired = false).isRetired)

        var pushed = FramelessTipRecord().pushed()
        expect(FramelessTipRecord(shows = pushed.shows, isRetired = pushed.isRetired).isRetired)
        // One that is still up in another window counts no more.
        pushed = pushed.didShow()
        expect(pushed.shows == 0)
    }

    @Test fun onceInALaunchUnlessNobodyCouldReadIt() {
        var launch = FramelessTipLaunch()
        launch.begin()
        expect(!launch.mayShow, "one window at a time")
        expect(launch.ended(after = 2.seconds) && !launch.mayShow)

        launch = FramelessTipLaunch()
        repeat(3) {
            expect(launch.mayShow)
            launch.begin()
            expect(!launch.ended(after = 1900.milliseconds), "too short to count")
        }
        expect(!launch.mayShow)

        launch = FramelessTipLaunch()
        launch.begin()
        launch.closed()
        expect(!launch.ended(after = 500.milliseconds) && !launch.mayShow, "its × is an answer, however quick")
    }

    @Test fun itComesToAStillScreenOnly() {
        val still = FramelessTipMoment()
        expect(still.isStill)
        for (moment in listOf(
            still.copy(mayHide = false), still.copy(isCovered = true), still.copy(hasWholeBar = false), still.copy(hasOtherLesson = true),
            still.copy(isLearned = true), still.copy(screensToScroll = 0.5)
        )) expect(!moment.isStill && !moment.isRight, "$moment")
        val moving = still.copy(isMoving = true)
        expect(!moving.isStill && moving.isRight, "a scroll keeps it from coming, and does not end it by itself")
    }

    @Test fun theRestStartsOverWithEveryChange() {
        val wait = FramelessTipWait<Int>()
        val start = 3.hours
        val looks = listOf(
            Triple(1, 0, false), Triple(1, 900, false),
            // Something moved, then another page.
            Triple(null, 1000, false), Triple(1, 1100, false), Triple(2, 2000, false), Triple(2, 2900, false), Triple(2, 3000, true)
        )
        for ((page, milliseconds, comes) in looks) {
            expect(wait.look(page, now = start + milliseconds.milliseconds) == comes, "at $milliseconds ms")
        }
    }

    /** A tap between two looks leaves both of them still: it says so itself. */
    @Test fun aTapBetweenTwoLooksStartsTheRestOver() {
        val wait = FramelessTipWait<Int>()
        val start = 3.hours
        wait.look(1, now = start)
        expect(wait.isRunning)
        wait.interrupt()
        expect(!wait.isRunning)
        expect(!wait.look(1, now = start + 2500.milliseconds))
        expect(wait.look(1, now = start + 3500.milliseconds))
    }

    /** From rest to rest, twice as far as it goes, and never a jump on the way. */
    @Test fun theDipBeginsAndEndsAtRest() {
        expect(FramelessDip.duration == 1900.milliseconds)
        val steps = 228
        val way = (0..steps).map { FramelessDip.share(at = 1.9 * it / steps) }
        expect(way.first() == 0.0 && way.last() == 0.0)
        expect(way.all { it in 0.0..1.0 })
        val moves = way.zipWithNext { a, b -> b - a }
        expect(moves.all { abs(it) < 0.05 }, "under a point in a frame")
        expect(abs(moves.first()) < 0.002 && abs(moves.last()) < 0.004)
        expect(way.windowed(3).count { (before, now, after) -> now > 0.98 && now >= before && now > after } == 2, "two dips")
    }
}
