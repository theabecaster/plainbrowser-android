package com.plainbrowser.core.sqlite

import java.io.File
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Reads a database of Plain's own that nobody has open, here or in another process: no lock is taken and none is asked for. No byte of it changes, no file comes or goes beside it, and nothing
 * needs room on the disk or the right to write. What a log holds that a process left when it died counts. No migration runs. The journal of a file that was never in WAL mode does not count.
 *
 * @throws DatabaseException the file cannot be read now, is damaged, or [body] fails
 */
suspend fun <T> readAtRest(file: File, body: (Database) -> T): T {
    val connection = SerialConnection.open { Connection.open(file.path, ConnectionRole.AT_REST, onCallbackFailure = { throw it }, prepare = {}) }
    try {
        return connection.run(OperationKind.READ, body = body)
    } finally {
        withContext(NonCancellable) { connection.onView { it.close() } }
    }
}
