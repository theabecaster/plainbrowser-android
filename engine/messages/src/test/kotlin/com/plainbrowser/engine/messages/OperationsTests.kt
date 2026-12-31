package com.plainbrowser.engine.messages

import com.plainbrowser.core.http.AnswerHead
import com.plainbrowser.core.http.ApiAnswer
import com.plainbrowser.core.http.ApiCall
import com.plainbrowser.core.messagescore.ID16
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.Test

/** One wish is one effect at the server, whoever asks, whatever comes back and however long it takes. */
class OperationsTests {
    private class Sent(val key: String?, val body: String)

    /** The engine's side of the server: each request waits for [answers], and each wait of the operations for [rests]. */
    private inner class Desk(val store: OperationStore = OperationsInMemory(), answer: Desk.(Int) -> ApiAnswer) : AccountCalls {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val sent = CopyOnWriteArrayList<Sent>()
        val rests = CopyOnWriteArrayList<Pair<Duration, CompletableDeferred<Unit>>>()
        @Volatile var isAsleep = false
        @Volatile var time = BootTime(5.hours, 3)
        @Volatile var before: suspend () -> Unit = { }
        private val keys = AtomicInteger()
        private val answers = answer
        val operations = Operations(scope, store, this, { ID16(keys.incrementAndGet().toULong(), 0uL) }, { time }) { wait ->
            val rest = CompletableDeferred<Unit>()
            rests += wait to rest
            if (isAsleep) rest.await() else time = BootTime(time.elapsed + wait, time.boot)
        }
        val made = CopyOnWriteArrayList<String?>()

        override suspend fun ask(limit: Int, call: (token: String) -> ApiCall): ApiAnswer {
            val one = call(token(1).text)
            sent += Sent(one.idempotencyKey, checkNotNull(one.body).decodeToString())
            val number = sent.size
            before()
            val answer = answers(number)
            if (answer.status !in 200..299) throw ServerError.of(answer)
            return answer
        }

        suspend fun run(which: String = "") = operations.run(INVITE, which) { changed -> made += changed?.code; Draft("POST", "/v1/invites", "body ${made.size}".toByteArray()) }
        /** It has joined its wish when this returns: one that came after the end would be a wish of its own. */
        fun start(which: String = ""): Deferred<Outcome<String>> = scope.async(start = CoroutineStart.UNDISPATCHED) { run(which) }
        /** The disk hears of it after whoever asked. */
        suspend fun forgotten() = until("it is forgotten") { runBlocking { store.find("invite") } == null }
        val waits get() = rests.map { it.first }
        val keysSent get() = sent.map { it.key }.toSet().size
    }

    private fun desk(store: OperationStore = OperationsInMemory(), answer: Desk.(Int) -> ApiAnswer, body: suspend Desk.() -> Unit) {
        val desk = Desk(store, answer)
        try { runBlocking { desk.body() } } finally { desk.scope.cancel() }
    }

    private fun said(status: Int, body: String) = ApiAnswer(AnswerHead(status) { null }, body.toByteArray())
    private fun refused(status: Int, code: String, more: String = "") = said(status, """{"error":"$code","message":"m"$more}""")
    private val good = said(200, """{"code":"a"}""")
    private fun lost(): Nothing = throw ServerError.NoAnswer()
    private fun Outcome<String>.value() = (this as? Outcome.Done)?.value ?: fail("no answer: $this")

    @Test fun twoTapsAreOneWish() = desk(answer = { if (it == 1) lost() else good }) {
        isAsleep = true
        val calls = List(5) { start() }
        until("it waits") { rests.size == 1 }
        val late = start()
        rests[0].second.complete(Unit)
        // The first answer was lost after the server had done it. Six callers, one job, one second try.
        for (call in calls + late) assertEquals("a", call.await().value())
        assertEquals(listOf(2, 1, 1, 1), listOf(sent.size, keysSent, rests.size, made.size))
        assertEquals("a", run().value())
        assertEquals(listOf(3, 2), listOf(sent.size, keysSent))
    }

