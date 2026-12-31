package com.plainbrowser.core.browsercore

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The iPhone's HapticTests: the gate, a figure's limits and the threshold. How the motor plays them is tested in `:ui:design-system`. */
class HapticTests {
    private var clock = 100.seconds
    private val played = mutableListOf<HapticKind>()
    private var gate = HapticGate { clock }.also { it.recorder = { kind -> played += kind } }

    private fun play(kind: HapticKind, after: Duration = Duration.ZERO): Boolean {
        clock += after
        return gate.admits(kind)
    }

    @Test fun testRecorderSeesEachPlayInOrder() {
        play(HapticKind.Threshold)
        play(HapticKind.Selection, 200.milliseconds)
        assertEquals(listOf(HapticKind.Threshold, HapticKind.Selection), played)
    }

    /** The intro's haptic music listens beside the recorder; what an old owner takes away is never a newer owner's. */
    @Test fun testObserverSeesAdmittedPlaysAndIsRemovedByItsOwnToken() {
        val first = mutableListOf<HapticKind>()
        val second = mutableListOf<HapticKind>()
        val endFirst = gate.observe { first += it }
        play(HapticKind.Tap)
        play(HapticKind.Selection, 10.milliseconds)
        gate.withoutFeedback { play(HapticKind.Success, 1.seconds) }
        assertEquals(listOf(HapticKind.Tap), first, "only plays that passed the throttle and suppression")
        val endSecond = gate.observe { second += it }
        endFirst()
        play(HapticKind.Close, 1.seconds)
        assertEquals(listOf(HapticKind.Tap), first)
        assertEquals(listOf(HapticKind.Close), second)
        endSecond()
        play(HapticKind.Drop, 1.seconds)
        assertEquals(listOf(HapticKind.Close), second)
        assertEquals(listOf(HapticKind.Tap, HapticKind.Close, HapticKind.Drop), played, "the recorder is untouched")
    }

    @Test fun testTwoPlaysInsideTheGapAreOneEventAndTheFirstWins() {
        expect(play(HapticKind.Success))
        expect(!play(HapticKind.Selection, 30.milliseconds))
        expect(play(HapticKind.Close, 30.milliseconds), "60 ms after the first play is a new event")
        assertEquals(listOf(HapticKind.Success, HapticKind.Close), played)
    }

    @Test fun testADroppedPlayDoesNotExtendTheGap() {
        play(HapticKind.Threshold)
        play(HapticKind.Selection, 50.milliseconds)
        play(HapticKind.Close, 11.milliseconds)
        assertEquals(listOf(HapticKind.Threshold, HapticKind.Close), played)
    }

    @Test fun testNothingThereIsRateLimitedToOncePerSecond() {
        play(HapticKind.NothingThere)
        play(HapticKind.NothingThere, 500.milliseconds)
        assertEquals(listOf(HapticKind.NothingThere), played)
        play(HapticKind.NothingThere, 500.milliseconds)
        assertEquals(listOf(HapticKind.NothingThere, HapticKind.NothingThere), played)
    }

    @Test fun testOtherKindsStillPlayInsideTheNothingThereGap() {
        play(HapticKind.NothingThere)
        play(HapticKind.Tap, 100.milliseconds)
        assertEquals(listOf(HapticKind.NothingThere, HapticKind.Tap), played)
    }

    @Test fun testWithoutFeedbackSuppressesAndNests() {
        gate.withoutFeedback {
            play(HapticKind.Close)
            gate.withoutFeedback { play(HapticKind.Success, 100.milliseconds) }
            expect(gate.isSuppressed)
            play(HapticKind.Tap, 100.milliseconds)
        }
        assertEquals(emptyList<HapticKind>(), played)
        play(HapticKind.Drop, 100.milliseconds)
        assertEquals(listOf(HapticKind.Drop), played)
    }

    @Test fun testWithoutFeedbackEndsWithAnError() {
        runCatching { gate.withoutFeedback { error("a key command failed") } }
        expect(!gate.isSuppressed)
    }

    @Test fun testSuppressedPlaysDoNotStartTheGap() {
        gate.withoutFeedback { play(HapticKind.Close) }
        play(HapticKind.Tap, 10.milliseconds)
        assertEquals(listOf(HapticKind.Tap), played)
    }

