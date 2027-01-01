package com.plainbrowser.engine.web

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class HostLookupTests {
    @Test fun onlyWhatIsThereComesBack() = runBlocking {
        val asked = AtomicInteger()
        val lookup = HostLookup {
            asked.incrementAndGet()
            it.startsWith("there")
        }
        assertEquals(setOf("there.example", "there.org"), lookup.resolving(listOf("there.example", "gone.example", "there.org", "there.example"), 30.seconds))
        assertEquals(3, asked.get(), "each name once")
        assertEquals(emptySet<String>(), lookup.resolving(emptyList(), 30.seconds))
    }

    /** Each waits for the other: one after the other would never end. */
    @Test fun allAreAskedAtOnce() = runBlocking {
        val both = CyclicBarrier(2)
        assertEquals(setOf("a.example", "b.example"), HostLookup { both.await() >= 0 }.resolving(listOf("a.example", "b.example"), 30.seconds))
    }

    @Test fun whoAnswersLateIsNotThereAndHoldsNobodyUp() = runBlocking {
        val end = CountDownLatch(1)
        try {
            assertEquals(setOf("quick.example"), HostLookup { host -> if (host == "slow.example") end.await(); true }.resolving(listOf("slow.example", "quick.example"), 200.milliseconds))
        } finally { end.countDown() }
    }

    /** One thread, and a name that holds it: the others wait for their turn. */
    private class Busy : AutoCloseable {
        private val thread = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        private val end = CountDownLatch(1)
        val begun = CompletableDeferred<Unit>()
        val asked = CopyOnWriteArrayList<String>()
        val lookup = HostLookup(thread) { host ->
            asked += host
            if (host == "slow.example" && begun.complete(Unit)) end.await()
            true
        }
        fun goesOn() = end.countDown()
        override fun close() {
            goesOn()
            thread.close()
        }
    }

    @Test fun whatHasNotBegunGoesWithWhoeverAsked() = runBlocking {
        Busy().use { busy ->
            val gone = launch { busy.lookup.resolving(listOf("slow.example", "gone.example", "shared.example"), 30.seconds) }
            busy.begun.await()
            val stays = async { busy.lookup.resolving(listOf("shared.example", "last.example"), 30.seconds) }
            assertEquals(emptySet<String>(), busy.lookup.resolving(listOf("late.example"), 50.milliseconds))
            gone.cancelAndJoin()
            busy.goesOn()
            assertEquals(setOf("shared.example", "last.example"), stays.await())
            assertEquals(listOf("slow.example", "shared.example", "last.example"), busy.asked)
            assertEquals(setOf("gone.example"), busy.lookup.resolving(listOf("gone.example"), 30.seconds), "it may be wanted again")
        }
    }

    @Test fun aNameThatIsBeingAskedForIsNotAskedForTwice() = runBlocking {
        Busy().use { busy ->
            val gone = launch { busy.lookup.resolving(listOf("slow.example"), 30.seconds) }
            busy.begun.await()
            gone.cancelAndJoin()
            // Unconfined: it waits for the name before the next line.
            val next = async(Dispatchers.Unconfined) { busy.lookup.resolving(listOf("slow.example"), 30.seconds) }
            busy.goesOn()
            assertEquals(setOf("slow.example"), next.await())
            assertEquals(1, busy.asked.size)
            busy.lookup.resolving(listOf("slow.example"), 30.seconds)
            assertEquals(2, busy.asked.size, "nothing is remembered")
        }
    }
}
