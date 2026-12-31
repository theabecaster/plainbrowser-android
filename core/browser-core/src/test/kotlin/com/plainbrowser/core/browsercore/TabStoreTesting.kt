package com.plainbrowser.core.browsercore

import java.util.UUID
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import org.junit.jupiter.api.Assertions.assertTrue

// What the tab store's suites share (Swift: Support/TabStoreFixtures.swift).

/** A clock the test moves by hand. */
class TestClock {
    var now: Instant = Instant.fromEpochSeconds(1_778_307_200) // Swift's 800,000,000 seconds after 2001
        private set

    fun advance(by: Duration) {
        now += by
    }

    fun advance(seconds: Int) = advance(seconds.seconds)
}

/** Records what `TabStore` hands to persistence. */
class RecordingPersistence : TabPersistence {
    val recorded = mutableListOf<TabChange>()
    val lastSession: TabSession? get() = recorded.filterIsInstance<TabChange.Session>().lastOrNull()?.session

    /** Each step, and the tabs that ended with it. */
    val steps = mutableListOf<Pair<List<TabChange>, Set<TabID>>>()

    override fun enqueue(changes: List<TabChange>, ended: Set<TabID>) {
        recorded += changes
        steps += changes to ended
    }

    override suspend fun flush() = Unit
}

/** What every tab store suite starts with. JUnit makes a new one for each test, as Swift does. */
abstract class TabStoreTesting {
    val clock = TestClock()
    val persistence = RecordingPersistence()

    fun makeStore(session: TabSession = TabSession.empty) = TabStore(session, persistence, now = { clock.now })

    fun url(name: String) = "https://$name.example/"

    /** Runs the pass to its end: with no other thread to wait for, it never suspends. */
    fun TabStore.archiveIdleTabs(after: ArchiveAfter, room: Int = Int.MAX_VALUE): List<TabID> = finished { archiveIdle(after, room) }
}

fun newID(): UUID = UUID.randomUUID()

fun expect(holds: Boolean, message: String = "") = assertTrue(holds, message)

fun <T : Any> need(value: T?): T = checkNotNull(value) { "a value the test needs is missing" }

fun <T> setOfAll(items: Iterable<T>): Set<T> = items.toSet()

/** The result of a suspending call that ends before it returns. */
fun <T> finished(block: suspend () -> T): T {
    var result: Result<T>? = null
    block.startCoroutine(Continuation(EmptyCoroutineContext) { result = it })
    return checkNotNull(result) { "the call is still waiting" }.getOrThrow()
}
