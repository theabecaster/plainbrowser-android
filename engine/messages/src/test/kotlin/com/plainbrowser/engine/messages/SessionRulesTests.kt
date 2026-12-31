package com.plainbrowser.engine.messages

import com.plainbrowser.core.http.ApiAnswer
import com.plainbrowser.core.http.ApiCall
import com.plainbrowser.core.http.ApiStream
import com.plainbrowser.core.http.HttpFailure
import com.plainbrowser.core.http.PlainApi
import com.plainbrowser.core.http.PlainHttp
import com.plainbrowser.core.messagescore.ID16
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.Test

/** What is known of the session, and when: a late answer, an owed question, a version that is too old, a disk that refuses. */
class SessionRulesTests {
    private fun refusal(code: String, more: String = "") = """{"error":"$code","message":"m"$more}"""
    private val active = """{"state":"active"}"""

    private fun calm(other: Reply.(Asked) -> Boolean) = Loopback { asked ->
        if (!other(asked)) when (asked.path) {
            "/v1/queue" -> say(200, """{"rows":[],"head":0,"expired_through":0,"retired_prekeys":[]}""")
            "/v1/account/status" -> say(200, active)
            "/v1/events" -> { begin(); piece(": hb\n"); hold() }
            else -> say(200, "{}")
        }
    }

    private fun live(server: Loopback, vault: Vault = Vault(saved()), waits: ReconnectWait = ReconnectWait { _, _ -> }, rests: suspend (Duration) -> Unit = { awaitCancellation() }, body: suspend Phone.() -> Unit) = server.use {
        Phone(server.server, vault, waits = waits, rests = rests).use { phone -> runBlocking { phone.messages.start(); phone.body() } }
        assertEquals(emptyList<Throwable>(), server.faults)
    }

    private fun Loopback.count(path: String) = asked.count { it.path == path }
    private suspend fun Phone.error(path: String): ServerError =
        try { messages.ask { ApiCall("GET", path, it) }; fail("an answer, and no error") } catch (error: ServerError) { error }

    /** Nobody says why the token was refused, and no stream runs that would show whether it is good. */
    @Test fun aQuestionWithoutAnAnswerStaysOwed() {
        val answers = ArrayDeque(listOf(503 to "", 503 to """{"error":"unavailable","retry_after_s":40}""", 200 to "[]", 200 to """{"state":"party"}""", 404 to refusal("not_found")))
        val server = calm { asked -> when (asked.path) {
            "/v1/unread" -> { say(401, refusal("session_invalid")); true }
            "/v1/account/status" -> { val (status, text) = answers.removeFirstOrNull() ?: (200 to active); say(status, text); true }
            else -> false
        } }
        val rests = CopyOnWriteArrayList<Duration>()
        live(server, Vault(saved().copy(isEnrolled = false)), rests = rests::add) {
            messages.setActive(true)
            assertTrue(error("/v1/unread") is ServerError.Refused)
            until({ "over, but $account after ${server.count("/v1/account/status")}" }) { account == AccountState.SIGN_IN_AGAIN }
            assertEquals(6, server.count("/v1/account/status"))
            // The longer one of the ladder and what the server asks for.
            assertEquals(listOf("500ms", "40s", "2s", "5s", "15s"), rests.map { "$it" })
        }
    }

    /** A question that waits is asked by nobody meanwhile, and neither behind nor by coming back sooner than the server wants. */
    @Test fun aNamedWaitHoldsForTheQuestion() {
        val gate = CountDownLatch(1)
        val server = calm { asked -> when (asked.path) {
            "/v1/unread" -> { say(401, refusal("session_invalid")); true }
            "/v1/account/status" -> { gate.await(10, TimeUnit.SECONDS); say(503, """{"error":"unavailable","retry_after_s":40}"""); true }
            else -> false
        } }
        val rests = CopyOnWriteArrayList<Duration>()
        live(server, Vault(saved().copy(isEnrolled = false)), rests = { rests += it; awaitCancellation() }) {
            messages.setActive(true)
            val first = scope.async { error("/v1/unread") }
            until("asked") { server.count("/v1/account/status") == 1 }
            messages.setActive(false)
            gate.countDown()
            assertTrue(first.await() is ServerError.Refused)
            assertEquals(emptyList<Duration>(), rests.toList())
            messages.setActive(true)
            until("it rests") { rests.size == 1 }
            assertTrue(rests[0] in 30.seconds..40.seconds, "${rests[0]}")
            assertTrue(error("/v1/unread") is ServerError.Refused)
            assertEquals(listOf(1, 1), listOf(server.count("/v1/account/status"), rests.size))
        }
    }