    @Test fun twoOfOneKindAreTwoWishes() = desk(answer = { good }) {
        run("one")
        run("two")
        assertEquals(2, keysSent)
        val other = OperationKind("invite") { 5 }
        operations.run(INVITE) { Draft("POST", "/v1/invites", ByteArray(0)) }
        isAsleep = true
        before = { rests += 1.seconds to CompletableDeferred(); rests[0].second.await() }
        val first = start()
        until("asked") { rests.size == 1 }
        val error = try { operations.run(other) { Draft("POST", "/v1/invites", ByteArray(0)) }; null } catch (error: IllegalStateException) { error }
        assertEquals("two kinds of one name", error?.message)
        rests[0].second.complete(Unit)
        first.await()
    }

    /** What the reader of this operation cannot read says nothing, whatever its status: the server has done it. */
    @Test fun onlyAnAnswerThatWasReadIsTheEnd() {
        val strange = listOf("", "[]", "{", "{}", """{"code":7}""", """{"error":"party"}""")
        desk(answer = { if (it <= strange.size) said(if (it % 2 == 0) 200 else 204, strange[it - 1]) else good }) {
            assertEquals("a", run().value())
            assertEquals(listOf(strange.size + 1, 1, 1), listOf(sent.size, keysSent, made.size))
            assertEquals(listOf(500.milliseconds, 1.seconds, 2.seconds, 5.seconds, 15.seconds, 30.seconds), waits)
            forgotten()
        }
    }

    /** The server forgets the key a day after it did the work. Long before that nothing is sent any more, also when the phone slept all the time. */
    @Test fun nothingIsSentWhenTheServerMayHaveForgotten() {
        desk(answer = { lost() }) {
            val from = time.elapsed
            assertTrue((run() as Outcome.Unknown).error is ServerError.NoAnswer)
            assertTrue(time.elapsed - from in 22.hours..23.hours, "${time.elapsed - from}")
            time = BootTime(from + 23.hours, 3)
            val before = sent.size
            assertEquals(null, (run() as Outcome.Unknown).error)
            assertEquals(listOf(before, 1), listOf(sent.size, keysSent))
            // Somebody has looked what became of it.
            assertTrue(operations.forget(INVITE))
            run()
            assertEquals(2, keysSent)
        }
        for (later in listOf(BootTime(28.hours, 3), BootTime(5.hours, 4), BootTime(4.hours, 3), BootTime(6.hours, null))) desk(answer = { lost() }) {
            isAsleep = true
            val call = start()
            until("it waits") { rests.size == 1 }
            time = later
            rests[0].second.complete(Unit)
            assertTrue(call.await() is Outcome.Unknown, "$later")
            assertEquals(1, sent.size, "$later")
        }
        desk(answer = { if (it == 1) lost() else good }) {
            isAsleep = true
            val call = start()
            until("it waits") { rests.size == 1 }
            time = BootTime(28.hours - 1.seconds, 3)
            rests[0].second.complete(Unit)
            assertEquals("a", call.await().value())
        }
    }

    /** It is no use to wait for a try that will not be. */
    @Test fun aWaitThatIsTooLongIsNotWaited() = desk(answer = { refused(429, "rate_limited", ",\"retry_after_s\":86400") }) {
        assertEquals("rate_limited", (run() as Outcome.Unknown).error?.codeOrNull)
        assertEquals(emptyList<Duration>(), waits)
        assertEquals("body 1", store.find("invite")?.draft?.body?.decodeToString())
        // Nor by the next one, who hears it at once.
        assertTrue(run() is Outcome.Unknown)
        assertEquals(listOf(0, 1), listOf(waits.size, sent.size))
    }

    @Test fun aRefusalOfWhatChangedMakesANewBody() {
        for ((code, bodies) in listOf("devices_changed" to 4, "membership_stale" to 4, "prekey_stale" to 4, "revision_conflict" to 4, "version_conflict" to 2, "exists" to 2, "identity_exists" to 2)) desk(answer = { refused(409, code) }) {
            assertEquals(code, (run() as Outcome.Refused).error.code)
            assertEquals(listOf(bodies, bodies), listOf(sent.size, keysSent), code)
            assertEquals(List(bodies) { if (it == 0) null else code }, made.toList())
            forgotten()
            assertEquals(emptyList<Duration>(), waits)
        }
        desk(answer = { if (it < 3) refused(409, "devices_changed") else good }) {
            assertEquals("a", run().value())
            assertEquals(3, keysSent)
        }
    }

