package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.countdownAnswerLife
import com.plainbrowser.core.browsercore.owedQuickTries
import com.plainbrowser.core.browsercore.owedSendLimit
import com.plainbrowser.core.browsercore.replyDraftLife
import com.plainbrowser.core.browsercore.replyReadLimit
import com.plainbrowser.core.browsercore.replySettleWindow
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** What became of a reply or an answer in the receiver's one transaction. */
sealed interface Kept {
    /** It is stored. [job] sends or settles it. */
    data class Waiting(val job: OwedJob) : Kept
    /** It is a draft for good, and its row says "Reply not sent". */
    data object Draft : Kept
    /** The countdown is over: nothing is stored, and the row says so. */
    data object Over : Kept
    /** Another account's, or nobody is signed in: nothing at all. */
    data object NotOurs : Kept
    /** The time was up, and the person was told so: nothing is stored. */
    data object TooLate : Kept
}

/**
 * Settles what notifications leave behind: messages to send, replies to chats this phone does not know, and answers to countdowns. Three rules hold
 * wherever the process dies: nothing that was kept is lost, nothing is sent twice, and a reply that could not go at once is never sent later by itself.
 *
 * One for the process. Every function may run again at any time.
 */
class OwedWork(
    private val store: OwedStore, private val reader: QueueReader, private val sender: MessageSender, private val notices: OwedNotices, private val clock: OwedClock,
    private val readLimit: Duration = FixedChoices.replyReadLimit, private val sendLimit: Duration = FixedChoices.owedSendLimit,
) {
    /** One reads or sends at a time. A second settler would take the first one's `TRIED` for that of a dead process. */
    private val drain = Mutex()
    /** A second one would count as another try to show the same row. */
    private val showing = Mutex()

    // The receiver's half: one transaction each. The gate is asked inside it, so that what the person is told and what is stored are one decision.

    /** [id] is made once by the caller, and stays the reply's for good. */
    suspend fun keepReply(target: OwedAccount, ref: String, text: String, id: String, hasNetwork: Boolean, gate: KeepGate = KeepGate.Open): Kept {
        val kept = store.transaction { rows ->
            if (rows.account != target) return@transaction Kept.NotOurs
            if (!gate.mayKeep()) return@transaction Kept.TooLate
            val reply = WaitingReply(id, target, rows.nextOrder(), ref, text, ReplyState.NEW, clock.sinceBoot(), clock.wall())
            val chat = rows.chat(ref)
            when {
                chat != null && !chat.isPlainTeam -> rows.queue(reply, chat)
                chat != null || !hasNetwork -> rows.makeDraft(reply)
                else -> { rows.put(reply); Kept.Waiting(OwedJob.SETTLE) }
            }
        }
        if (kept != Kept.TooLate) gate.kept()
        if (kept == Kept.Draft) showOwed()
        return kept
    }

    suspend fun keepAnswer(target: OwedAccount, countdown: String, answer: CountdownAnswer, id: String, gate: KeepGate = KeepGate.Open): Kept = store.transaction { rows ->
        if (rows.account != target) return@transaction Kept.NotOurs
        if (rows.countdown(countdown)?.isOver == true) return@transaction Kept.Over
        if (!gate.mayKeep()) return@transaction Kept.TooLate
        if (answer == CountdownAnswer.CANNOT) rows.removeDeadline(countdown)
        rows.put(WaitingTap(id, target, rows.nextOrder(), countdown, answer, clock.sinceBoot()))
        Kept.Waiting(OwedJob.OUTBOX)
    }.also { if (it != Kept.TooLate) gate.kept() }

    // The works.

    /**
     * Gives every waiting reply its one try, or makes it a draft. Never to be tried again: what it leaves behind is settled.
     * True: the outbox has something to send, also what a run before this one made and could not hand over.
     * Whoever is stopped before its turn has begun nothing, and the reply has its try still. Once begun it ends: a newer work may have taken this one's place.
     */
    suspend fun settleReplies(): Boolean {
        drain.withLock { withContext(NonCancellable) { settleAll() } }
        showOwed()
        return store.transaction { rows -> rows.toSend().isNotEmpty() }
    }

    /** The look at the window, the claim, the read and the settlement in one piece. A reply found as `TRIED` here is a dead process's. */
    private suspend fun settleAll() {
        val tried = store.transaction { rows ->
            // The time is taken with the replies: one that was kept while this waited for the store would be from later than now.
            val begun = clock.sinceBoot()
            rows.waiting().mapNotNull { reply ->
                val chat = rows.chat(reply.ref)
                when {
                    reply.state != ReplyState.NEW || !isInTime(reply.kept, begun) -> null.also { rows.makeDraft(reply) }
                    chat != null -> null.also { rows.settle(reply, chat) }
                    else -> reply.copy(state = ReplyState.TRIED).also(rows::put)
                }
            }.map { it.id }.toSet()
        }
        if (tried.isEmpty()) return
        try {
            readQueue { true }
        } finally {
            store.transaction { rows -> rows.waiting().filter { it.id in tried }.forEach { rows.settle(it, rows.chat(it.ref)) } }
        }
    }

    /**
     * Judges the answers and sends what is ready. True: something waits for another try, which must be [OwedJob.LATER]'s, or new messages would wait behind it.
     * [isLater]: this is that try, the only one that touches what has ended the process before.
     * False also when the session is over: nothing would go, so nothing is asked for. The rows stay, and the next start of Plain tries once.
     */
    suspend fun runOutbox(isLater: Boolean = false): Boolean {
        val read = drain.withLock { withContext(NonCancellable) { readQueue { rows ->
            rows.dropPastTaps()
            // A cancel may wait in the queue. And a message that the last whole read did not bring may come with a later one: the server gets it late too.
            val isReadWanted = rows.ownTaps().any { it.order > rows.lastWholeRead || isLater && rows.countdown(it.countdown) == null }
            isReadWanted && (isLater || rows.readsBegun < FixedChoices.owedQuickTries)
        } } }
        val isLeft = store.transaction { rows ->
            // One that was tapped during the read waits for the next: nobody has looked for its cancel.
            val judgedTo = maxOf(rows.lastWholeRead, read?.judgedTo ?: 0L)
            rows.ownTaps().filter { it.order <= judgedTo }.forEach { rows.judge(it) }
            // Behind the read, never before it: an extension may have waited in the queue. If it failed, there is nothing to wait for any more.
            // Only for those that were there when it began: for one that was tapped meanwhile that extension may still wait.
            if (read != null) rows.ownTaps().filter { it.order <= read.begunAt && rows.countdown(it.countdown)?.isOver == true }.forEach { rows.removeTap(it.id) }
            rows.ownTaps().isNotEmpty()
        }
        return when (send(isLater)) { Drained.ALL -> isLeft; Drained.SOME -> true; Drained.STOPPED -> false }
    }

    /** Nothing is left that a work could do for whoever is signed in. */
    suspend fun isNothingOwed(): Boolean = store.transaction { rows -> rows.toSend().isEmpty() && rows.ownTaps().isEmpty() && rows.waiting().isEmpty() }

    /** One run of a work, with what must follow. */
    suspend fun run(job: OwedJob, isFound: Boolean): OwedEnd {
        val isLeft = try {
            when (job) {
                OwedJob.OUTBOX -> runOutbox()
                OwedJob.SETTLE -> settleReplies()
                // Replies too: the queue may have refused their own work, and a process that lives on is not scanned again.
                OwedJob.LATER -> { settleReplies(); runOutbox(isLater = true) }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // The disk refused. A reply that has had its try becomes a draft in the next run, never a second try: its state says so.
            if (job == OwedJob.SETTLE) return OwedEnd.Again
            true
        }
        return when {
            !isLeft -> OwedEnd.Done
            job == OwedJob.LATER -> OwedEnd.Again
            job == OwedJob.SETTLE -> OwedEnd.Then(OwedJob.OUTBOX, isFound)
            else -> OwedEnd.Then(OwedJob.LATER, isFound)
        }
    }

    /**
     * Once in every process, after the store is open: finds what a dead process left. [enqueue] may be asked for a work that is there already.
     * One that cannot be enqueued now is found again by the next scan.
     */
    suspend fun scan(enqueue: suspend (OwedJob) -> Unit) {
        val oldest = clock.wall() - FixedChoices.replyDraftLife
        val jobs = store.transaction { rows ->
            rows.replies().filter { it.state == ReplyState.DRAFT && it.keptAt <= oldest }.forEach { rows.removeReply(it.id) }
            rows.dropPastTaps()
            buildSet {
                val isReady = rows.nextToSend(isLater = false) != null || rows.ownTaps().isNotEmpty() && rows.readsBegun < FixedChoices.owedQuickTries
                if (isReady) add(OwedJob.OUTBOX)
                else if (rows.toSend().isNotEmpty() || rows.ownTaps().isNotEmpty()) add(OwedJob.LATER)
                if (rows.waiting().isNotEmpty()) add(OwedJob.SETTLE)
            }
        }
        showOwed()
        var failure: Exception? = null
        for (job in jobs) try { enqueue(job) } catch (error: CancellationException) { throw error } catch (error: Exception) { failure = failure ?: error }
        failure?.let { throw it }
    }

    // What others tell.

    /** After any read that may have brought chats: puts the drafts of those chats into their fields, once. */
    suspend fun adoptDrafts() = store.transaction { rows ->
        rows.own().filter { it.state == ReplyState.DRAFT }.forEach { reply ->
            val chat = rows.chat(reply.ref) ?: return@forEach
            rows.addToDraft(chat.id, reply.text)
            if (reply.isNoticeOwed) rows.put(reply.copy(state = ReplyState.IN_CHAT)) else rows.removeReply(reply.id)
        }
    }

    /** The draft is in front of the person: no notice any more. */
    suspend fun chatOpened(ref: String) = store.transaction { rows -> rows.own().filter { it.ref == ref && it.isNoticeOwed }.forEach { rows.noticeDone(it) } }

    // Inside.

    /** One read. [begunAt]: the order taken before it. [judgedTo]: up to there it judges answers, 0 if it is not known what it brought. */
    private class Read(val begunAt: Long, val judgedTo: Long)

    /**
     * One read, if it [isWanted]. The caller has [drain], and is not stopped inside: a stopped reader would leave the next one to start over.
     * That it is wanted is asked behind the lock: the direct run and its work come together, and one read is enough for both.
     * Not knowing what was read is a reason to wait, a slow server is not.
     */
    private suspend fun readQueue(isWanted: (OwedRows) -> Boolean): Read? {
        val order = store.transaction { rows -> if (isWanted(rows)) { rows.readsBegun++; rows.nextOrder() } else null } ?: return null
        val whole = try {
            withTimeoutOrNull(readLimit) { reader.read() }
        } catch (_: Exception) {
            false
        }
        store.transaction { rows ->
            rows.readsBegun = 0
            if (whole == true) rows.lastWholeRead = maxOf(rows.lastWholeRead, order)
        }
        return Read(order, if (whole == false) 0L else order)
    }

    private enum class Drained { ALL, SOME, STOPPED }

    /** When one could not go, those behind it in its chat wait, or the chat would get them in another order. The other chats go on. */
    private suspend fun send(isLater: Boolean): Drained = drain.withLock {
        val tried = mutableSetOf<String>()
        while (true) {
            // Whoever is stopped stops between two messages, never inside one. The count belongs to its try: counted and not made, it would pass for a dead process.
            currentCoroutineContext().ensureActive()
            val sending = withContext(NonCancellable) {
                // Asked before each: they may have signed out.
                val message = beginNext(isLater, tried) ?: return@withContext null
                tried += message.id
                val sending = try {
                    // Nobody can stop it here, so it has an end of its own. What the server has by then it knows by its id.
                    withTimeoutOrNull(sendLimit) { sender.send(message) { store.transaction { it.mayGo(message) } } } ?: Sending.NOT_NOW
                } catch (_: Exception) {
                    Sending.NOT_NOW
                }
                store.transaction { it.note(message, sending) }
                sending
            } ?: break
            if (sending == Sending.STOPPED) return@withLock Drained.STOPPED
        }
        if (store.transaction { rows -> rows.toSend().isEmpty() }) Drained.ALL else Drained.SOME
    }

    /** The next message, with its try counted. An answer whose countdown is over by now is dropped here (docs/plan/05, 2.19). */
    private suspend fun beginNext(isLater: Boolean, tried: Set<String>) = store.transaction { rows ->
        rows.toSend().filter { rows.isPast(it) }.forEach { rows.removeMessage(it.id) }
        rows.nextToSend(isLater, tried)?.let { next -> next.copy(begun = next.begun + 1).also(rows::put) }
    }

    /**
     * What may go now. One that ended the process holds up what must wait for it and nothing else, and among them the least tried goes first.
     * [tried]: what this run had its try at already.
     */
    private fun OwedRows.nextToSend(isLater: Boolean, tried: Set<String> = emptySet()): OutboxMessage? {
        // A reply that is not settled, whose chat is known by now, will be a message before these or a draft.
        val unsettled = waiting().mapNotNull { reply -> chat(reply.ref)?.let { it.id to reply.order } }
        val waiting = toSend()
        val heads = waiting.filter { message ->
            message.id !in tried && waiting.none { it.order < message.order && it.holdsUp(message) } && unsettled.none { (chat, order) -> chat == message.chat && order < message.order }
        }
        return if (isLater) heads.minByOrNull { it.begun } else heads.firstOrNull { it.begun < FixedChoices.owedQuickTries }
    }

    /**
     * As on the iPhone: a text waits for the texts before it in its chat, an answer for those too, and for every answer before it. No text waits for an answer:
     * an answer is a mark on its message, and nobody sees when it left.
     */
    private fun OutboxMessage.holdsUp(later: OutboxMessage) = when (content) {
        is OutboxMessage.Content.Text -> chat == later.chat
        is OutboxMessage.Content.Answer -> later.content is OutboxMessage.Content.Answer
    }

    /** The last look before a request leaves. */
    private fun OwedRows.mayGo(message: OutboxMessage) = toSend().any { it.isSame(message) } && !isPast(message)

    private fun OutboxMessage.isSame(other: OutboxMessage) = id == other.id && account == other.account

    private fun OwedRows.isPast(message: OutboxMessage) = message.content is OutboxMessage.Content.Answer && countdown(message.content.countdown)?.isOver == true

    /** What came of a try. Who signed out meanwhile took the message along: it must not come back. */
    private fun OwedRows.note(message: OutboxMessage, sending: Sending) {
        when {
            // Whoever is signed in by now: the server has it.
            sending == Sending.SENT -> if (outbox().any { it.isSame(message) }) removeMessage(message.id)
            toSend().none { it.isSame(message) } -> Unit
            // An answer that was refused is undone (MS-196).
            sending == Sending.REFUSED && message.content is OutboxMessage.Content.Answer -> removeMessage(message.id)
            else -> put(message.copy(begun = 0, isRefused = sending == Sending.REFUSED))
        }
    }

    private suspend fun showOwed() = showing.withLock {
        for (id in store.transaction { rows -> rows.own().filter { it.isNoticeOwed }.map { it.id } }) {
            val reply = store.transaction { rows ->
                val owed = rows.owedNotice(id)
                // The draft is in its chat. A notice that ends the process each time is not worth a third.
                if (owed != null && owed.noticesBegun >= FixedChoices.owedQuickTries) rows.noticeDone(owed)
                rows.owedNotice(id)?.let { it.copy(noticesBegun = it.noticesBegun + 1).also(rows::put) }
            } ?: continue
            val isShown = try { notices.showNotSent(reply) } catch (error: CancellationException) { throw error } catch (_: Exception) { false }
            store.transaction { rows -> rows.owedNotice(id)?.let { if (isShown) rows.noticeDone(it) else rows.put(it.copy(noticesBegun = 0)) } }
        }
    }

    /** Another start of the phone counts from zero again, so the difference would say nothing. */
    private fun isInTime(kept: BootTime, now: BootTime) =
        kept.boot != null && kept.boot == now.boot && now.elapsed >= kept.elapsed && now.elapsed - kept.elapsed <= FixedChoices.replySettleWindow

    /** At least this old, whatever happened to the phone since: after another start of it, what has run since that start alone is certain. */
    private fun leastAge(kept: BootTime, now: BootTime) = if (kept.boot != null && now.boot != null && kept.boot != now.boot) now.elapsed else now.elapsed - kept.elapsed

    /** An answer that no read could judge. By now every countdown it can belong to is over, so it is dropped as every other one after the end. */
    private fun OwedRows.dropPastTaps() {
        val now = clock.sinceBoot()
        ownTaps().filter { leastAge(it.kept, now) >= FixedChoices.countdownAnswerLife }.forEach { removeTap(it.id) }
    }

    private fun OwedRows.toSend() = outbox().filter { it.account == account && !it.isRefused }
    private fun OwedRows.own() = replies().filter { it.account == account }
    private fun OwedRows.owedNotice(id: String) = own().firstOrNull { it.id == id && it.isNoticeOwed }
    private fun OwedRows.waiting() = own().filter { it.state == ReplyState.NEW || it.state == ReplyState.TRIED }
    private fun OwedRows.ownTaps() = taps().filter { it.account == account }

    private fun OwedRows.queue(reply: WaitingReply, chat: KnownChat): Kept {
        put(OutboxMessage(reply.id, reply.account, reply.order, chat.id, OutboxMessage.Content.Text(reply.text)))
        return Kept.Waiting(OwedJob.OUTBOX)
    }

    private fun OwedRows.settle(reply: WaitingReply, chat: KnownChat?) {
        if (chat == null || chat.isPlainTeam) { makeDraft(reply); return }
        queue(reply, chat)
        removeReply(reply.id)
    }

    /** With the debt of its notice, in the same commit. */
    private fun OwedRows.makeDraft(reply: WaitingReply): Kept {
        val chat = chat(reply.ref)
        if (chat != null) addToDraft(chat.id, reply.text)
        put(reply.copy(state = if (chat == null) ReplyState.DRAFT else ReplyState.IN_CHAT, isNoticeOwed = true))
        return Kept.Draft
    }

    private fun OwedRows.noticeDone(reply: WaitingReply) = if (reply.state == ReplyState.IN_CHAT) removeReply(reply.id) else put(reply.copy(isNoticeOwed = false))

    private fun OwedRows.judge(tap: WaitingTap) {
        val countdown = countdown(tap.countdown) ?: return
        removeTap(tap.id)
        // Whether it is over is asked when it is about to leave.
        if (countdown.isOwn) return
        put(OutboxMessage(tap.id, tap.account, tap.order, countdown.chat, OutboxMessage.Content.Answer(tap.countdown, tap.answer)))
    }
}
