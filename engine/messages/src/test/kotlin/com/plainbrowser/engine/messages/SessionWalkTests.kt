package com.plainbrowser.engine.messages

import com.plainbrowser.core.http.AnswerHead
import com.plainbrowser.core.http.ApiAnswer
import com.plainbrowser.core.http.ApiCall
import com.plainbrowser.core.http.ApiStream
import com.plainbrowser.core.http.HttpFailure
import com.plainbrowser.core.http.PlainApi
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.QueueRow
import com.plainbrowser.core.messagescore.StreamEvent
import java.io.IOException
import kotlin.coroutines.CoroutineContext
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout

/**
 * A phone, a server and a person that do anything in any order, one step at a time and with nothing left to chance but the number of the walk: questions and
 * answers late and out of order, lost before and after the server has done them, bans, lifts, ends with and without a reason, a version that is too
 * old, front and back, streams that close slowly, other accounts, a disk that refuses, and a clock that jumps. After each step the rules of the session
 * and of the operations hold, and when all is quiet nothing that was owed is forgotten.
 */
class SessionWalkTests {
    /** All of the phone runs here, one piece after the other, whenever the walk says so. */
    private class Steps : CoroutineDispatcher() {
        private val queue = ArrayDeque<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { queue += block }
        fun run() {
            var count = 0
            while (true) {
                (queue.removeFirstOrNull() ?: return).run()
                assertTrue(++count < 20_000, "it never rests")
            }
        }
    }

    private enum class Word { ACTIVE, BANNED, GONE }

    /** How one session really stands. [isSilent]: a request is refused with no reason, and the status knows it or says that all is well. */
    private class Truth(val account: Int) { var word = Word.ACTIVE; var rule = 1; var reason: SessionEnd? = null; var isSilent = false }

    private class Request(val call: ApiCall, val token: Int, val isStream: Boolean, var epoch: Int, val at: Duration) {
        val answer = CompletableDeferred<ApiAnswer>()
        /** What the server has said, on its way. */
        var said: ApiAnswer? = null
        val route get() = call.path.substringBefore('?').removePrefix("/v1/")
        var isClosing = false
        val lines = Channel<ByteArray?>(Channel.UNLIMITED)
        var isOpen = false
    }

    private class Kept(val body: String, val at: Duration)

