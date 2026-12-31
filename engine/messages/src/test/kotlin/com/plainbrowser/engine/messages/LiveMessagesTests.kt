package com.plainbrowser.engine.messages

import com.plainbrowser.core.http.ApiCall
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.Identifiers
import com.plainbrowser.core.signposts.MainThreadGuard
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** The session, its one client and its one stream, beside what the iPhone has recorded. */
class LiveMessagesTests {
    private val question = { token: String -> ApiCall("GET", "/v1/unread", token) }
    private fun refusal(code: String, more: String = "") = """{"error":"$code","message":"m"$more}"""

    /** A server whose queue is empty, whose stream stays open and whose account is well, unless [other] answers. */
    private fun calm(other: Reply.(Asked) -> Boolean = { false }) = Loopback { asked ->
        if (!other(asked)) when (asked.path) {
            "/v1/queue" -> say(200, """{"rows":[],"head":0,"expired_through":0,"retired_prekeys":[]}""")
            "/v1/account/status" -> say(200, """{"state":"active"}""")
            "/v1/events" -> { begin(); piece(": hb\n"); hold() }
            else -> say(200, "{}")
        }
    }

    private fun live(server: Loopback, vault: Vault = Vault(saved()), rows: QueueReceiver = Rows(), waits: ReconnectWait? = ReconnectWait { _, _ -> }, rests: suspend (Duration) -> Unit = { awaitCancellation() }, body: suspend Phone.() -> Unit) = server.use {
        Phone(server.server, vault, rows, waits = waits, rests = rests).use { phone -> runBlocking { phone.messages.start(); phone.body() } }
        assertEquals(emptyList<Throwable>(), server.faults)
    }

    private fun Loopback.count(path: String) = asked.count { it.path == path }
    private suspend fun Phone.error(): ServerError = try { messages.ask(call = question); fail("an answer, and no error") } catch (error: ServerError) { error }

    // The seam.

    @Test fun whoeverListensHearsThePresentStateFirst() = live(calm()) {
        messages.setActive(true)
        until("connected") { connection == ConnectionState.CONNECTED }
        val heard = CopyOnWriteArrayList<MessagesEvent>()
        val job = scope.launch { messages.events().collect(heard::add) }
        until("the state") { heard.size == 4 }
        assertEquals(listOf(MessagesEvent.Account(AccountState.READY), MessagesEvent.Connection(ConnectionState.CONNECTED), MessagesEvent.Ended(null), MessagesEvent.BannedRule(null)), heard)
        messages.setActive(false)
        until("the change alone") { heard.size == 5 }
        assertEquals(MessagesEvent.Connection(ConnectionState.OFFLINE), heard.last())
        job.cancelAndJoin()
    }

    /** What cannot be read now is not "nobody": it says that it is on its way, and nothing is asked. */
    @Test fun aSessionThatCannotBeReadIsNotSignedOut() = listOf(false to AccountState.LOADING, true to AccountState.SETTING_UP).forEach { (isKnown, state) ->
        calm().use { server ->
            val disk = Vault(saved())
            val vault = object : SessionVault by disk { override suspend fun load() = Loaded.NotNow(isKnown) }
            Phone(server.server, disk, stored = vault).use { phone -> runBlocking {
                phone.messages.start()
                assertEquals(MessagesEvent.Account(state), phone.messages.events().first())
                assertTrue(phone.error() is ServerError.NoToken)
            } }
        }
    }

    /** What is stored is another session by now, or the same. */
    @Test fun aSecondLookBeginsOnlyAnotherSession() = calm().let { server ->
        live(server) {
            until("begun") { clients.get() == 1 }
            messages.refresh()
            val _ = messages.ask { ApiCall("GET", "/v1/other", it) }
            assertEquals(token(1).text, server.asked.last().token)
            vault.session = saved(2)
            messages.refresh()
            val _ = messages.ask { ApiCall("GET", "/v1/other", it) }
            assertEquals(token(2).text, server.asked.last().token)
        }
    }

