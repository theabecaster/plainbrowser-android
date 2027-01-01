package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.KeyReach
import com.plainbrowser.core.http.ApiCall
import com.plainbrowser.core.http.PlainApi
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.Secret
import com.plainbrowser.core.storage.KeyLosses
import com.plainbrowser.core.storage.NoteFiles
import com.plainbrowser.core.storage.SealedSecrets
import com.plainbrowser.engine.messages.AccountLife.Who
import com.plainbrowser.engine.messages.SecretItem.Origin
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals

/** What runs behind waits as long as it [isHeld]: the phone has other things to do. */
internal class Behind : CoroutineDispatcher() {
    private val waiting = ArrayDeque<Runnable>()
    var isHeld = false
        set(value) = synchronized(waiting) { field = value; if (!value) while (waiting.isNotEmpty()) go(waiting.removeFirst()) }
    private fun go(block: Runnable) = Dispatchers.Default.dispatch(this, block)
    override fun dispatch(context: CoroutineContext, block: Runnable) = synchronized(waiting) { if (isHeld) waiting += block else go(block) }
}

/** One process of Plain, with all that an account needs. */
internal class AccountPhone(val phone: LifePhone, connect: () -> PlainApi, private val opens: (Person) -> Secret, private val behind: CoroutineDispatcher = Dispatchers.Default) : AutoCloseable {
    constructor(phone: LifePhone, server: AccountTestServer, behind: CoroutineDispatcher = Dispatchers.Default) : this(phone, server::connect, server::open, behind)

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val custody = KeyCustody(SealedSecrets("plain.messages", phone.keys, KeyLosses { phone.root }) { phone.part("Keys") }, phone.backup, KeyReach.AlsoByCable)
    val outside = OutsideFiles(NoteFiles { phone.outside })
    val folder = RealFolder(phone, custody, outside)
    val sent = CopyOnWriteArrayList<ID16>()
    private val version = ThisVersion()
    val log = CopyOnWriteArrayList<String>()
    val notes = OwedNotes(NoteFiles { phone.part("Owed") }, custody, "start ${phone.starts++}")
    val life: AccountLife = AccountLife(
        custody, folder, notes, folder,
        AccountServer(connect, log::add, version, { account, token -> hears(account, token) }) { note, _ -> sent += note.forgets + note.records.map { it.id }; NoteAnswer.Sent }, outside,
    ) { phone.now }
    val live: LiveMessages = LiveMessages(
        CoroutineScope(scope.coroutineContext + behind), LifeVault(life, folder.folder), { Rows() }, connect, log::add, version, { System.nanoTime().nanoseconds }, { 0.5 }, { _: Duration, _: Duration -> awaitCancellation() }, { awaitCancellation() },
    )
    /** An answer has come to a question of [AccountServer], and nobody has heard of it yet. */
    @Volatile var atAnswer: () -> Unit = {}
    private suspend fun hears(account: ID16, token: SessionToken): suspend (ServerError) -> Unit = live.hears(account, token).let { hear -> { atAnswer(); hear(it) } }
    val account = MessagesAccount(scope, live, life)
    val states = CopyOnWriteArrayList<AccountState>()
    @Volatile var ended: SessionEnd? = null
    @Volatile var connection = ConnectionState.OFFLINE
    /** Until the first word has come it loads, as for a person. */
    val state get() = states.lastOrNull() ?: AccountState.LOADING

    init {
        scope.launch {
            account.events().collect {
                when (it) {
                    is MessagesEvent.Account -> states += it.state
                    is MessagesEvent.Ended -> ended = it.why
                    is MessagesEvent.Connection -> connection = it.state
                    is MessagesEvent.BannedRule -> {}
                }
            }
        }
    }

    suspend fun signIn(person: Person, token: Secret = opens(person)) = account.signIn(account.beginSignIn(), person.signedIn, token)

    /** [person] signs in, and has a key of a scan, a store that the server let in, and what the server has not taken yet. */
    suspend fun lives(person: Person, gone: ID16? = null, kept: ID16? = null) {
        assertEquals(SignInResult.Done, signIn(person))
        val lease = (life.who() as Who.Here).lease
        folder.checkpoint(person.key)
        custody.storeJoined(person.id, person.key, lease)
        folder.store("chat", null, person.text("message"))
        kept?.let { folder.store("record", it, person.text("record")) }
        gone?.let { folder.store("forget", it, person.text("deleted message")) }
        live.change { }
    }

    fun joined() = phone.root.resolve("Keys").list().orEmpty().mapNotNull(SecretItem::named).count { it is SecretItem.Account && it.origin == Origin.Joined }
    suspend fun until(state: AccountState) = until({ "$state, but $states" }) { states.isNotEmpty() && this.state == state }
    suspend fun ask(path: String = "/v1/unread") = runCatching { live.ask { ApiCall("GET", path, it) } }
    /** What has begun goes to its end, as in a process that is not killed. */
    override fun close() {
        (behind as? Behind)?.isHeld = false
        scope.cancel()
        runBlocking { scope.coroutineContext.job.join() }
    }
}
