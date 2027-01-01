package com.plainbrowser.engine.messages

import com.plainbrowser.core.http.AnswerHead
import com.plainbrowser.core.http.ApiAnswer
import com.plainbrowser.core.http.ApiCall
import com.plainbrowser.core.http.ApiStream
import com.plainbrowser.core.http.HttpFailure
import com.plainbrowser.core.http.PlainApi
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.MemberException
import com.plainbrowser.core.messagescore.ProofWord
import com.plainbrowser.core.messagescore.QueueRow
import com.plainbrowser.core.messagescore.StreamEvent
import java.io.IOException
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout

/**
 * The walk beside [SessionWalkTests] in which nothing is over at once. Every call of the disk, of the store and of the receiver may stop before and after its
 * work, the phone is left between any two of its pieces of work, and whoever waits may go at each of them. The server may refuse without an end, names
 * waits of up to a day, and something on the way answers in words that nobody knows.
 *
 * So the walk cannot say what the phone must know at a moment. It says what may never happen, whatever the order: see [Fault].
 *
 * One thing it cannot see: a job that runs to its end inside the call that starts it. [Steps] puts every piece in a queue, and nothing runs before the call
 * has returned. `OperationsTests.aJobThatIsOverAtOnceIsNotJoined` does that on a dispatcher that runs at once.
 */
class AnyMomentWalkTests {
    private enum class Fault(val words: String) {
        TWICE("one intention done twice at the server"),
        REFUSED("told as refused, and it was done"),
        OLD("an old answer for a new wish"),
        STALE("a refusal from before, when nobody waited for a while"),
        TIRED("asked behind after three refusals of the token"),
        NOBODY("a request for an operation that nobody waits for"),
        BEHIND("asked while Plain is behind"),
        EARLY("a stream or its queue before the time that the server named"),
        EARLY_STATUS("the status before the time that the server named"),
        ENDLESS("a caller without an answer in time"),
        IDLE("a day of waiting for a request that is never sent"),
        RECEIVER("two calls of the receiver at once"),
        ROW("an event before the receiver heard of the connection"),
        ENDED("asked for a session that the server has ended"),
        TOO_OLD("asked after a 426"),
        STREAMS("two streams at once"),
        LEFT("wrong when all is quiet"),
    }

    /** All of the phone runs here, one piece after the other, as many as the walk says. */
    private class Steps : CoroutineDispatcher() {
        private val queue = ArrayDeque<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { queue += block }
        fun run(most: Int = 20_000) {
            repeat(most) { (queue.removeFirstOrNull() ?: return).run() }
            check(most < 20_000) { "it never rests" }
        }
    }

    /** Who asks, wherever its question leads. */
    private class Asker(val name: Int) : AbstractCoroutineContextElement(Asker) { companion object : CoroutineContext.Key<Asker> }

    private enum class Word { ACTIVE, BANNED, GONE }

    private class Truth(val account: Int) { var word = Word.ACTIVE; var reason: SessionEnd? = null; var isSilent = false }

    private class Request(val call: ApiCall, val token: Int, val isStream: Boolean, val at: Duration) {
        val answer = CompletableDeferred<ApiAnswer>()
        var number = 0
        var said: ApiAnswer? = null
        val route get() = call.path.substringBefore('?').removePrefix("/v1/")
        val lines = Channel<ByteArray?>(Channel.UNLIMITED)
        var isOpen = false
        var isClosing = false
    }

