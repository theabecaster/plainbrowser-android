package com.plainbrowser.core.browsercore

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** Short titles: the cache and the model's queue. The work runs when the test says so, where Swift's suite waits for a while. */
class ShortTitlesTests {
    /** Keeps the work until [run]. */
    private class Worker : CoroutineDispatcher() {
        private val tasks = ArrayDeque<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) {
            tasks += block
        }

        fun run() {
            while (true) (tasks.removeFirstOrNull() ?: return).run()
        }
    }

    /** Answers from a script and keeps what it was asked. */
    private class ScriptedWriter(private val answer: suspend (title: String) -> String?) : ShortTitleWriter {
        val calls = ArrayList<Pair<String, String?>>()
        override suspend fun shortTitle(title: String, host: String?): String? {
            calls += title to host
            return answer(title)
        }
    }

    private val worker = Worker()
    private val title = "Amazon.com: Apple AirPods Pro (2nd Generation) Wireless Ear Buds with USB-C Charging"
    private val url = "https://www.amazon.com/dp/B0D1XD1ZV3"
    private val regular = ShortTitleKey(url, title)
    private val secret = ShortTitleKey(url, title, isPrivate = true)
    private var changes = 0

    private fun make(writer: ShortTitleWriter?, allowsModel: () -> Boolean = { true }) =
        ShortTitles(CoroutineScope(worker + SupervisorJob()), writer, allowsModel).also { it.onChange = { changes++ } }

    private fun ShortTitles.prepared(key: ShortTitleKey) = prepare(key).also { worker.run() }
    private fun ShortTitles.improved(key: ShortTitleKey) = improve(key).also { worker.run() }
    private fun ShortTitles.source(key: ShortTitleKey) = cached(key)?.source

    @Test fun rulesThenModel() {
        val writer = ScriptedWriter { "AirPods Pro" }
        val titles = make(writer)
        assertNull(titles.cached(regular))
        titles.prepare(regular)
        assertNull(titles.cached(regular), "the rules never run where they were asked for")
        worker.run()
        assertEquals(ShortTitle.Source.Rules, titles.source(regular))
        assertEquals(1, changes)
        titles.improved(regular)
        assertEquals(ShortTitle("AirPods Pro", "Amazon", ShortTitle.Source.Model), titles.cached(regular))
        assertEquals(2, changes)
        // Asked once for each title.
        titles.improved(regular)
        titles.prepared(regular)
        assertEquals(listOf<Pair<String, String?>>(title to "www.amazon.com"), writer.calls)
        assertEquals(ShortTitle.Source.Model, titles.source(regular))
        assertEquals(2, changes)
    }

    @Test fun privatePagesNeverReachTheModel() {
        val writer = ScriptedWriter { "AirPods Pro" }
        val titles = make(writer)
        titles.prepared(secret)
        titles.improved(secret)
        assertEquals(0, writer.calls.size)
        assertEquals(ShortTitle.Source.Rules, titles.source(secret))
        titles.removePrivate()
        assertNull(titles.cached(secret))
    }

    /** A clear while the rules still run drops their result: a private title never comes back after its session ends. */
    @Test fun clearDropsWorkInFlight() {
        val titles = make(null)
        titles.prepare(secret)
        titles.removePrivate()
        worker.run()
        assertNull(titles.cached(secret))
        assertEquals(0, changes)
        titles.prepared(secret)
        assertEquals(ShortTitle.Source.Rules, titles.source(secret))
    }

    /** The same page in a regular and a private tab: two entries, the private one never the model's. */
    @Test fun privateAndRegularDoNotShare() {
        val titles = make(ScriptedWriter { "AirPods Pro" })
        titles.prepared(regular)
        titles.improved(regular)
        titles.prepared(secret)
        assertEquals(ShortTitle.Source.Model, titles.source(regular))
        assertEquals(ShortTitle.Source.Rules, titles.source(secret))
        titles.removePrivate()
        assertEquals(ShortTitle.Source.Model, titles.source(regular))
    }

    @Test fun lowPowerKeepsTheRules() {
        val writer = ScriptedWriter { "AirPods Pro" }
        var isAllowed = false
        val titles = make(writer) { isAllowed }
        titles.prepared(regular)
        titles.improved(regular)
        assertEquals(0, writer.calls.size)
        // The phone cooled down: only a later look asks again.
        titles.improve(regular)
        isAllowed = true
        worker.run()
        assertEquals(0, writer.calls.size)
        titles.improve(regular)
        // It grew hot again before the model's turn.
        isAllowed = false
        worker.run()
        assertEquals(0, writer.calls.size)
        isAllowed = true
        titles.improved(regular)
        assertEquals(ShortTitle.Source.Model, titles.source(regular))
    }

    @Test fun badAnswerKeepsTheRules() {
        for (answer in listOf("Best earbuds ever", null)) {
            val writer = ScriptedWriter { answer }
            val titles = make(writer)
            titles.prepared(regular)
            titles.improved(regular)
            titles.improved(regular)
            assertEquals(1, writer.calls.size)
            assertEquals(ShortTitle.Source.Rules, titles.source(regular))
        }
        assertEquals(2, changes, "only the rules' results were news")
    }

    @Test fun shortRulesSkipTheModel() {
        val writer = ScriptedWriter { "Ada" }
        val titles = make(writer)
        val key = ShortTitleKey("https://en.wikipedia.org/wiki/Ada_Lovelace", "Ada Lovelace - Wikipedia")
        titles.prepared(key)
        titles.improved(key)
        assertEquals(0, writer.calls.size)
    }

    @Test fun cacheIsBoundedAndClears() {
        val titles = make(null)
        val keys = List(FixedChoices.shortTitleCacheLimit + 20) { ShortTitleKey("https://example.com/$it", "Page $it - Example") }
        keys.forEach(titles::prepare)
        worker.run()
        assertEquals(keys.drop(20), keys.filter { titles.cached(it) != null }, "the oldest go first")
        titles.removeAll()
        assertEquals(0, keys.count { titles.cached(it) != null })
    }

    // Android's own.

    @Test fun withoutAWriterTheRulesAreAll() {
        val titles = make(null)
        titles.prepared(regular)
        titles.improved(regular)
        assertEquals(ShortTitle.Source.Rules, titles.source(regular))
        assertEquals("Apple AirPods Pro (2nd Generation) Wireless Ear Buds", titles.cached(regular)?.core)
    }

    @Test fun theNewestRequestComesFirstAndOneRunsAtATime() {
        val gate = CompletableDeferred<Unit>()
        val writer = ScriptedWriter { gate.await(); null }
        val titles = make(writer)
        val keys = List(4) { ShortTitleKey("https://a.example/$it", "Number $it of the very long list of pages") }
        keys.forEach { titles.prepared(it) }
        keys.forEach { titles.improved(it) }
        assertEquals(1, writer.calls.size, "one at a time")
        gate.complete(Unit)
        worker.run()
        assertEquals(listOf(0, 3, 2, 1).map { keys[it].title }, writer.calls.map { it.first })
    }

    @Test fun aClearDropsWhatTheModelIsWriting() {
        for (clear in listOf(ShortTitles::removeAll, ShortTitles::removePrivate)) {
            val gate = CompletableDeferred<Unit>()
            val titles = make(ScriptedWriter { gate.await(); "AirPods Pro" })
            titles.prepared(regular)
            titles.improved(regular)
            clear(titles)
            titles.prepared(regular)
            gate.complete(Unit)
            worker.run()
            assertEquals(ShortTitle.Source.Rules, titles.source(regular))
        }
    }

    /** As one that answers nothing on the iPhone: its title keeps the rules' result and is not asked for again; the next in the queue has its turn. */
    @Test fun aWriterThatThrowsLosesOnlyItsOwnTitle() {
        val thrown = listOf<suspend () -> Unit>({ error("broken") }, { throw CancellationException("its own") }, { withTimeout(0) { } })
        for (fail in thrown) {
            val gate = CompletableDeferred<Unit>()
            val writer = ScriptedWriter { if (gate.isCompleted) "AirPods Pro" else { gate.await(); fail(); null } }
            val unhandled = ArrayList<Throwable>()
            val titles = ShortTitles(CoroutineScope(worker + SupervisorJob() + CoroutineExceptionHandler { _, thrown -> unhandled += thrown }), writer)
            val other = ShortTitleKey("https://www.amazon.com/dp/B0D1XD1ZV4", title)
            for (key in listOf(regular, other)) titles.prepared(key)
            for (key in listOf(regular, other)) titles.improved(key)
            assertEquals(1, writer.calls.size)
            gate.complete(Unit)
            worker.run()
            assertEquals(ShortTitle.Source.Rules, titles.source(regular))
            assertEquals(ShortTitle.Source.Model, titles.source(other), "it waited behind the one that threw")
            assertEquals(emptyList<Throwable>(), unhandled)
            titles.improved(regular)
            assertEquals(2, writer.calls.size, "asked once for each title")
        }
    }

    /** What no writer should throw goes on to the scope. The next request starts the queue again, and what waited comes with it. */
    @Test fun aBrokenQueueStartsAgain() {
        val unhandled = ArrayList<Throwable>()
        val writer = ScriptedWriter { if (unhandled.isEmpty()) throw LinkageError("broken") else "AirPods Pro" }
        val titles = ShortTitles(CoroutineScope(worker + SupervisorJob() + CoroutineExceptionHandler { _, thrown -> unhandled += thrown }), writer)
        val keys = List(3) { ShortTitleKey("https://www.amazon.com/dp/$it", title) }
        for (key in keys) titles.prepared(key)
        for (key in keys.take(2)) titles.improve(key)
        worker.run()
        assertEquals(1, unhandled.size)
        titles.improved(keys[2])
        assertEquals(listOf(ShortTitle.Source.Model, ShortTitle.Source.Rules, ShortTitle.Source.Model), keys.map { titles.source(it) })
    }

    @Test fun theEndOfTheScopeEndsTheQueue() {
        val job = SupervisorJob()
        var ended: Throwable? = null
        val writer = ScriptedWriter { try { awaitCancellation() } catch (e: CancellationException) { ended = e; throw e } }
        val titles = ShortTitles(CoroutineScope(worker + job), writer)
        val other = ShortTitleKey("https://www.amazon.com/dp/B0D1XD1ZV4", title)
        for (key in listOf(regular, other)) titles.prepared(key)
        for (key in listOf(regular, other)) titles.improved(key)
        job.cancel()
        worker.run()
        assertNotNull(ended)
        expect(job.isCompleted, "the queue ended with its scope")
        assertEquals(1, writer.calls.size, "nothing is asked for after the end")
    }

    /** Swift's texts are one where their letters are, however these are written. */
    @Test fun twoSpellingsOfATitleShareItsShortOne() {
        val apart = "Amazon.com: Apple Cafe\u0301 Pro (2nd Generation) Wireless Ear Buds with USB-C Charging"
        val composed = apart.replace("e\u0301", "\u00E9")
        val writer = ScriptedWriter { null }
        val titles = make(writer)
        titles.prepared(ShortTitleKey(url, composed))
        assertNotNull(titles.cached(ShortTitleKey(url, apart)))
        titles.prepared(ShortTitleKey(url, apart))
        assertEquals(1, changes, "there is one already")
        assertNull(titles.cached(ShortTitleKey(url, apart.replace("e\u0301", "e"))))
        assertNull(titles.cached(ShortTitleKey(url, apart, isPrivate = true)))
        assertNull(titles.cached(ShortTitleKey("$url/", apart)))
        // The model and the row get the title as the page wrote it.
        val first = make(writer)
        first.prepared(ShortTitleKey(url, apart))
        first.improved(ShortTitleKey(url, composed))
        assertEquals(listOf(composed), writer.calls.map { it.first })
        assertEquals(apart, ShortTitleKey(url, apart).title)
    }

    /** Many threads at once: every title comes out, none twice, and the model's queue comes to its end. */
    @Test fun anyThreadMayAsk() {
        val keys = List(200) { ShortTitleKey("https://a.example/$it", "Number $it of the very long list of pages") }
        val done = CountDownLatch(keys.size)
        val calls = java.util.concurrent.ConcurrentHashMap<String, Int>()
        val job: Job = SupervisorJob()
        val titles = ShortTitles(CoroutineScope(Dispatchers.Default + job), { title, _ ->
            calls.merge(title, 1, Int::plus)
            done.countDown()
            title.substringBefore(" of")
        })
        try {
            val threads = List(8) { number ->
                Thread {
                    for (key in if (number % 2 == 0) keys else keys.reversed()) {
                        titles.prepare(key)
                        while (titles.cached(key) == null) Thread.yield()
                        titles.improve(key)
                    }
                }.also { it.start() }
            }
            threads.forEach { it.join(20_000) }
            expect(done.await(20, TimeUnit.SECONDS), "${done.count} titles never reached the model")
            assertEquals(setOf(1), calls.values.toSet())
        } finally {
            job.cancel()
        }
    }

    @Test fun nothingOfAPageIsWrittenOut() {
        assertEquals("ShortTitleKey", regular.toString())
        assertEquals("ShortTitle(Rules)", TitleShortener.shorten(title, url).toString())
    }
}
