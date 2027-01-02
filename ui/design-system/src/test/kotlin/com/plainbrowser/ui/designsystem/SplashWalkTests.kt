package com.plainbrowser.ui.designsystem

import com.plainbrowser.core.browsercore.HapticCue
import com.plainbrowser.core.browsercore.LaunchKeyboardHolds
import com.plainbrowser.core.browsercore.LaunchKeyboardHolds.Hold
import com.plainbrowser.core.browsercore.OwedKeyboard
import com.plainbrowser.core.browsercore.SplashKey
import com.plainbrowser.core.browsercore.SplashStarts
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every order of up to three things that can happen to a launch, at every stage of it and with every way a layer can behave. However it goes: the cover is gone
 * in time and once, its pictures are free, the field has one keyboard if it still wants it, and nothing of the splash goes on.
 */
class SplashWalkTests {
    /** [Link] comes as an intent of the window, and the search closes a moment later; [Command] comes without one. */
    private enum class Happens { Link, Command, Touch, Letter, OtherKey, TalkBack, Stop, FocusLost, FocusBack, FieldCloses }
    private enum class Layer { Plays, Late, NeverReady, FailsEarly, IsLost, GoesSilent, NoFirstFrame }

    /** When, in milliseconds since the first frame: undecided, drawn but not seen, before the layer is there, asked, press, fold, dive, app seen, past its end. */
    private val stages = listOf(-20, -5, 50, 170, 500, 1_200, 1_500, 1_950, 2_400)

