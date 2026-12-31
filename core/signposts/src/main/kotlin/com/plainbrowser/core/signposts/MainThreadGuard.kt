package com.plainbrowser.core.signposts

/**
 * Every entry point that can block (a database call, a request, a decode, a key) calls [check] first. A debug build installs the guard
 * and stops when the caller is on the main thread. In every other build nothing is installed and the call does nothing.
 */
object MainThreadGuard {
    /** Says whether the calling thread is the main one. */
    fun interface MainThread { fun isCurrent(): Boolean }

    @Volatile private var mainThread: MainThread? = null

    /** The app and its backup agent both ask for it; the first one counts. */
    @Synchronized fun install(mainThread: MainThread) {
        if (this.mainThread == null) this.mainThread = mainThread
    }

    fun check() {
        if (mainThread?.isCurrent() == true) throw IllegalStateException("blocking work on the main thread")
    }

    internal fun uninstall() { mainThread = null }
}
