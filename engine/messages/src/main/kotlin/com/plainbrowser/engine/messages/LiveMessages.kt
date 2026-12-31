package com.plainbrowser.engine.messages

import com.plainbrowser.core.http.ApiAnswer
import com.plainbrowser.core.http.ApiCall
import com.plainbrowser.core.http.ClientName
import com.plainbrowser.core.http.PlainApi
import com.plainbrowser.core.http.PlainHttp
import com.plainbrowser.core.http.PlainServer
import com.plainbrowser.core.messagescore.ID16
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Why it is worth while to connect now, and not when the wait is over. */
enum class WakeReason { NETWORK_IS_BACK, PHONE_IS_AWAKE }

/**
 * Messages of this phone: the session, its one client and its one stream (docs/plan/05, MS-054, 184 to 186). One for the process.
 *
 * What it knows is in [state], touched by one thread at a time ([own]), and that is never the main thread. A client belongs to one session and ends with it.
 */
class LiveMessages internal constructor(
    private val process: CoroutineScope, private val vault: SessionVault, private val receivers: QueueReceivers, private val connect: () -> PlainApi, private val log: MessagesLog,
    private val version: ThisVersion, private val clock: () -> Duration, private val random: () -> Double, waits: ReconnectWait?, private val rests: suspend (Duration) -> Unit = ::delay,
    /** One at a time, in order. */
    private val own: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1),
) : MessagesBackend, AccountCalls {
    /**
     * [server] is the one of this build. [process] lives as long as the app does, and so does [version], the one value that all share who ask the server.
     * [clock] goes on while the phone sleeps (`SystemClock.elapsedRealtimeNanos`).
     */
    constructor(process: CoroutineScope, server: PlainServer, name: ClientName, vault: SessionVault, receivers: QueueReceivers, log: MessagesLog, version: ThisVersion, clock: () -> Duration) :
        this(process, vault, receivers, { PlainHttp.api(server, name) }, log, version, clock, Math::random, null)

    /** Whoever begins or ends a session, with what is written of it. */
    private val turns = Mutex()
    private val wakes = Channel<Unit>(Channel.CONFLATED)
    private val waits = waits ?: ReconnectWait { time, atLeast ->
        // The first step is never cut short: a network that comes and goes would ask the server each time.
        val first = maxOf(atLeast, minOf(time, SHORTEST))
        // Good news from before this wait has been used, or was for nothing.
        wakes.tryReceive()
        delay(first)
        if (time > first) withTimeoutOrNull(time - first) { wakes.receive() }
    }

    private data class Shown(
        val account: AccountState = AccountState.LOADING, val connection: ConnectionState = ConnectionState.OFFLINE, val ended: SessionEnd? = null, val rule: Int? = null,
    ) {
        val events get() = listOf(MessagesEvent.Account(account), MessagesEvent.Connection(connection), MessagesEvent.Ended(ended), MessagesEvent.BannedRule(rule))
    }

    private val shown = MutableStateFlow(Shown())
    private var live: Live? = null
    /** Whose session is about to begin. */
    private var beginning: SavedSession? = null
    private val state = SessionState(version)
    /** Sessions that are over while the disk refused to hear of it. It is tried again whenever something begins. */
    private val unwritten = LinkedHashMap<SavedSession, SessionEnd?>()
    /** All that ran for the session before. */
    private var former: Job? = null

    override fun events(): Flow<MessagesEvent> = flow {
        var told = emptyList<MessagesEvent>()
        shown.collect { now ->
            val events = now.events
            events.filterNot(told::contains).forEach { emit(it) }
            told = events
        }
    }

    // Sessions.

    /** Reads the session that is stored. Once, at the start of the process or later. */
    suspend fun start() = turn {
        if (live != null) return@turn
        writeEnds()
        val saved = vault.load()
        if (saved == null) show { if (it.account == AccountState.LOADING) it.copy(account = unlessTooOld(AccountState.SIGNED_OUT)) else it } else open(saved)
    }

    /** Somebody has signed in, and it is stored. What ran for the session before is over when this returns. One that the server has ended never begins again. */
    suspend fun begin(session: SavedSession) = turn {
        // It must not end who is signed in now.
        if (state.isEnded(session.token)) return@turn
        beginning = session
        try {
            writeEnds()
            close()
            open(session)
        } finally {
            beginning = null
        }
    }

    override suspend fun signOut() = turn {
        val session = state.saved ?: return@turn
        // First on the disk: if it refuses, the person is still signed in, and whoever asked hears of it.
        vault.signedOut(session)
        close()
        show { Shown(account = unlessTooOld(AccountState.SIGNED_OUT)) }
        process.launch { quietly { settleSignOuts() } }
        former?.join()
    }

    /** Tells the server of every sign-out that it has not confirmed. False: one is left, for the daily work. */
    suspend fun settleSignOuts(): Boolean = withContext(own) {
        if (unwritten.isNotEmpty()) turn { writeEnds() }
        val owed = vault.owedSignOuts()
        if (owed.isEmpty()) return@withContext true
        // Another version of Plain tells of them.
        if (version.isTooOld) return@withContext false
        owed.count { token ->
            // Each has a client of its own, and never the one of who is signed in: a shared connection would tell the server that they are one person's.
            ServerCalls(connect(), log, version).use { calls ->
                val isHeard = try {
                    calls.send(ApiCall("POST", "/v1/auth/sign-out", token.text, EMPTY))
                    true
                } catch (error: ServerError) {
                    if (error.codeOrNull == ServerError.UPGRADE_REQUIRED) tooOld()
                    error is ServerError.Refused && error.status == 401
                }
                if (isHeard) vault.signOutHeard(token)
                !isHeard
            }
        } == 0
    }

    private suspend fun turn(body: suspend () -> Unit) = withContext(own + NonCancellable) { turns.withLock { body() } }

    private suspend fun open(session: SavedSession) {
        // Its stream may take its time to end, and nothing of it may run beside the next.
        former?.join()
        // The server may have ended it while the disk or the last session took its time.
        if (state.isEnded(session.token)) return
        state.begin(session)
        live = Live(session)
        show { Shown(account = standing(session), rule = session.rule) }
        if (state.isInFront) live?.resume()
    }

    private fun standing(session: SavedSession) = unlessTooOld(
        when {
            session.isBanned -> AccountState.BANNED
            !session.hasHandle -> AccountState.NEEDS_HANDLE
            !session.isEnrolled -> AccountState.SETTING_UP
            else -> AccountState.READY
        },
    )

    private fun unlessTooOld(state: AccountState) = if (version.isTooOld) AccountState.UPDATE_REQUIRED else state

    private fun close() {
        val over = live ?: return
        live = null
        state.end()
        former = over.close()
        show { it.copy(connection = ConnectionState.OFFLINE) }
    }

    /** The session of [token] is over by the server's word. It may have been said to this session's client of before, while it begins again. */
    private fun over(token: SessionToken, why: SessionEnd?) {
        state.endedByTheServer(token)
        val session = listOfNotNull(state.saved, beginning).firstOrNull { it.token == token } ?: return
        unwritten[session] = why
        close()
        show { Shown(account = unlessTooOld(if (why == SessionEnd.DELETED) AccountState.SIGNED_OUT else AccountState.SIGN_IN_AGAIN), ended = why) }
        // The one who heard of it ends with the session. What is written must not, and whoever begins the next one waits for this one's end.
        process.launch { turn { writeEnds() } }
    }

    private fun show(change: (Shown) -> Shown) = shown.update(change)

    private suspend fun writeEnds() {
        for ((session, why) in unwritten.toMap()) quietly {
            vault.ended(session, why)
            unwritten -= session
        }
    }

    /** For what nobody waits for. The disk may refuse: what was to be written is found missing by the next start, or by the server's next answer. */
    private suspend fun quietly(body: suspend () -> Unit) = try {
        body()
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        log.write("not stored: ${error.javaClass.simpleName}")
    }

    // In front and behind.

    override suspend fun setActive(isActive: Boolean) = withContext(own + NonCancellable) {
        if (state.isInFront == isActive) return@withContext
        state.isInFront = isActive
        if (isActive) live?.resume() else live?.leave()
        if (isActive && unwritten.isNotEmpty()) process.launch { turn { writeEnds() } }
        Unit
    }

    /** Something has changed that makes a connect worth while. Without a wait it does nothing. */
    fun wake(@Suppress("UNUSED_PARAMETER") reason: WakeReason) { wakes.trySend(Unit) }

    // Questions.

    override suspend fun ask(limit: Int, call: (token: String) -> ApiCall): ApiAnswer = withContext(own) {
        val session = live ?: throw ServerError.NoToken()
        session.ask(limit, call, isForStream = false)
    }

    override suspend fun isAtRest() = withContext(own) { state.isAtRest }

    /** The same for one account alone: while another one is signed in, or nobody, nothing is asked. What is owed for one account never goes out for the next. */
    fun callsOf(account: ID16): AccountCalls = object : AccountCalls {
        override suspend fun ask(limit: Int, call: (token: String) -> ApiCall): ApiAnswer = withContext(own) {
            val session = live?.takeIf { state.saved?.account == account } ?: throw ServerError.NoToken()
            session.ask(limit, call, isForStream = false)
        }
        override suspend fun isAtRest() = this@LiveMessages.isAtRest()
    }

    /** What the account's status says, asked for a session whose token was refused, whose stream was revoked, or that is banned. */
    private sealed interface Said {
        data object Active : Said
        class Banned(val rule: Int?) : Said
        /** The token is not taken there either, and nobody says why. */
        data object Refused : Said
        class Nothing(val wait: Duration? = null) : Said
    }

    /** One session with all that runs for it. */
    private inner class Live(private val session: SavedSession) : LiveStream.Host {
        override val token = session.token.text
        private val calls = ServerCalls(connect(), log, version)
        private val scope = CoroutineScope(SupervisorJob(process.coroutineContext.job) + own)
        private val writes = Mutex()
        /** Held by a stream from before its first question until all of it is closed. */
        private val streaming = Mutex()
        /** The server has ended this session, and nobody else. */
        private var isOver = false
        private var stream: Job? = null
        /** Touched by the one stream there is ([streaming]). */
        private var receiver: QueueReceiver? = null
        private var lifts = 0
        private var asking: Deferred<Unit>? = null
        /** Until the status is asked again. */
        private var rest: Job? = null
        private var failures = 0
        private val named = state.named(session.account)
        private val isLive get() = live === this

        /** What still ends then. */
        fun close(): Job {
            scope.cancel()
            calls.close()
            return scope.coroutineContext.job
        }

        // In front and behind.

        /** Plain is on the screen: again, or this session is new. */
        fun resume() {
            lifts = 0
            // A ban may be lifted by now.
            if (state.isBanned) state.owe()
            if (state.isOwed) scope.launch { question() }
            startStream()
        }

        /** What is owed stays owed. */
        fun leave() {
            stopResting()
            stopStream()
        }

        /** There is one stream, and this is the only place that begins one. */
        private fun startStream() {
            stream?.cancel()
            stream = scope.launch {
                // The one before may still be closing.
                streaming.withLock {
                    // At once the first time, or a server with two words would be asked without a pause.
                    val pause = maxOf(if (lifts > 1) ReconnectPace.wait(lifts, random()) else Duration.ZERO, left(named.stream))
                    if (pause > Duration.ZERO) waits.wait(pause, pause)
                    if (!state.mayStream) return@launch
                    try {
                        LiveStream(calls, { receiver ?: receivers.of(session).also { receiver = it } }, this@Live, clock, random, waits).run()
                    } finally {
                        if (stream === coroutineContext.job) show(ConnectionState.OFFLINE)
                    }
                }
            }
        }

        private fun stopStream() {
            stream?.cancel()
            show(ConnectionState.OFFLINE)
        }

        override fun show(state: ConnectionState) = this@LiveMessages.show { it.copy(connection = state) }
        override val number get() = state.number
        override fun named(wait: Duration) { named.stream = clock() + wait }
        override fun opened() {
            state.opened()
            stopResting()
            failures = 0
            show(ConnectionState.CONNECTED)
        }

        // Answers.

        /** For the queue: what the server asks for there holds for the stream too. */
        override suspend fun ask(limit: Int, call: (token: String) -> ApiCall): ApiAnswer = ask(limit, call, isForStream = true)

        suspend fun ask(limit: Int, call: (token: String) -> ApiCall, isForStream: Boolean): ApiAnswer = withContext(own) {
            if (state.isAtRest) throw ServerError.AtRest()
            val number = state.number
            val answer = try {
                calls.send(call(token), limit)
            } catch (error: ServerError) {
                if (isForStream) (error as? ServerError.Refused)?.wait?.let(::named)
                val wasLive = isLive
                heard(number, error)
                // Whoever's session the server has just ended hears that word. Whoever's was ended by the person or the next account hears nothing of it.
                if (!wasLive || !isLive && !isOver) throw ServerError.NoAnswer()
                throw error
            }
            if (!isLive) throw ServerError.NoAnswer()
            answer
        }

        /** Sees to what a refusal of a question under [number] means for the session. False: nothing. */
        private suspend fun heard(number: Long, error: ServerError): Boolean {
            if (error !is ServerError.Refused) return false
            when {
                // This holds for every session of this version, whichever asked.
                error.code == ServerError.UPGRADE_REQUIRED -> tooOld()
                // And this for every client of the session.
                error.code == ServerError.SESSION_INVALID && error.reason != null -> over(error.reason)
                !isLive -> Unit
                error.code == ServerError.ACCOUNT_BANNED -> {
                    // An old word may be true again or not: the status knows.
                    if (state.isOld(number)) state.owe() else banned(state.saved?.rule, isKnown = false)
                    scope.launch { question() }
                }
                error.isBare -> {
                    if (state.isOld(number)) return false
                    state.doubt()
                    question()
                }
                else -> return false
            }
            return true
        }

        override suspend fun refused(number: Long, error: ServerError.Refused): LiveStream.After = when {
            heard(number, error) -> after()
            error.status == 401 -> revoked()
            else -> LiveStream.After(true)
        }

        override suspend fun revoked(): LiveStream.After {
            state.owe()
            question()
            return after()
        }

        /** An account that is well has no stream after the server ended it, until Plain comes to the front again. Without an answer the stream itself asks. */
        private fun after() = LiveStream.After(isLive && state.isOwed && state.mayStream, left(named.status).takeIf { it > Duration.ZERO })

        private fun left(until: Duration?): Duration = until?.let { it - clock() }?.coerceAtLeast(Duration.ZERO) ?: Duration.ZERO

        // The status.

        /**
         * Asks for the status if that is owed, once however many want it, and returns when this one try is over, whatever it brought. Between two tries
         * nobody asks, and nobody does behind: what is owed then is asked when Plain comes back.
         */
        private suspend fun question() {
            val running = asking ?: when {
                !isLive || !state.isOwed || rest != null -> return
                left(named.status) > Duration.ZERO -> return restFor(left(named.status))
                else -> scope.async { try { status() } finally { asking = null } }.also { asking = it }
            }
            try {
                running.await()
            } catch (_: CancellationException) {
                // The session has ended, and the question with it. That is no end for whoever asked.
                currentCoroutineContext().ensureActive()
            }
        }

        /** One try. Runs in [scope], so nothing after its question happens to a session that has ended. */
        private suspend fun status() {
            // The one door of the question: behind it is not asked.
            if (!state.isOwed || !state.isInFront) return
            val number = state.number
            val said = try {
                calls.send(ApiCall("GET", "/v1/account/status", token)).read { o -> o.optional("state", nullIsAbsent = true, o::string) to o.optional("rule", nullIsAbsent = true, o::int)?.let { minOf(it, Int.MAX_VALUE.toULong()).toInt() } }.let { (word, rule) ->
                    when (word) { "active" -> Said.Active; "banned" -> Said.Banned(rule); else -> Said.Nothing() }
                }
            } catch (error: ServerError) {
                when {
                    error.codeOrNull == ServerError.UPGRADE_REQUIRED -> return tooOld()
                    error.codeOrNull == ServerError.ACCOUNT_BANNED -> Said.Banned(null)
                    error is ServerError.Refused && error.isBare -> Said.Refused
                    error is ServerError.Refused && error.code == ServerError.SESSION_INVALID -> return over(error.reason)
                    else -> Said.Nothing((error as? ServerError.Refused)?.wait)
                }
            }
            if (said is Said.Nothing) return later(said.wait)
            // It speaks of how things were. How they are is asked anew, but on the ladder: a server that goes on refusing would be asked without a pause.
            if (number != state.number) return later(null)
            failures = 0
            named.status = null
            when (said) {
                Said.Refused -> return over(null)
                is Said.Banned -> banned(said.rule, isKnown = true)
                else -> when (state.isWell()) {
                    SessionState.Learned.OVER -> return over(null)
                    SessionState.Learned.LIFTED -> lifted()
                    SessionState.Learned.NOTHING -> Unit
                }
            }
            // While the disk wrote that down, there may have been a new reason to ask.
            if (isLive && state.isOwed) later(null)
        }

        private fun later(wait: Duration?) {
            named.status = wait?.let { clock() + it }
            restFor(maxOf(ReconnectPace.wait(++failures, random()), wait ?: Duration.ZERO))
        }

        /** Then it is asked again, but not while nobody looks at Plain. */
        private fun restFor(time: Duration) {
            if (!state.isOwed || !state.isInFront || version.isTooOld) return
            rest = scope.launch {
                rests(time)
                rest = null
                named.status = null
                question()
            }
        }

        private fun stopResting() {
            rest?.cancel()
            rest = null
        }

        private suspend fun banned(rule: Int?, isKnown: Boolean) {
            state.ban(rule, isKnown)
            stopStream()
            stand()
        }

        private suspend fun lifted() {
            lifts++
            startStream()
            stand()
        }

        /** Shows and writes how the account stands. The last one that writes writes what holds then. */
        private suspend fun stand() {
            state.saved?.let { now -> show { it.copy(account = standing(now), rule = now.rule) } }
            withContext(NonCancellable) { writes.withLock { state.saved?.takeIf { isLive }?.let { now -> quietly { vault.banned(now, now.isBanned, now.rule) } } } }
        }

        private fun over(why: SessionEnd?) {
            isOver = isLive
            this@LiveMessages.over(session.token, why)
        }
    }

    private fun tooOld() {
        live?.leave()
        show { it.copy(account = AccountState.UPDATE_REQUIRED) }
    }

    private companion object {
        val SHORTEST = 400_000_000.nanoseconds
        val EMPTY = "{}".toByteArray()
    }
}
