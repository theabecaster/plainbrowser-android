package com.plainbrowser.ui.designsystem

import com.plainbrowser.core.browsercore.HapticCue
import com.plainbrowser.core.browsercore.HapticFigure
import com.plainbrowser.core.browsercore.HapticKind
import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

internal val PIXEL = MotorTraits(mapOf(Primitive.Tick to 5.milliseconds, Primitive.LowTick to 12.milliseconds, Primitive.Click to 29.milliseconds), hasOwnEffects = true)
internal val PLAIN = MotorTraits(null, hasOwnEffects = true)
internal val BARE = MotorTraits(null, hasOwnEffects = false)

/** The cues that the pinned iPhone wrote down (`parity/held/vectors/browser/splash.json`), at the splash's own pace. */
internal fun iPhoneCue(name: HapticCue.Name): HapticCue {
    val all = Regex("""\{"name": "(\w+)", "slow": "1.0", "whole": (\w+), "taps": \[(.*?)]]}""")
    val json = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "parity/held/vectors/browser/splash.json") }.first { it.exists() }
        .readText().replace(Regex("\\s+"), " ").replace("[ ", "[").replace(" ]", "]").replace("{ ", "{").replace(" }", "}")
    val found = all.findAll(json).first { it.groupValues[1] == name.name.replaceFirstChar(Char::lowercase) }
    val taps = Regex("""\["([^"]+)", "([^"]+)", "([^"]+)", "([^"]+)"""").findAll(found.groupValues[3]).map { tap ->
        val (time, strength, sharpness, body) = tap.destructured
        HapticCue.Tap(time.toDouble().seconds, strength.toDouble(), sharpness.toDouble(), body.toDouble().seconds)
    }.toList()
    return HapticCue(name, taps, found.groupValues[2] == "true")
}

/** What each class of motor plays (docs/plan/03, 2.9.15). */
class MotorPlayTests {
    private fun taps(play: MotorPlay?) = (play as MotorPlay.Taps).taps.map { it.primitive }
    private fun ready(preset: Preset) = MotorPlay.Ready(preset)

    @Test fun aPhoneWithoutPrimitivesTellsAGestureFromItsWayBack() {
        for (traits in listOf(PIXEL, PLAIN, BARE)) assertTrue("$traits", traits.play(HapticKind.Threshold) != traits.play(HapticKind.Selection))
    }

    /** Every kind is felt on every phone: a motor without effects of its own buzzes for them. */
    @Test fun theKindsAreTheTableOfThePlan() {
        val kinds = HapticKind.entries - HapticKind.Figure
        assertEquals(
            listOf("Tick 0.45", "Click 0.55", "Click 0.85", "Tick 1.0", "LowTick 1.0", "Click 0.6, Click 1.0 at 90", "Click 1.0, Tick 0.6 at 110", "LowTick 0.5"),
            kinds.map { kind -> (PIXEL.play(kind) as MotorPlay.Taps).taps.joinToString { "${it.primitive} ${it.strength}" + if (it.at > Duration.ZERO) " at ${it.at.inWholeMilliseconds}" else "" } },
        )
        val presets = listOf(Preset.Tick, Preset.Click, Preset.HeavyClick, Preset.Tick, Preset.Click, Preset.DoubleClick, Preset.DoubleClick, Preset.Tick).map(::ready)
        assertEquals(presets, kinds.map(PLAIN::play))
        assertEquals(presets, kinds.map(BARE::play))
    }

    /** Every figure of the pinned iPhone, tap by tap. */
    @Test fun theFiguresAreTheTableOfThePlan() {
        fun taps(name: HapticFigure.Name) = when (name) {
            HapticFigure.Name.PrivateIn -> listOf(HapticFigure.Style.Soft to 0.35, HapticFigure.Style.Rigid to 0.6)
            HapticFigure.Name.PrivateOut -> listOf(HapticFigure.Style.Rigid to 0.6, HapticFigure.Style.Soft to 0.35)
            HapticFigure.Name.StartIn -> listOf(HapticFigure.Style.Soft to 0.45)
            HapticFigure.Name.StartMade -> listOf(HapticFigure.Style.Soft to 0.45, HapticFigure.Style.Light to 0.5)
            HapticFigure.Name.StartOut -> listOf(HapticFigure.Style.Light to 0.5)
            HapticFigure.Name.FramelessIn -> listOf(HapticFigure.Style.Medium to 0.85, HapticFigure.Style.Rigid to 0.9)
            HapticFigure.Name.FramelessBack -> listOf(HapticFigure.Style.Medium to 1.0)
            HapticFigure.Name.NoticeSticker -> listOf(HapticFigure.Style.Soft to 0.8, HapticFigure.Style.Rigid to 0.45)
        }
        fun all(traits: MotorTraits) = HapticFigure.Name.entries.map { name ->
            taps(name).map { (style, strength) -> traits.play(name, HapticFigure.Tap(Duration.ZERO, style, strength)) }.joinToString { play ->
                when (play) {
                    null -> "-"
                    is MotorPlay.Ready -> "${play.preset}"
                    is MotorPlay.Taps -> play.taps.single().let { "${it.primitive} ${it.strength}" }
                }
            }
        }
        assertEquals(listOf("LowTick 0.35, Click 0.6", "Click 0.6, LowTick 0.35", "LowTick 0.45", "LowTick 0.45, Tick 0.5", "Tick 0.5", "Click 0.85, Tick 0.9", "Click 1.0", "LowTick 0.8, Tick 0.45"), all(PIXEL))
        assertEquals(listOf("Tick, Click", "Click, Tick", "Tick", "Tick, Tick", "Tick", "HeavyClick, -", "Click", "Tick, -"), all(PLAIN))
        assertEquals(listOf("-, Click", "Click, -", "-", "-, -", "-", "HeavyClick, -", "Click", "-, -"), all(BARE))
    }