    @Test fun aLimitIsToldAtOnce() {
        for ((status, code) in listOf(409 to "invite_limit", 409 to "idempotency_conflict", 403 to "not_allowed", 400 to "malformed")) desk(answer = { refused(status, code) }) {
            assertEquals(code, (run() as Outcome.Refused).error.code)
            assertEquals(1, sent.size)
            forgotten()
        }
    }

    /** The first try may have done it: a word that is not about it does not free its key. */
    @Test fun aWordAboutSomethingElseKeepsTheKey() {
        for ((status, body) in listOf(409 to "", 409 to """{"error":"party","message":"m"}""", 403 to "<html>", 403 to """{"error":"account_banned","message":"m"}""", 426 to """{"error":"upgrade_required","message":"m"}""")) desk(answer = { when (it) { 1 -> lost(); 2 -> said(status, body); else -> good } }) {
            assertEquals(status, ((run() as Outcome.Unknown).error as ServerError.Refused).status)
            assertEquals(2, sent.size)
            assertEquals("a", run().value())
            assertEquals(listOf(1, 1), listOf(keysSent, made.size), body)
        }
    }

    /** Refused is what the contract names as a refusal of this very thing, with its status. Any other word may come from something on the way. */
    @Test fun aWordThatNobodyKnowsKeepsTheKey() {
        val strange = listOf(400, 402, 403, 404, 409, 410, 413, 418, 422, 426).map { it to "temporarily_blocked" } + listOf(403 to "invite_limit", 404 to "gone", 400 to "not_found", 410 to "http_410", 403 to "upgrade_required")
        for ((status, code) in strange) desk(answer = { when (it) { 1 -> lost(); 2 -> refused(status, code); else -> good } }) {
            assertEquals(code, ((run() as? Outcome.Unknown)?.error as? ServerError.Refused)?.code, "$status $code")
            assertEquals("a", run().value())
            assertEquals(listOf(3, 1, 1), listOf(sent.size, keysSent, made.size), "$status $code")
        }
        val named = mapOf(
            400 to "malformed bad_length bad_class_notify hash_mismatch bad_signature bad_version bad_window bad_retract bad_seq device_id_reused ack_ahead too_many_devices bad_request bad_host",
            403 to "forbidden not_allowed not_member comments_off read_only", 404 to "not_found",
            409 to "invite_limit idempotency_conflict report_conflict id_reused not_uploaded", 410 to "expired gone", 413 to "too_large",
            422 to "checksum_mismatch blocked_text links_not_allowed too_many_links blocked_link duplicate",
        )
        for ((status, codes) in named) for (code in codes.split(' ')) desk(answer = { refused(status, code) }) {
            assertEquals(code, (run() as? Outcome.Refused)?.error?.code, "$status $code")
        }
    }

    /** Nobody is signed in any more: no wait helps, and what was sent before keeps its key. What was never sent is made anew. */
    @Test fun withoutATokenItStopsAtOnce() {
        for (isSent in listOf(false, true)) desk(answer = { if (isSent && it == 1) lost() else if (it <= 2) throw ServerError.NoToken() else good }) {
            if (!isSent) assertTrue((run() as? Outcome.Unknown)?.error is ServerError.NoToken)
            assertTrue((run() as? Outcome.Unknown)?.error is ServerError.NoToken)
            assertEquals(2, sent.size)
            assertEquals(if (isSent) 1 else 0, waits.size)
            assertEquals("a", run().value())
            assertEquals(if (isSent) 1 else 3, keysSent)
        }
    }

    // Whoever waits.

    @Test fun nobodyWaitsNobodyAsks() = desk(answer = { if (it <= 2) lost() else good }) {
        isAsleep = true
        val (one, two) = List(2) { start() }
        until("it waits") { rests.size == 1 }
        one.cancelAndJoin()
        rests[0].second.complete(Unit)
        until("the other one still wants it") { rests.size == 2 }
        two.cancelAndJoin()
        rests[1].second.complete(Unit)
        assertTrue(store.find("invite") != null)
        // The next tap asks at once, for the same.
        assertEquals("a", run().value())
        assertEquals(listOf(3, 1), listOf(sent.size, keysSent))
    }

