package com.plainbrowser.platform.android

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Android gives a receiver about ten seconds. What has not begun to be stored by now is said to have failed, while there is still time to say so. */
internal val receiverLimit = 8.seconds
/** For a commit that is under way when the time is up: only when it has ended is it known whether it holds. Then for saying so. */
internal val receiverRest = 0.5.seconds

private val receivers = CoroutineScope(SupervisorJob() + Dispatchers.Default)

/**
 * A receiver whose work outlives `onReceive`. Android keeps the process until [receive] has ended, for 8 s at most.
 *
 * `onReceive` runs on the main thread, where one touch of the disk ends a debug build and delays every other start; asking a context for `filesDir` is one.
 * So it is closed here, and all that a receiver does runs elsewhere. The lint `sourceRules` lets no receiver of ours extend Android's class directly.
 */
abstract class HeldReceiver : BroadcastReceiver() {
    /**
     * Asks [keeping] inside the transaction that stores what matters, and tells it when that is done: what fails after it is not the person's loss, since the
     * next start of Plain finds it.
     */
    protected abstract suspend fun receive(app: Context, intent: Intent, keeping: Keeping)

    /** Nothing was stored, and nothing will be: says so to the person. They may write it again, so this is never said of what might still be sent. */
    protected abstract suspend fun tooLate(app: Context, intent: Intent)

    final override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val pending = goAsync()
        receivers.launch { hold(receiverLimit, receiverRest, { tooLate(app, intent) }, { keeping -> receive(app, intent, keeping) }, finish = pending::finish) }
    }
}

/**
 * The one decision whether something is kept: by a transaction that began in time, or not at all. Without it a slow commit could still hold after the person was
 * told that it failed; they write it again, and it is sent twice under two ids.
 */
open class Keeping {
    private enum class State { OPEN, BEGUN, KEPT, EXPIRED }
    private val state = AtomicReference(State.OPEN)

    /** Asked inside the transaction, before it writes. False: the time was up, and the person hears that it failed. */
    fun mayKeep(): Boolean = state.compareAndSet(State.OPEN, State.BEGUN) || state.get() != State.EXPIRED

    /** The transaction has ended well, or there was nothing to keep. */
    fun kept() { state.updateAndGet { if (it == State.EXPIRED) it else State.KEPT } }

    internal open val isKept get() = state.get() == State.KEPT

    /** True: nothing has begun to be stored, and from now on nothing will. */
    internal fun expire() = state.compareAndSet(State.OPEN, State.EXPIRED) || state.get() == State.EXPIRED
}

/** [finish] is called once, whatever happens. */
internal suspend fun hold(limit: Duration, rest: Duration, tooLate: suspend () -> Unit, work: suspend (Keeping) -> Unit, keeping: Keeping = Keeping(), finish: () -> Unit) {
    // Each in a job of its own: code that does not listen to a cancellation must not keep the receiver.
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    // A cancelled job counts as cancelled also when its work was done, so that is noted here.
    val working = scope.async { work(keeping); keeping.kept() }
    try {
        withTimeoutOrNull(limit) { working.join() }
        val isExpired = keeping.expire()
        working.cancel()
        if (!isExpired) withTimeoutOrNull(rest) { working.join() }
        // In this order: a commit may end between the two looks, and then it is not known yet.
        val hasEnded = working.isCompleted
        if (keeping.isKept) return
        if (isExpired || hasEnded) {
            val saying = scope.async { tooLate() }
            withTimeoutOrNull(rest) { saying.join() } ?: saying.cancel()
            return
        }
    } finally {
        finish()
    }
    // The commit is still under way, and nobody knows how it ends. Android has its receiver back. What the store says in the end is what the person hears.
    working.join()
    if (!keeping.isKept) tooLate()
}
