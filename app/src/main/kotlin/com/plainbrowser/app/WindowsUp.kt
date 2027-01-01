package com.plainbrowser.app

import com.plainbrowser.core.browsercore.WindowID
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine

/** Which windows are there: resumed, for from any other Android starts nothing and does not say so, or on the screen. Main thread. */
internal class WindowsUp {
    private val up = HashSet<WindowID>()
    private val waiting = HashMap<WindowID, LinkedHashSet<CancellableContinuation<Unit>>>()

    fun isUp(window: WindowID) = window in up

    /** Returns when [window] is there, or has gone for good. */
    suspend fun until(window: WindowID) {
        if (isUp(window)) return
        suspendCancellableCoroutine { wait ->
            val line = waiting.getOrPut(window, ::LinkedHashSet)
            line += wait
            wait.invokeOnCancellation { line -= wait }
        }
    }

    fun came(window: WindowID) {
        up += window
        go(window)
    }

    fun left(window: WindowID) { up -= window }

    fun end(window: WindowID) {
        left(window)
        go(window)
    }

    private fun go(window: WindowID) = waiting.remove(window).orEmpty().toList().forEach { it.resume(Unit) }
}
