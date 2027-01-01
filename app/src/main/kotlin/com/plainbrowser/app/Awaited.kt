package com.plainbrowser.app

import android.content.ActivityNotFoundException
import com.plainbrowser.core.browsercore.WindowID
import java.util.UUID
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * What a window waits for from Android or another app. It outlives the Activity that asked: Android gives the answer to the window's next one. Main thread.
 *
 * Each request has a key of its own, under which the Activity registers for its answer. A window has one place, and that is taken until the answer has come or the window is
 * in front again without one, also when nobody waits for it any more. An answer that comes after that is nobody's.
 *
 * @param nobodys gets each answer that nobody waits for
 */
internal class Awaited<A : Any>(private val nobodys: (A) -> Unit = {}) {
    sealed interface Answer<out A> {
        class Came<A>(val it: A) : Answer<A>

        /** Nobody answers, or the place is taken. */
        data object Nobody : Answer<Nothing>

        /** No app takes it, or the one that does is closed to Plain. */
        data object NoApp : Answer<Nothing>
    }

    private class Place<A>(val key: String, var wait: CancellableContinuation<Answer<A>>?) {
        var hasLeft = false

        /** False: nobody waits. */
        fun tell(answer: Answer<A>) = wait?.takeIf { it.isActive }?.resume(answer) != null
    }

    private val places = HashMap<WindowID, Place<A>>()
    private val open = HashMap<WindowID, Set<String>>()

    /** What [window] has asked and got no answer to: its next Activity registers for each. */
    fun open(window: WindowID): Set<String> = open[window].orEmpty()

    /** @param ask gets the key. Another process may still owe an answer, so it is never one of before. */
    suspend fun answer(window: WindowID, ask: (String) -> Unit): Answer<A> = if (window in places) Answer.Nobody else suspendCancellableCoroutine { wait ->
        val place = Place(UUID.randomUUID().toString(), wait)
        places[window] = place
        wait.invokeOnCancellation { place.wait = null }
        open[window] = open(window) + place.key
        try { ask(place.key) } catch (error: RuntimeException) {
            places -= window
            open[window] = open(window) - place.key
            // Too much for Android to carry comes as a bare RuntimeException.
            val _ = place.tell(if (error is ActivityNotFoundException || error is SecurityException) Answer.NoApp else Answer.Nobody)
        }
    }

    fun came(window: WindowID, key: String, answer: A) {
        open[window] = open(window) - key
        val place = places[window]?.takeIf { it.key == key }
        if (place != null) places -= window
        if (place?.tell(Answer.Came(answer)) != true) nobodys(answer)
    }

    /** The window is not in front any more: what it asked for is, or something else. */
    fun left(window: WindowID) { places[window]?.hasLeft = true }

    /** The window is in front again, and by then Android has given it every answer that there is. */
    fun back(window: WindowID) { if (places[window]?.hasLeft == true) free(window) }

    /** The window has gone for good. */
    fun end(window: WindowID) {
        open -= window
        free(window)
    }

    private fun free(window: WindowID) { val _ = places.remove(window)?.tell(Answer.Nobody) }
}