    /** Behind, nobody looks at what the status would change. It stays owed, and the way back asks. */
    @Test fun nothingIsAskedBehind() = listOf(401 to "session_invalid", 403 to "account_banned").forEach { (status, code) ->
        val server = calm { asked -> if (asked.path != "/v1/unread") false else { say(status, refusal(code)); true } }
        live(server, Vault(saved().copy(isEnrolled = false))) {
            assertEquals(code, error("/v1/unread").codeOrNull)
            // Nothing reports that nothing is asked.
            delay(100)
            assertEquals(0, server.count("/v1/account/status"))
            messages.setActive(true)
            until("asked") { server.count("/v1/account/status") == 1 }
            until("answered") { account == if (status == 401) AccountState.SIGN_IN_AGAIN else AccountState.SETTING_UP }
        }
    }

    /** Behind, nobody asks why the token is refused, so no try gets further than the last one. After three nothing is sent until Plain is back in front. */
    @Test fun behindARefusedTokenIsTriedThreeTimes() {
        var takes = false
        val server = calm { asked -> when (asked.path) {
            "/v1/invites" -> { if (takes) say(200, """{"code":"a"}""") else say(401, refusal("session_invalid")); true }
            "/v1/account/status" -> { say(503, ""); true }
            else -> false
        } }
        live(server, Vault(saved().copy(isEnrolled = false))) {
            var time = 5.hours
            val kind = OperationKind("invite") { answer -> answer.read { it.string("code") } }
            val operations = Operations(scope, OperationsInMemory(), messages.callsOf(account(1)), { ID16(server.asked.size.toULong(), 9uL) }, { BootTime(time, 1) }) { time += it }
            val made = ArrayList<String>()
            suspend fun wish(which: String) = operations.run(kind, which) { made += which; Draft("POST", "/v1/invites", ByteArray(0)) }
            for (round in 1..2) {
                val from = time
                assertTrue(((wish("one") as? Outcome.Unknown)?.error as? ServerError.Refused)?.isBare == true)
                assertEquals(3 * round, server.asked.count { it.path == "/v1/invites" })
                assertTrue(time - from < 1.minutes, "${time - from}")
                // The same one, another one, and who asks for something else.
                assertTrue(wish("one") is Outcome.Unknown)
                assertTrue(wish("two") is Outcome.Unknown)
                assertEquals(MessagesError.NotSignedIn, error("/v1/unread").shown)
                assertEquals(listOf(3 * round, 0), listOf(server.count("/v1/invites"), server.count("/v1/unread")))
                // It had its three, and the way back gives it three more.
                messages.setActive(true)
                messages.setActive(false)
            }
            messages.setActive(true)
            val back = scope.async { wish("one") }
            until("in front it goes on") { server.count("/v1/invites") > 10 }
            takes = true
            assertEquals("a", (back.await() as? Outcome.Done)?.value)
            assertEquals(1, server.asked.filter { it.path == "/v1/invites" }.map { it.headers["idempotency-key"] }.distinct().size)
            // The other one was never sent, so its body is made of what holds now.
            assertEquals("a", (wish("two") as? Outcome.Done)?.value)
            assertEquals(listOf("one", "two", "two", "two"), made)
        }
    }

    /** It ends with whatever is known of the session, and it is about being behind alone. */
    @Test fun theRestEndsWithItsReason() {
        fun state(isInFront: Boolean, times: Int) = SessionState(ThisVersion()).apply { begin(saved()); this.isInFront = isInFront; repeat(times) { doubt() } }
        assertEquals(listOf(false, true, false), listOf(state(false, 2), state(false, 3), state(true, 9)).map { it.isAtRest })
        assertFalse(state(true, 9).apply { isInFront = false }.isAtRest)
        for (known in listOf<SessionState.() -> Unit>({ isInFront = true }, { ban(3, isKnown = true) }, { opened() }, { begin(saved()) }, { end() })) assertFalse(state(false, 5).apply(known).isAtRest)
        assertTrue(state(false, 3).apply { owe() }.isAtRest)
    }

