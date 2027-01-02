package com.plainbrowser.ui.designsystem

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.HapticCue
import com.plainbrowser.core.browsercore.SplashCues
import com.plainbrowser.core.browsercore.SplashStarts
import com.plainbrowser.core.browsercore.splashPatience
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** How a splash ended, in the words of the iPhone's trace: `metal` is the paper layer, `iris` the plain views. */
@Suppress("EnumEntryName") enum class SplashEnding { metal, iris, crossfade, skipped, left, missed }

/** What a [SplashRun] moves. Times are those of a frame's clock. */
internal interface SplashScene {
    /** The first frame is drawn without the app: nobody sees it under the splash, and its drawing would hold that frame. */
    fun leaveOutApp()
    /** It is drawn again, before anything moves or goes clear. */
    fun drawApp()
    /** The layer's picture comes over the views' same one, and they go under it. Nothing of the motion yet, and Android's picture of the start is off. */
    fun layerShows()
    /** Anything but [PaperAnswer.Plays]: it does not play, and never joins later. */
    fun layerPlays(at: Duration): PaperAnswer
    /** The views play it alone. What of the layer is there goes in the frame in which they come back. */
    fun viewsPlay(at: Duration)
    /** Everything of the splash goes clear. */
    fun fade(length: Duration, curve: Curve)
    fun feel(cue: HapticCue, at: Duration)
    fun feelNoMore()
    /** The app stands a little large. */
    fun growApp()
    /** It comes to its own size from now on. */
    fun settleApp()
    /** It has its own size at once. */
    fun restApp()
    /** The app is seen: its status bar, and the keyboard of a start that opens the search. Once. */
    fun open()
    /** Nothing of the splash is left: its views, its layer and its pictures go. Once, and the last that is called. */
    fun gone(how: SplashEnding)
}

/** When it is settled who plays, after the first frame. */
internal fun chooses(starts: SplashStarts) = starts.first.seconds - FixedChoices.splashRendererLead / 2

/**
 * One splash from the making of its window to its end (iOS `LaunchSplash`): undecided, standing in the first frame, playing, fading, over. Each way leads to
 * the one [over], which is final and takes everything along. The app under it never waits, and it never waits for the layer. Main thread.
 */
internal class SplashRun(private val now: () -> Duration, private val later: Later, private val scene: SplashScene) {
    private enum class State { Undecided, Stands, Plays, Fades, Over }
    private enum class Player { None, Layer, Views }

    private val waiting = mutableListOf<() -> Unit>()
    private var state = State.Undecided
    private var player = Player.None
    private var isOpen = false
    private var isAppOut = false
    /** So long it stands without having begun: as long as all of it takes. */
    private val longest = PaperPieces(rises = true, folds = true).length.seconds + FixedChoices.splashPatience
    /** What the layer said when it was asked. */
    var answer = PaperAnswer.None
        private set

    /** It lies over the app and takes the next touch. */
    val isOn get() = state == State.Stands || state == State.Plays
    val isUndecided get() = state == State.Undecided

    /** Right before the first frame. False: this window has none, or not any more. */
    fun decide(shows: Boolean): Boolean {
        if (state != State.Undecided) return false
        if (!shows) return false.also { over(SplashEnding.missed) }
        state = State.Stands
        isAppOut = true
        scene.leaveOutApp()
        // A first frame that never comes tells nobody.
        waiting += later.after(longest) { if (state == State.Stands) over(SplashEnding.missed) }
        return true
    }

    /**
     * The first frame is on the screen since [began].
     *
     * @param length of everything that moves, from its first movement on
     * @param isStill animations are removed: nothing moves, and it fades
     */
    fun play(starts: SplashStarts, length: Duration, isStill: Boolean, began: Duration) {
        if (state != State.Stands) return
        drawApp()
        state = State.Plays
        val first = began + starts.first.seconds
        val dive = began + starts.dive.seconds
        if (isStill) return at(dive) {
            open()
            fade(Motion.crossfadeDuration, Curve.EaseInOut, SplashEnding.crossfade)
        }
        starts.rise?.let {
            scene.feel(SplashCues.press, began + it.seconds)
            scene.feel(SplashCues.burst, began + it.seconds)
        }
        starts.fold?.let { scene.feel(SplashCues.fold, began + it.seconds) }
        scene.feel(SplashCues.dive, dive)
        at(began + chooses(starts)) { choose(first) }
        at(dive, scene::growApp)
        at(dive + SplashCues.DIVE_MOVES.seconds, scene::settleApp)
        at(dive + FixedChoices.splashKeyboardAt, ::open)
        // Should whoever plays never report back, the splash still goes.
        at(first + length + FixedChoices.splashPatience) { over(if (player == Player.Layer) SplashEnding.metal else SplashEnding.iris) }
    }

    private fun at(time: Duration, act: () -> Unit) {
        waiting += later.after((time - now()).coerceAtLeast(Duration.ZERO)) { if (state == State.Plays) act() }
    }

    private fun choose(first: Duration) {
        answer = scene.layerPlays(first)
        player = if (answer == PaperAnswer.Plays) Player.Layer else Player.Views
        if (player == Player.Layer) scene.layerShows() else scene.viewsPlay(first)
    }

    private fun drawApp() {
        if (isAppOut) scene.drawApp()
        isAppOut = false
    }

    private fun open() {
        if (isOpen) return
        isOpen = true
        scene.open()
    }

    /** The layer is over, or lost. One that was still to be asked is not missed: the views play. */
    fun layerEnded(hasPlayed: Boolean) { if (state == State.Plays && player == Player.Layer) over(if (hasPlayed) SplashEnding.metal else SplashEnding.skipped) }

    fun viewsEnded() { if (state == State.Plays && player == Player.Views) over(SplashEnding.iris) }

    /** A touch, a key, Back, a link or another size of the window ends it. False: it was over. */
    fun skip(): Boolean {
        // Nobody has seen anything of it.
        if (state == State.Undecided) return true.also { over(SplashEnding.skipped) }
        if (!isOn) return false
        scene.feelNoMore()
        scene.restApp()
        // Not inside the touch: what opens may ask for the keyboard.
        waiting += later.after(Duration.ZERO, ::open)
        fade(FixedChoices.splashSkipFade, Curve.EaseOut, SplashEnding.skipped)
        return true
    }

    /** The window goes out of sight. */
    fun leave() = over(SplashEnding.left)

    private fun fade(length: Duration, curve: Curve, how: SplashEnding) {
        drawApp()
        state = State.Fades
        scene.fade(length, curve)
        waiting += later.after(length) { over(how) }
    }

    private fun drop() {
        waiting.forEach { it() }
        waiting.clear()
    }

    private fun over(how: SplashEnding) {
        if (state == State.Over) return
        state = State.Over
        drop()
        drawApp()
        // One that ran to its end has been felt to its end, and the app finishes its way to its place.
        if (how != SplashEnding.metal && how != SplashEnding.iris) {
            scene.feelNoMore()
            scene.restApp()
        }
        open()
        scene.gone(how)
    }
}