    /** Every call from a thread that may not block, and the thread is free while the server thinks. */
    @Test fun noCallHoldsTheMainThread() {
        val main = Executors.newSingleThreadExecutor()
        val isMain = main.submit<Thread> { Thread.currentThread() }.get()
        MainThreadGuard.install { Thread.currentThread() === isMain }
        val gate = CountDownLatch(1)
        live(calm { asked -> if (asked.path != "/v1/unread") false else { gate.await(10, TimeUnit.SECONDS); say(200, "{}"); true } }) {
            val dispatcher = main.asCoroutineDispatcher()
            val asking = scope.async(dispatcher) { messages.ask(call = question).status }
            val calls = scope.async(dispatcher) { messages.setActive(true); messages.refresh(); messages.setActive(false) }
            calls.await()
            until("asked") { asking.isActive }
            assertEquals("free", main.submit<String> { "free" }.get(2, TimeUnit.SECONDS))
            gate.countDown()
            assertEquals(200, asking.await())
            scope.async(dispatcher) { signOut() }.await()
        }
        main.shutdown()
    }

    @Test fun nobodySignedIn() = live(calm(), Vault(null)) {
        until("signed out") { account == AccountState.SIGNED_OUT }
        messages.setActive(true)
        assertTrue(error() is ServerError.NoToken)
        signOut()
        assertEquals(0, clients.get())
    }

    @Test fun oneWhoIsNotReadyHasNoStream() {
        for ((session, state) in listOf(saved().copy(hasHandle = false) to AccountState.NEEDS_HANDLE, saved().copy(isEnrolled = false) to AccountState.SETTING_UP)) {
            val server = calm()
            live(server, Vault(session)) {
                messages.setActive(true)
                until("$state") { account == state }
                messages.ask(call = question)
                assertEquals(listOf("/v1/unread"), server.asked.map { it.path })
            }
        }
    }

    // In front and behind.

    @Test fun theStreamLivesInFrontAlone() {
        val server = calm()
        live(server) {
            repeat(20) {
                messages.setActive(true)
                messages.setActive(true)
                if (it % 3 == 0) until("connected") { connection == ConnectionState.CONNECTED }
                messages.setActive(false)
            }
            until("nothing is open behind") { streams.get() == 0 && connection == ConnectionState.OFFLINE }
            val asked = server.asked.size
            // Nothing reports that nothing happens.
            delay(300)
            assertEquals(asked, server.asked.size)
            assertEquals(1, mostStreams.get())
            messages.setActive(true)
            until("back") { connection == ConnectionState.CONNECTED }
            assertEquals(1, streams.get())
        }
    }

    /** The next stream waits until the last one's connection is gone, however long that takes. */
    @Test fun aStreamThatEndsSlowlyIsStillTheOnlyOne() {
        val server = calm()
        live(server) {
            val gate = CompletableDeferred<Unit>()
            ending = { gate.await() }
            messages.setActive(true)
            until("connected") { connection == ConnectionState.CONNECTED }
            messages.setActive(false)
            messages.setActive(true)
            repeat(5) { messages.ask(call = question) }
            assertEquals(1, server.count("/v1/queue"))
            gate.complete(Unit)
            until("the next") { connection == ConnectionState.CONNECTED && server.count("/v1/events") == 2 }
            assertEquals(1, mostStreams.get())
        }
    }

    @Test fun theStreamFollowsTheWindows() = live(calm()) {
        val isInFront = MutableStateFlow(false)
        scope.launch { isInFront.collect(messages::setActive) }
        for (now in listOf(true, false, true, false)) {
            isInFront.value = now
            until("in front: $now") { (connection == ConnectionState.CONNECTED) == now && streams.get() == if (now) 1 else 0 }
        }
    }

    /** Whoever says that Plain is behind may be gone before it is done. */
    @Test fun leavingIsNotForgotten() = live(calm()) {
        messages.setActive(true)
        until("connected") { connection == ConnectionState.CONNECTED }
        scope.launch { val self = coroutineContext; self[kotlinx.coroutines.Job]?.cancel(); try { messages.setActive(false) } catch (_: kotlinx.coroutines.CancellationException) { } }
        until("behind") { streams.get() == 0 }
    }

    // Sessions.

