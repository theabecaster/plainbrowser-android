package com.plainbrowser.core.browsercore

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TestTimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout

/**
 * Key presses that meet on two threads, and what a request may do to the thread that asked. On the iPhone the client is an actor, so these orders
 * can't come up there. Every order is made with gates: nothing here waits for a time to pass, and a gate that nobody opens fails the test.
 */
@Timeout(120)
@OptIn(ExperimentalCoroutinesApi::class)
class SuggestionOrderTests {
    /** Holds whoever comes until it is opened. [gaveUp]: nobody opened it, so the test's thread was held up itself. */
    private class Gate {
        private val open = CountDownLatch(1)
        private val reached = CountDownLatch(1)
        val gaveUp = AtomicBoolean()
        fun hold() {
            reached.countDown()
            if (!open.await(10, TimeUnit.SECONDS)) gaveUp.set(true)
        }
        fun awaitSomebody() = expect(reached.await(10, TimeUnit.SECONDS), "nobody came to the gate")
        fun open() = open.countDown()
    }

    private val apart = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private fun client(http: HttpLoader, scope: CoroutineScope, timeout: Duration = 1.minutes) = SuggestionClient(http, scope, TestTimeSource(), timeout)

    // An older key press never overtakes a newer one

    /** The call for "git" is held after it began; [newer] comes and goes; then the first call goes on. */
    private fun overtaken(http: FakeHttp, before: suspend (SuggestionClient) -> Unit = {}, newer: suspend (SuggestionClient) -> Unit): Deferred<List<String>> = runBlocking {
        val client = suggestionClient(http)
        before(client)
        val gate = Gate()
        val isFirst = AtomicBoolean(true)
        client.whileClassifying = { if (isFirst.getAndSet(false)) gate.hold() }
        val older = apart.async { client.suggestions("git", SearchEngine.google) }
        gate.awaitSomebody()
        newer(client)
        gate.open()
        older.join()
        expect(!gate.gaveUp.get(), "the newer call waited for the older one")
        older
    }

    @Test fun anOlderKeyPressAsksNobodyAfterAnAddress() {
        val http = FakeHttp.ok(SuggestionFixtures.google)
        val older = overtaken(http) { expect(it.suggestions("github.com", SearchEngine.google).isEmpty()) }
        expect(older.getCompletionExceptionOrNull() is CancellationException, "${older.getCompletionExceptionOrNull()}")
        assertEquals(emptyList<String>(), http.urls)
    }

    @Test fun anOlderKeyPressDoesNotEndANewerRequest() {
        val http = FakeHttp.ok(SuggestionFixtures.google)
        var answer = emptyList<String>()
        val older = overtaken(http) { answer = it.suggestions("github", SearchEngine.google) }
        expect(answer.isNotEmpty())
        expect(older.getCompletionExceptionOrNull() is CancellationException)
        assertEquals(1, http.requests.size)
    }

    @Test fun anOlderKeyPressDoesNotShowAKeptAnswer() {
        val http = FakeHttp.ok(SuggestionFixtures.google)
        val older = overtaken(http, before = { it.suggestions("git", SearchEngine.google) }) { it.suggestions("github.com", SearchEngine.google) }
        expect(older.getCompletionExceptionOrNull() is CancellationException, "it showed a kept answer")
    }

    @Test fun aClosedFieldAsksNobody() {
        val http = FakeHttp.ok(SuggestionFixtures.google)
        val older = overtaken(http) { it.cancel() }
        expect(older.getCompletionExceptionOrNull() is CancellationException)
        assertEquals(emptyList<String>(), http.urls)
    }