    /** One question is one try, however many refusals come meanwhile: whoever waits hears it, and what is still owed waits for the ladder. */
    @Test fun aServerThatKeepsRefusingKeepsNobodyWaiting() {
        val gates = List(4) { CountDownLatch(1) }
        val number = AtomicInteger()
        val server = calm { asked -> when (asked.path) {
            "/v1/unread" -> { say(401, refusal("session_invalid")); true }
            "/v1/account/status" -> { gates[number.getAndIncrement()].await(10, TimeUnit.SECONDS); say(200, active); true }
            else -> false
        } }
        val rests = CopyOnWriteArrayList<Pair<Duration, CompletableDeferred<Unit>>>()
        live(server, Vault(saved().copy(isEnrolled = false)), rests = { time -> CompletableDeferred<Unit>().also { rests += time to it }.await() }) {
            messages.setActive(true)
            var first = scope.async { error("/v1/unread") }
            for (n in 0..2) {
                until("question $n") { number.get() == n + 1 }
                val asked = server.count("/v1/unread")
                val second = scope.async { error("/v1/unread") }
                until("refused") { server.count("/v1/unread") == asked + 1 }
                // The client alone knows when it has heard it.
                delay(150)
                gates[n].countDown()
                until({ "whoever waits hears it, and it rests: ${rests.size}, ${number.get()} asked" }) { first.isCompleted && second.isCompleted && rests.size == n + 1 }
                assertEquals(listOf(n + 1, AccountState.SETTING_UP), listOf(number.get(), account))
                first = second
                rests[n].second.complete(Unit)
            }
            assertEquals(listOf("500ms", "1s", "2s"), rests.map { "${it.first}" })
            gates[3].countDown()
            until("over") { account == AccountState.SIGN_IN_AGAIN }
        }
    }

    /** What the server asked for holds for the account: by leaving and coming back, or by beginning again, nobody connects sooner. */
    @Test fun aNamedWaitOfTheStreamOutlivesTheStream() = listOf("/v1/queue", "/v1/events").forEach { path ->
        val server = calm { asked -> if (asked.path != path) false else { say(503, "", "Retry-After" to "120"); true } }
        val waited = CopyOnWriteArrayList<Duration>()
        live(server, waits = ReconnectWait { time, atLeast -> waited += minOf(time, atLeast); awaitCancellation() }) {
            messages.setActive(true)
            until("it waits") { waited.size == 1 }
            for (again in listOf<suspend () -> Unit>({ messages.setActive(false); messages.setActive(true) }, { messages.begin(saved()) }, { vault.session = saved(); messages.signOut(); messages.begin(SavedSession(account(1), token(5))) })) {
                val before = waited.size
                again()
                until({ "it waits again: $waited, ${server.asked.size} asked" }) { waited.size == before + 1 }
            }
            assertEquals(1, server.count(path))
            assertTrue(waited.drop(1).all { it in 100.seconds..120.seconds }, "$waited")
            // Another account has done nothing.
            messages.begin(saved(2))
            until("the other one asks") { server.count(path) == 2 }
        }
    }

    /** What it heard of the connection is over before the first row comes, and no two calls run at once. */
    @Test fun theReceiverHearsOneThingAfterTheOther() {
        val said = CopyOnWriteArrayList<String>()
        val gate = CompletableDeferred<Unit>()
        val rows = object : QueueReceiver by Rows() {
            override suspend fun connected(isAgain: Boolean) { said += "connected"; gate.await(); said += "heard" }
            override suspend fun acknowledge(calls: AccountCalls) = false
            override suspend fun take(calls: AccountCalls, row: com.plainbrowser.core.messagescore.QueueRow): Boolean { said += "row"; return true }
        }
        val server = calm { asked -> if (asked.path != "/v1/events") false else { begin(); piece("event: row\nid: 1\ndata: {\"kind\":\"void\",\"q\":1,\"at\":5}\n\n"); hold(); true } }
        server.use {
            Phone(server.server, rows = rows).use { phone -> runBlocking {
                phone.messages.start()
                phone.messages.setActive(true)
                until("connected") { said.isNotEmpty() }
                // Nothing reports that nothing is told.
                delay(100)
                assertEquals(listOf("connected"), said.toList())
                gate.complete(Unit)
                until("the row") { said.size == 3 }
                assertEquals(listOf("connected", "heard", "row"), said.toList())
            } }
        }
    }

