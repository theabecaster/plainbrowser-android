package com.plainbrowser.app

import android.app.Application
import android.content.Context
import kotlinx.coroutines.CoroutineScope

// The browser alone: no Messages, no push and no work that runs without a window. The other half of each name is in src/full.

abstract class EditionApplication : Application() {
    abstract val services: AppServices
}

class EditionCore internal constructor()

@Suppress("UNUSED_PARAMETER")
internal suspend fun editionCore(context: Context, process: CoroutineScope) = EditionCore()

internal suspend fun recover(@Suppress("UNUSED_PARAMETER") edition: EditionCore) = Unit

internal val pushBootstrap = PushBootstrap { }

typealias RestoreKey = Nothing

internal fun restoreKey(): RestoreKey? = null
