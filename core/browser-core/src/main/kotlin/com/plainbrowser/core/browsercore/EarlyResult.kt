package com.plainbrowser.core.browsercore

import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.time.Duration

/** Something that another thread is getting while the first frame is made: the frame takes it if it is there in time and goes without it otherwise. Null is an answer too. */
class EarlyResult<T : Any> {
    private val answer = CompletableFuture<T?>()

    /** From the thread that worked for it, once. */
    fun give(value: T?) { val _ = answer.complete(value) }

    /** The answer, waited for at most [limit]. Null when it has none or it is not there. */
    fun take(limit: Duration): T? = try {
        answer.get(limit.inWholeNanoseconds, TimeUnit.NANOSECONDS)
    } catch (_: TimeoutException) {
        null
    }

    /** For who went without it: [act] runs once it is there, on the thread that gives it, or here at once. */
    fun whenThere(act: (T?) -> Unit) { val _ = answer.thenAccept(act) }
}
