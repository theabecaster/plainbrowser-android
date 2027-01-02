package com.plainbrowser.app

import com.plainbrowser.core.browsercore.WindowID
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine

/** What another app gave for a private tab waits here while the private tabs are locked: leaving them still takes it back. Main thread. */
internal class BehindLock(private val isLocked: () -> Boolean) {
    private val waiting = HashMap<WindowID, LinkedHashSet<CancellableContinuation<Boolean>>>()

    /** Returns when the page may have it. False: the person left the private tabs from the locked screen of [window]. */
    suspend fun mayPass(window: WindowID): Boolean = !isLocked() || suspendCancellableCoroutine { wait ->
        val line = waiting.getOrPut(window, ::LinkedHashSet)
        line += wait
        wait.invokeOnCancellation {
            line -= wait
            if (line.isEmpty()) waiting.remove(window, line)
        }
    }

    /** The same, with [meanwhile] done by then. It waits from the start: who leaves during that takes it back too. */
    suspend fun mayPass(window: WindowID, meanwhile: suspend () -> Unit): Boolean = coroutineScope {
        val _ = launch { meanwhile() }
        mayPass(window)
    }

    fun opened() = waiting.keys.toList().forEach { go(it, true) }
    fun left(window: WindowID) = go(window, false)
    private fun go(window: WindowID, passes: Boolean) = waiting.remove(window).orEmpty().toList().forEach { it.resume(passes) }
}