    @Test fun theNextAccountHasAClientOfItsOwn() {
        val gate = CountDownLatch(1)
        val vault = Vault(saved(1))
        val server = calm { asked ->
            if (asked.path != "/v1/unread" || asked.token != token(1).text) false else { gate.await(10, TimeUnit.SECONDS); say(401, refusal("session_invalid", ",\"reason\":\"account_deleted\"")); true }
        }
        live(server, vault) {
            messages.setActive(true)
            until("connected") { connection == ConnectionState.CONNECTED }
            val old = scope.async { error() }
            until("asked") { server.count("/v1/unread") == 1 }
            vault.session = saved(2)
            begin(saved(2))
            gate.countDown()
            assertTrue(old.await() is ServerError.NoAnswer)
            until("the new one's stream") { connection == ConnectionState.CONNECTED && server.asked.last { it.path == "/v1/events" }.token == token(2).text }
            assertEquals(1, clients.get())
            assertEquals(AccountState.READY, account)
            assertEquals(token(2), vault.session?.token)
            assertEquals(emptyList<String>(), vault.told.toList())
        }
    }

    /** It was on its way to whoever asked when the next one signed in. */
    @Test fun anAnswerThatIsHereAlreadyDoesNotReachTheNextAccount() = listOf(200, 403).forEach { status ->
        val server = calm { asked -> if (asked.path != "/v1/unread") false else { say(status, refusal("account_banned")); true } }
        live(server) {
            val (here, gate) = List(2) { CompletableDeferred<Unit>() }
            answered = { here.complete(Unit); gate.await() }
            val old = scope.async { error() }
            here.await()
            begin(saved(2))
            gate.complete(Unit)
            assertTrue(old.await() is ServerError.NoAnswer)
            assertEquals(MessagesEvent.Account(AccountState.READY), messages.events().first())
            assertEquals(emptyList<String>(), vault.told.toList())
        }
    }

    /** Bare: the server did not take the token and does not say why. Whoever hears it, the status is asked once, and only an answer ends the session. */
    @Test fun aRefusedTokenAsksTheStatusOnce() {
        for ((status, body, state) in listOf(
            Triple(200, """{"state":"active"}""", AccountState.SIGN_IN_AGAIN), Triple(503, "", AccountState.SETTING_UP), Triple(200, "[]", AccountState.SETTING_UP), Triple(200, """{"state":7}""", AccountState.SETTING_UP),
            Triple(200, """{"state":"banned","rule":4}""", AccountState.BANNED), Triple(401, refusal("session_invalid", ",\"reason\":\"account_deleted\""), AccountState.SIGNED_OUT),
            Triple(426, refusal("upgrade_required"), AccountState.UPDATE_REQUIRED), Triple(403, refusal("account_banned"), AccountState.BANNED), Triple(404, refusal("not_found"), AccountState.SETTING_UP),
        )) {
            val gate = CountDownLatch(8)
            val server = calm { asked -> when (asked.path) {
                "/v1/unread" -> { gate.countDown(); gate.await(5, TimeUnit.SECONDS); say(401, refusal("session_invalid")); true }
                "/v1/account/status" -> {
                    // Until all eight have heard their 401. Only the client knows when.
                    Thread.sleep(150)
                    say(status, body)
                    true
                }
                else -> false
            } }
            val rests = AtomicInteger()
            live(server, Vault(saved().copy(isEnrolled = false)), rests = { if (rests.getAndIncrement() > 0) awaitCancellation() }) {
                messages.setActive(true)
                val errors = List(8) { scope.async { error() } }.awaitAll()
                until({ "$status $body: $state, but $account" }) { account == state }
                // Once, and once more after a rest for whoever was refused while the first question was under way.
                assertTrue(server.count("/v1/account/status") in 1..2, body)
                assertTrue(errors.all { it is ServerError.Refused && it.isBare && it.shown == MessagesError.NotSignedIn }, "$errors")
                if (state == AccountState.BANNED && status == 200) assertEquals(4, rule)
                until("written") { (vault.session == null) == state in setOf(AccountState.SIGN_IN_AGAIN, AccountState.SIGNED_OUT) }
                if (state == AccountState.SIGNED_OUT) assertEquals(SessionEnd.DELETED, ended)
            }
        }
    }