    /** A thread that does its work only when the test says so, as the main thread does when it is busy. */
    private class ByHand : CoroutineDispatcher() {
        private val waiting = LinkedBlockingQueue<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) = waiting.put(block)
        fun next(): Runnable? = waiting.poll(10, TimeUnit.SECONDS)
        fun runNext() = need(next()).run()
        fun runUntil(isDone: () -> Boolean) { while (!isDone()) runNext() }
    }

    /** The answer is there, but the thread that waits for it gets to it only after the next key press. */
    @Test fun anAnswerIsNotShownAfterANewerKeyPress() {
        // An answer that is there before anybody waits for it takes no way back to the busy thread.
        val isAwaited = CompletableDeferred<Unit>()
        val http = FakeHttp { isAwaited.await(); HttpAnswer(200, SuggestionFixtures.google.toByteArray(), "utf-8") }
        val client = suggestionClient(http)
        val busy = ByHand()
        val older = CoroutineScope(SupervisorJob() + busy).async { client.suggestions("swift", SearchEngine.google) }
        busy.runNext()
        isAwaited.complete(Unit)
        // The answer's way back to the busy thread.
        val answer = need(busy.next())
        expect(runBlocking { client.suggestions("github.com", SearchEngine.google) }.isEmpty())
        answer.run()
        busy.runUntil { older.isCompleted }
        expect(older.getCompletionExceptionOrNull() is CancellationException, "it showed an answer for text that is gone")
        expect(client.cachedSuggestions("swift", SearchEngine.google).isEmpty())
    }

    // A failed request is over with its call

    @Test fun aFailureLeavesTheNextKeyPressItsRequest() = runBlocking<Unit> {
        for (failure in listOf<() -> HttpAnswer>({ HttpAnswer(503, ByteArray(0), null) }, { throw IOException("no route") })) {
            val parent = Job()
            val http = FakeHttp { if (it.url.endsWith("q=a")) failure() else HttpAnswer(200, "[\"ab\",[\"abc\"]]".toByteArray(), null) }
            val client = client(http, CoroutineScope(parent + Dispatchers.Default))
            val thrown = runCatching { client.suggestions("a", SearchEngine.google) }.exceptionOrNull()
            expect(thrown is SuggestionException.BadStatus || thrown is IOException, "$thrown")
            assertEquals(listOf("abc"), runCatching { client.suggestions("ab", SearchEngine.google) }.getOrNull())
            expect(parent.isActive, "the failure ended the app's scope")
            // Nothing of the client's is left to wait for.
            assertEquals(0, parent.children.count())
        }
    }

    /** The scope decides how long requests live: with it they end. */
    @Test fun aRequestEndsWithItsScope() = runBlocking<Unit> {
        val parent = Job()
        val asked = CountDownLatch(1)
        val stopped = CountDownLatch(1)
        val http = FakeHttp { suspendCancellableCoroutine { call -> call.invokeOnCancellation { stopped.countDown() }; asked.countDown() } }
        val call = apart.async { client(http, CoroutineScope(parent + Dispatchers.Default)).suggestions("a", SearchEngine.google) }
        expect(asked.await(10, TimeUnit.SECONDS))
        parent.cancel()
        expect(stopped.await(10, TimeUnit.SECONDS), "the request goes on")
        call.join()
        expect(call.getCompletionExceptionOrNull() is CancellationException)
    }

    // The thread that asks never loads, whatever dispatcher the app gives

    /** The loader holds its thread until the test opens the gate, after the call: only the deadline can have ended it. */
    @Test fun theDeadlineCountsBeforeTheLoaderRuns() {
        val gate = Gate()
        val http = FakeHttp { gate.hold(); HttpAnswer(200, "[\"a\",[\"apple\"]]".toByteArray(), null) }
        val client = client(http, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), timeout = 50.milliseconds)
        assertThrows(SuggestionException.TimedOut::class.java) { runBlocking { client.suggestions("a", SearchEngine.google) } }
        expect(!gate.gaveUp.get(), "the call waited for the loader")
        gate.open()
    }

    @Test fun theLoaderNeverRunsOnTheThreadThatAsks() = runBlocking<Unit> {
        val loaders = ArrayList<Thread>()
        val http = FakeHttp { synchronized(loaders) { loaders += Thread.currentThread() }; HttpAnswer(200, SuggestionFixtures.google.toByteArray(), null) }
        for (dispatcher in listOf(Dispatchers.Unconfined, coroutineContext[ContinuationInterceptor]!!)) {
            val client = client(http, CoroutineScope(SupervisorJob() + dispatcher))
            need(client.preconnect(SearchEngine.google)).join()
            client.suggestions("swift", SearchEngine.google)
        }
        assertEquals(4, loaders.size)
        expect(loaders.none { it === Thread.currentThread() }, "a loader ran on the caller's thread")
    }

    /** While a loader holds its thread, the field asks for kept answers, warms the connection and closes. */
    @Test fun nobodyWaitsForALoader() {
        val gate = Gate()
        val http = FakeHttp { gate.hold(); HttpAnswer(200, SuggestionFixtures.google.toByteArray(), null) }
        val client = client(http, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        val call = apart.async { client.suggestions("swift", SearchEngine.google) }
        gate.awaitSomebody()
        expect(client.cachedSuggestions("swift", SearchEngine.google).isEmpty())
        val warming = client.preconnect(SearchEngine.kagi)
        client.cancel()
        expect(!gate.gaveUp.get(), "the caller waited behind the loader")
        gate.open()
        runBlocking { call.join(); warming?.join() }
    }

    /** A loader that is slow to stop holds up nobody but the one who stops it. */
    @Test fun nobodyWaitsForALoaderThatStops() {
        val gate = Gate()
        val asked = CountDownLatch(1)
        val http = FakeHttp { request ->
            if (request.url.endsWith("q=s")) suspendCancellableCoroutine<Unit> { call -> call.invokeOnCancellation { gate.hold() }; asked.countDown() }
            HttpAnswer(200, SuggestionFixtures.google.toByteArray(), null)
        }
        val client = suggestionClient(http)
        val first = apart.async { client.suggestions("s", SearchEngine.google) }
        expect(asked.await(10, TimeUnit.SECONDS))
        val second = apart.async { client.suggestions("sw", SearchEngine.google) }
        gate.awaitSomebody()
        expect(client.cachedSuggestions("swift", SearchEngine.google).isEmpty())
        expect(!gate.gaveUp.get(), "the caller waited behind the loader")
        gate.open()
        runBlocking {
            assertEquals("swift ui", second.await().first())
            first.join()
        }
    }

    /** The deadline of warming the connection holds too, and it leaves nothing behind. */
    @Test fun warmingEndsAtItsDeadline() {
        val gate = Gate()
        val seen = AtomicReference<Thread>()
        val http = FakeHttp { seen.set(Thread.currentThread()); gate.hold(); HttpAnswer(200, ByteArray(0), null) }
        val warming = need(client(http, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), timeout = 50.milliseconds).preconnect(SearchEngine.google))
        runBlocking { warming.join() }
        expect(!gate.gaveUp.get(), "it waited for the loader")
        expect(seen.get() !== Thread.currentThread())
        gate.open()
    }

    @Test fun warmingStopsItsLoader() {
        val stopped = CountDownLatch(1)
        val http = FakeHttp { suspendCancellableCoroutine { call -> call.invokeOnCancellation { stopped.countDown() } } }
        val warming = need(client(http, CoroutineScope(SupervisorJob() + Dispatchers.Default), timeout = 50.milliseconds).preconnect(SearchEngine.google))
        runBlocking { warming.join() }
        expect(stopped.await(10, TimeUnit.SECONDS), "the loader goes on")
    }
}