    private inner class World(private val random: Random) {
        val trace = ArrayList<String>()
        /** The first of each kind, with what led to it. */
        val faults = LinkedHashMap<Fault, String>()
        private val steps = Steps()
        private val scope = CoroutineScope(SupervisorJob() + steps + CoroutineExceptionHandler { _, error -> hold(false, Fault.LEFT) { "thrown: $error" } })

        // The server.
        private val truths = HashMap<Int, Truth>()
        private var refusesVersion = false
        private var refusesAll = false
        private val kept = HashMap<String, ApiAnswer>()
        private val effects = HashMap<String, Int>()

        // On the way, on the disk and asleep.
        private val requests = ArrayList<Request>()
        private val sleeps = ArrayList<Pair<Duration, CompletableDeferred<Unit>>>()
        private val gates = ArrayList<CompletableDeferred<Unit>>()
        private var slowness = one(5, 35)
        private var isCalm = false
        private var time = 100.hours

        // What the phone has heard, noted at the moment in which its own code goes on.
        private var isTooOld = false
        private val over = HashSet<Int>()
        private val streamAt = HashMap<Int, Duration>()
        private val statusAt = HashMap<Int, Duration>()
        private var statuses = 0
        private var isFront = false
        private var receivers = 0
        private var isIntroduced = false
        private var account = AccountState.LOADING
        private var connection = ConnectionState.OFFLINE

        // The person.
        private var wantsFront = false
        private val rounds = IntArray(3)
        private val waiting = IntArray(3)
        private val sent = IntArray(3)
        /** How often the last one who waited has left, and how often they had when the phone heard a refusal: -1 if nobody waited then. */
        private val alone = IntArray(3)
        private val refusals = ArrayList<Int>()
        private var asked = 0
        /** The bare 401s behind, of requests after [since]: since Plain was last in front, or something was known of the session. */
        private var tired = 0
        private var since = 0
        private val forgetting = BooleanArray(3)
        private val wishes = List(3) { ArrayList<Job>() }
        /** Who asks something else, and how many questions about the status there were when a bare 401 reached them. */
        private val askers = HashMap<Int, Int?>()
        private val asks = ArrayList<Job>()
        private var turning: Job? = null
        private var names = 0
        private var bodies = 0
        private var keys = 0uL

        private fun hold(isTrue: Boolean, fault: Fault, more: () -> String = { "" }) {
            if (!isTrue && fault !in faults) faults[fault] = "${fault.words} ${more()}\n  ${trace.takeLast(TRACE).joinToString("\n  ")}"
        }

        // What takes its time.

        private suspend fun pass() {
            if (isCalm || random.nextInt(100) >= slowness) return
            val gate = CompletableDeferred<Unit>()
            gates += gate
            try { if (random.nextInt(3) == 0) withContext(NonCancellable) { gate.await() } else gate.await() } finally { gates -= gate }
        }

        private suspend fun <T> slowly(body: suspend () -> T): T { pass(); return body().also { pass() } }

        private suspend fun pause(wait: Duration) {
            val one = time + wait to CompletableDeferred<Unit>()
            sleeps += one
            try { one.second.await() } finally { sleeps -= one }
        }

        private val disk = Vault(null)
        private val vault = object : SessionVault {
            override val changes get() = disk.changes
            override suspend fun load() = slowly { disk.load() }
            override fun stops(session: SavedSession) {}
            // The key of a scan stops before anybody asks. While the disk takes its time for the refusal of one caller, that one waits for no status, and its one try begins after it.
            override suspend fun refused(session: SavedSession) {
                val name = currentCoroutineContext()[Asker]?.name
                if (name in askers) askers[name!!] = null
                try { slowly { disk.refused(session) } } finally { if (name in askers) askers[name!!] = statuses }
            }
            override suspend fun ended(session: SavedSession, why: SessionEnd?, word: ProofWord) = slowly { disk.ended(session, why, word) }
            override suspend fun isNews(session: SavedSession) = slowly { disk.isNews(session) }
            override suspend fun banned(session: SavedSession, isBanned: Boolean, rule: Int?) = slowly { disk.banned(session, isBanned, rule) }
        }

        private val rows = object : QueueReceiver {
            private suspend fun <T> alone(body: suspend () -> T): T {
                hold(receivers == 0, Fault.RECEIVER)
                receivers++
                try { return slowly(body) } finally { withContext(NonCancellable) { pass() }; receivers-- }
            }
            override suspend fun drain(calls: AccountCalls) = alone {
                try { calls.ask { ApiCall("GET", "/v1/queue", it) }; Drained.Whole } catch (error: ServerError) { Drained.Failed((error as? ServerError.Refused)?.wait) }
            }
            override suspend fun cursor() = alone { isIntroduced = false; 0uL }
            override suspend fun restart() = alone { }
            override suspend fun acknowledge(calls: AccountCalls) = false
            override suspend fun take(calls: AccountCalls, row: QueueRow): Boolean { hold(isIntroduced, Fault.ROW); return alone { !chance(5) } }
            override suspend fun told(event: StreamEvent) { hold(isIntroduced, Fault.ROW); alone { } }
            override suspend fun connected(isAgain: Boolean) { alone { }; isIntroduced = true }
        }

        private val messages = LiveMessages(scope, vault, { rows }, { Api() }, { }, ThisVersion(), { time }, { 0.5 }, { wait, _ -> pause(wait) }, ::pause, steps)
        private val stores = List(3) { OperationsInMemory() }
        private val operations = List(3) { n ->
            val store = object : OperationStore {
                private fun write() { if (disk.isDiskFull) throw IOException("disk") }
                override suspend fun find(name: String) = slowly { stores[n].find(name) }
                override suspend fun keep(operation: Operation) = slowly { write(); stores[n].keep(operation) }
                override suspend fun settle(operation: Operation) = slowly { write(); stores[n].settle(operation) }
            }
            Operations(scope, store, messages.callsOf(account(n)), { ID16(++keys, 1uL) }, { BootTime(time, 1) }, ::pause)
        }

        init {
            scope.launch { messages.events().collect { if (it is MessagesEvent.Account) account = it.state else if (it is MessagesEvent.Connection) connection = it.state } }
        }

        private inner class Api : PlainApi {
            private val mine = ArrayList<Request>()
            private var isClosed = false

            init { rested() }

            private fun ask(call: ApiCall, isStream: Boolean): Request {
                if (isClosed) throw HttpFailure(HttpFailure.Kind.CLOSED)
                val one = Request(call, truths.keys.single { token(it).text == call.token }, isStream, time)
                val account = truths.getValue(one.token).account
                hold(!isTooOld, Fault.TOO_OLD) { one.route }
                hold(one.token !in over || one.route == "auth/sign-out", Fault.ENDED) { one.route }
                if (one.route in setOf("account/status", "queue", "events")) hold(isFront, Fault.BEHIND) { one.route }
                when (one.route) {
                    "queue", "events" -> hold(time >= (streamAt[account] ?: time), Fault.EARLY) { "${one.route}, ${checkNotNull(streamAt[account]) - time} too early" }
                    "account/status" -> {
                        hold(time >= (statusAt[account] ?: time), Fault.EARLY_STATUS) { "${checkNotNull(statusAt[account]) - time} too early" }
                        statuses++
                        for (mark in askers.values) hold(mark == null || statuses - mark <= 1, Fault.ENDLESS) { "asked for the status again and again" }
                    }
                    "invites" -> { hold(waiting[account] > 0, Fault.NOBODY); sent[account]++ }
                }
                if (one.route in setOf("invites", "unread")) hold(isFront || tired < 3, Fault.TIRED) { one.route }
                one.number = ++asked
                if (isStream) hold(requests.none { it.isStream }, Fault.STREAMS)
                requests += one
                mine += one
                return one
            }

            private fun heard(one: Request, answer: ApiAnswer) {
                if (one.route == "account/status") rested()
                if (answer.status in 200..299) return
                val error = ServerError.of(answer)
                if (error.code == ServerError.ACCOUNT_BANNED) rested()
                if (error.isBare && !isFront && one.number > since) tired++
                val account = truths.getValue(one.token).account
                if (error.code == ServerError.UPGRADE_REQUIRED) isTooOld = true
                if (error.code == ServerError.SESSION_INVALID && error.reason != null && one.route != "auth/sign-out") over += one.token
                when (one.route) {
                    "invites" -> number(error)?.let { refusals[it] = if (waiting[account] > 0) alone[account] else -1 }
                    "queue", "events" -> error.wait?.let { streamAt[account] = time + it }
                    "account/status" -> error.wait?.let { statusAt[account] = time + it }
                    "unread" -> if (error.isBare) askers[one.call.path.substringAfter('?').toInt()] = statuses
                }
            }

            override suspend fun send(call: ApiCall, limit: Int): ApiAnswer {
                val one = ask(call, isStream = false)
                try { return one.answer.await().also { heard(one, it) } } finally { requests -= one }
            }

            override suspend fun <T> stream(call: ApiCall, use: suspend (ApiStream) -> T): T {
                val one = ask(call, isStream = true)
                try {
                    val head = one.answer.await()
                    heard(one, head)
                    one.isOpen = head.status == 200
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
                    withContext(NonCancellable) { pass() }
                    requests -= one
                }
            }

            override fun close() {
                isClosed = true
                for (one in mine) one.answer.completeExceptionally(HttpFailure(HttpFailure.Kind.CLOSED))
            }
        }

        // The server.

        private fun said(status: Int, body: String, after: String? = null) = ApiAnswer(AnswerHead(status) { name -> after.takeIf { name == "Retry-After" } }, body.toByteArray())
        private fun refused(status: Int, code: String, more: String = "") = said(status, """{"error":"$code","message":"m"$more}""")
        /** Which of the refusals of [invite] it is. */
        private fun number(error: ServerError.Refused): Int? = try { error.details()?.int("n")?.toInt() } catch (_: MemberException) { null }
        private fun rested() { tired = 0; since = asked }
        private fun chance(percent: Int) = !isCalm && random.nextInt(100) < percent
        private fun <T> one(vararg all: T): T = all[random.nextInt(all.size)]

        private fun judge(one: Request): ApiAnswer {
            val truth = truths.getValue(one.token)
            val isStatus = one.route == "account/status"
            if (refusesVersion) return refused(426, "upgrade_required")
            if (chance(12)) {
                val wait = one(0, 3, 90, 3_600, 72_000, 86_399, 86_400)
                return one(said(503, "", "$wait"), said(502, "<html>"), refused(429, "rate_limited", ",\"retry_after_s\":$wait"))
            }
            if (one.route == "auth/sign-out") { truth.word = Word.GONE; return said(204, "") }
            val reason = truth.reason?.let { ",\"reason\":\"${it.wireName}\"" }.orEmpty()
            if (truth.word == Word.GONE) return refused(401, "session_invalid", if (truth.isSilent && !isStatus) "" else reason)
            if ((truth.isSilent || refusesAll) && !isStatus && !(isCalm && truth.word == Word.BANNED)) return refused(401, "session_invalid")
            if (truth.word == Word.BANNED) return if (isStatus) said(200, """{"state":"banned","rule":3}""") else refused(403, "account_banned")
            return when (one.route) {
                "account/status" -> said(200, if (chance(15)) """{"state":"party"}""" else """{"state":"active"}""")
                "invites" -> invite(one, truth)
                else -> said(200, "{}")
            }
        }

        /** The body says whose wish it is, which one, and which body that was made for it. */
        private fun invite(one: Request, truth: Truth): ApiAnswer {
            val body = checkNotNull(one.call.body).decodeToString()
            val key = "${truth.account} ${one.call.idempotencyKey} $body"
            kept[key]?.let { return it }
            if (chance(30)) {
                refusals += -1
                val (status, code) = one(409 to "version_conflict", 409 to "devices_changed", 409 to "invite_limit", 409 to "idempotency_in_progress", 403 to "not_allowed")
                return refused(status, code, ",\"n\":${refusals.lastIndex}")
            }
            val intention = body.substringBeforeLast(':')
            hold(effects.merge(intention, 1, Int::plus) == 1, Fault.TWICE) { intention }
            return said(200, """{"code":"$intention"}""").also { kept[key] = it }
        }

        /** Something on the way answers in the place of the server, which may have done it. */
        private fun strange() = one(
            refused(one(400, 403, 404, 409, 410, 413, 422, 426), one("party", "temporarily_blocked")), said(one(200, 204), one("", "{", "{}", "[]")), said(one(400, 403, 404, 409, 413, 426), "<html>"),
        )

        private fun deliver(one: Request, answer: ApiAnswer) { one.answer.complete(answer) }
        private fun lose(one: Request) { one.answer.completeExceptionally(HttpFailure(HttpFailure.Kind.CONNECTION_LOST)) }

        // The person.

        private fun wish(n: Int) {
            wishes[n].removeAll { it.isCompleted }
            if (forgetting[n]) return
            wishes[n] += scope.launch {
                val round = rounds[n]
                val (since, before) = time to sent[n]
                waiting[n]++
                var solitude = 0
                val outcome = try {
                    operations[n].run(INVITE) { slowly { Draft("POST", "/v1/invites", "$n:$round:${++bodies}".toByteArray()) } }.also { solitude = alone[n] }
                } catch (_: IOException) {
                    return@launch
                } finally {
                    if (--waiting[n] == 0) alone[n]++
                }
                hold(time - since < 5.days, Fault.ENDLESS) { "an operation, ${time - since}" }
                when (outcome) {
                    is Outcome.Done -> hold(outcome.value == "$n:$round" && effects[outcome.value] != null, Fault.OLD) { "${outcome.value} for $n:$round" }
                    is Outcome.Refused -> {
                        hold(effects["$n:$round"] == null, Fault.REFUSED) { "$n:$round ${outcome.error.status} ${outcome.error.code}" }
                        hold(number(outcome.error).let { it != null && refusals[it] == solitude }, Fault.STALE) { "$n:$round ${outcome.error.code}" }
                    }
                    is Outcome.Unknown -> { hold(outcome.error != null || time - since < 23.hours || sent[n] > before, Fault.IDLE) { "${time - since}" }; return@launch }
                }
                if (rounds[n] == round) rounds[n]++
            }
        }

        private fun ask() {
            asks.removeAll { it.isCompleted }
            val name = ++names
            asks += scope.launch(Asker(name)) {
                askers[name] = null
                try { messages.ask { ApiCall("GET", "/v1/unread?$name", it) } } catch (_: ServerError) { } finally { askers -= name }
            }
        }

        private fun front(isActive: Boolean) {
            wantsFront = isActive
            scope.launch { isFront = isActive; rested(); messages.setActive(isActive) }
        }

        private val deleted = HashSet<Int>()
        private fun begin(session: SavedSession) { turning = scope.launch { messages.change { } } }

        /** What one walk does more often than another: nothing, operations, streams, or sessions that begin and end. The numbers are those of [step]. */
        private val theme = one(emptyList(), listOf(41, 65, 65, 65, 71, 71, 71, 101), listOf(44, 86, 86), listOf(44, 59, 65, 65, 65, 83, 84), listOf(51, 53, 53, 59, 59, 59, 81, 92))
        /** How often the phone and the server simply go on, so that some walks come far. */
        private val kindness = one(0, 30, 60)

        /** The oldest of all that somebody waits for. */
        private fun goOn(did: (String) -> Unit) {
            val request = requests.firstOrNull { !it.answer.isCompleted }
            val gate = gates.firstOrNull()?.takeIf { request == null || random.nextBoolean() }
            if (gate != null) { did("the oldest gate opens"); gate.complete(Unit) } else if (request != null) {
                val answer = request.said ?: judge(request)
                did("answer ${request.route} ${answer.status} ${answer.body.decodeToString()}")
                deliver(request, answer)
            }
        }

        fun step() {
            val present = disk.session?.token?.let { held -> truths.entries.single { token(it.key) == held } }
            val waits = requests.filter { it.said == null && !it.answer.isCompleted }
            val coming = requests.filter { it.said != null && !it.answer.isCompleted }
            val stream = requests.firstOrNull { it.isOpen && !it.isClosing }
            val isTurning = turning?.isActive == true
            fun did(what: String) { trace += what }
            if (chance(kindness)) goOn(::did) else when (if (theme.isNotEmpty() && chance(40)) theme.random(random) else random.nextInt(116)) {
                in 0..17 -> waits.randomOrNull(random)?.let { it.said = judge(it); did("judge ${it.route}") }
                in 18..37 -> coming.randomOrNull(random)?.let { did("deliver ${it.route} ${it.said?.status} ${it.said?.body?.decodeToString()}"); deliver(it, checkNotNull(it.said)) }
                in 38..40 -> (waits + coming).randomOrNull(random)?.let { did("lose ${it.route}"); lose(it) }
                in 41..43 -> (waits + coming).randomOrNull(random)?.let { val what = strange(); did("strange ${it.route} ${what.status} ${what.body.decodeToString()}"); deliver(it, what) }
                in 44..49 -> { did("front ${!wantsFront}"); front(!wantsFront) }
                50 -> repeat(random.nextInt(2, 5)) { did("quick ${!wantsFront}"); front(!wantsFront) }
                in 51..52 -> if (truths.size < 100 && !isTurning) {
                    // Nobody signs in with an account that is deleted: its id is never given again.
                    val (n, new) = (0..2).filter { it !in deleted }.random(random) to truths.size + 1
                    did("begin $n")
                    truths[new] = Truth(n)
                    disk.session = SavedSession(account(n), token(new))
                    begin(SavedSession(account(n), token(new)))
                }
                // Something of the session has changed, its enrolment above all: it begins again with the token that it has.
                in 53..55 -> if (!isTurning) disk.session?.let { did("begin again"); begin(it) }
                56 -> { did("start"); scope.launch { messages.start() } }
                57 -> if (!isTurning) { did("sign out"); turning = scope.launch { try { messages.change { slowly { disk.signedOut() } } } catch (_: IOException) { } } }
                58 -> { did("look"); scope.launch { messages.refresh() } }
                in 59..64 -> { did("ask"); ask() }
                in 65..70 -> { val n = if (random.nextInt(4) > 0) present?.value?.account ?: 0 else random.nextInt(3); did("wish $n"); wish(n) }
                in 71..74 -> wishes.flatten().filter { it.isActive }.randomOrNull(random)?.let { did("leave a wish"); it.cancel() }
                75 -> asks.filter { it.isActive }.randomOrNull(random)?.let { did("leave a question"); it.cancel() }
                76 -> { val n = random.nextInt(3); if (!forgetting[n] && wishes[n].none { it.isActive }) { did("forget $n"); forgetting[n] = true; scope.launch { if (operations[n].forget(INVITE)) rounds[n]++; forgetting[n] = false } } }
                in 77..78 -> present?.value?.takeIf { it.word == Word.ACTIVE }?.let { did("ban"); it.word = Word.BANNED }
                in 79..80 -> present?.value?.takeIf { it.word == Word.BANNED }?.let { did("lift"); it.word = Word.ACTIVE }
                in 81..82 -> present?.value?.let {
                    did("the server ends it")
                    val why = SessionEnd.entries.randomOrNull(random).takeIf { random.nextInt(4) > 0 && (it != SessionEnd.DELETED || deleted.size < 2) }
                    // A deletion ends each session of its account.
                    if (why == SessionEnd.DELETED) deleted += it.account
                    for (one in if (why == SessionEnd.DELETED) truths.values.filter { other -> other.account == it.account } else listOf(it)) { one.word = Word.GONE; one.reason = why }
                    it.isSilent = random.nextInt(3) == 0
                }
                83 -> present?.value?.let { did("silent"); it.isSilent = true }
                84 -> { did("refuses all ${!refusesAll}"); refusesAll = !refusesAll }
                85 -> if (random.nextInt(12) == 0) { did("426"); refusesVersion = true }
                in 86..91 -> stream?.let { val what = one("row", "row", "typing", "revoked", "rollover", "replaced", "cut", "end"); did("stream $what"); toStream(it, what) }
                in 92..93 -> { did("disk ${!disk.isDiskFull}"); disk.isDiskFull = !disk.isDiskFull }
                in 94..99 -> one(1.seconds, 1.seconds, 40.seconds, 5.minutes, 1.hours, 9.hours, 25.hours).let { did("later $it"); later(it) }
                100 -> { slowness = one(0, 35, 80); did("slowness $slowness") }
                else -> gates.randomOrNull(random)?.let { did("a gate opens"); it.complete(Unit) }
            }
            if (random.nextInt(3) == 0) steps.run() else random.nextInt(8).let { did("$it pieces"); steps.run(it) }
        }

        private fun toStream(one: Request, what: String) {
            val data = when (what) {
                "cut" -> { one.lines.trySend(ByteArray(0)); return }
                "end" -> { one.lines.trySend(null); return }
                "row" -> """{"kind":"void","q":1,"at":5}"""
                "typing" -> """{"revision":1}"""
                "replaced" -> """{"generation":9}"""
                else -> "{}"
            }
            for (line in listOf("event: ${if (what == "typing") "settings" else what}\n", "data: $data\n", "\n")) one.lines.trySend(line.toByteArray())
        }

        private fun open() {
            steps.run()
            while (gates.isNotEmpty()) { gates.toList().forEach { it.complete(Unit) }; steps.run() }
        }

        private fun later(by: Duration) {
            val end = time + by
            // A disk may be slow, but not for hours.
            if (by > 1.minutes) open()
            while (true) {
                // No request lasts longer than a minute, whatever has become of it (`ServerApi.CALLS`).
                val late = requests.filter { !it.answer.isCompleted && it.at + 1.minutes <= end }.minByOrNull { it.at }
                val next = sleeps.filter { it.first <= end && !it.second.isCompleted }.minByOrNull { it.first }
                if (late != null && (next == null || late.at + 1.minutes <= next.first)) {
                    time = maxOf(time, late.at + 1.minutes)
                    lose(late)
                } else if (next != null) {
                    time = maxOf(time, next.first)
                    next.second.complete(Unit)
                } else break
                if (by > 1.minutes) open() else steps.run()
            }
            time = end
        }

        /** Everybody answers, and nothing new happens. */
        private fun quiet() {
            isCalm = true
            refusesAll = false
            disk.isDiskFull = false
            repeat(20_000) {
                open()
                requests.firstOrNull { !it.answer.isCompleted }?.let { val answer = it.said ?: judge(it); trace += "answer ${it.route} ${answer.status}, $account $connection"; deliver(it, answer); return@repeat }
                val next = sleeps.minOfOrNull { it.first } ?: return
                later(maxOf(next - time, 1.milliseconds))
            }
            hold(false, Fault.ENDLESS) { "it is never quiet: ${requests.map { it.route }} ${sleeps.size}" }
        }

        fun end() {
            trace += "quiet"
            quiet()
            hold(wishes.flatten().none { it.isActive } && asks.none { it.isActive } && turning?.isActive != true, Fault.ENDLESS) { "when all is quiet" }
            trace += "back and front"
            front(false)
            open()
            front(true)
            quiet()
            ask()
            quiet()
            val truth = disk.session?.token?.let { held -> truths.entries.single { token(it.key) == held }.value }
            val shown = listOf(account, connection, requests.count { it.isStream && it.isOpen && !it.isClosing })
            val offline = ConnectionState.OFFLINE
            if (isTooOld) hold(shown == listOf(AccountState.UPDATE_REQUIRED, offline, 0), Fault.LEFT) { "$shown after a 426" } else when (truth?.word) {
                null -> hold(account in setOf(AccountState.SIGNED_OUT, AccountState.SIGN_IN_AGAIN, AccountState.LOADING) && shown[1] == offline, Fault.LEFT) { "$shown and nobody" }
                Word.ACTIVE -> hold(shown == listOf(AccountState.READY, ConnectionState.CONNECTED, 1), Fault.LEFT) { "$shown and all is well" }
                Word.BANNED -> hold(shown == listOf(AccountState.BANNED, offline, 0), Fault.LEFT) { "$shown and banned" }
                Word.GONE -> hold(false, Fault.LEFT) { "$shown and nobody has seen that it is over" }
            }
            scope.cancel()
            open()
            hold(requests.size + receivers + gates.size == 0, Fault.LEFT) { "something is left" }
        }
    }

