package com.plainbrowser.app

import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedStartTests {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val builds = AtomicInteger()

    @Test fun manyCallersGetOne() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val start = SharedStart(scope) { builds.incrementAndGet(); gate.await(); Any() }
        val all = List(50) { async(Dispatchers.Default) { start.get() } }
        gate.complete(Unit)
        assertEquals(1, all.awaitAll().toSet().size)
        assertEquals(1, builds.get())
        assertSame(start.get(), start.get())
    }

    @Test fun aFailureReachesAllWhoWaitAndTheNextTriesAgain() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val start = SharedStart(scope) { if (builds.incrementAndGet() == 1) { gate.await(); throw IOException("no store") } else "built" }
        val both = List(2) { async(start = CoroutineStart.UNDISPATCHED) { runCatching { start.get() }.exceptionOrNull() } }
        gate.complete(Unit)
        both.awaitAll().forEach { assertTrue("$it", it is IOException) }
        assertEquals("built", start.get())
        assertEquals(2, builds.get())
    }

    @Test fun aCallerThatGivesUpStopsOnlyItsOwnWait() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val start = SharedStart(scope) { builds.incrementAndGet(); gate.await(); "built" }
        val first = launch(start = CoroutineStart.UNDISPATCHED) { start.get() }
        val second = async(start = CoroutineStart.UNDISPATCHED) { start.get() }
        first.cancelAndJoin()
        gate.complete(Unit)
        assertEquals("built", second.await())
        assertEquals(1, builds.get())
    }

    /** Everybody has gone when it fails. The next caller must not get that old failure. */
    @Test fun aFailureNobodySawIsForgottenToo() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val failed = CompletableDeferred<Unit>()
        val start = SharedStart(scope) {
            if (builds.incrementAndGet() > 1) return@SharedStart "built"
            try { gate.await(); throw IOException("no store") } finally { failed.complete(Unit) }
        }
        launch(start = CoroutineStart.UNDISPATCHED) { start.get() }.cancelAndJoin()
        gate.complete(Unit)
        failed.await()
        withTimeout(5_000) { while (scope.coroutineContext[kotlinx.coroutines.Job]!!.children.any()) kotlinx.coroutines.yield() }
        assertEquals("built", start.get())
    }

    @Test fun aTimeLimitInsideIsAFailureNotACancellation() = runBlocking {
        val start = SharedStart(scope) { withTimeout(10) { awaitCancellation() } }
        val error = runCatching { start.get() }.exceptionOrNull()
        assertTrue("$error", error is IllegalStateException && error !is kotlinx.coroutines.CancellationException)
    }

    @Test fun aStoreThatFailsBesideTheStartEndsNothing() = runBlocking {
        val uncaught = AtomicInteger()
        val process = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, _ -> uncaught.incrementAndGet() })
        val start = SharedStart(process) { process.launchBeside { throw IOException("the disk is full") }.also { it.join() } }
        assertEquals(false, start.get().isCancelled)
        assertEquals(0, uncaught.get())
        val stopped = process.launchBeside { awaitCancellation() }
        stopped.cancelAndJoin()
        assertTrue(stopped.isCancelled)
    }

    /** Nobody else may ask in a process that Android started for a work WorkManager then puts off. */
    @Test fun aStartThatNobodyWaitsForIsTriedTwiceAndNoMore() = runBlocking {
        val uncaught = AtomicInteger()
        val process = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, _ -> uncaught.incrementAndGet() })
        val once = SharedStart(process) { if (builds.incrementAndGet() == 1) throw IOException("no store") else "built" }
        process.launchStart(once, pause = 1.milliseconds).join()
        assertEquals(2, builds.get())
        process.launchStart(once, pause = 1.milliseconds).join()
        assertEquals("one that is there is not built again", 2, builds.get())
        val never = SharedStart(process) { builds.incrementAndGet(); throw IOException("no store") }
        process.launchStart(never, pause = 1.milliseconds).join()
        assertEquals(4, builds.get())
        assertEquals(0, uncaught.get())
    }
}