    /** The server ends it while the disk still writes what was before. */
    @Test fun aSessionThatEndsWhileItBeginsAgainStaysEnded() {
        val server = calm { asked -> if (asked.path != "/v1/unread") false else { say(401, refusal("session_invalid", ",\"reason\":\"device_removed\"")); true } }
        val (writing, gate) = List(2) { CompletableDeferred<Unit>() }
        val disk = Vault(saved())
        var isSlow = false
        val vault = object : SessionVault by disk {
            override suspend fun ended(session: SavedSession, why: SessionEnd?) {
                if (isSlow) { writing.complete(Unit); gate.await() }
                disk.ended(session, why)
            }
        }
        server.use {
            Phone(server.server, disk, stored = vault).use { phone -> runBlocking {
                phone.messages.start()
                disk.isDiskFull = true
                phone.error("/v1/unread")
                until("over") { phone.account == AccountState.SIGN_IN_AGAIN }
                disk.session = saved(2)
                phone.messages.begin(saved(2))
                until("the next") { phone.account == AccountState.READY }
                disk.isDiskFull = false
                isSlow = true
                val again = phone.scope.async { phone.messages.begin(saved(2)) }
                writing.await()
                assertEquals(SessionEnd.REMOVED, (phone.error("/v1/unread") as ServerError.Refused).reason)
                gate.complete(Unit)
                again.await()
                assertTrue(phone.error("/v1/unread") is ServerError.NoToken)
                until("said") { phone.account == AccountState.SIGN_IN_AGAIN && phone.ended == SessionEnd.REMOVED }
                assertEquals(2, server.asked.size)
            } }
        }
    }

    /** What the server says of one session is for that one alone, also when it is heard late, and whoever signs in with one that is over ends nobody else's. */
    @Test fun anEndIsForTheSessionThatItNames() = listOf(2 to AccountState.READY, 1 to AccountState.SIGN_IN_AGAIN).forEach { (next, state) ->
        val server = calm { asked -> if (asked.path != "/v1/unread") false else { say(401, refusal("session_invalid", ",\"reason\":\"device_removed\"")); true } }
        live(server) {
            val (heard, gate) = List(2) { CompletableDeferred<Unit>() }
            answered = { heard.complete(Unit); gate.await() }
            val late = scope.async { error("/v1/unread") }
            heard.await()
            answered = { }
            vault.session = saved(next)
            messages.begin(saved(next))
            gate.complete(Unit)
            late.await()
            until("$next: $state") { account == state && (vault.session == null) == (next == 1) }
            messages.begin(saved(1))
            if (next == 1) assertTrue(error("/v1/other") is ServerError.NoToken) else {
                assertEquals(null, try { messages.ask { ApiCall("GET", "/v1/other", it) }; null } catch (error: ServerError) { "$error" })
                assertEquals(token(2).text, server.asked.last().token)
                assertEquals(listOf(AccountState.READY, token(2)), listOf(account, vault.session?.token))
            }
        }
    }

    /** A rest that nobody needs any more must not hold up the next question. */
    @Test fun anOpenedStreamEndsTheRest() {
        val queue = CountDownLatch(1)
        val number = AtomicInteger()
        val server = calm { asked -> when (asked.path) {
            "/v1/unread" -> { say(401, refusal("session_invalid")); true }
            "/v1/queue" -> { queue.await(10, TimeUnit.SECONDS); false }
            "/v1/account/status" -> { if (number.incrementAndGet() == 1) say(503, "") else say(200, active); true }
            else -> false
        } }
        live(server) {
            messages.setActive(true)
            assertTrue(error("/v1/unread") is ServerError.Refused)
            assertEquals(listOf(1, AccountState.READY), listOf(number.get(), account))
            queue.countDown()
            until("connected") { connection == ConnectionState.CONNECTED }
            assertTrue(error("/v1/unread") is ServerError.Refused)
            until("over") { account == AccountState.SIGN_IN_AGAIN }
            assertEquals(2, number.get())
        }
    }

    /** The server refused it before the stream opened, and the word comes after. It is no ban, but a reason to ask. */
    @Test fun anOldBanIsAskedAbout() {
        val gate = CountDownLatch(1)
        val server = calm { asked -> if (asked.path != "/v1/invites") false else { gate.await(10, TimeUnit.SECONDS); say(403, refusal("account_banned")); true } }
        live(server) {
            val old = scope.async { error("/v1/invites") }
            until("asked") { server.count("/v1/invites") == 1 }
            messages.setActive(true)
            until("connected") { connection == ConnectionState.CONNECTED }
            gate.countDown()
            assertEquals("account_banned", old.await().codeOrNull)
            until("the status") { server.count("/v1/account/status") == 1 }
            assertEquals(ConnectionState.CONNECTED, connection)
            assertEquals(listOf(1, 0), listOf(server.count("/v1/events"), vault.told.size))
        }
    }