    /** A try that is under way ends without them, and nothing follows it. Whoever wants the same later gets what it brought, and not a second one. */
    @Test fun aTryOutlivesWhoeverWantedIt() {
        for (isLost in listOf(false, true)) desk(answer = { if (isLost && it == 1) lost() else good }) {
            val gate = CompletableDeferred<Unit>()
            before = { gate.await() }
            val call = start()
            until("asked") { sent.size == 1 }
            assertFalse(operations.forget(INVITE))
            call.cancelAndJoin()
            gate.complete(Unit)
            until("it is over") { scope.coroutineContext.job.children.none() }
            assertEquals("a", run().value())
            // An answer that came is not asked for a second time.
            assertEquals(listOf(if (isLost) 2 else 1, 1, 0), listOf(sent.size, keysSent, rests.size))
            forgotten()
        }
    }

    /** Runs what is given to it when the test says so. */
    private class Held : CoroutineDispatcher() {
        private val queue = ArrayDeque<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { synchronized(queue) { queue += block } }
        fun run() { while (true) (synchronized(queue) { queue.removeFirstOrNull() } ?: return).run() }
    }

    /** The answer is on its way from the job to whoever asked, and they leave. The next one gets this very answer, and only then the wish is over. */
    @Test fun anAnswerThatReachedNobodyIsForTheNext() {
        desk(answer = { good }) {
            val gate = CompletableDeferred<Unit>()
            val held = Held()
            before = { gate.await() }
            val call = CoroutineScope(held).async { run() }
            // The answer comes only after this, or it could still be handed over in here.
            held.run()
            val _ = gate.complete(Unit)
            until("it is over") { scope.coroutineContext.job.children.none() }
            call.cancel()
            held.run()
            assertTrue(call.isCancelled)
            assertTrue(store.find("invite") != null)
            // Nor has somebody got it who had left before they asked.
            scope.launch { coroutineContext.cancel(); run() }.join()
            assertEquals("a", run().value())
            assertEquals(listOf(1, 1, 1), listOf(sent.size, keysSent, made.size))
            forgotten()
            assertEquals("a", run().value())
            assertEquals(listOf(2, 2, 2), listOf(sent.size, keysSent, made.size))
            until("nothing is remembered") { operations.remembered == 0 }
        }
    }

    /** The server did nothing, so nothing can be done twice, and a no from before says nothing of now. Whoever comes next asks anew. */
    @Test fun aRefusalThatReachedNobodyIsForNobody() {
        for (code in listOf("invite_limit", "devices_changed")) for (isOnItsWay in listOf(true, false)) for (isDiskFull in listOf(false, true)) {
            val inner = OperationsInMemory()
            val store = object : OperationStore by inner { override suspend fun settle(operation: Operation) { if (isDiskFull) throw IOException("disk"); inner.settle(operation) } }
            val bodies = if (code == "invite_limit") 1 else 4
            desk(store, { if (it <= bodies) refused(409, code) else good }) {
                val gate = CompletableDeferred<Unit>()
                val held = Held()
                before = { if (sent.size == bodies) gate.await() }
                val (call, other) = List(2) { CoroutineScope(held).async { run() } }
                // The last answer comes only after this, or it could still be handed over in here.
                held.run()
                until("the last body") { sent.size == bodies }
                if (isOnItsWay) {
                    val _ = gate.complete(Unit)
                    until("it is over") { scope.coroutineContext.job.children.none() }
                }
                other.cancel()
                call.cancel()
                held.run()
                assertTrue(call.isCancelled && other.isCancelled)
                val _ = gate.complete(Unit)
                until("it is over") { scope.coroutineContext.job.children.none() }
                if (!isDiskFull) assertEquals(null, store.find("invite"))
                assertEquals("a", (run() as? Outcome.Done)?.value, "$code $isOnItsWay")
                assertEquals(listOf(bodies + 1, bodies + 1), listOf(sent.size, keysSent))
                if (!isDiskFull) until("nothing is remembered") { operations.remembered == 0 }
            }
        }
    }