    /** The refusal of a question from before the stream says nothing of a token that the stream was opened with since. */
    @Test fun anOldRefusalDoesNotEndAProvenSession() {
        val gate = CountDownLatch(1)
        val server = calm { asked -> if (asked.path != "/v1/unread") false else { gate.await(10, TimeUnit.SECONDS); say(401, refusal("session_invalid")); true } }
        live(server) {
            val old = scope.async { error() }
            until("asked") { server.count("/v1/unread") == 1 }
            messages.setActive(true)
            until("connected") { connection == ConnectionState.CONNECTED }
            gate.countDown()
            assertTrue(old.await() is ServerError.Refused)
            assertEquals(0, server.count("/v1/account/status"))
            assertEquals(AccountState.READY, account)
        }
    }

    @Test fun aBanStopsTheStreamAndIsForgottenWhenItIsLifted() {
        var state = """{"state":"banned","rule":2}"""
        val server = calm { asked -> when {
            asked.path == "/v1/unread" -> { say(403, refusal("account_banned")); true }
            asked.path == "/v1/account/status" -> { say(200, state); true }
            else -> false
        } }
        live(server) {
            messages.setActive(true)
            until("connected") { connection == ConnectionState.CONNECTED }
            assertEquals("account_banned", error().codeOrNull)
            until("banned") { account == AccountState.BANNED && rule == 2 && streams.get() == 0 }
            messages.setActive(false)
            state = """{"state":"active"}"""
            messages.setActive(true)
            until("lifted") { account == AccountState.READY && rule == null && connection == ConnectionState.CONNECTED }
            assertEquals(listOf("banned true null", "banned true 2", "banned false null"), vault.told.toList())
        }
    }

    /** A server that bans and lifts in one breath is not asked without a pause. */
    @Test fun twoWordsAreNoEndlessLoop() {
        val waited = CopyOnWriteArrayList<Duration>()
        val server = calm { asked -> if (asked.path != "/v1/events") false else { say(403, refusal("account_banned")); true } }
        live(server, waits = ReconnectWait { time, _ -> waited += time; if (waited.size >= 6) awaitCancellation() }) {
            messages.setActive(true)
            until("it waits") { waited.size == 6 }
            assertEquals(listOf("1s", "2s", "5s", "15s", "30s", "30s"), waited.map { "$it" })
            assertEquals(7, server.count("/v1/events"))
        }
    }

    /** What is owed for one account does not go out with the token of the next. */
    @Test fun callsOfAnAccountAreItsOwn() {
        val server = calm()
        live(server) {
            val mine = messages.callsOf(account(1))
            assertEquals(200, mine.ask(call = question).status)
            begin(saved(2))
            assertThrows<ServerError.NoToken> { runBlocking { mine.ask(call = question) } }
            assertEquals(200, messages.callsOf(account(2)).ask(call = question).status)
            assertEquals(listOf(token(1).text, token(2).text), server.asked.map { it.token })
        }
    }

    // Signing out.

    @Test fun nothingOfASessionRunsWhenItsPersonHasLeft() = live(calm()) {
        messages.setActive(true)
        until("connected") { connection == ConnectionState.CONNECTED }
        messages.change {
            // What it had not sent is all in the store by now.
            assertEquals(0 to 0, streams.get() to clients.get())
            vault.signedOut()
        }
        until("signed out") { account == AccountState.SIGNED_OUT && connection == ConnectionState.OFFLINE }
        assertEquals(null to listOf(token(1)), vault.session to vault.owed.toList())
        assertTrue(error() is ServerError.NoToken)
    }

    /** The disk refuses the end: whoever is here still is, with a stream. */
    @Test fun aChangeThatFailsLeavesTheSessionOn() = live(calm(), Vault(saved()).apply { isDiskFull = true }) {
        messages.setActive(true)
        assertThrows<java.io.IOException> { runBlocking { signOut() } }
        until("connected") { connection == ConnectionState.CONNECTED && account == AccountState.READY }
        assertEquals(200, messages.ask(call = question).status)
    }

    @Test fun aFullDiskSignsNobodyOutAndEndsNoApp() {
        val server = calm { asked -> if (asked.path != "/v1/unread") false else { say(401, refusal("session_invalid", ",\"reason\":\"device_removed\"")); true } }
        val vault = Vault(saved()).apply { isDiskFull = true }
        live(server, vault) {
            assertThrows<java.io.IOException> { runBlocking { signOut() } }
            assertEquals(AccountState.READY, account)
            // The server's word holds in this process, and the next start hears it again.
            assertEquals(MessagesError.NotSignedIn, error().shown)
            until("over") { account == AccountState.SIGN_IN_AGAIN && ended == SessionEnd.REMOVED }
            assertEquals(token(1), vault.session?.token)
        }
    }

