package com.plainbrowser.ui.designsystem

import kotlin.time.Duration

/** A phone's motor. Each call waits for Android's answer, so only the [MotorThread] makes them. */
internal interface Motor {
    /** Null: there is no motor. The first time it takes longer than a tap may be late. */
    val traits: MotorTraits?
    /** Ends what plays. */
    fun begin(play: MotorPlay)
    fun end()
}

/** Who a vibration belongs to: the taps of the hand, one run of a figure, or the cues of one animation. */
internal class MotorOwner {
    /** Set on the main thread, read on the motor's. */
    @Volatile var isWanted = true
}

/** One vibration, on its way to the motor. [due]: the moment it was meant for. [choose]: what this motor plays so late after it, or null. */
internal class MotorCall(val owner: MotorOwner, val due: Duration, val choose: (MotorTraits, late: Duration) -> MotorPlay?) {
    /** The motor plays nothing of it, for whatever reason. */
    @Volatile var isDropped = false
}

/** Hands the calls to the [motor] on a thread of its own, one after the other. It asks what is still wanted and in time directly before each. */
internal class MotorThread(private val motor: Motor, private val thread: Later, private val now: () -> Duration) {
    /** Whose vibration was the last to begin. */
    private var running: MotorOwner? = null

    fun prepare() { thread.after(Duration.ZERO) { motor.traits } }

    fun play(call: MotorCall, at: Duration) { thread.after((at - now()).coerceAtLeast(Duration.ZERO)) { begin(call) } }

    private fun begin(call: MotorCall) {
        val traits = motor.traits
        val play = if (traits != null && call.owner.isWanted) call.choose(traits, now() - call.due) else null
        when {
            play == null -> call.isDropped = true
            play is MotorPlay.Ready && play.at > Duration.ZERO -> thread.after(play.at) { begin(call) }
            else -> { motor.begin(play); running = call.owner }
        }
    }

    /** Takes back what [owner] waits for, and ends what plays if that is its own. */
    fun end(owner: MotorOwner) {
        owner.isWanted = false
        thread.after(Duration.ZERO) { if (running === owner) motor.end() }
    }
}
