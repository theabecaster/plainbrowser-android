package com.plainbrowser.ui.designsystem

import android.app.Application
import android.content.Context
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.HapticCue
import com.plainbrowser.core.browsercore.HapticFigure
import com.plainbrowser.core.browsercore.HapticGate
import com.plainbrowser.core.browsercore.HapticKind
import com.plainbrowser.core.browsercore.hapticLatest
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds

/**
 * What a hand feels of Plain (docs/plan/03, 2.9.15): `Haptics.play(HapticKind.Tap)`. Main thread only, and nothing here waits for the motor. There is no
 * switch: Android leaves out what the person turned off, and everything in battery saver and in the background, because each call says that it answers a touch.
 */
object Haptics {
    internal var player: HapticPlayer? = null

    /** Until this nothing is felt: in previews, and in tests. For `Application.onCreate`, before the first window. */
    fun install(app: Application) {
        val windows = ResumedWindows(::stopCues)
        app.registerActivityLifecycleCallbacks(windows)
        install(app) { windows.hasOne }
    }

    /** [isActive]: whether a window of Plain is resumed. */
    fun install(context: Context, isActive: () -> Boolean) {
        val now = { System.nanoTime().nanoseconds }
        player = HapticPlayer(MotorThread(PhoneMotor(context.applicationContext), VibrationThread, now), MainLater, isActive, now)
    }

    /** Asks the motor what it is, which takes longer than a tap may be late. Nothing is felt. For after the first frame. */
    fun prepare() { player?.prepare() }

    fun play(kind: HapticKind) { player?.play(kind) }
    fun play(cue: HapticCue, start: Duration) { player?.play(cue, start) }
    /** What animated is over or was cut short: nothing more of its cues is felt. */
    fun stopCues() { player?.stopCues() }

    val isSuppressed get() = player?.gate?.isSuppressed == true
    fun <T> withoutFeedback(body: () -> T): T {
        val gate = player?.gate ?: return body()
        return gate.withoutFeedback(body)
    }
    fun observe(heard: (HapticKind) -> Unit): () -> Unit = player?.gate?.observe(heard) ?: {}
    fun record(heard: ((HapticKind) -> Unit)?) { player?.gate?.recorder = heard }
}

/** The gate, and what is on its way to the motor. [now] is the clock of `System.nanoTime`, which is the one of a frame. */
internal class HapticPlayer(private val motor: MotorThread, private val later: Later, private val isActive: () -> Boolean, private val now: () -> Duration) {
    private class Playing(val cue: HapticCue, val start: Duration, val from: Duration, val call: MotorCall)

    val gate = HapticGate(now = now)
    private val hand = MotorOwner()
    private var animation = MotorOwner()
    private var cues = emptyList<Playing>()

    fun prepare() = motor.prepare()

    fun play(kind: HapticKind) = ask(kind, hand, now()) { it.play(kind) }

    fun play(figure: HapticFigure.Name, tap: HapticFigure.Tap, due: Duration, owner: MotorOwner) = ask(HapticKind.Figure, owner, due) { it.play(figure, tap) }

    /** [due]: one deadline for the way through both threads. */
    private fun ask(kind: HapticKind, owner: MotorOwner, due: Duration, choose: (MotorTraits) -> MotorPlay?) {
        // First, so that a play that nobody can feel does not close the gate for the next one.
        if (!isActive() || isCuePlaying() || now() - due > FixedChoices.hapticLatest || !gate.admits(kind)) return
        Signposter.event(Signposts.haptic, kind)
        motor.play(MotorCall(owner, due) { traits, late -> if (late <= FixedChoices.hapticLatest) choose(traits) else null }, at = due)
    }

    /**
     * [start]: the cue's own time 0, on the clock of a frame. It waits until shortly before its first tap: a phone has one motor, and what it is given ends
     * what it plays, so a cue must not reach it before the one ahead is over. A whole cue goes by its start, which is what it must not be late for.
     */
    fun play(cue: HapticCue, start: Duration) {
        val first = cue.taps.firstOrNull() ?: return
        if (!isActive() || gate.isSuppressed) return
        val from = start - FixedChoices.introHapticsLead + if (cue.isWhole) Duration.ZERO else first.time
        val call = MotorCall(animation, start) { traits, late -> traits.play(cue, late) }
        cues = cues.filterNot { it.isOver() } + Playing(cue, start, from, call)
        Signposter.event(Signposts.hapticCue, cue.name)
        motor.play(call, at = from)
    }

    fun stopCues() {
        if (cues.isEmpty()) return
        cues = emptyList()
        motor.end(animation)
        animation = MotorOwner()
    }

    /** A tap now would end the cue. One that the motor does not play is in nobody's way. */
    private fun isCuePlaying() = cues.any { now() >= it.from && !it.isOver() && !it.call.isDropped }

    private fun Playing.isOver() = now() > start + cue.taps.last().time + FixedChoices.introHapticsTransientLength

    internal fun after(time: Duration, run: () -> Unit) = later.after(time, run)
    internal val time get() = now()
}

/** Plays one figure at a time, each tap at its own moment. One for each place that has figures. Main thread only. */
class HapticFigurePlayer internal constructor(private val player: () -> HapticPlayer?) {
    constructor() : this({ Haptics.player })

    private var owner = MotorOwner()

    /** [begin]: the motion's first frame, on that frame's clock. What still played is cancelled. */
    fun play(figure: HapticFigure, begin: Duration) {
        cancel()
        val player = player() ?: return
        if (player.gate.isSuppressed) return
        val owner = MotorOwner().also { this.owner = it }
        for (tap in figure.taps) {
            val due = begin + tap.time
            player.after((due - player.time).coerceAtLeast(Duration.ZERO)) { if (owner.isWanted) player.play(figure.name, tap, due, owner) }
        }
    }

    /** The motion turned back or was dropped: what was not felt yet never is. */
    fun cancel() { owner.isWanted = false }
}