    // The stream.

    /** What the queue's store refuses is brought again by the queue, whatever way it refuses. */
    @Test fun aReceiverThatFailsEndsNoApp() {
        val inner = Rows()
        var faults = 5
        val rows = object : QueueReceiver by inner {
            private fun <T> now(value: T): T { if (faults-- > 0) throw java.io.IOException("disk"); return value }
            override suspend fun drain(calls: AccountCalls) = now(inner.drain(calls))
            override suspend fun cursor() = now(inner.cursor())
            override suspend fun take(calls: AccountCalls, row: com.plainbrowser.core.messagescore.QueueRow) = now(inner.take(calls, row))
            override suspend fun connected(isAgain: Boolean) { inner.connected(isAgain); throw java.io.IOException("disk") }
        }
        ContractServer().use { server ->
            Phone(server.server, rows = rows).use { phone -> runBlocking {
                phone.messages.start()
                phone.messages.setActive(true)
                until("connected") { phone.connection == ConnectionState.CONNECTED && inner.at >= 5uL }
                assertEquals((1uL..inner.at).toList(), inner.taken.toList())
                assertEquals(false, inner.connects.first())
                assertTrue(inner.connects.drop(1).all { it })
            } }
        }
    }

    /** Each session has a store of its own, opened when its stream begins for the first time, however often that ends and begins again. */
    @Test fun everySessionFillsItsOwnStore() {
        val opened = CopyOnWriteArrayList<SavedSession>()
        val stores = listOf(1, 2).associate { saved(it) to Rows((it * 10).toULong()) }
        val streams = AtomicInteger()
        // The first stream ends by itself.
        val server = calm { asked -> if (asked.path != "/v1/events" || streams.incrementAndGet() > 1) false else { begin(); piece(": hb\n"); end(); true } }
        fun places() = server.asked.filter { it.path == "/v1/events" }.map { it.token to it.query("after") }
        server.use {
            Phone(server.server, Vault(saved(1)), receivers = { session -> opened += session; stores.getValue(session) }).use { phone -> runBlocking {
                phone.messages.start()
                assertEquals(emptyList<SavedSession>(), opened.toList(), "no stream, no store")
                phone.messages.setActive(true)
                until("again on the same store") { stores.getValue(saved(1)).connects.toList() == listOf(false, true) }
                phone.messages.setActive(false)
                phone.messages.setActive(true)
                until("a third time") { stores.getValue(saved(1)).connects.size == 3 }
                assertEquals(listOf(saved(1)), opened.toList())
                phone.vault.session = saved(2)
                phone.begin(saved(2))
                until("the next one's") { stores.getValue(saved(2)).connects.isNotEmpty() }
                assertEquals(listOf(saved(1), saved(2)), opened.toList())
                assertEquals(3, stores.getValue(saved(1)).connects.size)
                assertEquals(setOf(token(1).text to "10", token(2).text to "20"), places().toSet())
            } }
        }
        assertEquals(emptyList<Throwable>(), server.faults)
    }

    /** Without its store a session asks the server for nothing: a row that nobody can keep would be lost. */
    @Test fun aStoreThatDoesNotOpenIsTriedAgain() {
        var faults = 3
        val pauses = CopyOnWriteArrayList<Duration>()
        val rows = Rows()
        val server = calm()
        server.use {
            Phone(server.server, waits = { time, _ -> pauses += time; assertEquals(0, server.count("/v1/queue") + server.count("/v1/events")) }, receivers = { if (faults-- > 0) throw java.io.IOException("disk"); rows }).use { phone -> runBlocking {
                phone.messages.start()
                phone.messages.setActive(true)
                until("connected") { phone.connection == ConnectionState.CONNECTED && rows.connects.isNotEmpty() }
                assertEquals(3, pauses.size)
                assertTrue(pauses[0] < pauses[1] && pauses[1] < pauses[2], "$pauses")
                assertEquals(-1, faults)
            } }
        }
        assertEquals(emptyList<Throwable>(), server.faults)
    }

