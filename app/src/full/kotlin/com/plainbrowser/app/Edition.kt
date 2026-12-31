package com.plainbrowser.app

import android.app.Application
import android.content.Context
import androidx.work.Configuration
import com.plainbrowser.engine.messages.OwedDelivery
import com.plainbrowser.engine.messages.OwedWork
import com.plainbrowser.engine.messages.RestoreKeyClient
import com.plainbrowser.engine.messagesandroid.OwedQueue
import com.plainbrowser.engine.messagesandroid.OwedWorkerFactory
import com.plainbrowser.platform.android.hasNetwork
import kotlinx.coroutines.CoroutineScope

// What the builds with Messages add to the shell. The other half of each name is in src/browser.

/**
 * WorkManager starts when somebody first asks for it, never with the process. It asks for its configuration then, also in a process that Android started for
 * a work alone. If the last process died in that work, WorkManager stops it again before it makes a worker, and gives it a wait of 30 s and more. So the core
 * starts here: its scan puts fresh work in the place of the one that waits. A start with nothing owed does not come here, or its worker needs the core anyway.
 */
abstract class EditionApplication : Application(), Configuration.Provider {
    abstract val services: AppServices

    final override val workManagerConfiguration: Configuration
        get() {
            services.startCore()
            return Configuration.Builder().setWorkerFactory(OwedWorkerFactory { services.core().edition.delivery }).build()
        }
}

/** [owed] and [delivery] are null until 05's M7.2 brings the Messages store. A receiver keeps with the one inside the other's `deliver`. */
class EditionCore internal constructor(val owed: OwedWork?, val queue: OwedQueue, val delivery: OwedDelivery?)

internal suspend fun editionCore(context: Context, process: CoroutineScope): EditionCore {
    val owed = owedWork(context)
    val queue = OwedQueue(context)
    return EditionCore(owed, queue, owed?.let { OwedDelivery(it, watched(queue, context), process) { hasNetwork(context) } })
}

internal suspend fun recover(edition: EditionCore) { edition.delivery?.let { edition.owed?.scan(it::found) } }

/** Firebase goes in here with 05's M7.3: until then there is no project to name, and nothing to start. */
internal val pushBootstrap = PushBootstrap { }

typealias RestoreKey = RestoreKeyClient

/** Made by :engine:messages, with 05's restore routes. */
internal fun restoreKey(): RestoreKey? = null
