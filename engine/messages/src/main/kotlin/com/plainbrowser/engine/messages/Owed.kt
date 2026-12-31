package com.plainbrowser.engine.messages

import kotlin.time.Duration
import kotlin.time.Instant

// What a reply or an answer from a notification leaves behind until it is settled (docs/plan/01, 2.3; docs/plan/05, 2.7). The rules are in OwedWork.
// The real store, reader and sender come with 05's M7.2, the notices with its notification ledger.

/** The account a notification was made for. Signing out and in again makes another [generation]. */
data class OwedAccount(val tag: String, val generation: Int)

/** Since the phone was started, and which start that was: the wall clock can be set. [boot] is null when Android does not say. */
data class BootTime(val elapsed: Duration, val boot: Int?)

interface OwedClock {
    fun sinceBoot(): BootTime
    /** For the 30 days of a draft alone. */
    fun wall(): Instant
}

enum class ReplyState {
    /** Committed while there was a network. It has one try. */
    NEW,
    /** The try has begun. Whatever happened to it, there is no second one. */
    TRIED,
    /** For good: Plain never sends it by itself. */
    DRAFT,
    /** The words are in the chat's field. The row stays only for the notice that is still owed. */
    IN_CHAT,
}

/** A reply to a chat this phone did not know when it was written. [id] is the client id: the server keeps one message for each. */
data class WaitingReply(
    val id: String, val account: OwedAccount, val order: Long, val ref: String, val text: String, val state: ReplyState, val kept: BootTime, val keptAt: Instant,
    /** "Reply not sent" was not shown yet. It is written in the commit that makes the draft. */
    val isNoticeOwed: Boolean = false,
    /** How often Plain began to show it and did not live to see the end. */
    val noticesBegun: Int = 0,
)

enum class CountdownAnswer { IN, LATE, CANNOT }

/** An answer to a countdown that nobody has judged yet. */
data class WaitingTap(val id: String, val account: OwedAccount, val order: Long, val countdown: String, val answer: CountdownAnswer, val kept: BootTime)

/** What is ready to be sent, with the row that owes it. */
data class OutboxMessage(
    val id: String, val account: OwedAccount, val order: Long, val chat: String, val content: Content,
    /** How many tries in a row ended with the process. It is written before each try; a try that Plain outlives sets it back. */
    val begun: Int = 0,
    /** The server said no for good. Plain sends it no more by itself, and it holds nobody up. */
    val isRefused: Boolean = false,
) {
    sealed interface Content {
        data class Text(val text: String) : Content
        data class Answer(val countdown: String, val answer: CountdownAnswer) : Content
    }
}

data class KnownChat(val id: String, val isPlainTeam: Boolean)

/** [isOver]: ended, cancelled, replaced or unsent, as far as this phone knows at the moment it is asked. */
data class KnownCountdown(val chat: String, val isOver: Boolean, val isOwn: Boolean)

/** The store inside one transaction. Nothing here may wait for anything. */
interface OwedRows {
    /** Who is signed in now. */
    val account: OwedAccount?
    fun chat(ref: String): KnownChat?
    /** Null while its message has not arrived. */
    fun countdown(key: String): KnownCountdown?
    /** Rises with each call. */
    fun nextOrder(): Long
    /** The order taken before the newest whole read of the queue began: a tap with a lower one was judged against everything the server had. */
    var lastWholeRead: Long
    /** As [OutboxMessage.begun], for a read of the queue. */
    var readsBegun: Int

    /** In the order they were made, of every account. */
    fun replies(): List<WaitingReply>
    fun put(reply: WaitingReply)
    fun removeReply(id: String)
    fun taps(): List<WaitingTap>
    fun put(tap: WaitingTap)
    fun removeTap(id: String)
    fun outbox(): List<OutboxMessage>
    fun put(message: OutboxMessage)
    fun removeMessage(id: String)

    /** Behind what stands in the chat's field already. */
    fun addToDraft(chat: String, text: String)
    /** The reminder at the countdown's zero. Without its row an alarm that still rings is silent. */
    fun removeDeadline(countdown: String)
}

interface OwedStore {
    /** Whole or not at all, one at a time, never on the main thread. An exception: nothing of it was stored, and nothing will be. */
    suspend fun <T> transaction(body: (OwedRows) -> T): T
}

/** Reads the server's queue once and stores what is in it. */
fun interface QueueReader {
    /** True once everything that waited there is stored. False or an exception: it is not known what is left. */
    suspend fun read(): Boolean
}