    /** The next row must not be taken before it, or its place would be passed over. */
    @Test fun aRowThatCannotBeStoredComesAgain() {
        fun row(q: Int) = """{"kind":"void","q":$q,"at":5}"""
        var drains = 0
        val server = calm { asked -> when (asked.path) {
            "/v1/queue" -> { say(200, if (drains++ == 0) """{"rows":[],"head":0,"expired_through":0,"retired_prekeys":[]}""" else """{"rows":[${row(1)},${row(2)}],"head":2,"expired_through":0,"retired_prekeys":[]}"""); true }
            "/v1/events" -> { begin(); if (drains == 1) piece("event: row\nid: 1\ndata: ${row(1)}\n\nevent: row\nid: 2\ndata: ${row(2)}\n\n"); hold(); true }
            else -> false
        } }
        val inner = Rows()
        var refusals = 1
        val rows = object : QueueReceiver by inner { override suspend fun take(calls: AccountCalls, row: com.plainbrowser.core.messagescore.QueueRow) = if (refusals-- > 0) false else inner.take(calls, row) }
        live(server, rows = rows) {
            messages.setActive(true)
            until({ "both, but ${inner.taken}" }) { inner.taken.toList() == listOf<ULong>(1uL, 2uL) }
        }
    }

    /** Not in the words of our server: the account is asked, and an active one keeps its session. The stream waits until Plain is in front again. */
    @Test fun a401OfAnotherKindIsAskedAbout() {
        val refusals = AtomicInteger(1)
        val server = calm { asked -> if (asked.path != "/v1/events" || refusals.getAndDecrement() <= 0) false else { say(401, ""); true } }
        live(server) {
            messages.setActive(true)
            until("asked, and no stream") { server.count("/v1/account/status") == 1 && streams.get() == 0 && connection == ConnectionState.OFFLINE }
            assertEquals(1, server.count("/v1/events"))
            assertEquals(token(1), vault.session?.token)
            messages.setActive(false)
            messages.setActive(true)
            until("again") { connection == ConnectionState.CONNECTED }
        }
    }

    @Test fun aServerThatOnlyEndsStreamsIsNotAskedWithoutAPause() {
        for (event in listOf("event: rollover\ndata: {}\n\n", "event: resync\ndata: {\"head\":0}\n\n")) {
            val waited = CopyOnWriteArrayList<Duration>()
            val server = calm { asked -> if (asked.path != "/v1/events") false else { begin(); piece(event); end(); true } }
            live(server, waits = ReconnectWait { time, _ -> waited += time; if (waited.size >= 6) awaitCancellation() }) {
                messages.setActive(true)
                until("it waits") { waited.size == 6 }
                assertEquals(listOf("500ms", "1s", "2s", "5s", "15s", "30s"), waited.map { "$it" })
                // The first `rollover` alone was answered at once.
                assertEquals(7, server.count("/v1/events"))
            }
        }
    }

    @Test fun aNamedWaitIsKept() = listOf("/v1/queue", "/v1/events").forEach { path ->
        val waited = CopyOnWriteArrayList<Pair<Duration, Duration>>()
        val answers = ArrayDeque(listOf("Retry-After" to "9", "Retry-After" to "0", "Retry-After" to "1e9"))
        val server = calm { asked -> if (asked.path != path || answers.isEmpty()) false else { say(503, "", answers.removeFirst()); true } }
        live(server, waits = ReconnectWait { time, atLeast -> waited += time to atLeast }) {
            messages.setActive(true)
            until("connected") { connection == ConnectionState.CONNECTED }
            assertEquals(listOf(9.seconds to 9.seconds, 1.seconds to 0.seconds, 24.hours to 24.hours), waited.toList())
        }
    }

    /** The waits themselves, on the phone's own clock: good news ends one, but never its first step, and never the time a server named. */
    @Test fun goodNewsEndsAWait() {
        val server = calm { asked -> if (asked.path != "/v1/events") false else { say(500, ""); true } }
        live(server, waits = null) {
            messages.setActive(true)
            // 0.5 s and 1 s; the third would be 2 s.
            until("three") { server.count("/v1/events") == 3 }
            val time = measureTime {
                until("four") { messages.wake(WakeReason.NETWORK_IS_BACK); server.count("/v1/events") == 4 }
            }
            assertTrue(time in 300.milliseconds..1500.milliseconds, "$time")
        }
    }