    /** A doubt ends with what came after it: a stream that opened, or a ban. */
    @Test fun aDoubtDoesNotOutliveItsReason() {
        fun doubted() = SessionState(ThisVersion()).apply { begin(saved()); doubt() }
        assertEquals(SessionState.Learned.OVER, doubted().isWell())
        assertEquals(SessionState.Learned.NOTHING, doubted().apply { opened(); owe() }.isWell())
        assertEquals(SessionState.Learned.LIFTED, doubted().apply { ban(null, isKnown = false) }.isWell())
        assertEquals(SessionState.Learned.NOTHING, doubted().apply { begin(saved(2)); owe() }.isWell())
    }

    /** The old client hears that the session is over while the same session begins again, and the last stream has not ended yet. */
    @Test fun anEndThatComesWhileItBeginsAgainIsTold() {
        val server = calm { asked -> if (asked.path != "/v1/unread") false else { say(401, refusal("session_invalid", ",\"reason\":\"device_removed\"")); true } }
        live(server) {
            val (heard, gate, end) = List(3) { CompletableDeferred<Unit>() }
            messages.setActive(true)
            until("connected") { connection == ConnectionState.CONNECTED }
            ending = { end.await() }
            answered = { heard.complete(Unit); gate.await() }
            val late = scope.async { error("/v1/unread") }
            heard.await()
            answered = { }
            val again = scope.async { messages.begin(saved(1)) }
            until("the last one is closed") { connection == ConnectionState.OFFLINE }
            gate.complete(Unit)
            late.await()
            end.complete(Unit)
            again.await()
            until({ "over, but $account $ended" }) { account == AccountState.SIGN_IN_AGAIN && ended == SessionEnd.REMOVED && vault.session == null }
        }
    }

    /** The connection breaks at the moment in which the run is ended by somebody else. What is shown by then is no longer for it to say. */
    @Test fun aRunThatIsOverSaysNothingMore() = runBlocking {
        val said = CopyOnWriteArrayList<ConnectionState>()
        lateinit var run: Job
        val api = object : PlainApi {
            override suspend fun send(call: ApiCall, limit: Int): ApiAnswer = fail("nothing is asked")
            override suspend fun <T> stream(call: ApiCall, use: suspend (ApiStream) -> T): T { run.cancel(); throw HttpFailure(HttpFailure.Kind.CONNECTION_LOST) }
            override fun close() = Unit
        }
        val host = object : LiveStream.Host {
            override val token = token(1).text
            override val number = 1L
            override fun opened() = fail<Unit>("it never opened")
            override fun named(wait: Duration) = fail<Unit>("nobody names a time")
            override fun show(state: ConnectionState) { said += state }
            override suspend fun refused(number: Long, error: ServerError.Refused) = LiveStream.After(false)
            override suspend fun revoked() = LiveStream.After(false)
            override suspend fun ask(limit: Int, call: (token: String) -> ApiCall): ApiAnswer = fail("the rows ask nothing")
        }
        val rows = object : QueueReceiver by Rows() { override suspend fun drain(calls: AccountCalls) = Drained.Whole }
        run = launch(start = CoroutineStart.LAZY) { LiveStream(ServerCalls(api, { }, ThisVersion()), { rows }, host, { Duration.ZERO }, { 0.5 }, { _, _ -> }).run() }
        run.join()
        assertEquals(listOf(ConnectionState.CONNECTING), said.toList())
    }

    /** While the disk writes what one answer said, the next reason to ask comes. It is not taken for answered. */
    @Test fun aReasonThatComesWhileTheDiskWritesStaysOwed() {
        val server = calm { asked -> when (asked.path) {
            "/v1/invites" -> { say(403, refusal("account_banned")); true }
            "/v1/unread" -> { say(401, refusal("session_invalid")); true }
            "/v1/account/status" -> { say(200, """{"state":"banned","rule":3}"""); true }
            else -> false
        } }
        val (writing, gate) = List(2) { CompletableDeferred<Unit>() }
        val disk = Vault(saved().copy(isEnrolled = false))
        val vault = object : SessionVault by disk {
            override suspend fun banned(session: SavedSession, isBanned: Boolean, rule: Int?) {
                if (rule != null && !writing.isCompleted) { writing.complete(Unit); gate.await() }
                disk.banned(session, isBanned, rule)
            }
        }
        server.use {
            Phone(server.server, disk, stored = vault, rests = { }).use { phone -> runBlocking {
                phone.messages.start()
                phone.messages.setActive(true)
                phone.error("/v1/invites")
                writing.await()
                val second = phone.scope.async { phone.error("/v1/unread") }
                until("refused") { server.count("/v1/unread") == 1 }
                // The client alone knows when it has heard it.
                delay(150)
                assertEquals(1, server.count("/v1/account/status"))
                gate.complete(Unit)
                assertTrue(second.await() is ServerError.Refused)
                until("asked again") { server.count("/v1/account/status") == 2 }
            } }
        }
    }

