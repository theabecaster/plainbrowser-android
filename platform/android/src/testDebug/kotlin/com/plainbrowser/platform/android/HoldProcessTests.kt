package com.plainbrowser.platform.android

import java.io.IOException
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.measureTime
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HoldProcessTests {
    private val seen = Collections.synchronizedList(mutableListOf<String>())

    private fun hold(tooLate: suspend () -> Unit = { seen += "too late" }, onFinish: () -> Unit = {}, keeping: Keeping = Keeping(), work: suspend (Keeping) -> Unit) = measureTime {
        // A hold that waits for ever fails here, and does not keep the tests.
        runBlocking { withTimeout(10_000.milliseconds) { hold(300.milliseconds, 200.milliseconds, tooLate, work, keeping) { seen += "finish"; onFinish() } } }
    }

    @Test fun finishComesAfterTheWork() {
        hold { yield(); seen += "work" }
        assertEquals(listOf("work", "finish"), seen)
    }

    @Test fun aFailureIsSaidAndFinished() {
        hold { throw IOException("no store") }
        assertEquals(listOf("too late", "finish"), seen)
    }

    @Test fun aSlowWorkIsStoppedAndSaid() {
        hold { awaitCancellation() }
        assertEquals(listOf("too late", "finish"), seen)
    }

    /** A commit that was under way when the time was up: it counts, so nobody may say that it failed. */
    @Test fun whatWasDoneAfterAllIsNotAFailure() {
        hold { keeping -> keeping.mayKeep(); try { awaitCancellation() } catch (_: CancellationException) { seen += "work" } }
        assertEquals(listOf("work", "finish"), seen)
    }

    /** Nobody knows yet how it ends, so nobody says that it failed: they would write it again, and both would be sent. */
    @Test fun aCommitThatEndsAfterAllIsNeverCalledAFailure() {
        val end = CompletableDeferred<Unit>()
        hold(onFinish = { end.complete(Unit) }) { keeping ->
            assertTrue(keeping.mayKeep())
            withContext(NonCancellable) { end.await() }
            keeping.kept(); seen += "kept"
        }
        assertEquals(listOf("finish", "kept"), seen)
    }

    /** The commit ends just between the two looks at it. */
    @Test fun aCommitThatEndsWhileItIsLookedAtIsNotAFailure() {
        val end = CompletableDeferred<Unit>()
        val job = CompletableDeferred<Job>()
        val keeping = object : Keeping() {
            override val isKept: Boolean get() {
                val before = super.isKept
                end.complete(Unit)
                runBlocking { job.await().join() }
                return before
            }
        }
        hold(keeping = keeping) {
            job.complete(currentCoroutineContext().job)
            assertTrue(keeping.mayKeep())
            withContext(NonCancellable) { end.await() }
            keeping.kept()
        }
        assertEquals(listOf("finish"), seen)
    }

    @Test fun aSlowCommitThatFailsIsSaidThen() {
        val end = CompletableDeferred<Unit>()
        hold(onFinish = { end.complete(Unit) }) { keeping ->
            assertTrue(keeping.mayKeep())
            withContext(NonCancellable) { end.await() }
            throw IOException("full")
        }
        assertEquals(listOf("finish", "too late"), seen)
    }

    @Test fun whatWasSaidToHaveFailedIsNotStoredLater() {
        val end = CompletableDeferred<Unit>()
        val mayKeep = CompletableDeferred<Boolean>()
        hold(onFinish = { end.complete(Unit) }) { keeping -> withContext(NonCancellable) { end.await() }; mayKeep.complete(keeping.mayKeep()); keeping.kept() }
        assertEquals(listOf("too late", "finish"), seen)
        assertEquals(false, runBlocking { mayKeep.await() })
    }

    /** The reply is stored, and then the work for it cannot be asked for. */
    @Test fun whatFailsAfterItWasStoredIsNotTheirLoss() {
        hold { keeping -> keeping.kept(); throw IOException("no WorkManager") }
        hold { keeping -> keeping.kept(); awaitCancellation() }
        assertEquals(listOf("finish", "finish"), seen)
    }

    @Suppress("BlockingMethodInNonBlockingContext")
    @Test fun codeThatDoesNotListenKeepsNobody() {
        val never = CountDownLatch(1)
        val took = hold(tooLate = { seen += "too late"; never.await(3, TimeUnit.SECONDS) }) { never.await(3, TimeUnit.SECONDS) }
        never.countDown()
        assertEquals(listOf("too late", "finish"), seen)
        assertTrue("$took", took < 2_000.milliseconds)
    }

    @Test fun theWholeStaysInsideAndroidsTen() = assertTrue(receiverLimit + receiverRest * 2 < 10_000.milliseconds)
}
