package com.plainbrowser.core.storage

/**
 * Stands before the first look at a database: a restore that is not finished puts its files in place, or drops them, before anything opens
 * (docs/plan/04, D9). When it throws, nothing opens, and whoever asks next asks it again.
 *
 * It runs off the main thread, for every file that opens, so with nothing to restore it must cost one look at the disk.
 */
fun interface RestoreGate {
    suspend fun pass()

    companion object {
        /** Until E13 brings the backup, the manifest keeps Android from making one, so there is nothing to restore. */
        val NothingToRestore = RestoreGate { }
    }
}