    /** A version that is too old does not even begin a stream, whose first question would be refused in here. */
    @Test fun noStreamForAVersionThatIsTooOld() {
        val version = ThisVersion()
        val state = SessionState(version).apply { begin(saved()); isInFront = true }
        assertTrue(state.mayStream)
        version.isTooOld = true
        assertFalse(state.mayStream)
    }

    @Test fun anOldAnswerDoesNotLiftANewerBan() {
        val (gate, second) = List(2) { CountDownLatch(1) }
        val number = AtomicInteger()
        val server = calm { asked -> when (asked.path) {
            "/v1/unread" -> { say(401, refusal("session_invalid")); true }
            "/v1/invites" -> { say(403, refusal("account_banned")); true }
            "/v1/account/status" -> {
                if (number.incrementAndGet() == 1) { gate.await(10, TimeUnit.SECONDS); say(200, active) } else { second.await(10, TimeUnit.SECONDS); say(200, """{"state":"banned","rule":3}""") }
                true
            }
            else -> false
        } }
        val vault = Vault(saved().copy(isEnrolled = false))
        live(server, vault, rests = { }) {
            messages.setActive(true)
            val old = scope.async { error("/v1/unread") }
            until("asked") { number.get() == 1 }
            assertEquals("account_banned", error("/v1/invites").codeOrNull)
            until("banned") { account == AccountState.BANNED }
            gate.countDown()
            until("asked anew") { number.get() == 2 }
            assertEquals(AccountState.BANNED, account)
            second.countDown()
            until("the rule") { rule == 3 }
            assertTrue(old.await() is ServerError.Refused)
            assertEquals(listOf("banned true null", "banned true 3"), vault.told.toList())
            assertEquals(token(1), vault.session?.token)
        }
    }

    @Test fun aLiftedBanOpensNoStreamBehind() {
        val waits = CopyOnWriteArrayList<CompletableDeferred<Unit>>()
        val server = calm { asked -> if (asked.path != "/v1/events") false else { say(403, refusal("account_banned")); true } }
        live(server, waits = ReconnectWait { _, _ -> CompletableDeferred<Unit>().also(waits::add).await() }) {
            messages.setActive(true)
            until("it waits after the second") { waits.size == 1 }
            messages.setActive(false)
            waits[0].complete(Unit)
            // Nothing reports that nothing is opened.
            delay(200)
            assertEquals(listOf(2, 2), listOf(server.count("/v1/queue"), server.count("/v1/events")))
            assertEquals(0, streams.get())
        }
    }

    /** After the first 426 this process sends nothing more: no question, no stream, no sign-out, whoever signs in. */
    @Test fun aVersionThatIsTooOldSendsNothing() {
        val server = calm { asked -> if (asked.path != "/v1/unread") false else { say(426, refusal("upgrade_required")); true } }
        live(server) {
            messages.setActive(true)
            until("connected") { connection == ConnectionState.CONNECTED }
            assertEquals(MessagesError.UpdateRequired, error("/v1/unread").shown)
            until("no stream") { account == AccountState.UPDATE_REQUIRED && streams.get() == 0 }
            val before = server.asked.size
            assertEquals(MessagesError.UpdateRequired, error("/v1/unread").shown)
            vault.session = saved(2)
            messages.begin(saved(2))
            messages.setActive(false)
            messages.setActive(true)
            assertEquals(MessagesError.UpdateRequired, error("/v1/invites").shown)
            messages.signOut()
            assertFalse(messages.settleSignOuts())
            until("nothing is open") { clients.get() == 0 }
            assertEquals(before, server.asked.size)
            assertEquals(listOf(token(2)), vault.owed.toList())
            assertEquals(MessagesEvent.Account(AccountState.UPDATE_REQUIRED), messages.events().first())
        }
    }