    @Test fun testEveryKindHasAName() = assertEquals(
        listOf("selection", "tap", "threshold", "drop", "close", "success", "failed", "nothingThere", "figure"), HapticKind.entries.map { it.word },
    )

    private fun figure(vararg at: Int, strength: Double = 0.5) = HapticFigure(HapticFigure.Name.PrivateIn, at.map { HapticFigure.Tap(it.milliseconds, HapticFigure.Style.Soft, strength) })

    @Test fun testAFigureIsAFewTapsApartInOrder() {
        expect(figure(0, 60, 400).keepsLimits)
        expect(!figure(0, 50).keepsLimits, "two that close are one")
        expect(!figure(400, 0).keepsLimits)
        expect(!figure(0, 100, 200, 300).keepsLimits, "a buzz")
        expect(!figure(0, strength = 1.1).keepsLimits)
        expect(!figure(-1).keepsLimits)
    }

    @Test fun testAFiguresTapSharesTheGapWithTheOtherKinds() {
        play(HapticKind.Close)
        play(HapticKind.Figure, 30.milliseconds)
        play(HapticKind.Figure, 50.milliseconds)
        play(HapticKind.Selection, 30.milliseconds)
        gate.withoutFeedback { play(HapticKind.Figure, 1.seconds) }
        assertEquals(listOf(HapticKind.Close, HapticKind.Figure), played)
    }

    // --- Cues ---

    /** The pinned iPhone's own cues: what an engine that is late still plays. */
    @Test fun testAWholeCueIsNeverCutShort() {
        val taps = listOf(HapticCue.Tap(Duration.ZERO, 0.3, 1.0), HapticCue.Tap(20.milliseconds, 0.4, 1.0))
        val whole = HapticCue(HapticCue.Name.SplashPress, taps, isWhole = true)
        val loose = HapticCue(HapticCue.Name.SplashDive, taps)
        assertEquals(2, whole.left(-100L.milliseconds).size)
        assertEquals(0, whole.left(10.milliseconds).size)
        assertEquals(listOf(taps[1]), loose.left(10.milliseconds))
        val after = HapticCue(HapticCue.Name.SplashPress, taps.map { it.copy(time = it.time + 100.milliseconds) }, isWhole = true)
        assertEquals(listOf(2, 0), listOf(0, 10).map { after.left(it.milliseconds).size }, "late is late, though no tap is over yet")
    }

    // --- The threshold ---

    @Test fun testLatchArmsOnceAndDisarmsPastTheHysteresis() {
        val latch = ThresholdLatch(threshold = 80.0, hysteresis = 10.0)
        val haptics = listOf(10.0, 60.0, 79.0, 80.0, 95.0, 75.0, 71.0, 70.0, 69.5, 60.0, 80.0, 81.0).map { latch.update(it) }
        val threshold = HapticKind.Threshold
        expect(haptics == listOf(null, null, null, threshold, null, null, null, null, HapticKind.Selection, null, threshold, null), "$haptics")
        expect(latch.isArmed)
    }

    @Test fun testLatchRestingOnTheLineNeverChatters() {
        val latch = ThresholdLatch(threshold = 0.5, hysteresis = 0.03)
        val haptics = mutableListOf<HapticKind>()
        for (step in 0..20) latch.update(0.4 + step * 0.01)?.let { haptics += it }
        repeat(20) {
            for (value in listOf(0.49, 0.51, 0.48, 0.5)) latch.update(value)?.let { haptics += it }
        }
        expect(haptics == listOf(HapticKind.Threshold), "$haptics")
    }

    @Test fun testLatchResetStartsUnarmed() {
        val latch = ThresholdLatch(threshold = 10.0, hysteresis = 2.0)
        expect(latch.update(20.0) == HapticKind.Threshold)
        latch.reset()
        expect(!latch.isArmed)
        expect(latch.update(20.0) == HapticKind.Threshold)
    }

    @Test fun testLatchFollowsAMovingThreshold() {
        val latch = ThresholdLatch(threshold = 100.0, hysteresis = 10.0)
        expect(latch.update(90.0) == null)
        latch.threshold = 80.0
        expect(latch.update(90.0) == HapticKind.Threshold)
    }
}