    /** One of two leaves: the other one hears it. And whoever comes while the disk still forgets it does not. */
    @Test fun aRefusalIsForWhoeverStillWaits() {
        val inner = OperationsInMemory()
        val (writing, gate) = List(2) { CompletableDeferred<Unit>() }
        desk(object : OperationStore by inner { override suspend fun settle(operation: Operation) { writing.complete(Unit); gate.await(); inner.settle(operation) } }, { if (it == 1) refused(409, "invite_limit") else good }) {
            val answer = CompletableDeferred<Unit>()
            before = { answer.await() }
            val (one, two) = List(2) { scope.async(Dispatchers.Unconfined) { run() } }
            until("asked") { sent.size == 1 }
            one.cancelAndJoin()
            answer.complete(Unit)
            assertEquals("invite_limit", (two.await() as Outcome.Refused).error.code)
            writing.await()
            val next = scope.async(Dispatchers.Unconfined) { run() }
            gate.complete(Unit)
            assertEquals("a", next.await().value())
            assertEquals(2, keysSent)
        }
    }

    /** Whoever does not want to know what came frees the key as well. */
    @Test fun anAnswerThatReachedNobodyCanBeForgotten() = desk(answer = { good }) {
        val gate = CompletableDeferred<Unit>()
        before = { gate.await() }
        val call = start()
        until("asked") { sent.size == 1 }
        call.cancelAndJoin()
        gate.complete(Unit)
        until("it is over") { scope.coroutineContext.job.children.none() }
        assertTrue(operations.forget(INVITE))
        assertEquals("a", run().value())
        assertEquals(listOf(2, 2), listOf(sent.size, keysSent))
    }

    /** The world has changed, but nobody waits for a new body. Nor for the first one, when they leave while it is made. */
    @Test fun nobodyWaitsNothingIsMadeAnew() {
        desk(answer = { if (it == 1) refused(409, "devices_changed") else good }) {
            val gate = CompletableDeferred<Unit>()
            before = { gate.await() }
            val call = start()
            until("asked") { sent.size == 1 }
            call.cancelAndJoin()
            gate.complete(Unit)
            until("it is over") { scope.coroutineContext.job.children.none() }
            assertEquals(listOf(1, 1), listOf(sent.size, made.size))
            assertEquals("a", run().value())
        }
        for (first in listOf(true, false)) desk(answer = { if (it == 1 && !first) refused(409, "devices_changed") else good }) {
            val (begun, gate) = List(2) { CompletableDeferred<Unit>() }
            val call = scope.async { operations.run(INVITE) { changed -> if (first || changed != null) { begun.complete(Unit); withContext(NonCancellable) { gate.await() } }; Draft("POST", "/v1/invites", ByteArray(1)) } }
            begun.await()
            call.cancelAndJoin()
            gate.complete(Unit)
            until("it is over") { scope.coroutineContext.job.children.none() }
            assertEquals(if (first) 0 else 1, sent.size)
            // It was never sent, so whoever asks again asks with what holds then.
            assertEquals("a", run().value())
            assertEquals(1, made.size)
        }
    }

    /** The job that nobody waited for still tells the disk so. Whoever comes now is not told that nobody waits. */
    @Test fun whoeverComesAsAJobLeavesBeginsTheirOwn() {
        val inner = OperationsInMemory()
        val (leaving, gate) = List(2) { CompletableDeferred<Unit>() }
        desk(object : OperationStore by inner { override suspend fun settle(operation: Operation) { leaving.complete(Unit); gate.await(); inner.settle(operation) } }, { good }) {
            val (begun, made) = List(2) { CompletableDeferred<Unit>() }
            val call = scope.async { operations.run(INVITE) { begun.complete(Unit); withContext(NonCancellable) { made.await() }; Draft("POST", "/v1/invites", ByteArray(1)) } }
            begun.await()
            call.cancelAndJoin()
            made.complete(Unit)
            leaving.await()
            val next = scope.async(Dispatchers.Unconfined) { run() }
            gate.complete(Unit)
            assertEquals("a", next.await().value())
            assertEquals(1, sent.size)
        }
    }

    /** It is over, and only the disk is at work: that is no try that is under way. */
    @Test fun whatIsOverCanBeForgottenWhileTheDiskWorks() {
        val inner = OperationsInMemory()
        val (writing, gate) = List(2) { CompletableDeferred<Unit>() }
        desk(object : OperationStore by inner { override suspend fun settle(operation: Operation) { writing.complete(Unit); gate.await(); inner.settle(operation) } }, { good }) {
            run()
            writing.await()
            val forgotten = scope.async(Dispatchers.Unconfined) { operations.forget(INVITE) }
            assertFalse(forgotten.isCompleted)
            gate.complete(Unit)
            assertTrue(forgotten.await())
        }
    }

