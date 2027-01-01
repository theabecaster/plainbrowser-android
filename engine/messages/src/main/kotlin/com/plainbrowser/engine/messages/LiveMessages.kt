package com.plainbrowser.engine.messages

import com.plainbrowser.core.http.ApiAnswer
import com.plainbrowser.core.http.ApiCall
import com.plainbrowser.core.http.ClientName
import com.plainbrowser.core.http.PlainApi
import com.plainbrowser.core.http.PlainHttp
import com.plainbrowser.core.http.PlainServer
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.ProofWord
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds
import kotlinx.coroutines.CompletableDeferred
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
) : AccountCalls {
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

    /** [whose] and [token]: the session that all this is about. [isKnown]: the disk or the server has said so. */
    private data class Shown(
        val account: AccountState = AccountState.LOADING, val connection: ConnectionState = ConnectionState.OFFLINE, val ended: SessionEnd? = null, val rule: Int? = null, val whose: ID16? = null, val token: SessionToken? = null,
        val isKnown: Boolean = true,
    ) {
        val events get() = listOf(MessagesEvent.Account(account), MessagesEvent.Connection(connection), MessagesEvent.Ended(ended), MessagesEvent.BannedRule(rule))
    }

    private val shown = MutableStateFlow(Shown(isKnown = false))
    private var live: Live? = null
    private val state = SessionState(version)
    /** The sessions that the server has ended, whatever the disk says. What the disk refused is tried again whenever something begins. */
    private val ends = LinkedHashMap<SessionToken, End>()

    private class End(val session: SavedSession, val why: SessionEnd?, val word: ProofWord) {
        var isWritten = false
        /** For a deletion: whoever holds the phone is to read of it. Null: nobody can tell yet, and nobody is told anything. */
        var isNews: Boolean? = null
        /** What the server has said of a token only gets stronger: that the account is deleted, then a proof, then any other reason, then none. */
        val strength get() = when { why == SessionEnd.DELETED -> 3; word is ProofWord.Proof -> 2; why != null -> 1; else -> 0 }
    }

    /** All that ran for the session before. */
    private var former: Job? = null

    /** What is stored could not be read when it was last asked for, and no session is open: a question looks again. */
    private var isUnread = false

    /** Who looks again, and whether what needs no server is done. */
    private class Look(val isHereDone: CompletableDeferred<Unit>) { lateinit var job: Job }
    private var look: Look? = null

    /** The present state at once, whenever somebody begins to listen, and then what changes. */
    fun events(): Flow<MessagesEvent> = flow {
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
        stand(vault.load())
    }

    /**
     * [work] changes who is signed in here. Nothing of the session before runs beside it, so all that this has not sent is in the store. Whatever comes of it, what is stored then begins: whoever
     * is signed in still goes on. One that the server has ended never begins again. What it has said of one is written before [work] begins, which must not build on a session that is over.
     */
    suspend fun <T> change(work: suspend () -> T): T {
        var result: Result<T>? = null
        turn {
            val wasOpen = live != null
            // What [work] asks must not wait for this turn.
            isUnread = false
            close()
            former?.join()
            writeEnds()
            val before = vault.changes
            result = runCatching { work() }
            val hasChanged = vault.changes != before
            writeEnds()
            // A question to the person has changed nobody, and mostly nothing that failed has. But the session that was on is closed, unless the server has ended it meanwhile.
            stand(vault.load(), isNews = hasChanged || wasOpen && endShown() == null)
        }
        return result!!.getOrThrow()
    }

    /**
     * Something else than [change] may have ended the session that is stored. While it is the one that is on, nothing happens, nor while the disk only cannot be read: what is not known ends no
     * session. Whoever pays what is owed looks again.
     */
    suspend fun refresh() = turn {
        if (version.isTooOld) tooOld()
        writeEnds()
        val now = vault.load()
        if (now is Loaded.Here && now.session.token == state.saved?.token) return@turn
        if (now is Loaded.NotNow && live != null) return@turn
        if (now == Loaded.Waits && deletionOf(shown.value.whose) != null) return@turn
        close()
        stand(now, isNews = false)
    }

    /**
     * The one place that says what shows while no session is open: what the disk has, and what the server has said since.
     *
     * @param isNews somebody may have signed in or out since. Else what was known still holds while the disk cannot be read, and a reason that the server gave stays with its account.
     */
    private suspend fun stand(now: Loaded, isNews: Boolean = true) {
        isUnread = now is Loaded.NotNow
        if (isUnread && !isNews && shown.value.isKnown) return
        when (now) {
            is Loaded.Here -> open(now.session)
            // Whoever showed until now has lost the account, or has left.
            Loaded.Nobody -> show { deletionOf(it.whose)?.let(::shown) ?: Shown(account = unlessTooOld(AccountState.SIGNED_OUT)) }
            is Loaded.Over -> show {
                deletionOf(now.account)?.let(::shown) ?: Shown(account = unlessTooOld(if (now.isBanned) AccountState.BANNED else AccountState.SIGN_IN_AGAIN), ended = now.why, rule = now.rule, whose = now.account)
            }
            is Loaded.NotNow -> show { Shown(account = unlessTooOld(if (now.isKnown) AccountState.SETTING_UP else AccountState.LOADING), whose = it.whose, isKnown = false) }
            Loaded.Waits -> show { Shown(account = unlessTooOld(AccountState.LOADING), whose = it.whose, isKnown = false) }
        }
    }

    private fun shown(end: End): Shown {
        val isDeletion = end.why == SessionEnd.DELETED
        return Shown(unlessTooOld(if (isDeletion) AccountState.SIGNED_OUT else AccountState.SIGN_IN_AGAIN), ended = end.why.takeIf { !isDeletion || end.isNews == true }, whose = end.session.account, token = end.session.token)
    }

    /** That an account is deleted ends each session of it, whichever token was asked with. */
    private fun deletionOf(account: ID16?) = ends.values.firstOrNull { it.why == SessionEnd.DELETED && it.session.account == account }

    private fun endOf(account: ID16?, token: SessionToken?) = deletionOf(account) ?: ends[token]

    private fun endShown() = shown.value.let { endOf(it.whose, it.token) }

    private suspend fun turn(body: suspend () -> Unit) = withContext(own + NonCancellable) { turns.withLock { body() } }

    private suspend fun open(session: SavedSession) {
        // Its stream may take its time to end, and nothing of it may run beside the next.
        former?.join()
        // The server may have ended it while the disk or the last session took its time.
        endOf(session.account, session.token)?.let { end ->
            // It is there again: an answer from before the end has brought it.
            if (end.isWritten) { end.isWritten = false; writeEnds() }
            return show { shown(end) }
        }
        state.begin(session)
        live = Live(session)
        show { Shown(account = standing(session), rule = session.rule, whose = session.account, token = session.token) }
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

    /**
     * What the server has said to a question that was asked with the token of [session], under [number]. It is about that session, whichever client asked, and whether or not one of it is open:
     * a stop always counts, and what is not clear yet is asked when the session opens again. False: it means nothing for the session.
     */
    private suspend fun heard(session: SavedSession, number: Long, error: ServerError): Boolean {
        if (error !is ServerError.Refused) return false
        val here = live?.takeIf { state.saved?.token == session.token }
        when {
            // This holds for every session of this version, whichever asked.
            error.code == ServerError.UPGRADE_REQUIRED -> tooOld()
            error.isOfToken && error.reason != null -> over(session, error.reason, error.word(bare = ProofWord.CannotSay))
            error.code == ServerError.ACCOUNT_BANNED -> here?.bannedBy(number)
            error.isBare -> {
                val isOld = state.isOld(number)
                if (!isOld) state.doubt(session.token)
                // Whatever the server says next, and before it is asked.
                stopKey(session)
                if (isOld) return false
                here?.question()
            }
            else -> return false
        }
        return true
    }

    /** Whoever has asked may be gone before the disk has it. */
    private suspend fun stopKey(session: SavedSession) {
        vault.stops(session)
        withContext(NonCancellable) { vault.refused(session) }
    }

    /** [session] is over by the server's word. */
    private fun over(session: SavedSession, why: SessionEnd?, word: ProofWord) {
        vault.stops(session)
        val end = End(session, why, word)
        if (ends[session.token].let { it == null || it.strength < end.strength }) ends[session.token] = end
        endShown()?.let { over ->
            live?.isOver = true
            close()
            show { shown(over) }
        }
        // The one who heard of it ends with the session. What is written must not, and whoever begins the next one waits for this one's end.
        process.launch {
            // Whoever changes the session now may take long.
            vault.refused(session)
            refresh()
        }
    }

    private fun show(change: (Shown) -> Shown) = shown.update(change)

    private suspend fun writeEnds() {
        for (end in ends.values.filter { !it.isWritten }) quietly {
            if (end.why == SessionEnd.DELETED) {
                val isNews = end.isNews ?: vault.isNews(end.session).also { end.isNews = it }
                // Once it is written nobody is here, and it shows for the one whom this names.
                if (isNews && shown.value.whose == null) show { it.copy(whose = end.session.account) }
            }
            vault.ended(end.session, end.why, end.word)
            end.isWritten = true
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

    /** Whether a window of Plain is on the screen. The stream lives only so long. */
    suspend fun setActive(isActive: Boolean) = withContext(own + NonCancellable) {
        if (state.isInFront == isActive) return@withContext
        state.isInFront = isActive
        if (isActive) live?.resume() else live?.leave()
        if (isActive && ends.values.any { !it.isWritten }) process.launch { refresh() }
        Unit
    }

    /** Something has changed that makes a connect worth while. Without a wait it does nothing. */
    fun wake(@Suppress("UNUSED_PARAMETER") reason: WakeReason) { wakes.trySend(Unit) }

    // Questions.

    override suspend fun ask(limit: Int, call: (token: String) -> ApiCall): ApiAnswer = withContext(own) {
        val session = opened() ?: throw ServerError.NoToken()
        session.ask(limit, call, isForStream = false)
    }

    /**
     * The session that is on. One that could not be read is looked for once more, by one at a time. It may wait for [turns] and for the locks of [AccountLife], the folder and [KeyCustody], so nobody
     * asks a question while holding one of these.
     */
    private suspend fun opened(): Live? {
        if (live != null || !isUnread) return live
        val running = look?.takeIf { it.job.isActive }
        if (running?.isHereDone?.isCompleted == true) refresh() else (running ?: lookAgain()).isHereDone.await()
        return live
    }

    /** Whoever asks waits only for what is done here. What the start has yet to hear of the server goes on behind, and may end the session. */
    private fun lookAgain() = Look(CompletableDeferred()).also { new ->
        look = new
        new.job = process.launch(own) {
            val isMadeUp = vault.makeUp { refresh(); new.isHereDone.complete(Unit) }
            refresh()
            // What the start could not read was read since, by this or by another question. Once: what it still cannot read waits until Plain comes to the front.
            if (!isMadeUp && !isUnread) { val _ = vault.makeUp { refresh() } }
        }
        // Also when the process ends before it begins.
        new.job.invokeOnCompletion { new.isHereDone.complete(Unit) }
    }

    override suspend fun isAtRest() = withContext(own) { state.isAtRest }

    /** The same for one account alone: while another one is signed in, or nobody, nothing is asked. What is owed for one account never goes out for the next. */
    fun callsOf(account: ID16): AccountCalls = object : AccountCalls {
        override suspend fun ask(limit: Int, call: (token: String) -> ApiCall): ApiAnswer = withContext(own) {
            val session = opened()?.takeIf { state.saved?.account == account } ?: throw ServerError.NoToken()
            session.ask(limit, call, isForStream = false)
        }
        override suspend fun isAtRest() = this@LiveMessages.isAtRest()
    }

    /**
     * For a question that is asked with the [token] of a session of [account] by another client than the session's. It is called before that is asked, and what comes back takes what the question
     * was refused with.
     */
    suspend fun hears(account: ID16, token: SessionToken): suspend (ServerError) -> Unit = withContext(own) {
        val number = state.number
        val hear: suspend (ServerError) -> Unit = { error -> withContext(own + NonCancellable) { val _ = heard(SavedSession(account, token), number, error) } }
        hear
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
        var isOver = false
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
                heard(session, number, error)
                // Whoever's session the server has just ended hears that word. Whoever's was ended by the person or the next account hears nothing of it.
                if (!wasLive || !isLive && !isOver) throw ServerError.NoAnswer()
                throw error
            }
            if (!isLive) throw ServerError.NoAnswer()
            answer
        }

        /** A question under [number] was refused for a ban. */
        suspend fun bannedBy(number: Long) {
            // An old word may be true again or not: the status knows.
            if (state.isOld(number)) state.owe() else banned(state.saved?.rule, isKnown = false)
            val _ = scope.launch { question() }
        }

        override suspend fun refused(number: Long, error: ServerError.Refused): LiveStream.After = when {
            heard(session, number, error) -> after()
            error.status == 401 -> revoked()
            else -> LiveStream.After(true)
        }

        override suspend fun revoked(): LiveStream.After {
            if (!isLive) return after()
            state.owe()
            stopKey(session)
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
        suspend fun question() {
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
                    error is ServerError.Refused && error.isOfToken -> return over(session, error.reason, error.word(bare = ProofWord.CannotSay))
                    else -> Said.Nothing((error as? ServerError.Refused)?.wait)
                }
            }
            if (said is Said.Nothing) return later(said.wait)
            // It speaks of how things were. How they are is asked anew, but on the ladder: a server that goes on refusing would be asked without a pause.
            if (number != state.number) return later(null)
            failures = 0
            named.status = null
            when (said) {
                Said.Refused -> return over(session, null, ProofWord.CannotSay)
                is Said.Banned -> banned(said.rule, isKnown = true)
                else -> when (state.isWell()) {
                    SessionState.Learned.OVER -> return over(session, null, ProofWord.CannotSay)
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
    }

    private fun tooOld() {
        live?.leave()
        show { it.copy(account = AccountState.UPDATE_REQUIRED) }
    }

    private companion object {
        val SHORTEST = 400_000_000.nanoseconds
    }
}
