package com.plainbrowser.ui.feature.sheets

import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.resume
import kotlin.time.Duration
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Delay
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.Runnable

/**
 * In place of the main thread: all work runs at once on the thread of the test, and a pause ends when the test says so. With `Dispatchers.Unconfined` what comes
 * after a pause runs on the coroutines' own timer thread, beside the test, and a model is made for one thread.
 */
@OptIn(InternalCoroutinesApi::class)
internal class TestTime : CoroutineDispatcher(), Delay {
    private class Pause(val end: Long, val work: CancellableContinuation<Unit>)
    private val thread = Thread.currentThread()
    private val pauses = ArrayList<Pause>()
    private var now = 0L

    override fun isDispatchNeeded(context: CoroutineContext) = false
    override fun dispatch(context: CoroutineContext, block: Runnable) = error("nothing is dispatched")

    override fun scheduleResumeAfterDelay(timeMillis: Long, continuation: CancellableContinuation<Unit>) {
        check(Thread.currentThread() === thread) { "a model has one thread" }
        pauses += Pause(now + timeMillis, continuation)
    }

    /** Ends the pauses of this time in their order, those too that begin meanwhile. */
    fun passes(time: Duration) {
        val end = now + time.inWholeMilliseconds
        while (true) {
            val next = pauses.filter { it.end <= end }.minByOrNull { it.end } ?: break
            pauses -= next
            now = next.end
            if (next.work.isActive) next.work.resume(Unit)
        }
        now = end
    }
}