    /** What the server asked for is not shortened by any news. */
    @Test fun goodNewsDoesNotEndANamedWait() {
        val asked = CopyOnWriteArrayList<Duration>()
        val server = calm { one -> if (one.path != "/v1/events") false else { asked += System.nanoTime().nanoseconds; say(503, "", "Retry-After" to "2"); true } }
        live(server, waits = null) {
            messages.setActive(true)
            until("two") { messages.wake(WakeReason.NETWORK_IS_BACK); asked.size == 2 }
            assertTrue(asked[1] - asked[0] >= 1990.milliseconds, "${asked[1] - asked[0]}")
        }
    }

    /** News from before a wait has brought a connect already, or was for nothing. */
    @Test fun oldNewsEndsNoWait() {
        val asked = CopyOnWriteArrayList<Duration>()
        lateinit var wake: () -> Unit
        val server = calm { one ->
            if (one.path != "/v1/events") false else {
                asked += System.nanoTime().nanoseconds
                // This connect is under way, so nobody waits.
                wake()
                say(500, "")
                true
            }
        }
        live(server, waits = null) {
            wake = { messages.wake(WakeReason.PHONE_IS_AWAKE) }
            messages.setActive(true)
            until("three") { asked.size == 3 }
            assertTrue(asked[2] - asked[1] >= 990.milliseconds, "${asked[2] - asked[1]}")
        }
    }

    @Test fun everyEventReachesWhoeverWantsIt() {
        val id = ID16(1uL, 2uL)
        val server = calm { asked ->
            if (asked.path != "/v1/events") false else {
                begin()
                piece("event: read\ndata: {\"conversation_id\":\"$id\",\"seq\":1}\n\nevent: settings\ndata: {\"revision\":1}\n\nevent: history\ndata: {\"head\":1}\n\nevent: profile\ndata: {\"revision\":1}\n\n")
                piece("event: party\ndata: {}\n\nevent: read\ndata: {}\n\n: hb\nevent: meta\ndata: {\"head\":0,\"expired_through\":0,\"retired_prekeys\":[],\"generation\":1}\n\n")
                hold()
                true
            }
        }
        val rows = Rows()
        live(server, rows = rows) {
            messages.setActive(true)
            until("all") { rows.told.size == 5 }
            assertEquals(listOf("Read", "Settings", "History", "Profile", "Meta"), rows.told.toList())
        }
    }

    // What may not grow.

    /** A server that never ends: lines, comments, events, one line, a refusal. Nothing of it is held, and the next connect comes after a longer wait. */
    @Test fun aServerThatSendsWithoutAnEndCostsLittle() {
        val block = "x".repeat(1 shl 16)
        val events = AtomicInteger()
        val endless = mapOf<String, Reply.() -> Unit>(
            "comments" to { begin(); repeat(Int.MAX_VALUE) { piece(": hb\n".repeat(10_000)) } },
            "events that nobody knows" to { begin(); repeat(Int.MAX_VALUE) { piece("event: party\ndata: $block\n\n") } },
            "one line" to { begin(); repeat(Int.MAX_VALUE) { piece(block) } },
            "one event" to { begin(); repeat(Int.MAX_VALUE) { piece("data: $block\n"); events.incrementAndGet() } },
            "a refusal" to { raw("HTTP/1.1 503 S\r\nTransfer-Encoding: chunked\r\n\r\n"); repeat(Int.MAX_VALUE) { piece(block) } },
            "a head" to { raw("HTTP/1.1 200 S\r\n"); repeat(Int.MAX_VALUE) { raw("X-More: $block\r\n") } },
            "a line of the head" to { raw("HTTP/1.1 200 S\r\nX-More: "); repeat(Int.MAX_VALUE) { raw(block) } },
        )
        for ((name, send) in endless) {
            val sent = AtomicLong()
            val waited = CopyOnWriteArrayList<Duration>()
            val server = calm { asked ->
                if (asked.path != "/v1/events") false else {
                    try { send() } finally { sent.incrementAndGet() }
                    true
                }
            }
            live(server, waits = ReconnectWait { time, _ -> waited += time; if (waited.size == 3) awaitCancellation() }) {
                messages.setActive(true)
                until({ "$name: $waited" }, 40.seconds) { waited.size == 3 }
                assertEquals(listOf("500ms", "1s", "2s"), waited.map { "$it" }, name)
                until({ "$name: the server hears that nobody listens: $sent times, ${server.asked.size} asked, ${server.open} open" }) { sent.get() >= 3 && sent.get() == server.count("/v1/events").toLong() }
                assertEquals(1, mostStreams.get(), name)
                // A head that is too long is asked for again by the library itself, when the connection was an old one.
                if ("head" !in name) assertEquals(3, server.count("/v1/events"), name)
            }
        }
        // An event is left at 1 MiB and not at the end of the stream; the rest was on its way.
        assertTrue(events.get() * block.length / 3 < 8 shl 20, "${events.get()}")
    }

