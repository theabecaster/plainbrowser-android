package com.plainbrowser.ui.designsystem

import java.util.concurrent.atomic.AtomicInteger

/** What a paper figure is drawn into. [release] lets go of everything that was made with it. */
internal interface PaperScreen {
    fun show()
    /** Waits until what was shown is drawn. */
    fun settle()
    fun release()
}

/** Draws its picture [t] seconds after its motion began; at 0 it rests. It owns nothing: what it draws with belongs to the screen. */
internal fun interface PaperFigure { fun draw(t: Double) }

/**
 * A figure from its making to its end, on the layer's thread alone. However it ends, the screen is let go, once, and [says] tells it, once: after
 * [Said.Ready] or instead of it (docs/plan/03, 2.9.5). Getting ready is long and nobody may want it any more, so [open] gets a question to ask before each long
 * step: it throws once [halt] was called.
 */
internal class PaperTurn<S : PaperScreen>(private val length: Double, private val open: (goOn: () -> Unit) -> S, private val make: (S) -> PaperFigure, private val says: (Said) -> Unit) {
    enum class Said { Ready, Played, Lost }

    private var screen: S? = null
    private var figure: PaperFigure? = null
    private var isAwake = false
    private var began: Long? = null
    /** The time, on the frames' own clock, at which the motion begins. Without one it begins with its first frame. */
    var startsAt: Long? = null
    private var isOver = false
    @Volatile private var isHalted = false

    /** Up to the resting picture. */
    fun prepare() = guarded {
        goOn()
        val opened = open(::goOn)
        screen = opened
        goOn()
        figure = make(opened)
        goOn()
        draw(0.0)
        opened.settle()
        goOn()
        says(Said.Ready)
    }

    /** From any thread: getting ready ends before its next step. [stop] still has to come, for a figure that is ready. */
    fun halt() { isHalted = true }

    private fun goOn() { if (isHalted) throw PaperError("halted", 0) }

    /** Each frame of the motion, which is seen at [due]. False: no other one is wanted. */
    fun frame(due: Long): Boolean {
        guarded {
            // The first frame after a pause may be late, so it is the picture that is there already, and the clock starts after it.
            if (!isAwake) {
                isAwake = true
                return@guarded draw(0.0)
            }
            val t = (due - (began ?: (startsAt ?: due).also { began = it })) / 1e9
            // Until then the resting picture stays.
            if (t < 0) return@guarded
            // The last picture stays: an empty one of its own costs a frame that nobody sees.
            if (t < length) draw(t) else end(Said.Played)
        }
        return !isOver
    }

    fun stop() = end(Said.Lost)

    private fun draw(t: Double) {
        checkNotNull(figure).draw(t)
        checkNotNull(screen).show()
    }

    private inline fun guarded(body: () -> Unit) {
        if (isOver) return
        try {
            body()
        } catch (_: PaperError) {
            end(Said.Lost)
        }
    }

    private fun end(how: Said) {
        if (isOver) return
        isOver = true
        screen?.release()
        screen = null
        figure = null
        says(how)
    }
}

/** What a layer says when it is asked to play. [None]: nobody asked it, or there is none. */
enum class PaperAnswer { Plays, Late, Failed, None }

/** What belongs to two threads, or to the screen and a thread: whoever lets go last frees it. */
internal class SharedByTwo(private val free: () -> Unit) {
    private val left = AtomicInteger(2)
    fun letGo() { if (left.decrementAndGet() == 0) free() }
}

/** What the caller of a layer may do and hears, on the main thread alone. */
internal class PaperStage(private val onReady: () -> Unit = {}, private val onEnd: (Boolean) -> Unit) {
    private enum class State { GettingReady, Ready, Playing, Over }
    private var state = State.GettingReady

    val isReady get() = state == State.Ready
    val isOver get() = state == State.Over

    fun ready() {
        if (state != State.GettingReady) return
        state = State.Ready
        onReady()
    }

    fun play(): PaperAnswer = when (state) {
        State.GettingReady -> PaperAnswer.Late
        State.Ready -> PaperAnswer.Plays.also { state = State.Playing }
        State.Playing, State.Over -> PaperAnswer.Failed
    }

    fun end(played: Boolean) {
        if (isOver) return
        state = State.Over
        onEnd(played)
    }
}
