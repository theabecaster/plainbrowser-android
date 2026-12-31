package com.plainbrowser.app

import android.content.Context
import android.os.Looper
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.core.signposts.MainThreadGuard
import java.io.File

/**
 * What a restore needs, made from a bare [Context]: Android starts the backup's agent with its own `Application` class, no providers and no receivers
 * (docs/plan/01, 2.3). So nothing here may ask for `PlainApplication`, [AppServices], WorkManager or Firebase. The agent and what it does come with 04's E13.
 */
class RestoreBootstrap private constructor(private val context: Context, /** For the restore routes alone; null in a build without Messages. */ val key: RestoreKey?) {
    /** Where a restore is put together. The live store is beside it, and is not touched before the restore is whole. Reads the disk. */
    fun incoming(): File {
        MainThreadGuard.check()
        return TestIsolation.folder("restore") ?: context.noBackupFilesDir.resolve("restore")
    }

    companion object {
        fun create(context: Context, key: () -> RestoreKey? = ::restoreKey): RestoreBootstrap {
            val main = Looper.getMainLooper()
            MainThreadGuard.install { main.isCurrentThread }
            return RestoreBootstrap(context, key())
        }
    }
}