    private fun walk(seed: Int): Map<Fault, String> {
        val world = World(Random(seed))
        try {
            repeat(180) { world.step() }
            world.end()
        } catch (error: Throwable) {
            throw AssertionError("walk $seed: ${error.message}\n  ${world.trace.takeLast(TRACE).joinToString("\n  ")}", error)
        }
        return world.faults
    }

    /** With PLAIN_WALK_FIND it does not stop at the first fault, but says for each kind how many walks find it, and which: that is how old code is judged. */
    @Test @Timeout(540) fun nothingForbiddenHappensAtAnyMoment() {
        val found = sortedMapOf<Fault, MutableList<Int>>()
        val firsts = HashMap<Fault, String>()
        for (seed in FIRST until FIRST + WALKS) for ((fault, text) in walk(seed)) {
            if (!FINDS) throw AssertionError("walk $seed: $text")
            found.getOrPut(fault) { ArrayList() } += seed
            firsts.putIfAbsent(fault, text)
        }
        assertEquals("", found.entries.joinToString("\n") { (fault, seeds) -> "FOUND $fault in ${seeds.size} of $WALKS: ${seeds.take(6)}" } + firsts.entries.joinToString("") { "\nFIRST ${it.key}: ${it.value}" })
    }

    private companion object {
        val WALKS = System.getenv("PLAIN_WALKS")?.toInt() ?: 3_000
        val FIRST = System.getenv("PLAIN_WALK_FIRST")?.toInt() ?: 1
        val FINDS = System.getenv("PLAIN_WALK_FIND") != null
        val TRACE = System.getenv("PLAIN_WALK_TRACE")?.toInt() ?: 40
        val INVITE = OperationKind("invite") { answer -> answer.read { it.string("code") } }
    }
}
