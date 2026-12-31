package com.plainbrowser.core.sqlite

import com.plainbrowser.core.sqlitenative.SQLiteNative
import kotlin.concurrent.thread

/**
 * Loads SQLite's library on a thread of its own, so that the first connection finds it. Returns at once, on any thread. Whoever opens a
 * connection meanwhile waits for it, and hears of a library that cannot be loaded: here nobody does.
 *
 * It begins with [SQLiteNative], as a connection does, and not with the loader. The library looks that class up while it loads. A thread
 * that has the loader's lock and a connection that has the class's would wait for each other for good.
 */
fun loadSQLiteEarly() {
    val _ = thread(name = "sqlite-library", isDaemon = true) { val _ = runCatching { SQLiteNative.version() } }
}