    /** The same for an answer, whatever its status. */
    @Test fun anAnswerWithoutAnEndIsLeft() {
        for (status in listOf(200, 400)) {
            val server = calm { asked -> if (asked.path != "/v1/unread") false else { raw("HTTP/1.1 $status S\r\nTransfer-Encoding: chunked\r\n\r\n"); repeat(Int.MAX_VALUE) { piece("x".repeat(1 shl 16)) }; true } }
            live(server) {
                val time = measureTime { assertTrue(error() is ServerError.Unreadable) }
                assertTrue(time < 5.seconds, "$time")
            }
        }
    }

    /** Lines that are there already come without a wait. Whoever leaves Plain meanwhile is heard all the same. */
    @Test fun aFloodDoesNotHoldTheDoor() {
        val server = calm { asked -> if (asked.path != "/v1/events") false else { begin(); repeat(Int.MAX_VALUE) { piece(": hb\n".repeat(10_000)) }; true } }
        live(server) {
            messages.setActive(true)
            until("connected") { connection == ConnectionState.CONNECTED }
            val time = measureTime { messages.setActive(false) }
            until("no stream") { streams.get() == 0 }
            assertTrue(time < 1.seconds, "$time")
        }
    }

    // What is told.

    /** Marks in every place where something private can stand, and then a look into all that is written or printed. */
    @Test fun nothingPrivateIsWrittenDown() {
        val mark = "zzmark"
        val private = listOf(mark, token(1).text, "$mark-key")
        val server = calm { asked ->
            when (asked.path) {
                "/v1/accounts/$mark" -> { say(400, refusal("$mark-code", ",\"detail\":\"$mark\""), "X-Mark" to mark); true }
                "/v1/handles/$mark" -> { cut(); true }
                "/v1/events" -> { say(503, refusal("$mark-code"), "X-Mark" to mark); true }
                else -> false
            }
        }
        live(server) {
            val printed = CopyOnWriteArrayList<String>()
            fun print(value: Any?) { printed += "$value"; if (value is Throwable) printed += value.stackTraceToString() }
            for (path in listOf("/v1/accounts/$mark?q=$mark", "/v1/handles/$mark")) {
                val call = { token: String -> ApiCall("POST", path, token, mark.toByteArray(), "$mark-key") }
                try { messages.ask(call = call) } catch (error: ServerError) { print(error); print(error.shown); print((error as? ServerError.Refused)?.details()) }
                print(call(token(1).text))
            }
            messages.setActive(true)
            until("the stream was refused") { log.any { "events" in it } }
            val kind = OperationKind(mark) { mark }
            val operations = Operations(scope, OperationsInMemory(), messages, { Identifiers.makeClientID(1uL) }, { BootTime(Duration.ZERO, 1) })
            print(kind)
            print(operations.run(kind, mark) { Draft("POST", "/v1/accounts/$mark", mark.toByteArray()) })
            print(operations.run(kind) { Draft("POST", "/v1/settings", mark.toByteArray()) })
            print(Operation(mark, ID16(1uL, 2uL), Draft("POST", mark, mark.toByteArray()), BootTime(Duration.ZERO, 1)))
            print(Draft("POST", mark, mark.toByteArray()))
            print(vault.session)
            print(token(1))
            messages.events().let(::print)
            assertTrue(log.isNotEmpty())
            for (line in log + printed) for (secret in private) assertFalse(secret in line, line)
            assertTrue(log.all { Regex("""ApiCall\((GET|POST) /v1/[a-z-]+\) (refused \d+|[A-Z_]+)""").matches(it) }, "$log")
        }
    }
}