    /** All of it may run within the call that starts it, and then nothing of it is left for the next. */
    @Test fun aJobThatIsOverAtOnceIsNotJoined() {
        val inner = OperationsInMemory()
        var faults = 1
        // The wish is remembered beyond its end, because the disk does not forget it.
        val store = object : OperationStore by inner {
            override suspend fun keep(operation: Operation) { if (faults-- > 0) throw IOException("disk"); inner.keep(operation) }
            override suspend fun settle(operation: Operation) = throw IOException("disk")
        }
        desk(store, { good }) {
            val all = Operations(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), store, this, { ID16(sent.size.toULong(), 9uL) }, { time }) { fail("no wait") }
            suspend fun one() = all.run(INVITE) { Draft("POST", "/v1/invites", ByteArray(0)) }
            assertEquals("disk", try { one(); null } catch (error: IOException) { error.message })
            repeat(3) { assertEquals("a", one().value()) }
            assertEquals(listOf(3, 3), listOf(sent.size, keysSent))
        }
    }

    /** A new tap does not shorten what the server asked for. */
    @Test fun aNamedWaitHoldsForTheNextTap() = desk(answer = { if (it == 1) refused(503, "unavailable", ",\"retry_after_s\":40") else good }) {
        isAsleep = true
        val call = start()
        until("it waits") { rests.size == 1 }
        call.cancelAndJoin()
        time = BootTime(time.elapsed + 10.seconds, 3)
        val next = start()
        until("it waits again") { rests.size == 2 }
        assertEquals(listOf(40.seconds, 30.seconds), waits)
        assertEquals(1, sent.size)
        rests[1].second.complete(Unit)
        assertEquals("a", next.await().value())
    }

    @Test fun theLadderGoesOnWithTheNextTap() = desk(answer = { if (it <= 2) lost() else good }) {
        isAsleep = true
        repeat(2) {
            val call = start()
            until("it waits") { rests.size == it + 1 }
            call.cancelAndJoin()
        }
        assertEquals(listOf(500.milliseconds, 1.seconds), waits)
    }

    @Test fun anAccountThatIsGoneIsNoEndForWhoeverAsked() = desk(answer = { lost() }) {
        isAsleep = true
        val call = CoroutineScope(Dispatchers.Default).async { run() }
        until("it waits") { rests.size == 1 }
        scope.cancel()
        assertTrue(call.await() is Outcome.Unknown)
    }

    // The store.

    @Test fun aDiskThatRefusesTheKeySendsNothing() {
        val inner = OperationsInMemory()
        desk(object : OperationStore by inner { override suspend fun keep(operation: Operation) = throw IOException("disk") }, { good }) {
            assertEquals("disk", try { run(); null } catch (error: IOException) { error.message })
            assertEquals(0, sent.size)
        }
    }

    /** It is done, whatever the disk says, and the next wish is another one. */
    @Test fun aDiskThatDoesNotForgetMakesNoOldAnswerNew() {
        val inner = OperationsInMemory()
        var faults = 1
        desk(object : OperationStore by inner { override suspend fun settle(operation: Operation) { if (faults-- > 0) throw IOException("disk"); inner.settle(operation) } }, { good }) {
            // The person has what they wanted, and hears nothing of the disk.
            assertEquals("a", try { run().value() } catch (error: IOException) { fail("the disk's error came out: $error") })
            assertEquals("a", run().value())
            assertEquals(2, keysSent)
            forgotten()
        }
    }

    @Test fun theStoreSettlesTheOneThatIsMeant() = runBlocking {
        val store = OperationsInMemory()
        val (old, new) = listOf(1uL, 2uL).map { Operation("one", ID16(it, 0uL), Draft("POST", "/v1/invites", ByteArray(0)), BootTime(1.minutes, 1)) }
        store.keep(new)
        store.settle(old)
        assertEquals(new, store.find("one"))
        store.settle(new)
        assertEquals(null, store.find("one"))
    }

    private companion object { val INVITE = OperationKind("invite") { answer -> answer.read { it.string("code") } } }
}