    private inner class Walk(private val layer: Layer, private val isStill: Boolean) {
        var now = -100
        private val waiting = mutableListOf<Pair<Int, () -> Unit>>()
        private val later = Later { time, run -> (now + time.inWholeMilliseconds.toInt() to run).let { item -> waiting += item; { waiting.removeAll { it === item } } } }
        private val faults = mutableListOf<String>()

        private val holds = LaunchKeyboardHolds().apply { take(Hold.Splash) }
        private val owed = OwedKeyboard().apply { ask() }
        private var hasFocus = true
        private var isFieldOpen = true
        private var keyboards = 0
        private var wantsKeyboard = true
        private val firstKey = SplashKey()

        private var ends = 0
        private var goneAt = 0
        private var opens = 0
        private var isFelt = false
        private var isLarge = false
        private var viewsMove = false
        private var isAppDrawn = true
        private var isRunningLayer = false
        private val stage = PaperStage { run.layerEnded(it) }

        private val run: SplashRun = SplashRun({ now.milliseconds }, later, object : SplashScene {
            fun alive(what: String) { if (ends > 0) faults += "$what after the end" }
            fun isThere(what: String) { alive(what); if (!isAppDrawn) faults += "$what without the app" }
            override fun leaveOutApp() { isAppDrawn = false }
            override fun drawApp() { alive("the app is drawn"); isAppDrawn = true }
            override fun layerShows() = isThere("the layer shows")
            override fun layerPlays(at: Duration) = stage.play().also { isRunningLayer = it == PaperAnswer.Plays; alive("the layer plays") }
            override fun viewsPlay(at: Duration) { isThere("views"); viewsMove = true }
            override fun fade(length: Duration, curve: Curve) = isThere("fade")
            override fun feel(cue: HapticCue, at: Duration) { alive("feel"); isFelt = true }
            override fun feelNoMore() { isFelt = false }
            override fun growApp() { alive("grow"); isLarge = true }
            override fun settleApp() { alive("settle"); isLarge = false }
            override fun restApp() { isLarge = false }
            override fun open() {
                opens++
                if (holds.release(Hold.Splash, isFieldOpen)) give()
            }
            override fun gone(how: SplashEnding) {
                ends++
                goneAt = now
                viewsMove = false
                isRunningLayer = false
                if (how == SplashEnding.metal || how == SplashEnding.iris) isFelt = false
            }
        })

        private fun give() {
            if (!owed.give(isFieldOpen, holds.isHeld, hasFocus)) return
            keyboards++
            if (!wantsKeyboard) faults += "a keyboard for a search that closes"
        }

        private fun until(end: Int) {
            while (true) {
                val next = waiting.filter { it.first <= end }.minByOrNull { it.first } ?: break
                waiting.remove(next)
                now = maxOf(now, next.first)
                next.second()
            }
            now = maxOf(now, end)
        }

        private fun endIfOn() = run.isOn && run.skip()
        private fun closeField() {
            isFieldOpen = false
            wantsKeyboard = false
        }

        private fun key(isText: Boolean) {
            val wasOn = run.isOn
            val isTaken = listOf(true, false).map { isDown -> firstKey.takes(7, isDown, isText = isText && isFieldOpen, ::endIfOn) }
            if (isTaken != List(2) { wasOn && !(isText && isFieldOpen) }) faults += "a key, text $isText, on $wasOn: taken $isTaken"
            if (run.isOn) faults += "a key did not end it"
        }

        private fun happens(what: Happens) {
            when (what) {
                Happens.Link -> {
                    owed.drop()
                    wantsKeyboard = false
                    run.skip()
                    waiting += now + 30 to ::closeField
                }
                Happens.Command -> {
                    closeField()
                    run.skip()
                }
                Happens.Touch -> endIfOn()
                Happens.Letter -> key(isText = true)
                Happens.OtherKey -> key(isText = false)
                Happens.TalkBack -> run.skip()
                Happens.Stop -> run.leave()
                Happens.FocusLost -> hasFocus = false
                Happens.FocusBack -> {
                    hasFocus = true
                    give()
                }
                Happens.FieldCloses -> closeField()
            }
        }

        fun go(what: List<Pair<Int, Happens>>): List<String> {
            // The launch's own course, and the layer's, between what happens.
            waiting += -10 to { val _ = run.decide(shows = true) }
            if (layer != Layer.NoFirstFrame) waiting += 0 to { run.play(SplashStarts.of(0.3, rises = true, folds = true), PaperPieces(rises = true, folds = true).length.seconds, isStill, Duration.ZERO) }
            fun layerAt(time: Int, act: () -> Unit) { if (!isStill) waiting += time to act }
            when (layer) {
                Layer.Plays -> { layerAt(100, stage::ready); layerAt(2_120) { if (isRunningLayer) stage.end(true) } }
                Layer.Late -> layerAt(300, stage::ready)
                Layer.NeverReady, Layer.NoFirstFrame -> Unit
                Layer.FailsEarly -> layerAt(100) { stage.end(false) }
                Layer.IsLost -> { layerAt(100, stage::ready); layerAt(900) { stage.end(false) } }
                Layer.GoesSilent -> layerAt(100, stage::ready)
            }
            // The views are as silent as the layer, so each of them is ended by the time alone.
            for ((time, happening) in what) {
                until(time)
                happens(happening)
            }
            until(2_120 + 500 + 200)
            if (ends != 1) faults += "$ends ends"
            if (opens != 1) faults += "opened $opens times"
            if (viewsMove || isRunningLayer || isLarge || isFelt) faults += "something goes on"
            if (!isAppDrawn) faults += "the app is not drawn"
            if (waiting.isNotEmpty()) faults += "${waiting.size} timers"
            if (holds.isHeld) faults += "the keyboard is held"
            if (!hasFocus && keyboards == 0) happens(Happens.FocusBack)
            if (keyboards > 1 || wantsKeyboard && keyboards == 0) faults += "$keyboards keyboards"
            return faults
        }
    }

    @Test fun `whatever comes in whatever order, it ends once and leaves nothing`() {
        // A break is tried with two of them: each run of these takes as long as all others together.
        val most = if (System.getProperty("plain.walkShare") == null) 3 else 2
        var walks = 0
        fun walk(before: List<Pair<Int, Happens>>, from: Int) {
            for (layer in Layer.entries) for (isStill in if (layer == Layer.Plays) listOf(false, true) else listOf(false)) {
                val faults = Walk(layer, isStill).go(before)
                assertTrue("$layer, still $isStill, $before: $faults", faults.isEmpty())
                walks++
            }
            if (before.size < most) for (i in from until stages.size) for (what in Happens.entries) walk(before + (stages[i] to what), i)
        }
        walk(emptyList(), 0)
        assertTrue("$walks walks", walks > 7 * 2_000)
    }
}