    @Test fun theCracklesGrainsFitTheMotor() {
        val press = iPhoneCue(HapticCue.Name.SplashPress)
        assertEquals(List(13) { Primitive.Tick }, taps(PIXEL.play(press)))
        fun of(tick: Int) = MotorTraits(PIXEL.lengths!! + (Primitive.Tick to tick.milliseconds), true).play(press) as MotorPlay.Taps?
        assertEquals("exactly as long as the smallest gap", 13, of(12)!!.taps.size)
        assertEquals("steps 1, 3, 5, 8 and 12", listOf(0, 2, 4, 7, 11).map { press.taps[it].time }, of(13)!!.taps.map { it.at })
        assertEquals(5, of(60)!!.taps.size)
        assertNull(of(61))
        assertNull(PLAIN.play(press))
        assertNull(BARE.play(press))
    }

    @Test fun aTapsPlaceIsGivenAsTheAndroidVersionWantsIt() {
        val failed = PIXEL.play(HapticKind.Failed) as MotorPlay.Taps
        assertEquals(listOf(0, 110).map { it.milliseconds }, failed.steps)
        assertEquals("less the 29 ms of the click", listOf(0, 81).map { it.milliseconds }, failed.pauses(PIXEL.lengths!!))
        val press = PIXEL.play(iPhoneCue(HapticCue.Name.SplashPress)) as MotorPlay.Taps
        val starts = press.pauses(PIXEL.lengths!!).runningReduce { at, pause -> at + 5.milliseconds + pause }
        assertEquals(press.taps.map { it.at }, starts)
    }

    @Test fun theBlowsOfTheSplash() {
        val burst = iPhoneCue(HapticCue.Name.SplashBurst)
        val fold = iPhoneCue(HapticCue.Name.SplashFold)
        assertEquals(listOf(Primitive.Click, Primitive.LowTick), taps(PIXEL.play(burst)))
        assertEquals(listOf(Primitive.Click), taps(PIXEL.play(fold)))
        fun blow(preset: Preset, cue: HapticCue) = MotorPlay.Ready(preset, cue.taps.first().time)
        assertEquals(listOf(blow(Preset.HeavyClick, burst), blow(Preset.Click, fold)), listOf(burst, fold).map { PLAIN.play(it) })
        assertEquals(listOf(null, blow(Preset.Click, fold)), listOf(burst, fold).map { BARE.play(it) })
    }

    @Test fun theDiveGrowsOnOneAndTheSamePrimitive() {
        val dive = iPhoneCue(HapticCue.Name.SplashDive)
        val play = PIXEL.play(dive) as MotorPlay.Taps
        assertEquals(List(7) { Primitive.Click }, taps(play))
        assertEquals(play.taps.map { it.strength }.sorted(), play.taps.map { it.strength })
        assertNull(PLAIN.play(dive))
        val loud = HapticCue(HapticCue.Name.IntroSheet, List(6) { HapticCue.Tap((it * 100).milliseconds, 1.0, 0.5) })
        assertNull("a row is not one blow, however strong it begins", PLAIN.play(loud))
    }

    /** A primitive that is longer than the way to the next tap swallows it, or moves it on Android 15. */
    @Test fun noTapIsLongerThanTheWayToTheNext() {
        fun slow(click: Int, tick: Int = 5) = MotorTraits(PIXEL.lengths!! + mapOf(Primitive.Click to click.milliseconds, Primitive.Tick to tick.milliseconds), true)
        val cues = HapticCue.Name.entries.filter { it != HapticCue.Name.IntroSheet }.map(::iPhoneCue)
        for (traits in listOf(PIXEL, slow(80), slow(95), slow(120, 50), slow(120, 100))) {
            val plays = cues.map { traits.play(it) } + HapticKind.entries.map { traits.play(it) }
            for (play in plays.filterIsInstance<MotorPlay.Taps>()) for ((one, next) in play.taps.zipWithNext()) {
                assertTrue("$traits: $play", traits.lengths!!.getValue(one.primitive) <= next.at - one.at)
            }
        }
        val dive = iPhoneCue(HapticCue.Name.SplashDive)
        assertEquals("all of the dive, on the shorter one", List(7) { Primitive.Tick }, taps(slow(80).play(dive)))
        assertEquals(listOf(Primitive.Click), taps(slow(120, 100).play(HapticKind.Success)))
    }
}