    @Test fun anEndedSessionStaysEndedWhenTheDiskRefuses() {
        val server = calm { asked -> if (asked.path != "/v1/unread") false else { say(401, refusal("session_invalid", ",\"reason\":\"device_removed\"")); true } }
        val vault = Vault(saved()).apply { isDiskFull = true }
        live(server, vault) {
            assertEquals(SessionEnd.REMOVED, (error("/v1/unread") as ServerError.Refused).reason)
            until("over") { account == AccountState.SIGN_IN_AGAIN }
            assertEquals(token(1), vault.session?.token)
            messages.start()
            messages.setActive(true)
            assertTrue(error("/v1/unread") is ServerError.NoToken)
            messages.begin(saved())
            assertTrue(error("/v1/unread") is ServerError.NoToken)
            assertEquals(MessagesEvent.Account(AccountState.SIGN_IN_AGAIN), messages.events().first())
            assertEquals(1, server.asked.size)
            messages.setActive(false)
            vault.isDiskFull = false
            messages.setActive(true)
            until("written") { vault.session == null }
            assertEquals(listOf("ended REMOVED"), vault.told.toList())
        }
    }

    /** The status was read before the account went: what the stream or another call says since must not be answered with it (`event: revoked`, a bare 401). */
    @Test fun anOldAnswerDoesNotAnswerANewDoubt() = listOf("/v1/events", "/v1/invites").forEach { newer ->
        val (gate, revoke) = List(2) { CountDownLatch(1) }
        val number = AtomicInteger()
        val server = calm { asked -> when (asked.path) {
            "/v1/invites" -> { say(401, refusal("session_invalid")); true }
            "/v1/account/status" -> {
                if (number.incrementAndGet() == 1) { gate.await(10, TimeUnit.SECONDS); say(200, active) } else say(401, refusal("session_invalid", ",\"reason\":\"account_deleted\""))
                true
            }
            "/v1/events" -> { begin(); piece(": hb\n"); revoke.await(10, TimeUnit.SECONDS); piece("event: revoked\ndata: {}\n\n"); hold(); true }
            "/v1/doubt" -> { say(401, refusal("session_invalid")); true }
            else -> false
        } }
        live(server, rests = { }) {
            messages.setActive(true)
            until("connected") { connection == ConnectionState.CONNECTED }
            val first = scope.async { error("/v1/doubt") }
            until("asked") { number.get() == 1 }
            val second = if (newer == "/v1/events") null.also { revoke.countDown(); until("the server ended the stream") { connection != ConnectionState.CONNECTED || streams.get() == 0 } } else scope.async { error(newer) }
            until("heard") { second == null || server.count(newer) == 1 }
            // The client alone knows when it has heard it.
            delay(150)
            gate.countDown()
            until({ "deleted, but $account" }) { account == AccountState.SIGNED_OUT && ended == SessionEnd.DELETED }
            assertEquals(2, number.get())
            assertTrue((first.await() as ServerError.Refused).isBare)
            assertTrue(second == null || (second.await() as ServerError.Refused).isBare)
            revoke.countDown()
        }
    }

    /** Front and back while the last stream is still closing: whoever comes next waits for it, however many gave up before. */
    @Test fun aSlowEndIsWaitedForByEveryStream() {
        val server = calm { false }
        live(server) {
            val gate = CompletableDeferred<Unit>()
            ending = { gate.await() }
            messages.setActive(true)
            until("connected") { connection == ConnectionState.CONNECTED }
            repeat(3) { messages.setActive(false); messages.setActive(true) }
            // Nothing reports that nothing is opened.
            delay(200)
            assertEquals(listOf(1, 1, 1), listOf(server.count("/v1/queue"), server.count("/v1/events"), streams.get()))
            gate.complete(Unit)
            until("the next") { server.count("/v1/events") == 2 && connection == ConnectionState.CONNECTED }
            assertEquals(1, mostStreams.get())
        }
    }

    /** One stream, one receiver: the next account begins when all of the last one has ended. */
    @Test fun theNextAccountWaitsForTheEndOfTheLast() = listOf(false, true).forEach { isOverByTheServer ->
        val server = calm { asked -> if (asked.path != "/v1/unread") false else { say(401, refusal("session_invalid", ",\"reason\":\"device_replaced\"")); true } }
        live(server) {
            val gate = CompletableDeferred<Unit>()
            ending = { gate.await() }
            messages.setActive(true)
            until("connected") { connection == ConnectionState.CONNECTED }
            // The end from inside does not wait for itself.
            if (isOverByTheServer) assertEquals(SessionEnd.REPLACED, (error("/v1/unread") as ServerError.Refused).reason)
            vault.session = saved(2)
            val next = scope.async { messages.begin(saved(2)) }
            // Nothing reports that nothing is asked.
            delay(200)
            assertFalse(next.isCompleted)
            assertEquals(listOf<String?>(token(1).text), server.asked.map { it.token }.distinct())
            gate.complete(Unit)
            next.await()
            until("the next one's stream") { connection == ConnectionState.CONNECTED && server.count("/v1/events") == 2 }
            assertEquals(1, mostStreams.get())
            assertEquals(token(2), vault.session?.token)
        }
    }

