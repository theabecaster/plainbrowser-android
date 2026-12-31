package com.plainbrowser.core.messagescore

import com.plainbrowser.core.browsercore.sameText

/**
 * What a phone keeps of one conversation: messages, replay keys, rows that did not open, effects that wait for their message, the outbox, and
 * the place up to which it was deleted. The rules of "Own actions, self copies and deletion" as one state in memory, as on the iPhone: the
 * store keeps the same in tables, and is tested against this. Not here: files, counters, search, and what a receipt shows.
 *
 * Changed in place by one caller at a time. What it hands out are copies.
 */
class ConversationLedger private constructor(
    val ownAccount: ID16, val ownDevice: ID16, private val bodies: BodyReader,
    clearedSeq: ULong, processedSeq: ULong,
    private val messageRows: MutableMap<MessageKey, Message>, private val replayKeys: MutableSet<ReplayKey>, private val failureRows: MutableMap<FailureKey, Boolean>,
    private val waiting: MutableMap<MessageKey, MutableList<Incoming>>, private val outboxRows: MutableMap<ID16, OutboxItem>,
) {
    constructor(ownAccount: ID16, ownDevice: ID16, bodies: BodyReader) :
        this(ownAccount, ownDevice, bodies, 0u, 0u, LinkedHashMap(), LinkedHashSet(), LinkedHashMap(), LinkedHashMap(), LinkedHashMap())

    /** A client id counts for its author only. */
    data class MessageKey(val author: ID16, val clientID: ID16) {
        override fun toString() = "MessageKey"
    }

    enum class MessageState {
        Queued, Sent, Failed,

        /** For good: never gets content again. */
        Unsent,
    }

    /** [emoji] is null when it was taken back. The row stays with its [seq], so that an older one cannot come back. */
    data class Reaction(val emoji: String?, val seq: ULong) {
        override fun toString() = "Reaction"
    }

    class Message internal constructor(
        val seq: ULong?,
        val sentAt: ULong,
        val state: MessageState,
        /** Null for one that was unsent, and for a placeholder. */
        val content: Body?,
        /** "Waiting for this message.": nobody has proved that it is there, and nothing is done to it. */
        val isPlaceholder: Boolean = false,
        val editCount: Int = 0,
        /** The place of the edit that made the text. */
        val lastEffectSeq: ULong = 0u,
        history: List<Body> = emptyList(),
        val cardFilled: Boolean = false,
        reactions: Map<ID16, Reaction> = emptyMap(),
    ) {
        /** What it said before each edit, the oldest first. */
        val history: List<Body> = java.util.List.copyOf(history)
        val reactions: Map<ID16, Reaction> = java.util.Map.copyOf(reactions)

        internal fun copy(
            seq: ULong? = this.seq, state: MessageState = this.state, content: Body? = this.content, editCount: Int = this.editCount,
            lastEffectSeq: ULong = this.lastEffectSeq, history: List<Body> = this.history, cardFilled: Boolean = this.cardFilled,
            reactions: Map<ID16, Reaction> = this.reactions,
        ) = Message(seq, sentAt, state, content, isPlaceholder, editCount, lastEffectSeq, history, cardFilled, reactions)

        private fun parts() = listOf(seq, sentAt, state, content, isPlaceholder, editCount, lastEffectSeq, history, cardFilled, reactions)
        override fun equals(other: Any?) = this === other || other is Message && parts() == other.parts()
        override fun hashCode() = parts().hashCode()
        override fun toString() = "Message"
    }

    /** As the row says it; nothing of it is proved. */
    data class FailureKey(val sender: ID16, val senderDevice: ID16, val clientID: ID16) {
        override fun toString() = "FailureKey"
    }

    enum class OutboxKind { Message, Edit, Reaction, Unsend, Other }
    enum class OutboxState { Ready, Sealed, Accepted, Failed, Expired }

    data class OutboxItem(
        val kind: OutboxKind, val state: OutboxState,
        /** The message that an effect is about. */
        val target: MessageKey?,
        /** False when the target was unsent while this was on its way: only what is sealed is left. */
        val hasContent: Boolean = true,
    ) {
        override fun toString() = "OutboxItem"
    }

    /** An envelope that passed every check of [Opening] but the replay key, which [ingest] looks at together with what it does. */
    data class Incoming(val sender: ID16, val senderDevice: ID16, val clientID: ID16, val seq: ULong, val sentAt: ULong, val body: Body) {
        val replayKey: ReplayKey get() = ReplayKey(sender, senderDevice, clientID)
        override fun toString() = "Incoming"
    }

    enum class IngestOutcome {
        /** Its key was there. Nothing else happens, whoever sent it. */
        Duplicate,
        Applied,

        /** An effect whose message is not here yet. */
        Parked,

        /** A message at or below what was deleted: only its key is kept. */
        Gated,

        /** Its key is kept, and it changes nothing: it is too late, or not for its sender to do. */
        Dropped,

        /** A resend with nothing to fill. It leaves nothing at all. */
        Ignored,
    }

    /** What the server says to something that was sent. */
    sealed interface Answer {
        data class Accepted(val seq: ULong) : Answer

        /** The server has a bundle with this id: as accepted. */
        data class IdReused(val seq: ULong) : Answer

        /** The members, a prekey or the devices changed. Nothing was stored: seal it again. */
        data object Reseal : Answer

        /** Blocked, no member, or too large. */
        data object Refused : Answer

        /** The client id is older than 30 days. */
        data object Expired : Answer
    }

    /** Everything up to here was deleted. */
    var clearedSeq: ULong = clearedSeq
        private set

    /** The highest place that this phone has worked through. */
    var processedSeq: ULong = processedSeq
        private set
    val messages: Map<MessageKey, Message> get() = java.util.Map.copyOf(messageRows)
    val replay: Set<ReplayKey> get() = java.util.Set.copyOf(replayKeys)

    /** The rows that did not open; true while a placeholder stands for it. */
    val failures: Map<FailureKey, Boolean> get() = java.util.Map.copyOf(failureRows)

    /** Effects by the message they wait for, in the order they came. */
    val parked: Map<MessageKey, List<Incoming>> get() = java.util.Map.copyOf(waiting.mapValues { (_, effects) -> java.util.List.copyOf(effects) })
    val outbox: Map<ID16, OutboxItem> get() = java.util.Map.copyOf(outboxRows)

    // Receiving

    /** One envelope, in the order of the queue. This phone's own copy comes this way too, and nothing asks the outbox whether it counts. */
    fun ingest(e: Incoming): IngestOutcome {
        processedSeq = maxOf(processedSeq, e.seq)
        if (e.replayKey in replayKeys) return IngestOutcome.Duplicate
        if (e.body is Body.Resend) return ingestResend(e, e.body)
        replayKeys += e.replayKey
        // The queue has it, so nothing is left to send.
        if (e.sender == ownAccount) outboxRows -= e.clientID
        return apply(e)
    }

    private fun apply(e: Incoming): IngestOutcome {
        val key = MessageKey(e.sender, e.clientID)
        val there = messageRows[key]
        val isMessage = e.body.kind?.isMessage ?: true
        if (!isMessage && there != null && there.isPlaceholder) {
            // What did not open was an effect. It counts as of the place where it first came, so that a newer edit stays.
            messageRows -= key
            clearFailures(key)
            return apply(e.copy(seq = there.seq ?: e.seq))
        }
        return when (val body = e.body) {
            is Body.Text, is Body.Card, is Body.Media, is Body.File, is Body.Unknown -> applyMessage(e, key, there)
            // Only its author changes a message or takes it back.
            is Body.EditText -> applyEffect(e, MessageKey(e.sender, body.target))
            is Body.EditCard -> applyEffect(e, MessageKey(e.sender, body.target))
            is Body.Unsend -> applyEffect(e, MessageKey(e.sender, body.target))
            is Body.Reaction -> applyEffect(e, MessageKey(body.targetAuthor, body.target))
            is Body.Sync -> {
                if (body.op is Body.SyncOp.DeleteConversation) {
                    if (e.sender != ownAccount) return IngestOutcome.Dropped
                    delete(body.op.throughSeq, own = false)
                }
                IngestOutcome.Applied
            }
            is Body.Receipt, is Body.GroupMeta, is Body.Profile, is Body.ResendRequest, is Body.Typing, is Body.Resend -> IngestOutcome.Applied
        }
    }

    private fun applyMessage(e: Incoming, key: MessageKey, there: Message?): IngestOutcome {
        if (e.seq <= clearedSeq) return IngestOutcome.Gated
        if (there == null || there.isPlaceholder) {
            messageRows[key] = Message(e.seq, e.sentAt, MessageState.Sent, e.body)
            if (there != null) clearFailures(key)
        } else {
            // A copy says where it stands and that it was sent, never what it says: an edit or an unsend may have come since.
            val isPending = there.state == MessageState.Queued || there.state == MessageState.Failed
            messageRows[key] = there.copy(seq = there.seq ?: e.seq, state = if (isPending) MessageState.Sent else there.state)
        }
        for (effect in waiting.remove(key).orEmpty().sortedBy { it.seq }) applyEffect(effect, key)
        return IngestOutcome.Applied
    }

    /** Another account's placeholder with the same client id keeps its row. */
    private fun clearFailures(key: MessageKey) {
        failureRows.entries.removeAll { (failure, has) -> has && failure.sender == key.author && failure.clientID == key.clientID }
    }

    private fun applyEffect(e: Incoming, target: MessageKey): IngestOutcome {
        val row = messageRows[target]
        if (row == null || row.isPlaceholder) {
            waiting.getOrPut(target, ::ArrayList) += e
            return IngestOutcome.Parked
        }
        if (row.state == MessageState.Unsent) return IngestOutcome.Dropped
        when (val body = e.body) {
            is Body.EditText -> messageRows[target] = edited(row, e, body.text) ?: return IngestOutcome.Dropped
            is Body.EditCard -> {
                // Once, within a day, for a card that has only its address, and for that address. It is no edit: it does not count, and nothing is kept of before.
                val old = row.content as? Body.Card ?: return IngestOutcome.Dropped
                if (!old.card.isOnlyURL || row.cardFilled || !sameText(body.card.url, old.card.url) || !isWithin(MessagesRules.cardDataWindowMs, e, row)) return IngestOutcome.Dropped
                messageRows[target] = row.copy(content = Body.Card(body.card, old.text), cardFilled = true)
            }
            is Body.Unsend -> {
                if (!isWithin(MessagesRules.unsendAcceptWindowMs, e, row)) return IngestOutcome.Dropped
                erase(target)
            }
            is Body.Reaction -> {
                val before = row.reactions[e.sender]
                if (before != null && before.seq >= e.seq) return IngestOutcome.Dropped
                messageRows[target] = row.copy(reactions = row.reactions + (e.sender to Reaction(if (body.remove) null else body.emoji, e.seq)))
            }
            else -> return IngestOutcome.Dropped
        }
        return IngestOutcome.Applied
    }

    /** The time is what its sender said, of both. */
    private fun isWithin(windowMs: ULong, e: Incoming, row: Message) = e.sentAt <= row.sentAt || e.sentAt - row.sentAt <= windowMs

    /** Null when it may not be edited. The words change, and nothing beside them: a card that was filled stays so. */
    private fun edited(row: Message, e: Incoming, text: String): Message? {
        val old = row.content ?: return null
        val content = when (old) {
            is Body.Text -> old.copy(text = text)
            is Body.Card -> old.copy(text = text)
            is Body.Media -> old.copy(text = text)
            is Body.File -> old.copy(text = text)
            else -> return null
        }
        if (!isWithin(MessagesRules.editWindowMs, e, row) || row.editCount >= MessagesRules.maxEdits) return null
        val counted = row.copy(editCount = row.editCount + 1)
        // One that stands before the last one counts, and changes nothing.
        if (e.seq <= row.lastEffectSeq) return counted
        return counted.copy(content = content, history = row.history + old, lastEffectSeq = e.seq)
    }

    /** An unsend leaves only that there was a message. What is sealed already stays in the outbox, without its content. */
    private fun erase(key: MessageKey) {
        val row = messageRows[key] ?: return
        messageRows[key] = Message(row.seq, row.sentAt, MessageState.Unsent, null)
        waiting -= key
        for ((id, item) in outbox) {
            if (item.target != key || item.kind == OutboxKind.Unsend) continue
            if (item.state == OutboxState.Sealed || item.state == OutboxState.Accepted) outboxRows[id] = item.copy(hasContent = false) else outboxRows -= id
        }
    }

    /**
     * A row that did not open: only what the server says of it is known, and nothing is proved. True when a placeholder stands for it now, and
     * only then is the message asked for again. No replay key is written, so a forged row cannot keep the real message out.
     */
    fun ingestUndecryptable(claimedSender: ID16, claimedDevice: ID16, clientID: ID16, seq: ULong, nowMs: ULong): Boolean {
        processedSeq = maxOf(processedSeq, seq)
        val failure = FailureKey(claimedSender, claimedDevice, clientID)
        val key = MessageKey(claimedSender, clientID)
        val sent = Identifiers.clientIDTimestamp(clientID)
        val isShown = sent != null && seq > clearedSeq && failure !in failureRows && key !in messageRows &&
            replayKeys.none { it.senderAccount == claimedSender && it.clientID == clientID } &&
            (sent <= nowMs || sent - nowMs <= MessagesRules.clockSkewAheadMs) && (nowMs <= sent || nowMs - sent <= MessagesRules.recipientMaxAgeMs) &&
            // What this phone sent, it has.
            claimedDevice != ownDevice
        if (sent == null || !isShown) {
            failureRows.putIfAbsent(failure, false)
            return false
        }
        failureRows[failure] = true
        messageRows[key] = Message(seq, sent, MessageState.Sent, null, isPlaceholder = true)
        return true
    }

    /** It counts only while the placeholder of its original stands, and from the same device. It takes the original's id, time and place. */
    private fun ingestResend(e: Incoming, original: Body.Resend): IngestOutcome {
        val failure = FailureKey(e.sender, e.senderDevice, original.clientID)
        val key = MessageKey(e.sender, original.clientID)
        val first = ReplayKey(e.sender, e.senderDevice, original.clientID)
        val placeholder = messageRows[key]?.takeIf { it.isPlaceholder && failureRows[failure] == true && first !in replayKeys }
        val seq = placeholder?.seq ?: return IngestOutcome.Ignored
        val inner = try {
            bodies.read(StrictJSON.parse(original.body.bytes))
        } catch (_: MessagesRefusal) {
            return IngestOutcome.Ignored
        }
        val mayBeResent = inner !is Body.Resend && inner !is Body.ResendRequest && inner !is Body.Typing &&
            EnvelopeMatrix.allows(inner.kind, original.envelopeClass, original.notify) &&
            (original.envelopeClass != EnvelopeClass.SelfCopy || e.sender == ownAccount)
        if (!mayBeResent) return IngestOutcome.Ignored
        replayKeys += e.replayKey
        replayKeys += first
        // Fills the placeholder, or takes it away when the original was an effect.
        return apply(Incoming(e.sender, e.senderDevice, original.clientID, seq, original.senderTs, inner))
    }

    // Own actions

    /** Writes no replay key: the copy from the queue does. */
    fun send(clientID: ID16, body: Body, sentAt: ULong) {
        val key = MessageKey(ownAccount, clientID)
        if (key in messageRows || ownKey(clientID) in replayKeys) return
        messageRows[key] = Message(null, sentAt, MessageState.Queued, body)
        outboxRows[clientID] = OutboxItem(OutboxKind.Message, OutboxState.Ready, null)
    }

    /** An own edit or reaction changes a message only when its envelope comes from the queue, in order with everyone else's. */
    fun sendEffect(clientID: ID16, kind: OutboxKind, target: MessageKey) {
        val row = messageRows[target]
        if (row == null || row.isPlaceholder || row.state == MessageState.Unsent) return
        outboxRows[clientID] = OutboxItem(kind, OutboxState.Ready, target)
    }

    /** Takes effect here at once. A message that was never sealed is simply not sent. */
    fun sendUnsend(clientID: ID16, target: ID16) {
        val key = MessageKey(ownAccount, target)
        val row = messageRows[key]
        if (row == null || row.isPlaceholder || row.state == MessageState.Unsent) return
        erase(key)
        val item = outboxRows[target]
        if (item != null && item.kind == OutboxKind.Message && item.state == OutboxState.Ready) {
            outboxRows -= target
            return
        }
        outboxRows[clientID] = OutboxItem(OutboxKind.Unsend, OutboxState.Ready, key)
    }

    /** The bundle is sealed and stored before it is sent the first time. */
    fun markSealed(clientID: ID16) {
        val item = outboxRows[clientID] ?: return
        if (item.state == OutboxState.Ready) outboxRows[clientID] = item.copy(state = OutboxState.Sealed)
    }

    /** Acts through the outbox only: when the row is gone, because its copy came first or it was deleted, an answer changes nothing. */
    fun answer(clientID: ID16, answer: Answer) {
        val item = outboxRows[clientID] ?: return
        val key = MessageKey(ownAccount, clientID)
        when (answer) {
            is Answer.Accepted -> if (item.kind == OutboxKind.Message) placed(key, answer.seq) else {
                // Shown as on its way until its own envelope comes.
                val waits = item.kind == OutboxKind.Edit || item.kind == OutboxKind.Reaction
                if (waits) outboxRows[clientID] = item.copy(state = OutboxState.Accepted) else outboxRows -= clientID
            }
            is Answer.IdReused -> if (item.kind == OutboxKind.Message) placed(key, answer.seq) else outboxRows -= clientID
            // What lost its content cannot be sealed again.
            Answer.Reseal -> if (item.hasContent) outboxRows[clientID] = item.copy(state = OutboxState.Ready) else outboxRows -= clientID
            Answer.Refused, Answer.Expired -> {
                val row = messageRows[key]
                if (item.kind != OutboxKind.Message || row == null || row.state == MessageState.Unsent) {
                    outboxRows -= clientID
                    return
                }
                outboxRows[clientID] = item.copy(state = if (answer == Answer.Refused) OutboxState.Failed else OutboxState.Expired)
                messageRows[key] = row.copy(state = MessageState.Failed)
            }
        }
    }

    private fun placed(key: MessageKey, seq: ULong) {
        outboxRows -= key.clientID
        processedSeq = maxOf(processedSeq, seq)
        if (seq <= clearedSeq) return deleteMessage(key)
        val row = messageRows[key] ?: return
        messageRows[key] = row.copy(seq = row.seq ?: seq, state = if (row.state == MessageState.Unsent) row.state else MessageState.Sent)
    }

    /** A message that failed goes out again under a new id. The old one gets its replay key, so that a late copy adds no second message. */
    fun retry(clientID: ID16, newClientID: ID16) {
        val old = MessageKey(ownAccount, clientID)
        val new = MessageKey(ownAccount, newClientID)
        val row = messageRows[old]
        if (row == null || row.state != MessageState.Failed || new in messageRows) return
        replayKeys += ownKey(clientID)
        messageRows -= old
        outboxRows -= clientID
        messageRows[new] = row.copy(state = MessageState.Queued, seq = null)
        outboxRows[newClientID] = OutboxItem(OutboxKind.Message, OutboxState.Ready, null)
        waiting.remove(old)?.let { waiting[new] = it }
    }

    // Deleting

    private fun ownKey(clientID: ID16) = ReplayKey(ownAccount, ownDevice, clientID)

    /** With all that hangs on it. One's own leaves its replay key. The row of a placeholder stays, so that it does not come back as another. */
    fun deleteMessage(key: MessageKey) {
        val row = messageRows.remove(key) ?: return
        if (row.isPlaceholder) {
            for ((failure, has) in failures) if (has && failure.sender == key.author && failure.clientID == key.clientID) failureRows[failure] = false
        } else if (key.author == ownAccount) {
            replayKeys += ownKey(key.clientID)
        }
        waiting -= key
        if (key.author == ownAccount) outboxRows -= key.clientID
        outboxRows.values.removeAll { it.target == key }
    }

    /** All that this phone has worked through, and what is not sent yet. Says how far, for the other phones of the account. */
    fun deleteConversation(): ULong = processedSeq.also { delete(it, own = true) }

    /** From another phone, a message with a later place or none stays. */
    private fun delete(through: ULong, own: Boolean) {
        for ((key, row) in messages) if (own || row.seq != null && row.seq <= through) deleteMessage(key)
        if (own) {
            outboxRows.clear()
            waiting.clear()
        } else {
            for ((key, effects) in parked) {
                val kept = effects.filterTo(ArrayList()) { it.seq > through }
                if (kept.isEmpty()) waiting -= key else waiting[key] = kept
            }
        }
        clearedSeq = maxOf(clearedSeq, through)
    }

    fun copy() = ConversationLedger(
        ownAccount, ownDevice, bodies, clearedSeq, processedSeq,
        LinkedHashMap(messageRows), LinkedHashSet(replayKeys), LinkedHashMap(failureRows), waiting.mapValuesTo(LinkedHashMap()) { (_, effects) -> ArrayList(effects) }, LinkedHashMap(outboxRows),
    )

    /** For the test that nothing stored depends on the outbox. */
    internal fun wipeOutbox() = outboxRows.clear()

    private fun parts() = listOf(ownAccount, ownDevice, clearedSeq, processedSeq, messageRows, replayKeys, failureRows, waiting, outboxRows)
    override fun equals(other: Any?) = this === other || other is ConversationLedger && parts() == other.parts()
    override fun hashCode() = parts().hashCode()
    override fun toString() = "ConversationLedger"
}
