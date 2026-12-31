package com.plainbrowser.ui.designsystem

import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds

/**
 * Until when a toast, or a message's card at the top, is felt and heard. They may show together, but the later one waits for this with its haptic and
 * its words; whoever speaks takes it.
 */
class SpeechFloor internal constructor(private val now: () -> Long) {
    /** On the clock of `System.nanoTime`. */
    internal var until = now()
        private set

    internal val left get() = (until - now()).coerceAtLeast(0).nanoseconds

    fun take(duration: Duration) { until = now() + duration.inWholeNanoseconds }

    companion object {
        /** The app's one. Main thread only. */
        val shared by lazy(LazyThreadSafetyMode.NONE) { SpeechFloor(System::nanoTime) }
    }
}

/** When a toast is felt and heard. @param reads whether the phone reads its screen aloud */
internal class ToastVoice(private val floor: SpeechFloor, private val later: Later, private val reads: () -> Boolean) {
    private var takeBack: (() -> Unit)? = null
    /** What it last set the floor to. */
    private var spokeUntil: Long? = null

    val isRead get() = reads()

    /** Whoever was to speak is gone. */
    fun drop() {
        takeBack?.invoke()
        takeBack = null
    }

    /** Calls [say] now where nobody speaks but a toast: its own kind replaces what that said, as the words on screen do. Else after whoever does. */
    fun speak(words: String, say: () -> Unit) {
        drop()
        if (floor.left > Duration.ZERO && spokeUntil != floor.until) return wait(words, say)
        floor.take(if (isRead) SpeechTime.reading(words.length) else SpeechTime.moment)
        spokeUntil = floor.until
        say()
    }

    private fun wait(words: String, say: () -> Unit) {
        takeBack = later.after(floor.left) {
            takeBack = null
            speak(words, say)
        }
    }
}