    @Test fun aSignOutIsOverWhenAllHasEnded() {
        live(calm { false }) {
            val gate = CompletableDeferred<Unit>()
            ending = { gate.await() }
            messages.setActive(true)
            until("connected") { connection == ConnectionState.CONNECTED }
            val end = scope.async { messages.signOut() }
            until("signed out") { account == AccountState.SIGNED_OUT }
            // Nothing reports that nothing is over.
            delay(200)
            assertEquals(listOf(false, 1), listOf(end.isCompleted, streams.get()))
            gate.complete(Unit)
            end.await()
            assertEquals(0, streams.get())
        }
    }

    /** Two people have used this phone: one connection for both words would tell the server so. */
    @Test fun everyOwedSignOutHasAConnectionOfItsOwn() {
        val server = calm { asked -> if (asked.path != "/v1/auth/sign-out") false else { raw("HTTP/1.1 204 S\r\n\r\n"); true } }
        live(server, Vault(null).apply { owed += token(1); owed += token(2) }) {
            assertTrue(messages.settleSignOuts())
            assertEquals(listOf(2, 2, 0), listOf(server.count("/v1/auth/sign-out"), server.connections, clients.get()))
        }
    }

    /** The receiver finishes what it had begun, and the stream that it worked for is over: by leaving Plain, or with the session. */
    @Test fun aReceiverThatEndsSlowlyConnectsNothing() = listOf<suspend Phone.() -> Unit>({ messages.setActive(false) }, { messages.begin(saved(2).copy(isEnrolled = false)) }).forEach { leave ->
        val (begun, gate) = List(2) { CompletableDeferred<Unit>() }
        val ended = CompletableDeferred<Unit>()
        val rows = object : QueueReceiver by Rows() {
            override suspend fun drain(calls: AccountCalls): Drained {
                begun.complete(Unit)
                withContext(NonCancellable) { gate.await() }
                ended.complete(Unit)
                return Drained.Failed(null)
            }
        }
        val said = CopyOnWriteArrayList<ConnectionState>()
        calm { false }.use { server -> runBlocking {
            Phone(server.server, rows = rows, own = Dispatchers.Unconfined).use { phone ->
                phone.scope.launch(Dispatchers.Unconfined) { phone.messages.events().collect { if (it is MessagesEvent.Connection) said += it.state } }
                phone.messages.start()
                phone.messages.setActive(true)
                begun.await()
                val left = phone.scope.async(Dispatchers.Unconfined) { phone.leave() }
                gate.complete(Unit)
                left.await()
                ended.await()
                assertEquals(listOf(ConnectionState.OFFLINE, ConnectionState.CONNECTING, ConnectionState.OFFLINE), said.toList())
                assertEquals(0, server.asked.size)
            }
        } }
    }

    /** What is told of the connection: nobody hears that Plain is about to connect when it has just stopped. */
    @Test fun aStreamThatStopsDoesNotSayThatItConnects() {
        val said = CopyOnWriteArrayList<String>()
        val host = object : LiveStream.Host {
            override val token = token(1).text
            override val number = 1L
            override fun opened() { said += "opened" }
            override fun named(wait: Duration) = fail<Unit>("nobody names a time")
            override fun show(state: ConnectionState) { said += "$state" }
            override suspend fun refused(number: Long, error: ServerError.Refused) = LiveStream.After(false)
            override suspend fun revoked() = LiveStream.After(false)
            override suspend fun ask(limit: Int, call: (token: String) -> ApiCall): ApiAnswer = fail("the rows ask nothing")
        }
        val rows = object : QueueReceiver by Rows() { override suspend fun drain(calls: AccountCalls) = Drained.Whole }
        for (event in listOf("replaced\ndata: {\"generation\":9}", "revoked\ndata: {}")) {
            said.clear()
            Loopback { begin(); piece("event: $event\n\n"); end() }.use { server ->
                ServerCalls(PlainHttp.api(server.server, NAME), { }, ThisVersion()).use { calls ->
                    runBlocking { LiveStream(calls, { rows }, host, { Duration.ZERO }, { 0.5 }, { _, _ -> }).run() }
                }
            }
            assertEquals(listOf("CONNECTING", "opened"), said.toList(), event)
        }
    }
}
