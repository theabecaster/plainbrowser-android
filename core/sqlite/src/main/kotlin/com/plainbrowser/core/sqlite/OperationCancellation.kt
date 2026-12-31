package com.plainbrowser.core.sqlite

import com.plainbrowser.core.sqlitenative.SQLiteNative
import kotlin.coroutines.cancellation.CancellationException

/**
 * The cancellation of one operation. Once set it stays set for the rest of the operation.
 *
 * The interrupt is sent under the same lock as [install] and [uninstall]. So once [uninstall] returned, no late cancel
 * reaches the next operation on the connection, or a connection that was closed.
 */
internal class OperationCancellation {
    private val lock = Any()
    private var connection = 0L
    private var suppressed = 0

    /** Read without the lock, since it is nearly always false. */
    @Volatile
    private var isCancelled = false

    /** From any thread. */
    fun cancel() = synchronized(lock) {
        isCancelled = true
        if (suppressed == 0 && connection != 0L) SQLiteNative.interrupt(connection)
    }

    /** Before the connection is touched. Throws when the operation was cancelled before its turn. */
    fun install(handle: Long) = synchronized(lock) {
        if (isCancelled) throw CancellationException("cancelled before its turn")
        connection = handle
    }

    fun uninstall() = synchronized(lock) { connection = 0 }

    /** Cancelled, and not inside [suppressing]. */
    val interruptsNow: Boolean
        get() = isCancelled && synchronized(lock) { suppressed == 0 }

    /** Inside [body] no interrupt is sent and no statement stops because of the cancel, which stays set. */
    inline fun <T> suppressing(body: () -> T): T {
        synchronized(lock) { suppressed++ }
        try {
            return body()
        } finally {
            synchronized(lock) { suppressed-- }
        }
    }
}