/**
 * What became of one try to send. The iPhone tells nine ends apart (`MessagesEngine.SendOutcome`); here is where each goes, and who asks again:
 *
 * | iPhone | here | who asks again |
 * |---|---|---|
 * | `sent` | [SENT] | nobody |
 * | `retry(after)`: no answer, a wait that the server named, a member without a usable key | [NOT_NOW] | [OwedJob.LATER], and every new urgent run |
 * | `waitForKey`: the other side's keys changed | [NOT_NOW] | the person's Accept of the change asks for [OwedJob.OUTBOX] |
 * | `waitForAccept`: the request is not accepted | [NOT_NOW] | the read that brings the accept asks for [OwedJob.OUTBOX] |
 * | `hold`: no server time yet, or a countdown change before it | [NOT_NOW] | the next answer of the server, or the change's own end |
 * | `notStored`: the sealed bytes could not be stored | [NOT_NOW] | [OwedJob.LATER] |
 * | `failed` | [REFUSED] | the person, with Retry |
 * | `stop`: the session is over, or Plain must be updated | [STOPPED] | signing in, or the first start after the update |
 * | `gone`: the row left while it was sealed | [UNWANTED] | nobody |
 */
enum class Sending {
    /** The server has it. */
    SENT,
    /** Not in this run. What must wait for it waits, and nothing else: a message that always ends so would hold every chat up. */
    NOT_NOW,
    /** The server will never take it. The person must see that: "Not Delivered" with Retry, or an answer that is undone (MS-196). */
    REFUSED,
    /** No message would go. The run ends and asks for no other. */
    STOPPED,
    /** `mayGo` said no, or the row is gone. Nothing left the phone. */
    UNWANTED,
}

fun interface MessageSender {
    /**
     * A second send of one id changes nothing on the server (MS-043). An exception counts as [Sending.NOT_NOW].
     *
     * Whoever writes this must ask [mayGo] right before every request that carries the message, behind all that takes time, such as sealing or a wait for keys:
     * the person may have signed out since, or the countdown of an answer may be over. When it says no, nothing goes. A request that has left the phone cannot
     * be called back; what it answers changes nothing in the store of another account.
     *
     * Three more things are the sender's alone, since only it knows them:
     * - A wait keeps its reason and its end in the sender's own row for the message. A new urgent run asks again at any time, so the sender then answers
     *   [Sending.NOT_NOW] without a request: until the time that the server named has come, the key is accepted, or the request is.
     * - The sealed bytes are stored before the first request that carries them. After an end that nobody knows, the same bytes go again, never newly sealed ones
     *   (MS-194). They are made anew only when the server's answer asks for it.
     * - One try has an end: each request has the iPhone's 20 s (`messagesRequestTimeout`), those for keys too, and there are 4 rounds at most. It never waits inside
     *   for a time, a key or a person: nothing else is sent meanwhile. After `owedSendLimit` it is cancelled, which must end its requests too, and
     *   that counts as [Sending.NOT_NOW].
     */
    suspend fun send(message: OutboxMessage, mayGo: suspend () -> Boolean): Sending
}

/** The receiver's time is limited. Whether something was kept in time is decided once, inside the transaction that keeps it. */
interface KeepGate {
    /** Asked in the transaction before it writes. False: the person was told that it failed, so nothing may be stored any more. */
    fun mayKeep(): Boolean
    /** The transaction has ended well. */
    fun kept()

    /** For whoever has all the time. */
    object Open : KeepGate {
        override fun mayKeep() = true
        override fun kept() = Unit
    }
}

fun interface OwedNotices {
    /** Shows "Reply not sent" under the tag of the chat's own row, so a second one changes nothing. True once it stands or Android refused it. */
    suspend fun showNotSent(reply: WaitingReply): Boolean
}

/** What a commit needs next. The records are the truth; a work only wakes Plain up. */
enum class OwedJob {
    /** Reads if an answer needs it, and sends. Waits for a network. */
    OUTBOX,
    /** Settles waiting replies. Waits for nothing. */
    SETTLE,
    /** The same as [OUTBOX], again later and later. */
    LATER;

    /**
     * Whether a worker that this process has begun does this job too. What the process found at its start is then that worker's: another work would end a
     * [LATER] that has waited longer each time, and it would begin again with the shortest wait.
     */
    fun isDoneBy(begun: Set<OwedJob>) = this in begun || this == OUTBOX && LATER in begun

    /**
     * Whether a work of this kind that is there keeps the wait it has grown to. Only something new of the person's sets a [LATER] back to the shortest wait,
     * never what the start of a process [isFound]: a [LATER] starts one each time, and that start may look before the worker of its own work has begun.
     */
    fun keepsItsWait(isFound: Boolean) = this == LATER && isFound
}

/** What a work leaves when it has run. */
sealed interface OwedEnd {
    data object Done : OwedEnd
    /** The same work again, later and later. */
    data object Again : OwedEnd
    /** Another work goes on. [isFound] as in [OwedJob.keepsItsWait]. */
    data class Then(val job: OwedJob, val isFound: Boolean) : OwedEnd
}
