package com.plainbrowser.ui.designsystem

import com.plainbrowser.core.browsercore.HapticCue
import com.plainbrowser.core.browsercore.HapticFigure
import com.plainbrowser.core.browsercore.HapticKind
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.nanoseconds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HapticsTests {
    private val stage = TestStage()
    private val later = TestLater(stage)
    private val now get() = stage.time.nanoseconds
    private val origin = now
    private var isActive = true

    /** A motor that writes down what it is given, and when. [delay]: how long its thread is busy with something else. */
    private inner class TestMotor : Motor, Later {
        override var traits: MotorTraits? = PIXEL
        val given = mutableListOf<Pair<Duration, MotorPlay>>()
        var delay = Duration.ZERO
        var stops = 0

        override fun begin(play: MotorPlay) { given += now to play }
        override fun end() { stops++ }
        override fun after(time: Duration, run: () -> Unit) = later.after(time + delay, run)
    }

    private val motor = TestMotor()
    private val felt = mutableListOf<HapticKind>()
    private val player = HapticPlayer(MotorThread(motor, motor) { now }, later, { isActive }) { now }.also { it.gate.recorder = { kind -> felt += kind } }
    private val figures = HapticFigurePlayer { player }

    private fun pass(ms: Int) = later.pass(ms.milliseconds)
    private val times get() = motor.given.map { (it.first - origin).inWholeMilliseconds }

    @Test fun aKindReachesTheMotorOnce() {
        player.play(HapticKind.Tap)
        player.play(HapticKind.Selection)
        pass(100)
        assertEquals(listOf(MotorPlay.Taps(listOf(MotorPlay.Tap(Duration.ZERO, Primitive.Click, 0.55)))), motor.given.map { it.second })
        assertEquals(listOf(HapticKind.Tap), felt)
    }

    @Test fun nothingIsFeltWhilePlainIsNotInFront() {
        isActive = false
        player.play(HapticKind.Tap)
        isActive = true
        player.play(HapticKind.Close)
        pass(10)
        assertEquals("the one that nobody felt closed no gate", listOf(HapticKind.Close), felt)
        assertEquals(1, motor.given.size)
    }

    @Test fun aCallThatWaitedTooLongIsDropped() {
        motor.delay = 33.milliseconds
        player.play(HapticKind.Tap)
        pass(100)
        assertEquals(1, motor.given.size)
        motor.delay = 34.milliseconds
        player.play(HapticKind.Tap)
        pass(100)
        assertEquals(1, motor.given.size)
    }

    // --- One deadline, and whose vibration it is ---

    /** 30 ms late in the main thread and 30 more in the motor's are 60 after the picture. */
    @Test fun aTapHasOneDeadlineInBothThreads() {
        motor.delay = 30.milliseconds
        figures.play(HapticFigure(HapticFigure.Name.PrivateIn, listOf(tap(0))), now - 30.milliseconds)
        pass(200)
        assertEquals(emptyList<Long>(), times)
        figures.play(HapticFigure(HapticFigure.Name.PrivateIn, listOf(tap(0))), now - 3.milliseconds)
        pass(200)
        assertEquals("33 ms after its moment is in time", 1, motor.given.size)
    }

    @Test fun aMotionThatTurnsBackTakesBackWhatTheMotorHasNotBegun() {
        motor.delay = 20.milliseconds
        figures.play(HapticFigure(HapticFigure.Name.PrivateIn, listOf(tap(0))), now)
        pass(5)
        figures.cancel()
        pass(200)
        assertEquals(emptyList<Long>(), times)
        figures.play(HapticFigure(HapticFigure.Name.PrivateOut, listOf(tap(0))), now)
        pass(200)
        assertEquals("the next one is another", 1, motor.given.size)
    }

    @Test fun theEndOfCuesLeavesOtherVibrationsAlone() {
        player.play(burst, now)
        player.play(HapticKind.Success)
        pass(20)
        player.stopCues()
        pass(1000)
        assertEquals(0 to 1, motor.stops to motor.given.size)
    }

    @Test fun theEndOfCuesLeavesTheTapThatCameAfterThemAlone() {
        motor.traits = PLAIN
        player.play(press, now + 25.milliseconds)
        pass(100)
        player.play(HapticKind.Success)
        pass(20)
        player.stopCues()
        pass(100)
        assertEquals(0 to 1, motor.stops to motor.given.size)
    }

    @Test fun theEndOfCuesTakesBackWhatWaitsInTheMotorsThread() {
        motor.delay = 20.milliseconds
        player.play(press, now + 25.milliseconds)
        pass(5)
        player.stopCues()
        player.play(HapticKind.Tap)
        pass(500)
        assertEquals(listOf(MotorPlay.Taps(listOf(MotorPlay.Tap(Duration.ZERO, Primitive.Click, 0.55)))), motor.given.map { it.second })
    }

    @Test fun aCueThatCameTooLateIsInNobodysWay() {
        motor.delay = 60.milliseconds
        player.play(press, now + 25.milliseconds)
        pass(100)
        assertEquals(0, motor.given.size)
        motor.delay = Duration.ZERO
        player.play(HapticKind.Tap)
        pass(10)
        assertEquals(1, motor.given.size)
    }

    // --- Figures ---

    private fun tap(ms: Int, strength: Double = 0.6, style: HapticFigure.Style = HapticFigure.Style.Rigid) = HapticFigure.Tap(ms.milliseconds, style, strength)

    @Test fun aFigureIsFeltOnItsOwnMoments() {
        val began = now
        pass(8)
        figures.play(HapticFigure(HapticFigure.Name.PrivateIn, listOf(tap(0, 0.35, HapticFigure.Style.Soft), tap(400))), began)
        pass(500)
        assertEquals(listOf(8L, 400L), times)
        assertEquals(listOf(Primitive.LowTick to 0.35, Primitive.Click to 0.6), motor.given.flatMap { (it.second as MotorPlay.Taps).taps }.map { it.primitive to it.strength })
    }

    @Test fun aTapWhoseMomentIsOverIsDropped() {
        val began = now
        pass(34)
        figures.play(HapticFigure(HapticFigure.Name.PrivateIn, listOf(tap(0), tap(100))), began)
        pass(200)
        assertEquals(listOf(100L), times)
        assertEquals("it closed no gate", 1, felt.size)
    }

    @Test fun aMotionThatTurnsBackIsNotFeltAnyMore() {
        figures.play(HapticFigure(HapticFigure.Name.PrivateIn, listOf(tap(0), tap(400))), now)
        pass(100)
        figures.cancel()
        pass(500)
        assertEquals(listOf(0L), times)
        figures.play(HapticFigure(HapticFigure.Name.PrivateIn, listOf(tap(300))), now)
        figures.play(HapticFigure(HapticFigure.Name.PrivateOut, listOf(tap(50))), now)
        pass(500)
        assertEquals("a new figure ends the one before", 2, motor.given.size)
        assertEquals("and what is taken back closes no gate", 2, felt.size)
    }

    @Test fun eachTapOfAFigurePassesTheGate() {
        figures.play(HapticFigure(HapticFigure.Name.PrivateOut, listOf(tap(0), tap(100))), now)
        pass(70)
        player.play(HapticKind.Selection)
        pass(100)
        assertEquals(listOf(HapticKind.Figure, HapticKind.Selection), felt)
    }

    /** A key command's silence ends before its motion does. */
    @Test fun aFigureThatBeginsInSilenceStaysSilent() {
        player.gate.withoutFeedback { figures.play(HapticFigure(HapticFigure.Name.PrivateIn, listOf(tap(0), tap(100))), now) }
        pass(200)
        assertEquals(emptyList<HapticKind>(), felt)
    }

    // --- Cues ---

    private val press = iPhoneCue(HapticCue.Name.SplashPress)
    private val burst = iPhoneCue(HapticCue.Name.SplashBurst)
    private val opening = HapticCue(HapticCue.Name.IntroSheet, List(6) { HapticCue.Tap((it * 100).milliseconds, 0.45 + 0.11 * it, 0.3 + 0.1 * it) })

    @Test fun aCueIsOneCall() {
        for ((cue, count) in listOf(press to 13, iPhoneCue(HapticCue.Name.SplashDive) to 7, opening to 6)) {
            motor.given.clear()
            player.play(cue, now + 100.milliseconds)
            pass(1500)
            assertEquals("${cue.name}", listOf(count), motor.given.map { (it.second as MotorPlay.Taps).taps.size })
        }
    }

    /** Asked for a little early, and each tap at its own time. */
    @Test fun aCuesTapsStandAtTheirTimes() {
        val start = now + 100.milliseconds
        player.play(press, start)
        pass(1000)
        val (at, play) = motor.given.single()
        assertEquals(press.taps.map { it.time }, (play as MotorPlay.Taps).taps.map { at + it.at - start })
    }

    /** The burst is asked for with the press. If it reached the motor then, it would end the crackle. */
    @Test fun aCueDoesNotEndTheOneBeforeIt() {
        val start = now + 25.milliseconds
        player.play(press, start)
        player.play(burst, start)
        pass(1000)
        assertEquals(listOf(0L, 350L), times)
        val crackle = motor.given[0].second as MotorPlay.Taps
        assertTrue(crackle.taps.last().at + 5.milliseconds <= motor.given[1].first - motor.given[0].first)
    }

    @Test fun aCueThatIsLateLosesItsFirstTapsOrAll() {
        motor.delay = 60.milliseconds
        player.play(press, now + 25.milliseconds)
        pass(500)
        assertEquals("a crackle is whole or not at all", 0, motor.given.size)
        player.play(opening, now + 25.milliseconds)
        pass(1000)
        val late = motor.given.single().second as MotorPlay.Taps
        assertEquals(listOf(65, 165, 265, 365, 465).map { it.milliseconds }, late.taps.map { it.at })
    }

    /** Its start decides, as on the iPhone, and not its first tap. */
    @Test fun aWholeCueIsAskedForBeforeItsStart() {
        val whole = HapticCue(HapticCue.Name.SplashPress, List(3) { HapticCue.Tap((100 + it * 100).milliseconds, 0.5, 0.5) }, isWhole = true)
        val start = now + 100.milliseconds
        player.play(whole, start)
        pass(1000)
        assertEquals(1, motor.given.size)
        val (at, play) = motor.given.single()
        assertEquals(whole.taps.map { it.time }, (play as MotorPlay.Taps).taps.map { at + it.at - start })
        motor.delay = 26.milliseconds
        player.play(whole, now + 100.milliseconds)
        pass(1000)
        assertEquals("1 ms after its start", 1, motor.given.size)
    }

    /** A ready-made effect cannot wait inside the motor, so the thread waits for it. */
    @Test fun aReadyMadeEffectBeginsAtItsMoment() {
        motor.traits = PLAIN
        player.play(burst, now + 25.milliseconds)
        pass(1000)
        assertEquals(listOf(25 + burst.taps.first().time.inWholeMilliseconds), times)
        player.play(burst, now + 25.milliseconds)
        pass(360)
        player.stopCues()
        pass(1000)
        assertEquals("taken back while it waited", 1, motor.given.size)
        motor.delay = 60.milliseconds
        player.play(burst, now + 25.milliseconds)
        pass(1000)
        assertEquals("35 ms after its moment", 1, motor.given.size)
    }

    @Test fun aTapDuringACueIsDroppedAndClosesNoGate() {
        player.play(press, now + 25.milliseconds)
        pass(100)
        player.play(HapticKind.Tap)
        assertEquals(emptyList<HapticKind>(), felt)
        pass(260)
        player.play(HapticKind.Tap)
        assertEquals("one after its end is felt at once", listOf(HapticKind.Tap), felt)
    }

    @Test fun aCueThatThisMotorLeavesOutIsInNobodysWay() {
        motor.traits = PLAIN
        player.play(press, now + 25.milliseconds)
        pass(100)
        player.play(HapticKind.Tap)
        pass(10)
        assertEquals(listOf(MotorPlay.Ready(Preset.Click)), motor.given.map { it.second })
    }

    @Test fun aTouchThatEndsTheSplashEndsItsCuesFirst() {
        player.play(press, now + 25.milliseconds)
        player.play(burst, now + 25.milliseconds)
        pass(100)
        player.stopCues()
        player.play(HapticKind.Tap)
        pass(1000)
        assertEquals(1, motor.stops)
        assertEquals("the crackle that began, and the tap", 2, motor.given.size)
        player.stopCues()
        assertEquals("nothing of the cues is left: the motor may play something else", 1, motor.stops)
        player.play(burst, now)
        pass(1000)
        assertEquals("the next animation is another", 3, motor.given.size)
    }

    @Test fun aCueIsSilentWhereFeedbackIs() {
        player.gate.withoutFeedback { player.play(press, now) }
        isActive = false
        player.play(press, now)
        pass(500)
        assertEquals(0, motor.given.size)
    }
}
