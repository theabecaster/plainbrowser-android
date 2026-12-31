package com.plainbrowser.ui.designsystem

import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Whether one of Plain's menus is open (DesignSystem/MenuPresence.swift). What pops up by itself, the offer of Page Appearance for one, waits while one
 * is, and never shows behind it. [PlainMenu] tells of itself, on the main thread; a wait may be dropped on any.
 */
object MenuPresence {
    private val open = java.util.IdentityHashMap<Any, Unit>()
    private val waiters = mutableListOf<Continuation<Unit>>()

    val isOpen get() = synchronized(waiters) { open.isNotEmpty() }
    internal val waiting get() = synchronized(waiters) { waiters.size }

    /** [token] stands for the menu until [ended]. */
    fun opened(token: Any) {
        synchronized(waiters) { open[token] = Unit }
    }

    /** The menu is gone. A token that never opened changes nothing. */
    fun ended(token: Any) {
        val ready = synchronized(waiters) {
            if (open.remove(token) == null || open.isNotEmpty()) return
            waiters.toList().also { waiters.clear() }
        }
        // What goes on here may open the next menu at once.
        ready.forEach { it.resume(Unit) }
    }

    /** Goes on once no menu is open, at once when none is. */
    suspend fun untilClosed() {
        suspendCancellableCoroutine { waiter ->
            val waits = synchronized(waiters) { open.isNotEmpty().also { if (it) waiters += waiter } }
            if (!waits) return@suspendCancellableCoroutine waiter.resume(Unit)
            waiter.invokeOnCancellation { synchronized(waiters) { waiters -= waiter } }
        }
    }
}
