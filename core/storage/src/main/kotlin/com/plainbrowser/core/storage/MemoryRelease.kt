package com.plainbrowser.core.storage

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Frees the databases' memory when the system asks for it or the app leaves the screen. This module does not know Android, so the app calls
 * [request] (`:platform:android`). What asks while a release runs gets one more after it, however often it asked.
 */
class MemoryRelease(private val release: suspend () -> Unit) {
    constructor(databases: Databases) : this(databases::releaseMemory)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Guards what follows. */
    private val lock = Any()
    private var running: Job? = null
    private var again = false

    /** The release under way, for tests. */
    internal val current: Job? get() = synchronized(lock) { running }

    /** From any thread, and it returns at once. */
    fun request() = synchronized(lock) {
        if (running != null) again = true else running = scope.launch { run() }
    }

    private suspend fun run() {
        try {
            do release() while (goesOn())
        } catch (error: Throwable) {
            synchronized(lock) { running = null }
            throw error
        }
    }

    private fun goesOn(): Boolean = synchronized(lock) {
        again.also {
            again = false
            if (!it) running = null
        }
    }
}
