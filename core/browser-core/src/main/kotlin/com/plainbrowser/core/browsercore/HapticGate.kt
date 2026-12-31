package com.plainbrowser.core.browsercore

import kotlin.time.Duration

/**
 * Which haptics are played at all, for kinds and for each tap of a figure: two for one moment are the first one, a refusal comes at most once a second, and
 * none come where [withoutFeedback] says so. The gate of the iPhone's `Haptic`. One for the app, on the main thread. [now] is any clock that only goes on.
 */
class HapticGate(private val minimumGap: Duration = FixedChoices.hapticMinimumGap, private val nothingThereGap: Duration = FixedChoices.hapticNothingThereGap, private val now: () -> Duration) {
    private var suppressed = 0
    private var last = -Duration.INFINITE
    private var lastNothingThere = -Duration.INFINITE
    private var observer: ((HapticKind) -> Unit)? = null

    /** Hears every play that passed, in order: UI tests. */
    var recorder: ((HapticKind) -> Unit)? = null

    /** Hears what the recorder hears: the intro's haptic music makes room for a tap. There is one, the newest. @return ends it, and never a newer one */
    fun observe(heard: (HapticKind) -> Unit): () -> Unit {
        // An object of its own, so that the same function given twice is two.
        val mine = { kind: HapticKind -> heard(kind) }
        observer = mine
        return { if (observer === mine) observer = null }
    }

    /** What a motion does later decides with this when it begins. */
    val isSuppressed get() = suppressed > 0

    /** Nothing is felt of what [body] does: a key command, an action of TalkBack that goes a gesture's way, state that comes back. */
    fun <T> withoutFeedback(body: () -> T): T {
        suppressed++
        try { return body() } finally { suppressed-- }
    }

    fun admits(kind: HapticKind): Boolean {
        val time = now()
        if (isSuppressed || time - last < minimumGap) return false
        if (kind == HapticKind.NothingThere) {
            if (time - lastNothingThere < nothingThereGap) return false
            lastNothingThere = time
        }
        last = time
        recorder?.invoke(kind)
        observer?.invoke(kind)
        return true
    }
}
