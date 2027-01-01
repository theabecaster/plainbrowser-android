package com.plainbrowser.engine.messages

import com.plainbrowser.core.http.ApiCall
import com.plainbrowser.core.http.ApiAnswer
import com.plainbrowser.core.http.ApiStream
import com.plainbrowser.core.http.ClientName
import com.plainbrowser.core.http.PlainApi
import com.plainbrowser.core.http.PlainHttp
import com.plainbrowser.core.http.PlainServer
import com.plainbrowser.core.messagescore.Base64URL
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.ProofWord
import com.plainbrowser.core.messagescore.QueueRow
import com.plainbrowser.core.messagescore.StreamEvent
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Assertions.fail

internal val NAME = ClientName(412, 1)
internal fun token(n: Int): SessionToken = checkNotNull(SessionToken.of(Base64URL.encode(ByteArray(32) { n.toByte() })))
internal fun account(n: Int) = ID16(n.toULong(), 7uL)
internal fun saved(n: Int = 1) = SavedSession(account(n), token(n))

internal class Vault(session: SavedSession?) : SessionVault {
    /** A test may put the next session here while the end of the last one is being written. That one takes away its own and no other. */
    private val stored = AtomicReference(session)
    var session: SavedSession?
        get() = stored.get()
        set(value) { stored.set(value); changes++ }
    @Volatile override var changes = 0
    @Volatile private var over: Loaded = Loaded.Nobody
    val refused = CopyOnWriteArrayList<SessionToken>()
    val owed = CopyOnWriteArrayList<SessionToken>()
    val told = CopyOnWriteArrayList<String>()
    var isDiskFull = false

    /** Puts [next] in the place of [session], if that is here. [first] comes before: a test waits for the session and then reads the rest. */
    private inline fun replace(session: SavedSession, next: SavedSession?, first: () -> Unit) {
        if (isDiskFull) throw java.io.IOException("disk")
        val here = stored.get()
        if (here?.token != session.token) return
        first()
        val _ = stored.compareAndSet(here, next)
    }
    override suspend fun load() = session?.let(Loaded::Here) ?: over
    override fun stops(session: SavedSession) {}
    override suspend fun refused(session: SavedSession) { refused += session.token }
    override suspend fun ended(session: SavedSession, why: SessionEnd?, word: ProofWord) = replace(session, null) {
        over = if (why == SessionEnd.DELETED) Loaded.Nobody else Loaded.Over(session.account, why)
        told += "ended $why"
    }
    override suspend fun isNews(session: SavedSession) = this.session?.account == session.account
    override suspend fun banned(session: SavedSession, isBanned: Boolean, rule: Int?) = replace(session, session) { told += "banned $isBanned $rule" }

    /** What a Sign Out does to the disk. */
    fun signedOut() {
        val there = session ?: return
        replace(there, null) { over = Loaded.Nobody; owed += there.token; changes++ }
    }
}

/** What M5.3 will do with the queue, as small as it can be: pages, a place, and the rows that it took. */
internal class Rows(var at: ULong = 0uL) : QueueReceiver {
    val taken = CopyOnWriteArrayList<ULong>()
    val told = CopyOnWriteArrayList<String>()
    val connects = CopyOnWriteArrayList<Boolean>()

    override suspend fun drain(calls: AccountCalls): Drained = try {
        while (true) {
            val (rows, head) = calls.ask { ApiCall("GET", "/v1/queue?after=$at&limit=200", it) }.read { o -> o.array("rows").map(QueueRow::read) to o.int("head") }
            rows.forEach { take(calls, it) }
            if (rows.isEmpty() || at >= head) break
        }
        Drained.Whole
    } catch (error: ServerError) {
        Drained.Failed((error as? ServerError.Refused)?.wait)
    }
    override suspend fun cursor() = at
    override suspend fun restart() { at = 0uL }
    override suspend fun take(calls: AccountCalls, row: QueueRow): Boolean {
        if (row.q > at) { taken += row.q; at = row.q }
        return true
    }
    override suspend fun acknowledge(calls: AccountCalls) = false
    override suspend fun told(event: StreamEvent) { told += "$event" }
    override suspend fun connected(isAgain: Boolean) { connects += isAgain }
}

/** Counts the clients that are open, and the most streams there were at a time. */
internal class Counted(private val api: PlainApi, private val clients: AtomicInteger, private val streams: AtomicInteger, private val most: AtomicInteger, private val answered: suspend () -> Unit, private val ending: suspend () -> Unit) : PlainApi {
    init { clients.incrementAndGet() }
    override suspend fun send(call: ApiCall, limit: Int): ApiAnswer = api.send(call, limit).also { answered() }
    override suspend fun <T> stream(call: ApiCall, use: suspend (ApiStream) -> T): T {
        most.accumulateAndGet(streams.incrementAndGet(), ::maxOf)
        try { return api.stream(call, use) } finally { withContext(NonCancellable) { ending() }; streams.decrementAndGet() }
    }
    override fun close() { clients.decrementAndGet(); api.close() }
}

/** Messages of one phone against a test's server. No wait of the stream takes time, unless [waits] says so, and an owed question is not asked again, unless [rests] does. */
internal class Phone(
    server: PlainServer, val vault: Vault = Vault(saved()), val rows: QueueReceiver = Rows(), clock: () -> Duration = { System.nanoTime().nanoseconds }, waits: ReconnectWait? = ReconnectWait { _, _ -> },
    rests: suspend (Duration) -> Unit = { awaitCancellation() },
    own: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1),
    /** Where the session is kept, if that is not [vault] itself. */
    stored: SessionVault = vault,
    receivers: QueueReceivers = QueueReceivers { rows },
) : AutoCloseable {
    val clients = AtomicInteger()
    val streams = AtomicInteger()
    val mostStreams = AtomicInteger()
    val log = CopyOnWriteArrayList<String>()
    /** Between an answer and whoever asked for it. */
    @Volatile var answered: suspend () -> Unit = { }
    /** What a stream still does when nobody wants it any more. */
    @Volatile var ending: suspend () -> Unit = { }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val version = ThisVersion()
    val messages = LiveMessages(scope, stored, receivers, { Counted(PlainHttp.api(server, NAME), clients, streams, mostStreams, { answered() }) { ending() } }, log::add, version, clock, { 0.5 }, waits, rests, own)

    /** The present state, as somebody hears it who listens all the time. */
    @Volatile var account = AccountState.LOADING
    @Volatile var connection = ConnectionState.OFFLINE
    @Volatile var ended: SessionEnd? = null
    @Volatile var rule: Int? = null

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

    suspend fun signOut() = messages.change { vault.signedOut() }
    suspend fun begin(session: SavedSession) = messages.change { vault.session = session }

    override fun close() = scope.cancel()
}

/** Waits for what a server or another thread does. The words are made when they are needed: they may say what was there instead. */
internal suspend fun until(what: () -> String, limit: Duration = 10.seconds, isTrue: () -> Boolean) {
    withTimeoutOrNull(limit) { while (!isTrue()) delay(2) } ?: fail<Unit>("not in time: ${what()}")
}

internal suspend fun until(what: String, limit: Duration = 10.seconds, isTrue: () -> Boolean) = until({ what }, limit, isTrue)
