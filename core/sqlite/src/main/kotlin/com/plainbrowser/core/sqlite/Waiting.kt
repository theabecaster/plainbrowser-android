package com.plainbrowser.core.sqlite

import java.util.concurrent.CompletableFuture
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

/**
 * Its value, whatever happens to the thread meanwhile. An interruption does not end the wait: what comes later would have no
 * owner, a connection for one. The thread stays marked as interrupted, for whoever looks next.
 */
internal fun <T> CompletableFuture<T>.getUninterruptibly(): T {
    var wasInterrupted = false
    try {
        while (true) {
            try {
                return get()
            } catch (_: InterruptedException) {
                wasInterrupted = true
            }
        }
    } finally {
        if (wasInterrupted) Thread.currentThread().interrupt()
    }
}

/**
 * Blocks until [body] returned, which an interruption does not cancel, as it does in `runBlocking`. After a suspension [body] goes
 * on wherever it is woken, so it must not block.
 */
internal fun <T> waitUninterruptibly(body: suspend () -> T): T {
    val outcome = CompletableFuture<Result<T>>()
    body.startCoroutine(Continuation(EmptyCoroutineContext) { val _ = outcome.complete(it) })
    return outcome.getUninterruptibly().getOrThrow()
}