    private inner class World(private val random: Random) {
        val trace = ArrayList<String>()
        /** Rules that were broken inside the phone, where nobody would hear an exception. */
        val faults = ArrayList<String>()
        private val steps = Steps()
        val scope = CoroutineScope(SupervisorJob() + steps + CoroutineExceptionHandler { _, error -> faults += "$error" })

        // The server.
        val truths = HashMap<Int, Truth>()
        var refusesVersion = false
        val kept = HashMap<String, Kept>()
        val effects = HashMap<String, Int>()

        // On the way.
        val requests = ArrayList<Request>()
        val sleeps = ArrayList<Pair<Duration, CompletableDeferred<Unit>>>()
        val gates = ArrayList<CompletableDeferred<Unit>>()
        var isSlow = false
        var isCalm = false
        var time = 100.hours

        // What the walk knows of the phone.
        var epoch = 0
        var goodSince = 0
        var isOwed = false
        var isFront = false
        var hasHeardTooOld = false
        var current: Int? = null
        val over = HashSet<Int>()
        var receivers = 0
        val signedOut = HashSet<Int>()
        val vault = Vault(null)
        var account = AccountState.LOADING
        var ended: SessionEnd? = null
        var rule: Int? = null
        var connection = ConnectionState.OFFLINE

        // The person.
        val rounds = IntArray(4)
        val wishes = ArrayList<Job>()
        val stores = List(4) { OperationsInMemory() }
        var keys = 0uL

        val rows = object : QueueReceiver {
            private suspend fun <T> alone(body: suspend () -> T): T {
                hold(receivers == 0, "two at the receiver")
                receivers++
                try { return body() } finally {
                    if (isSlow) withContext(NonCancellable) { gate() }
                    receivers--
                }
            }
            override suspend fun drain(calls: AccountCalls) = alone {
                try { calls.ask { ApiCall("GET", "/v1/queue", it) }; Drained.Whole } catch (error: ServerError) { Drained.Failed((error as? ServerError.Refused)?.wait) }
            }
            override suspend fun cursor() = alone { 0uL }
            override suspend fun restart() = Unit
            override suspend fun take(calls: AccountCalls, row: QueueRow) = true
            override suspend fun acknowledge(calls: AccountCalls) = false
            override suspend fun told(event: StreamEvent) = Unit
            override suspend fun connected(isAgain: Boolean) = Unit
        }

        val messages = LiveMessages(
            scope, vault, { rows }, { Api() }, { }, ThisVersion(), { time }, { 0.5 }, { wait, _ -> pause(wait) }, ::pause, steps,
        )
        val operations = List(4) { n -> Operations(scope, stores[n], messages.callsOf(account(n)), { ID16(++keys, 1uL) }, { BootTime(time, 1) }, ::pause) }

        init {
            scope.launch {
                messages.events().collect {
                    when (it) {
                        is MessagesEvent.Account -> account = it.state
                        is MessagesEvent.Connection -> connection = it.state
                        is MessagesEvent.Ended -> ended = it.why
                        is MessagesEvent.BannedRule -> rule = it.rule
                    }
                }
            }
        }

        private fun hold(isTrue: Boolean, what: String) { if (!isTrue) faults += what }

        private suspend fun pause(wait: Duration) {
            val one = time + wait to CompletableDeferred<Unit>()
            sleeps += one
            try { one.second.await() } finally { sleeps -= one }
        }

        private suspend fun gate() = CompletableDeferred<Unit>().also { gates += it }.await()

        private inner class Api : PlainApi {
            private val mine = ArrayList<Request>()
            private var isClosed = false

            private fun ask(call: ApiCall, isStream: Boolean): Request {
                val token = truths.keys.single { token(it).text == call.token }
                hold(!hasHeardTooOld, "asked after a 426: $call")
                hold(token !in over || call.path == "/v1/auth/sign-out", "asked for a session that is over: $call")
                if (call.path == "/v1/auth/sign-out") hold(token in signedOut, "signed out by nobody")
                if (isClosed) throw HttpFailure(HttpFailure.Kind.CLOSED)
                if (isStream) {
                    hold(requests.none { it.isStream }, "two streams at once")
                    hold(isFront, "a stream behind")
                }
                return Request(call, token, isStream, epoch, time).also { requests += it; mine += it }
            }

            override suspend fun send(call: ApiCall, limit: Int): ApiAnswer {
                val one = ask(call, isStream = false)
                try { return one.answer.await() } finally { requests -= one }
            }

            override suspend fun <T> stream(call: ApiCall, use: suspend (ApiStream) -> T): T {
                val one = ask(call, isStream = true)
                try {
                    val head = one.answer.await()
                    return use(object : ApiStream {
                        override val head = head.head
                        override suspend fun rest() = head.body
                        override suspend fun line(): ByteArray? {
                            val line = one.lines.receive()
                            if (line != null && line.isEmpty()) throw HttpFailure(HttpFailure.Kind.CONNECTION_LOST)
                            return line
                        }
                    })
                } finally {
                    one.isClosing = true
                    if (isSlow) withContext(NonCancellable) { gate() }
                    requests -= one
                }
            }

            override fun close() {
                isClosed = true
                for (one in mine) one.answer.completeExceptionally(HttpFailure(HttpFailure.Kind.CLOSED))
            }
        }

        private fun said(status: Int, body: String, after: String? = null) = ApiAnswer(AnswerHead(status) { name -> after.takeIf { name == "Retry-After" } }, body.toByteArray())
        private fun refused(status: Int, code: String, more: String = "") = said(status, """{"error":"$code","message":"m"$more}""")
        private fun chance(percent: Int) = !isCalm && random.nextInt(100) < percent

        // The server decides, and its word is on its way.

        private fun judge(one: Request): ApiAnswer {
            val truth = truths.getValue(one.token)
            val isStatus = one.route == "account/status"
            if (refusesVersion) return refused(426, "upgrade_required")
            if (chance(12)) return listOf(said(503, "", "${random.nextInt(90)}"), said(502, "<html>"), refused(429, "rate_limited", ",\"retry_after_s\":7")).random(random)
            if (one.route == "auth/sign-out") { truth.word = Word.GONE; return said(204, "") }
            val reason = truth.reason?.let { ",\"reason\":\"${it.wireName}\"" }.orEmpty()
            if (truth.word == Word.GONE) return if (isStatus) refused(401, "session_invalid", reason) else refused(401, "session_invalid", if (truth.isSilent) "" else reason)
            // For a banned account an operation would ask on the ladder for as long as somebody waits for it, and never be quiet.
            if (truth.isSilent && !isStatus && !(isCalm && truth.word == Word.BANNED)) return refused(401, "session_invalid")
            if (truth.word == Word.BANNED) return if (isStatus) said(200, """{"state":"banned","rule":${truth.rule}}""") else refused(403, "account_banned")
            return when (one.route) {
                "account/status" -> if (chance(15)) said(200, """{"state":"party"}""") else said(200, """{"state":"active"}""")
                "invites" -> invite(one, truth)
                else -> said(200, "{}")
            }
        }

        private fun invite(one: Request, truth: Truth): ApiAnswer {
            val key = "${truth.account} ${one.call.idempotencyKey}"
            val body = checkNotNull(one.call.body).decodeToString()
            // The server forgets.
            kept[key]?.let { if (time - it.at >= 24.hours) kept -= key }
            val before = kept[key]
            if (before != null) return if (before.body == body) said(200, """{"code":"$body"}""") else refused(409, "idempotency_conflict").also { throw AssertionError("one key for two bodies") }
            if (chance(25)) return listOf(refused(409, "version_conflict"), refused(409, "devices_changed"), refused(409, "invite_limit"), refused(409, "idempotency_in_progress")).random(random)
            effects.merge(body, 1, Int::plus)
            assertEquals(1, effects[body], "done twice: $body")
            kept[key] = Kept(body, time)
            return said(200, """{"code":"$body"}""")
        }

        // The phone hears.

        fun deliver(one: Request) {
            val answer = one.said ?: return
            // Nobody hears what comes to a stream that is closing.
            if (one.isClosing) return lose(one)
            val before = listOf(account, ended, rule)
            val text = answer.body.decodeToString()
            val isBare = answer.status == 401 && "reason" !in text
            val isStatus = one.route == "account/status"
            val isFinal = answer.status == 426 || answer.status == 401 && !isBare
            val isOld = isStatus && one.epoch != epoch && !isFinal || "account_banned" in text && !isStatus && one.epoch < goodSince
            if (answer.status == 426) hasHeardTooOld = true
            if (one.route != "auth/sign-out") when {
                isStatus -> if (!isOld && ("active" in text || "banned" in text || answer.status == 401)) isOwed = false
                isBare && one.epoch >= goodSince || "account_banned" in text -> { epoch++; isOwed = true }
            }
            if (one.isStream && answer.status == 200) { one.isOpen = true; epoch++; goodSince = epoch; isOwed = false }
            one.answer.complete(answer)
            steps.run()
            if (isOld) assertEquals(before, listOf(account, ended, rule), "an old answer has changed what is known: $text")
            look()
        }

        private fun lose(one: Request) {
            one.answer.completeExceptionally(HttpFailure(HttpFailure.Kind.CONNECTION_LOST))
            steps.run()
            look()
        }

        private var seen = listOf<Any?>(account, ended, rule)
        private val before = HashSet<Request>()

        /** What a step has done to the session. What was asked in the same step was asked after it. */
        private fun look() {
            val now = listOf(account, ended, rule)
            val hasEnded = now != seen && (account == AccountState.SIGN_IN_AGAIN || ended != null)
            val isLifted = seen[0] == AccountState.BANNED && account == AccountState.READY
            seen = now
            if (current != null && hasEnded) { over += checkNotNull(current); current = null; news() } else if (isLifted) news()
            before.clear()
            before += requests
        }

        private fun news() {
            epoch++
            goodSince = epoch
            isOwed = false
            for (one in requests) if (one !in before) one.epoch = epoch
        }

        fun check() {
            assertEquals(emptyList<String>(), faults)
            if (!isFront) assertEquals(0, requests.count { it.isStream && !it.isClosing }, "a stream behind")
            // After `revoked` the connection shows what it was until the status is known, as on the iPhone.
            if (connection == ConnectionState.CONNECTED && !isOwed) assertEquals(1, requests.count { it.isStream && it.isOpen }, "connected to nothing")
        }

        private fun event(name: String, data: String = "{}") = "event: $name\ndata: $data\n\n"

        private fun toStream(one: Request, what: String) {
            when (what) {
                "cut" -> one.lines.trySend(ByteArray(0))
                "end" -> one.lines.trySend(null)
                else -> {
                    if (what == "revoked") { epoch++; isOwed = true }
                    event(what, if (what == "replaced") "{\"generation\":9}" else "{}").split("(?<=\n)".toRegex()).filter(String::isNotEmpty).forEach { one.lines.trySend(it.toByteArray()) }
                }
            }
            steps.run()
            look()
        }

        // The person.

        /** Whoever begins or ends a session waits for the last one to be over. The person waits too. */
        private var turning: Job? = null
        private val isTurning get() = turning?.isActive == true

        /** Nobody signs in with an account that is deleted: its id is never given again. */
        private val deleted = HashSet<Int>()

        private fun begin(n: Int, sessions: Int) {
            truths[sessions] = Truth(n)
            // The sign-in stores it first, and that is no step of this client.
            vault.session = SavedSession(account(n), token(sessions))
            turning = scope.launch { var isDone = false; messages.change { isDone = true }; hold(isDone, "a sign-in that did nothing") }
            current = sessions
            isOwed = false
            epoch++
            goodSince = epoch
        }

        private fun wish(n: Int) {
            val round = "$n:${rounds[n]}"
            wishes += scope.launch {
                when (val outcome = operations[n].run(INVITE) { Draft("POST", "/v1/invites", round.toByteArray()) }) {
                    is Outcome.Done -> { hold(effects[outcome.value] == 1, "told as done: ${outcome.value}"); if (outcome.value == "$n:${rounds[n]}") rounds[n]++ }
                    is Outcome.Refused -> { hold(effects["$n:${rounds[n]}"] == null, "told as refused: ${outcome.error.code}"); rounds[n]++ }
                    is Outcome.Unknown -> Unit
                }
            }
        }

        private var wantsFront = false

        private fun front(isActive: Boolean) {
            wantsFront = isActive
            scope.launch { isFront = isActive; messages.setActive(isActive) }
        }

        fun step() {
            val truth = current?.let(truths::get)
            val waiting = requests.filter { it.said == null && !it.answer.isCompleted }
            val coming = requests.filter { it.said != null && !it.answer.isCompleted }
            val stream = requests.firstOrNull { it.isOpen && !it.isClosing }
            fun did(what: String) { trace += what }
            when (random.nextInt(100)) {
                in 0..17 -> waiting.randomOrNull(random)?.let { did("judge ${it.route}"); it.said = judge(it) }
                in 18..37 -> coming.randomOrNull(random)?.let { did("deliver ${it.route} ${it.said?.status} ${it.said?.body?.decodeToString()}"); deliver(it) }
                in 38..40 -> (waiting + coming).randomOrNull(random)?.let { did("lose ${it.route}"); lose(it) }
                in 41..42 -> coming.filter { it.route == "invites" }.randomOrNull(random)?.let { did("mangle"); it.said = listOf(said(200, "{"), said(200, "{}"), said(409, ""), said(403, "<html>"), said(409, """{"error":"party"}""")).random(random); deliver(it) }
                in 43..49 -> { did("front ${!wantsFront}"); front(!wantsFront) }
                in 50..52 -> repeat(random.nextInt(2, 6)) { did("quick ${!wantsFront}"); front(!wantsFront) }
                in 53..54 -> if (truths.size < 100 && !isTurning) { did("begin"); begin((0..3).filter { it !in deleted }.random(random), truths.size + 1) }
                55 -> { did("start"); scope.launch { messages.start() } }
                56 -> current?.takeIf { !isTurning }?.let { n ->
                    did("sign out")
                    turning = scope.launch {
                        // The disk says yes or no when the session before has ended, and not when the person asks.
                        var isDone = false
                        try { messages.change { isDone = true; if (vault.session?.token == token(n)) { vault.signedOut(); signedOut += n; over += n; current = null; isOwed = false; epoch++; goodSince = epoch } }; hold(isDone, "a sign-out that did nothing") } catch (_: IOException) { }
                    }
                }
                57 -> { did("look"); scope.launch { messages.refresh() } }
                in 58..63 -> { did("ask"); scope.launch { try { messages.ask { ApiCall("GET", "/v1/unread", it) } } catch (_: ServerError) { } } }
                in 64..69 -> random.nextInt(4).let { n -> val of = if (random.nextInt(4) > 0) truth?.account ?: n else n; did("wish $of"); wish(of) }
                in 70..71 -> wishes.randomOrNull(random)?.let { did("leave"); it.cancel(); wishes -= it }
                72 -> random.nextInt(4).let { n -> did("forget $n"); scope.launch { if (operations[n].forget(INVITE)) rounds[n]++ } }
                in 73..75 -> truth?.takeIf { it.word == Word.ACTIVE }?.let { did("ban"); it.word = Word.BANNED; it.rule = random.nextInt(1, 9) }
                in 76..78 -> truth?.takeIf { it.word == Word.BANNED }?.let { did("lift"); it.word = Word.ACTIVE }
                79 -> truth?.let {
                    did("the server ends it")
                    val why = SessionEnd.entries.randomOrNull(random).takeIf { random.nextInt(4) > 0 && (it != SessionEnd.DELETED || deleted.size < 3) }
                    // A deletion ends each session of its account.
                    if (why == SessionEnd.DELETED) deleted += it.account
                    for (one in if (why == SessionEnd.DELETED) truths.values.filter { other -> other.account == it.account } else listOf(it)) { one.word = Word.GONE; one.reason = why }
                    it.isSilent = random.nextBoolean()
                }
                80 -> truth?.let { did("silent"); it.isSilent = true }
                81 -> if (random.nextInt(12) == 0) { did("426"); refusesVersion = true }
                in 82..86 -> stream?.let { val what = listOf("revoked", "rollover", "replaced", "cut", "end").random(random); did("stream $what"); toStream(it, what) }
                in 87..88 -> { did("disk ${!vault.isDiskFull}"); vault.isDiskFull = !vault.isDiskFull }
                in 89..94 -> listOf(1.seconds, 1.seconds, 40.seconds, 5.minutes, 9.hours, 25.hours).random(random).let { did("later $it"); later(it) }
                95 -> { did("slow ${!isSlow}"); isSlow = !isSlow }
                else -> gates.removeLastOrNull()?.let { did("closed"); it.complete(Unit) }
            }
            steps.run()
            look()
            check()
        }

        private fun later(by: Duration) {
            val end = time + by
            while (true) {
                // No request lasts longer than a minute, whatever has become of it (`ServerApi.CALLS`).
                val late = requests.filter { !it.answer.isCompleted && it.at + 1.minutes <= end }.minByOrNull { it.at }
                val next = sleeps.filter { it.first <= end && !it.second.isCompleted }.minByOrNull { it.first }
                if (late != null && (next == null || late.at + 1.minutes <= next.first)) {
                    time = maxOf(time, late.at + 1.minutes)
                    lose(late)
                    continue
                }
                if (next == null) break
                time = maxOf(time, next.first)
                next.second.complete(Unit)
                steps.run()
                look()
            }
            time = end
        }

        /** Everybody answers, and nothing new happens. */
        private fun quiet() {
            isCalm = true
            isSlow = false
            vault.isDiskFull = false
            repeat(20_000) {
                steps.run()
                gates.toList().forEach { it.complete(Unit) }
                gates.clear()
                steps.run()
                look()
                for (one in requests.toList()) if (one in requests && !one.answer.isCompleted) { if (one.said == null) one.said = judge(one); deliver(one); check() }
                if (requests.none { !it.answer.isCompleted } && sleeps.isEmpty()) return
                // Never so far that a day is over, and an operation given up.
                sleeps.minOfOrNull { it.first }?.let { later(maxOf(it - time, 1.milliseconds)) }
            }
            throw AssertionError("it is never quiet: ${requests.map { it.route }} ${sleeps.size}")
        }

        fun end() {
            trace += "quiet"
            quiet()
            val sessions = current
            if (isFront && sessions != null && !hasHeardTooOld) assertTrue(!isOwed, "an owed question is forgotten")
            trace += "back and front"
            front(false); steps.run(); check()
            front(true); steps.run()
            quiet()
            scope.launch { try { messages.ask { ApiCall("GET", "/v1/unread", it) } } catch (_: ServerError) { } }
            quiet()
            check()
            val truth = current?.let(truths::get)
            val open = requests.count { it.isStream && it.isOpen && !it.isClosing }
            if (hasHeardTooOld) assertEquals(listOf(AccountState.UPDATE_REQUIRED, 0), listOf(account, open))
            else when (truth?.word) {
                null -> assertTrue(account in setOf(AccountState.SIGNED_OUT, AccountState.SIGN_IN_AGAIN, AccountState.LOADING), "$account")
                Word.ACTIVE -> assertEquals(listOf(AccountState.READY, ConnectionState.CONNECTED, 1), listOf(account, connection, open))
                Word.BANNED -> assertEquals(listOf(AccountState.BANNED, truth.rule, 0), listOf(account, rule, open))
                Word.GONE -> throw AssertionError("nobody has seen that it is over")
            }
            assertEquals(vault.session?.token, current?.let(::token), "what is stored")
            assertTrue(vault.owed.all { owed -> signedOut.any { token(it) == owed } }, "a sign-out that nobody asked for")
            wishes.forEach { it.cancel() }
            scope.cancel()
            steps.run()
            assertEquals(0, requests.size + receivers, "something is left")
            assertEquals(emptyList<String>(), faults)
        }
    }

    private fun walk(seed: Int, length: Int) {
        val world = World(Random(seed))
        try {
            repeat(length) { world.step() }
            world.end()
        } catch (error: Throwable) {
            throw AssertionError("walk $seed: ${error.message}\n  ${world.trace.takeLast(60).joinToString("\n  ")}", error)
        }
    }

    @Test @Timeout(540) fun everyWalkKeepsTheRules() {
        for (seed in 1..WALKS) walk(seed, 150)
    }

    private companion object {
        val WALKS = System.getenv("PLAIN_WALKS")?.toInt() ?: 3_000
        val INVITE = OperationKind("invite") { answer -> answer.read { it.string("code") } }
    }
}
