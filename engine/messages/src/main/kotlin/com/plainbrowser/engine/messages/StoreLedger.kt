package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.messagesDeletionsNotHere
import com.plainbrowser.core.browsercore.messagesFailuresPerAccount
import com.plainbrowser.core.browsercore.sameText
import com.plainbrowser.core.messagescore.Body
import com.plainbrowser.core.messagescore.BodyEncoder
import com.plainbrowser.core.messagescore.BodyReader
import com.plainbrowser.core.messagescore.CardData
import com.plainbrowser.core.messagescore.ConversationLedger
import com.plainbrowser.core.messagescore.ConversationLedger.IngestOutcome
import com.plainbrowser.core.messagescore.Envelope
import com.plainbrowser.core.messagescore.EnvelopeClass
import com.plainbrowser.core.messagescore.EnvelopePlaintext
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.JSONValue
import com.plainbrowser.core.messagescore.MentionRange
import com.plainbrowser.core.messagescore.MessagesRefusal
import com.plainbrowser.core.messagescore.MessagesRules
import com.plainbrowser.core.messagescore.Met
import com.plainbrowser.core.messagescore.Notify
import com.plainbrowser.core.messagescore.OwnIdentity
import com.plainbrowser.core.messagescore.StrictJSON
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.Row
import com.plainbrowser.core.sqlite.arguments
import com.plainbrowser.core.sqlite.longOrNull

/** The numbers of `message.kind`, as the iPhone's store has them. */
internal enum class MessageKind(val stored: Long) {
    TEXT(0), MEDIA(1), CARD(2), SYSTEM(3), UNDECRYPTABLE(4),
    /** Of a later version: "Update Plain to see this message." */
    UNSUPPORTED(5),
    FILE(6);

    /** Whose words an edit may change. */
    val isEditable get() = this == TEXT || this == MEDIA || this == CARD || this == FILE
}

/** The numbers of `message.state`. */
internal object MessageState {
    const val QUEUED = 0L
    const val SENT = 1L
    const val FAILED = 2L
    const val RECEIVED = 3L
    const val UNSENT = 4L
}

/** The numbers of `conversation.state`. */
internal object ChatState {
    const val ACTIVE = 0L
    const val REQUEST = 1L
    const val LEFT = 2L
    const val DELETED = 3L
    /** "Can't verify this group." */
    const val UNVERIFIABLE = 4L
}

/** The numbers of `outbox.kind` and `outbox.state` that the ledger asks for. */
internal object OutboxRow {
    const val UNSEND = 2L
    const val SEALED = 2L
    const val ACCEPTED = 5L
}

/** An envelope that passed every check of the opening, at its place. */
internal class Arrival(
    val plaintext: EnvelopePlaintext, val body: Body, val seq: ULong, /** The server's time of it. */ val at: ULong,
    /** Whom its words name ([com.plainbrowser.core.messagescore.OpenedEnvelope.mentionRanges]). */ val mentions: List<MentionRange> = emptyList(),
    /** How loud it is after the rule of `ping`. */ val notify: Notify = plaintext.header.notify,
    /** It was said before this account was last out of the group: what the group was called then is forgotten. */ val isOfBefore: Boolean = false,
) {
    val header get() = plaintext.header
    val sender get() = header.senderAccount
    val clientID get() = header.clientID
}

/**
 * What an envelope does to its conversation, in the tables of the store and inside one transaction (docs/plan/05, MS-206 and 221). The rules are those of
 * the iPhone's shipped engine (`MessagesEngine+Apply.swift`), and where its [ConversationLedger] says otherwise, the engine is right (docs/decisions.md).
 * Attachments and countdowns are not here, and what this phone sends is the outbox's.
 *
 * @param conversation `conversation.id`
 */
internal class StoreLedger(
    private val db: Database, private val conversation: Long, private val own: OwnIdentity, private val bodies: BodyReader, private val nowMs: Long,
) {
    /** Words were deleted, so the transaction has to be a [Write.WIPING] one. What an edit replaces stays in `message_edit`. */
    var hasRemoved = false
        private set

    /** What others act on once it is on the disk. */
    val news = ArrayList<RowNews>()
    private val list = StoreChat(db, conversation)
    private val names = StoreNames(db, nowMs)

    private val account get() = own.account
    private val server: ID16
    private val isGroup: Boolean

    init {
        val (name, kind) = db.fetchOne("SELECT server_id, kind FROM conversation WHERE id = ?", arguments(conversation)) { it.text(0)!! to it.long(1) }!!
        server = ID16.parse(name)!!
        isGroup = kind == 1L
    }

    val clearedSeq get() = db.fetchOne("SELECT cleared_seq FROM conversation WHERE id = ?", arguments(conversation)) { it.long(0) }!!

    /** One envelope, in the order of the queue. */
    fun take(e: Arrival): IngestOutcome {
        noteSeq(e.seq)
        db.execute(
            "INSERT OR IGNORE INTO replay (sender_account, sender_device, client_id, sent_at) VALUES (?, ?, ?, ?)",
            arguments(e.sender.uuidString, e.header.senderDevice.uuidString, e.clientID.bytes, e.header.senderTs.toLong()),
        )
        if (db.changesCount == 0) return IngestOutcome.Duplicate
        // What was deleted stays so: neither a message nor an edit's words come back from below that place, and nothing waits there.
        if (e.seq.toLong() <= clearedSeq) return IngestOutcome.Gated
        // The queue has it, so nothing is left to send.
        if (e.sender == account) db.execute("DELETE FROM outbox WHERE client_id = ?", arguments(e.clientID.bytes))
        return when (val body = e.body) {
            is Body.Text, is Body.Card, is Body.Media, is Body.File -> applyMessage(e)
            // Only what says that it is a message is shown as one that needs a newer Plain. That a code was scanned is none.
            is Body.Unknown -> {
                val nonce = Met.nonce(StrictJSON.parse(e.plaintext.body))
                if (nonce != null && e.sender != account) news += RowNews.Scanned(server, e.sender, nonce)
                if (e.header.envelopeClass == EnvelopeClass.Message && nonce == null) applyMessage(e) else IngestOutcome.Applied
            }
            // Only its author changes a message or takes it back.
            is Body.EditText -> applyEffect(e, e.sender, body.target)
            is Body.EditCard -> applyEffect(e, e.sender, body.target)
            is Body.Unsend -> applyEffect(e, e.sender, body.target)
            is Body.Reaction -> applyEffect(e, body.targetAuthor, body.target)
            is Body.Sync -> sync(e, body.op)
            // Nobody asks for a resend, so none is awaited (MS-220).
            is Body.Resend -> IngestOutcome.Ignored
            is Body.Receipt -> receipt(e, body)
            is Body.Profile -> {
                if (e.sender != account) names.person(contact(e.sender), body, e.at.toLong())
                // Another phone of the account has a new name.
                else if (e.header.senderDevice != own.device) news += RowNews.OwnName
                IngestOutcome.Applied
            }
            is Body.GroupMeta -> groupChange(e, body.change)
            is Body.ResendRequest, is Body.Typing -> IngestOutcome.Applied
        }
    }

    /** Any member may say it. In a chat that this account deleted or is out of, nobody's word counts, and a chat of two has neither name nor photo. */
    private fun groupChange(e: Arrival, change: Body.GroupChange): IngestOutcome {
        if (!isGroup || e.isOfBefore || state == ChatState.DELETED || state == ChatState.LEFT) return IngestOutcome.Dropped
        val author = contact(e.sender)
        fun line(member: String, value: String, of: ULong?) {
            if (of == null && message(e.sender, e.clientID) == null) names.line(conversation, member, value, e, author, isOwn = e.sender == account)
        }
        when (change) {
            is Body.GroupChange.Name -> {
                names.title(conversation, change.name, change.of, e.seq)
                line("renamed", change.name, change.of)
            }
            is Body.GroupChange.Photo -> {
                names.photo(conversation, change.ref to change.hash, change.of, e.seq, author)
                line("photo", change.hash.hex, change.of)
            }
            is Body.GroupChange.NoPhoto -> {
                names.photo(conversation, null, change.of, e.seq, author)
                line("photo", "", change.of)
            }
            is Body.GroupChange.WantPhoto -> return IngestOutcome.Dropped
        }
        return IngestOutcome.Applied
    }

    /**
     * What somebody has of this account's messages, and in a group how far they have read (MS-214 and 705). One that comes before its message waits for it, except in a group: there it names
     * everybody's messages. [only]: it waited for that message, and the others that it names have copies of their own.
     */
    private fun receipt(e: Arrival, body: Body.Receipt, only: ID16? = null): IngestOutcome {
        if (e.sender == account) return IngestOutcome.Dropped
        val isRead = body.state == Body.ReceiptState.Read
        val place = body.seq?.takeIf { isGroup && isRead }?.toLong()
        var named = 0L
        var isParked = false
        for (client in only?.let(::listOf) ?: body.targets) {
            val row = message(account, client)
            if (row == null) {
                if (place == null && park(e, account, client) == IngestOutcome.Parked) isParked = true
                continue
            }
            db.execute("UPDATE message SET delivered = 1, read = max(read, ?) WHERE id = ? AND state != ${MessageState.UNSENT}", arguments(if (isRead) 1L else 0L, row.id))
            // An older Plain names only this account's messages. The newest of them says how far.
            if (isGroup && isRead) named = maxOf(named, row.seq ?: 0)
        }
        val read = place ?: named
        // Nobody reads what was not there yet.
        if (read > 0 && read < e.seq.toLong()) {
            db.execute("UPDATE member SET read_seq = max(read_seq, ?) WHERE conversation_id = ? AND contact_id = ? AND left_version IS NULL", arguments(read, conversation, contact(e.sender)))
            if (place != null) db.execute(
                "UPDATE message SET delivered = 1, read = 1 WHERE conversation_id = ? AND author_id = ? AND seq <= ? AND state != ${MessageState.UNSENT} AND read = 0",
                arguments(conversation, contact(account), place),
            )
        }
        return if (isParked) IngestOutcome.Parked else IngestOutcome.Applied
    }

    /** Only from another phone of the account. The one that deletes has done it already, and its copy may come when the chat has begun again. */
    private fun sync(e: Arrival, op: Body.SyncOp): IngestOutcome {
        if (e.sender != account || e.header.senderDevice == own.device) return IngestOutcome.Dropped
        if (op is Body.SyncOp.DeleteConversation) {
            // It travels in any chat of the account, and is about the one that it names, whether that is here or still waits to begin.
            val row = db.fetchOne("SELECT id FROM conversation WHERE server_id = ?", arguments(op.conversation.uuidString)) { it.long(0) }
            if (row == null) {
                val _ = noteDelete(db, op.conversation, op.deleteID, op.throughSeq.toLong())
                forgetOldDeletes(db)
                dropWaiting(db, op.conversation, op.throughSeq.toLong()) { hasRemoved = true }
                return IngestOutcome.Dropped
            }
            val named = if (row == conversation) this else StoreLedger(db, row, own, bodies, nowMs)
            named.clearThrough(op.throughSeq.toLong(), op.deleteID)
            if (named.hasRemoved) hasRemoved = true
        }
        return IngestOutcome.Applied
    }

    private fun noteSeq(seq: ULong) = db.execute("UPDATE conversation SET ingest_seq = max(ingest_seq, ?) WHERE id = ?", arguments(seq.toLong(), conversation))

    private class Message(row: Row) {
        val id = row.long(0)
        val seq = row.longOrNull(1)
        val sentAt = row.long(2)
        val kind = row.long(3).let { number -> MessageKind.entries.first { it.stored == number } }
        val state = row.long(4)
        val edits = row.long(5)
        val lastEffectSeq = row.long(6)
        /** Up to here its edits are in it already: it came from a snapshot (docs/plan/05, M5.6). */
        val snapshotSeq = row.long(7)
        val isPlaceholder get() = kind == MessageKind.UNDECRYPTABLE
    }

    private fun message(author: ID16, clientID: ID16): Message? = db.fetchOne(
        "SELECT $COLUMNS FROM message m JOIN contact c ON c.id = m.author_id WHERE m.conversation_id = ? AND c.account_id = ? AND m.client_id = ?",
        arguments(conversation, author.uuidString, clientID.bytes), ::Message,
    )

    private fun contact(of: ID16): Long {
        db.execute("INSERT INTO contact (account_id, updated_at) VALUES (?, ?) ON CONFLICT (account_id) DO NOTHING", arguments(of.uuidString, nowMs))
        return db.fetchOne("SELECT id FROM contact WHERE account_id = ?", arguments(of.uuidString)) { it.long(0) }!!
    }

    private fun applyMessage(e: Arrival): IngestOutcome {
        val there = message(e.sender, e.clientID)
        val seq = e.seq.toLong()
        when {
            there != null && !there.isPlaceholder -> {
                // A copy says where it stands and that it was sent, never what it says: an edit or an unsend may have come since.
                db.execute(
                    "UPDATE message SET server_at = coalesce(server_at, ?), author_device = coalesce(author_device, ?) WHERE id = ?",
                    arguments(e.at.toLong(), e.header.senderDevice.uuidString, there.id),
                )
                if (there.seq != null) {
                    list.date()
                    return IngestOutcome.Applied
                }
                db.execute(
                    "UPDATE message SET seq = ?1, sort_key = ?1, state = CASE WHEN state IN (${MessageState.QUEUED}, ${MessageState.FAILED}) THEN ${MessageState.SENT} ELSE state END WHERE id = ?2",
                    arguments(seq, there.id),
                )
                list.landed(seq, isUnread = false)
                return IngestOutcome.Applied
            }
            there != null -> {
                // Taken back before it could be read: its words are not wanted any more.
                if (there.state == MessageState.UNSENT) return IngestOutcome.Dropped
                fill(there, e)
            }
            isDeleted(e.sender, e.clientID) -> return IngestOutcome.Gated
            // A copy for somebody whom the message had left out. The message is here under its own name.
            e.sender == account && db.fetchOne("SELECT 1 FROM message_exclusion WHERE copy_client_id = ?", arguments(e.clientID.bytes)) { true } == true -> return IngestOutcome.Dropped
            else -> {
                val author = contact(e.sender)
                write(e, author)
                val message = db.lastInsertedRowID
                if (e.sender != account) {
                    StoreEvidence.keep(db, message, e, nowMs)
                    news += RowNews.Landed(server, e.sender, e.clientID, e.seq)
                } else db.execute(
                    // Read already by somebody whose receipt came first.
                    """
                    UPDATE message SET delivered = 1, read = 1 WHERE id = ?1
                      AND EXISTS (SELECT 1 FROM member WHERE conversation_id = ?2 AND contact_id != ?3 AND left_version IS NULL AND read_seq >= ?4)
                    """,
                    arguments(message, conversation, author, seq),
                )
                // Answers to it that came first.
                db.execute(
                    "UPDATE message SET reply_to_id = ? WHERE conversation_id = ? AND reply_to_author_id = ? AND reply_to_client_id = ? AND reply_to_id IS NULL",
                    arguments(message, conversation, author, e.clientID.bytes),
                )
                // It brings back a chat that was deleted, without what was cleared. A group that this account is out of since comes back as one that was left.
                db.execute(
                    """
                    UPDATE conversation SET state = CASE WHEN kind = 1 AND EXISTS (SELECT 1 FROM member WHERE conversation_id = ?1 AND contact_id = ?2)
                      AND NOT EXISTS (SELECT 1 FROM member WHERE conversation_id = ?1 AND contact_id = ?2 AND left_version IS NULL) THEN ${ChatState.LEFT} ELSE ${ChatState.ACTIVE} END
                    WHERE id = ?1 AND state = ${ChatState.DELETED}
                    """,
                    arguments(conversation, contact(account)),
                )
                list.landed(seq, isUnread = e.sender != account)
            }
        }
        applyWaiting(e.sender, e.clientID)
        return IngestOutcome.Applied
    }

    /** What came before its message, in the order of the queue. A placeholder is not that message yet: an edit would find no words there, and be gone when they come. */
    private fun applyWaiting(sender: ID16, clientID: ID16) {
        val author = contact(sender)
        val waiting = db.fetchAll(
            "SELECT effect, seq FROM pending_effect WHERE conversation_id = ? AND target_author_id = ? AND target_client_id = ? ORDER BY seq, id", arguments(conversation, author, clientID.bytes),
        ) { it.blob(0)!! to it.long(1).toULong() }
        if (waiting.isEmpty()) return
        // One that comes too late is thrown away with the words that it brought.
        hasRemoved = true
        db.execute("DELETE FROM pending_effect WHERE conversation_id = ? AND target_author_id = ? AND target_client_id = ?", arguments(conversation, author, clientID.bytes))
        for ((bytes, place) in waiting) opened(bytes, place)?.let { applyLate(it, sender, clientID) }
    }

    private fun applyLate(e: Arrival, author: ID16, target: ID16) {
        val _ = (e.body as? Body.Receipt)?.let { receipt(e, it, only = target) } ?: applyEffect(e, author, target)
    }

    /** What waits for a message that did not open: a reaction counts, and an unsend. An edit goes on waiting for the words. Once at a start, as on the iPhone (`resumeParked`). */
    fun applyBesidePlaceholders() {
        class Waiting(val id: Long, val bytes: ByteArray, val seq: ULong, val client: ID16, val author: ID16)
        val waiting = db.fetchAll(
            """
            SELECT p.id, p.effect, p.seq, p.target_client_id, c.account_id FROM pending_effect p JOIN contact c ON c.id = p.target_author_id
            WHERE p.conversation_id = ?1 AND EXISTS (SELECT 1 FROM message m WHERE m.conversation_id = ?1 AND m.author_id = p.target_author_id AND m.client_id = p.target_client_id) ORDER BY p.seq, p.id
            """,
            arguments(conversation),
        ) { Waiting(it.long(0), it.blob(1)!!, it.long(2).toULong(), ID16.of(it.blob(3)!!)!!, ID16.parse(it.text(4)!!)!!) }
        for (each in waiting) {
            val e = opened(each.bytes, each.seq)
            if (e?.body is Body.EditText || e?.body is Body.EditCard) continue
            hasRemoved = true
            db.execute("DELETE FROM pending_effect WHERE id = ?", arguments(each.id))
            if (e != null) applyLate(e, each.author, each.client)
        }
    }

    /** The columns of a message's words. */
    private class Words(val kind: MessageKind, val text: String?, val card: CardData?, val title: String?)

    private fun words(body: Body): Words {
        val card = (body as? Body.Card)?.card
        val kind = when (body) {
            is Body.Text -> MessageKind.TEXT
            is Body.Card -> MessageKind.CARD
            is Body.Media -> MessageKind.MEDIA
            is Body.File -> MessageKind.FILE
            else -> MessageKind.UNSUPPORTED
        }
        return Words(kind, body.messageText, card, card?.title ?: (body as? Body.File)?.file?.name)
    }

    private fun mentions(e: Arrival, words: String?, version: ULong? = null) = StoredMentions.received(e, words, isGroup, own, bodies.mentions, version, db)

    fun write(e: Arrival, author: Long) {
        val w = words(e.body)
        val isOther = e.sender != account
        val answered = e.header.reply
        val answeredAuthor = answered?.let { contact(it.senderAccount) }
        db.execute(
            """
            INSERT INTO message (conversation_id, author_id, client_id, seq, sort_key, membership_version, sent_at, server_at, kind, state, body, card_url, card_title, card_caption,
              card_author, card_data, author_device, mentions, notify, mentions_me, counted, reply_to_author_id, reply_to_client_id, reply_to_id)
            VALUES (?1, ?2, ?3, ?4, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14, ?15, ?16, ?17, ?18, ?19, ?20, ?21, ?22,
              (SELECT id FROM message WHERE conversation_id = ?1 AND author_id = ?21 AND client_id = ?22))
            """,
            arguments(
                conversation, author, e.clientID.bytes, e.seq.toLong(), e.header.membershipVersion.toLong(), e.header.senderTs.toLong(), e.at.toLong(), w.kind.stored,
                if (isOther) MessageState.RECEIVED else MessageState.SENT, w.text, w.card?.url, w.title, w.card?.caption, w.card?.author, w.card?.let(::stored),
                e.header.senderDevice.uuidString, mentions(e, w.text), e.notify.raw.toLong(), if (isOther && e.notify == Notify.Ping) 1L else 0L, if (isOther) 1L else 0L,
                answeredAuthor, answered?.clientID?.bytes,
            ),
        )
    }

    /** The words of a message that did not open before. It keeps the place where its bubble stands. */
    private fun fill(row: Message, e: Arrival) {
        val w = words(e.body)
        db.execute(
            """
            UPDATE message SET kind = ?, body = ?, card_url = ?, card_title = ?, card_caption = ?, card_author = ?, card_data = ?, sent_at = ?, membership_version = ?,
              author_device = ?, mentions = ? WHERE id = ?
            """,
            arguments(
                w.kind.stored, w.text, w.card?.url, w.title, w.card?.caption, w.card?.author, w.card?.let(::stored), e.header.senderTs.toLong(), e.header.membershipVersion.toLong(),
                e.header.senderDevice.uuidString, mentions(e, w.text), row.id,
            ),
        )
        db.execute(
            "DELETE FROM receive_failure WHERE sender_account = ? AND sender_device = ? AND client_id = ?",
            arguments(e.sender.uuidString, e.header.senderDevice.uuidString, e.clientID.bytes),
        )
        StoreWaiting.opened(db, row.id)
    }

    /** The whole card in the form of the wire. What the lists show of it has columns of its own. */
    private fun stored(card: CardData): ByteArray = BodyEncoder.card(card, null)

    private fun applyEffect(e: Arrival, author: ID16, target: ID16): IngestOutcome {
        val row = message(author, target) ?: return park(e, author, target)
        if (row.state == MessageState.UNSENT) return IngestOutcome.Dropped
        val isDone = when (val body = e.body) {
            is Body.EditText -> edit(row, e, body.text)
            is Body.EditCard -> fillCard(row, e, body.card)
            is Body.Unsend -> isWithin(MessagesRules.unsendAcceptWindowMs, e, row).also { if (it) erase(row) }
            is Body.Reaction -> react(row, e, if (body.remove) null else body.emoji)
            else -> false
        }
        if (isDone && e.sender != account && (e.body is Body.EditText || e.body is Body.EditCard)) StoreEvidence.keep(db, row.id, e, nowMs)
        return if (isDone) IngestOutcome.Applied else IngestOutcome.Dropped
    }

    private fun park(e: Arrival, author: ID16, target: ID16): IngestOutcome {
        // It never comes, so nothing waits for it.
        if (isDeleted(author, target)) return IngestOutcome.Gated
        db.execute(
            "INSERT INTO pending_effect (conversation_id, target_author_id, target_client_id, seq, sent_at, effect, parked_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
            arguments(conversation, contact(author), target.bytes, e.seq.toLong(), e.header.senderTs.toLong(), signed(e.plaintext), nowMs),
        )
        return IngestOutcome.Parked
    }

    /** The time is what its sender said, of both. */
    private fun isWithin(windowMs: ULong, e: Arrival, row: Message) = e.header.senderTs.toLong() - row.sentAt <= windowMs.toLong()

    /** The words change, and nothing beside them. False when it may not be edited. */
    private fun edit(row: Message, e: Arrival, text: String): Boolean {
        if (e.seq.toLong() <= row.snapshotSeq || e.header.senderTs.toLong() < row.sentAt) return false
        if (!row.kind.isEditable || !isWithin(MessagesRules.editWindowMs, e, row) || row.edits >= MessagesRules.maxEdits) return false
        val seq = e.seq.toLong()
        // One that stands before the last one counts, and changes nothing.
        if (seq > row.lastEffectSeq) {
            // After a snapshot a line may have this number already. Refused, the row would come again for ever.
            if (db.fetchOne("SELECT 1 FROM message_edit WHERE message_id = ? AND edit_index = ?", arguments(row.id, row.edits)) { true } == true) hasRemoved = true
            db.execute(
                "INSERT OR REPLACE INTO message_edit (message_id, edit_index, body, edited_at, seq) SELECT id, edit_count, body, ?, ? FROM message WHERE id = ?",
                arguments(e.header.senderTs.toLong(), seq, row.id),
            )
            // The names in the old words are not those of the new ones.
            db.execute(
                "UPDATE message SET body = ?, edited_at = ?, last_effect_seq = ?, mentions = ? WHERE id = ?",
                arguments(text, e.header.senderTs.toLong(), seq, mentions(e, text, e.header.membershipVersion), row.id),
            )
        }
        db.execute("UPDATE message SET edit_count = edit_count + 1 WHERE id = ?", arguments(row.id))
        return true
    }

    /** Within a day, for a card without a title, a caption and an author, and for its address. It is no edit: it does not count, and nothing is kept of before. */
    private fun fillCard(row: Message, e: Arrival, new: CardData): Boolean {
        if (row.kind != MessageKind.CARD || !isWithin(MessagesRules.cardDataWindowMs, e, row)) return false
        val (address, json) = db.fetchOne(
            "SELECT card_url, card_data FROM message WHERE id = ? AND card_title IS NULL AND card_caption IS NULL AND card_author IS NULL", arguments(row.id),
        ) { it.text(0) to it.blob(1) } ?: return false
        if (address == null || !sameText(new.url, address)) return false
        // That it names somebody in a comment, and the comment's page, stay as they were: the filling makes neither one of the other.
        val mention = json?.let { (bodies.read(StrictJSON.parse(it)) as? Body.Card)?.card?.mention }
        db.execute(
            "UPDATE message SET card_title = ?, card_caption = ?, card_author = ?, card_data = ? WHERE id = ?",
            arguments(new.title, new.caption, new.author, stored(new.copy(url = address, mention = mention)), row.id),
        )
        return true
    }

    /** The newest of a person stands. One that was taken back keeps its place, so that an older one cannot come back. */
    private fun react(row: Message, e: Arrival, emoji: String?): Boolean {
        val reactor = contact(e.sender)
        val before = db.fetchOne("SELECT seq, evidence IS NOT NULL FROM reaction WHERE message_id = ? AND reactor_id = ?", arguments(row.id, reactor)) { it.long(0) to (it.long(1) != 0L) }
        if (before != null && before.first >= e.seq.toLong()) return false
        // What it was signed as goes with it.
        if (before?.second == true) hasRemoved = true
        // Only one that was sent as it is shown: a report never says what its reporter did not see.
        val isProof = emoji != null && e.sender != account && StrictJSON.parse(e.plaintext.body).member("emoji") == JSONValue.Text(emoji)
        db.execute(
            "INSERT OR REPLACE INTO reaction (message_id, reactor_id, emoji, client_id, seq, sent_at, evidence, keep_until) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
            arguments(
                row.id, reactor, emoji, e.clientID.bytes, e.seq.toLong(), e.header.senderTs.toLong(), if (isProof) signed(e.plaintext) else null,
                if (isProof) StoreEvidence.until(nowMs) else null,
            ),
        )
        return true
    }

    /** An unsend leaves only that there was a message. */
    private fun erase(row: Message) {
        hasRemoved = true
        val message = row.id
        db.execute(
            """
            UPDATE message SET state = ${MessageState.UNSENT}, body = NULL, card_url = NULL, card_title = NULL, card_caption = NULL, card_author = NULL, card_data = NULL, mentions = NULL,
              reply_to_id = NULL, reply_to_author_id = NULL, reply_to_client_id = NULL, counted = 0, delivered = 0, read = 0, edit_count = 0, edited_at = NULL,
              last_effect_seq = 0
            WHERE id = ?
            """,
            arguments(message),
        )
        StoreWaiting.opened(db, message)
        // What came before a message that did not open waits still, with its words.
        db.execute(
            "DELETE FROM pending_effect WHERE (conversation_id, target_author_id, target_client_id) = (SELECT conversation_id, author_id, client_id FROM message WHERE id = ?)",
            arguments(message),
        )
        for (table in listOf("reaction", "message_edit", "message_evidence", "attachment")) db.execute("DELETE FROM $table WHERE message_id = ?", arguments(message))
        db.execute("UPDATE message_exclusion SET content = NULL, delivered = 1 WHERE message_id = ?", arguments(message))
        db.execute("UPDATE countdown SET short_label = NULL, short_label_source = NULL WHERE message_id = ?", arguments(message))
        // Edits and reactions of this phone to it: what is sealed may be there already and is waited for, without its content.
        db.execute("DELETE FROM outbox WHERE message_id = ? AND kind NOT IN (0, ${OutboxRow.UNSEND}) AND state NOT IN (${OutboxRow.SEALED}, ${OutboxRow.ACCEPTED})", arguments(message))
        db.execute("UPDATE outbox SET content = x'' WHERE message_id = ? AND kind NOT IN (0, ${OutboxRow.UNSEND})", arguments(message))
        list.recount()
    }

    /** This phone takes back its own message, at once. False: there is nothing to take back. */
    fun unsend(clientID: ID16): Boolean {
        val row = message(account, clientID)
        if (row == null || row.isPlaceholder || row.state == MessageState.UNSENT) return false
        erase(row)
        return true
    }

    /**
     * A row that was not taken in: only what the server says of it is known, and nothing is proved. True when a placeholder stands for it now. No replay key
     * is written, so a forged row cannot keep the real message out. [result] is the number of the reason (protocol 11). [isMessage]: it did not open, and
     * the server calls it a message.
     */
    fun takeUndecryptable(sender: ID16, senderDevice: ID16, clientID: ID16, seq: ULong, at: ULong, result: Long, isMessage: Boolean): Boolean {
        noteSeq(seq)
        val place = seq.toLong()
        fun isTaken() = db.fetchOne(
            "SELECT 1 FROM replay WHERE sender_account = ? AND sender_device = ? AND client_id = ?", arguments(sender.uuidString, senderDevice.uuidString, clientID.bytes),
        ) { true } == true
        // One that was taken in counts for all chats. What did not open says nothing of another chat, where the server may have put the same one.
        val hasFailed = db.fetchOne(REASON, arguments(server.uuidString, sender.uuidString, senderDevice.uuidString, clientID.bytes)) { true } == true
        val isShown = isMessage && sender != account && place > clearedSeq && state != ChatState.DELETED && message(sender, clientID) == null && !isTaken() &&
            !hasFailed && !isDeleted(sender, clientID)
        var placeholder: Long? = null
        if (isShown) {
            db.execute(
                """
                INSERT INTO message (conversation_id, author_id, client_id, seq, sort_key, membership_version, sent_at, server_at, kind, state, counted)
                VALUES (?1, ?2, ?3, ?4, ?4, 0, ?5, ?5, ${MessageKind.UNDECRYPTABLE.stored}, ${MessageState.RECEIVED}, 1)
                """,
                arguments(conversation, contact(sender), clientID.bytes, place, at.toLong()),
            )
            placeholder = db.lastInsertedRowID
            list.landed(place, isUnread = true)
        }
        noteFailure(db, server, sender, senderDevice, clientID, result, placeholder, nowMs)
        return isShown
    }

    // Deleting

    private val state get() = db.fetchOne("SELECT state FROM conversation WHERE id = ?", arguments(conversation)) { it.long(0) }!!

    /** The name of a message in `message_deleted`. */
    private fun name(author: ID16, clientID: ID16) = server.bytes + author.bytes + clientID.bytes

    private fun isDeleted(author: ID16, clientID: ID16) = db.fetchOne("SELECT 1 FROM message_deleted WHERE target = ?", arguments(name(author, clientID))) { true } == true

    /**
     * Deleted for this account alone (MS-212), with what waits for it. Its name stays, so that neither the queue nor the history brings it back. [seq]:
     * its place, as another phone of the account says it; it may never have been here.
     */
    fun delete(author: ID16, clientID: ID16, seq: Long = 0) {
        hasRemoved = true
        val row = message(author, clientID)
        db.execute(
            "INSERT INTO message_deleted (target, seq, at) VALUES (?, ?, ?) ON CONFLICT (target) DO UPDATE SET seq = max(seq, excluded.seq)",
            arguments(name(author, clientID), maxOf(seq, row?.seq ?: 0), nowMs),
        )
        db.execute("DELETE FROM pending_effect WHERE conversation_id = ? AND target_author_id = ? AND target_client_id = ?", arguments(conversation, contact(author), clientID.bytes))
        HeldWords.drop(db, { hasRemoved = true }, "conversation_server_id = ? AND sender_account = ? AND client_id = ?", server.uuidString, author.uuidString, clientID.bytes)
        if (row != null) db.execute("DELETE FROM message WHERE id = ?", arguments(row.id))
        list.date()
        list.recount()
    }

    /**
     * The whole chat, here: all that this phone has worked through, and what is not sent yet. Says how far, for the other phones of the account, which hear
     * of it with [deleteID]. More may be cleared already; as on the iPhone the others are told only of this.
     */
    fun deleteConversation(deleteID: ID16): Long {
        val through = lastPlace()
        // It is done here: the account's record of it, read back, changes nothing again.
        val _ = noteDelete(db, server, deleteID, through)
        clearAll(through)
        hide(db, conversation)
        return through
    }

    /** All that is in it goes, what is not sent included. */
    fun clearAll(through: Long = lastPlace()) {
        hasRemoved = true
        clear(through)
        // A group that comes back has its name again with the next change of it.
        db.execute(
            "UPDATE conversation SET unread_count = 0, title = CASE WHEN kind = 1 THEN NULL ELSE title END, title_seq = CASE WHEN kind = 1 THEN 0 ELSE title_seq END WHERE id = ?",
            arguments(conversation),
        )
        for (table in listOf("message", "outbox", "draft", "pending_effect")) db.execute("DELETE FROM $table WHERE conversation_id = ?", arguments(conversation))
        val _ = names.forget(conversation)
        list.date()
        list.recount()
    }

    /** The last place that this phone has anything of, also what still waits: a person sees the chat go with all of it. A commit that waits in a chat has raised `ingest_seq`. */
    private fun lastPlace(): Long = db.fetchOne(
        """
        SELECT max(ingest_seq, last_seq, coalesce((SELECT max(seq) FROM message WHERE conversation_id = conversation.id), 0),
          coalesce((SELECT max(seq) FROM held_envelope WHERE conversation_server_id = server_id), 0))
        FROM conversation WHERE id = ?
        """,
        arguments(conversation),
    ) { it.long(0) }!!

    /**
     * Deleted on another phone of the account up to [through]: what stands later or has no place yet stays, and with it the chat. [deleteID] tells two
     * deletions at one place apart, of a chat that began again between them. One that this phone knows changes nothing.
     */
    fun clearThrough(through: Long, deleteID: ID16?) {
        val isNew = noteDelete(db, server, deleteID, through)
        val cleared = clearedSeq
        if (through < cleared || through == cleared && !isNew) return
        hasRemoved = true
        clear(through)
        for (table in listOf("message", "pending_effect")) db.execute("DELETE FROM $table WHERE conversation_id = ? AND seq <= ?", arguments(conversation, through))
        val isRest = db.fetchOne(
            "SELECT last_seq > ?1 OR EXISTS (SELECT 1 FROM message WHERE conversation_id = ?2 AND seq IS NULL) FROM conversation WHERE id = ?2", arguments(through, conversation),
        ) { it.long(0) != 0L }!!
        if (!isRest) hide(db, conversation)
        val isGone = state == ChatState.DELETED
        // A name or a photo that was given later stays with a chat that stays.
        val _ = names.forget(conversation, through.takeUnless { isGone })
        if (isGone) for (table in listOf("draft", "pending_effect")) db.execute("DELETE FROM $table WHERE conversation_id = ?", arguments(conversation))
        list.date()
        list.recount()
    }

    /** The place keeps gone what stood up to it, so the names of single ones up to there may go. */
    private fun clear(through: Long) {
        db.execute("UPDATE conversation SET cleared_seq = max(cleared_seq, ?) WHERE id = ?", arguments(through, conversation))
        dropWaiting(db, server, through) { hasRemoved = true }
        StoreWaiting.clear(db, server, through)
        db.execute("DELETE FROM message_deleted WHERE substr(target, 1, 16) = ? AND seq > 0 AND seq <= ?", arguments(server.bytes, through))
        // The line of a changed key goes with them. One that waits for an answer stays, at the place where the chat now begins.
        db.execute("DELETE FROM key_notice WHERE conversation_id = ? AND accepted_at IS NOT NULL AND sort_key <= ?", arguments(conversation, through))
        db.execute("UPDATE key_notice SET sort_key = ?1 WHERE conversation_id = ?2 AND accepted_at IS NULL AND sort_key < ?1", arguments(through, conversation))
    }

    /** One that waited, read again. It was read before it was stored; a later version may refuse what this one took, and then it is nothing. */
    private fun opened(signed: ByteArray, seq: ULong): Arrival? = try {
        val p = Envelope.parse(signed.copyOf(Envelope.bucket(signed.size, resend = true)!!))
        // Its time at the server is not kept.
        val json = StrictJSON.parse(p.body)
        Arrival(p, bodies.read(json), seq, p.header.senderTs, bodies.mentions.ranges(json))
    } catch (_: MessagesRefusal) {
        null
    }

    companion object {
        private const val COLUMNS = "m.id, m.seq, m.sent_at, m.kind, m.state, m.edit_count, m.last_effect_seq, m.snapshot_seq"

        private const val REASON = "SELECT 1 FROM receive_failure WHERE conversation_server_id = ?1 AND sender_account = ?2 AND sender_device = ?3 AND client_id = ?4"

        /** An envelope that is no new one, as far as anything is left of it: it waits in [chat], did not open there before, was taken in anywhere, is a message here, or was deleted. */
        fun isKnown(db: Database, chat: ID16, sender: ID16, senderDevice: ID16, clientID: ID16, seq: ULong) = seq.toLong() <= deletedThrough(db, chat) || db.fetchOne(
            """
            $REASON UNION ALL SELECT 1 FROM held_envelope WHERE conversation_server_id = ?1 AND sender_account = ?2 AND sender_device = ?3 AND client_id = ?4
            UNION ALL SELECT 1 FROM replay WHERE sender_account = ?2 AND sender_device = ?3 AND client_id = ?4
            UNION ALL SELECT 1 FROM message_deleted WHERE target = ?5
            UNION ALL SELECT 1 FROM message m JOIN conversation c ON c.id = m.conversation_id JOIN contact p ON p.id = m.author_id WHERE c.server_id = ?1 AND p.account_id = ?2 AND m.client_id = ?4
            """,
            arguments(chat.uuidString, sender.uuidString, senderDevice.uuidString, clientID.bytes, chat.bytes + sender.bytes + clientID.bytes),
        ) { true } == true

        /** That a row was not taken in, and why ([result], protocol 11). Without a [message] nobody sees it, and after many of one account the rest is only counted. */
        fun noteFailure(db: Database, chat: ID16, sender: ID16, senderDevice: ID16, clientID: ID16, result: Long, message: Long?, nowMs: Long) {
            if (db.fetchOne(REASON, arguments(chat.uuidString, sender.uuidString, senderDevice.uuidString, clientID.bytes)) { true } == true) return
            val most = FixedChoices.messagesFailuresPerAccount
            if (message == null && db.fetchOne("SELECT count(*) FROM (SELECT 1 FROM receive_failure WHERE sender_account = ? AND message_id IS NULL LIMIT $most)", arguments(sender.uuidString)) { it.long(0) }!! >= most) {
                return StoreWaiting.countUnseen(db, nowMs)
            }
            db.execute(
                "INSERT INTO receive_failure (conversation_server_id, sender_account, sender_device, client_id, result, message_id, at) VALUES (?, ?, ?, ?, ?, ?, ?)",
                arguments(chat.uuidString, sender.uuidString, senderDevice.uuidString, clientID.bytes, result, message, nowMs),
            )
        }

        // A deletion is about the server's chat, whether that is here or not.

        /** Whether it is a new one after others of this chat. The first is not: a phone that never heard of one cannot tell when it was. */
        private fun noteDelete(db: Database, chat: ID16, deleteID: ID16?, through: Long): Boolean {
            val name = chat.uuidString
            val id = deleteID?.uuidString.orEmpty()
            val knewOne = db.fetchOne("SELECT 1 FROM chat_delete WHERE conversation = ? LIMIT 1", arguments(name)) { true } == true
            db.execute("INSERT OR IGNORE INTO chat_delete (conversation, delete_id, through) VALUES (?, ?, ?)", arguments(name, id, through))
            val isNew = id.isNotEmpty() && db.changesCount > 0 && knewOne
            db.execute("UPDATE chat_delete SET through = max(through, ?) WHERE conversation = ? AND delete_id = ?", arguments(through, name, id))
            return isNew
        }

        /** The name of a deletion begins with its time, so the oldest ones go. An older app gives none, and that says nothing of its time. A group of which something waits may still begin. */
        private fun forgetOldDeletes(db: Database) = db.execute(
            """
            DELETE FROM chat_delete WHERE (conversation, delete_id) IN (SELECT conversation, delete_id FROM chat_delete d
              WHERE NOT EXISTS (SELECT 1 FROM conversation c WHERE c.server_id = d.conversation)
                AND d.conversation NOT IN (SELECT conversation_server_id FROM held_commit UNION ALL SELECT conversation_server_id FROM held_envelope) ORDER BY delete_id = '' DESC, delete_id DESC LIMIT -1 OFFSET ${FixedChoices.messagesDeletionsNotHere})
            """,
        )

        /** What waits up to there would never show. No replay key stays of it: nobody has checked who sent it. */
        private fun dropWaiting(db: Database, chat: ID16, through: Long, wipes: () -> Unit) =
            HeldWords.drop(db, wipes, "conversation_server_id = ? AND seq <= ?", chat.uuidString, through)

        /** Up to where [chat] was deleted, 0 if it was not. */
        fun deletedThrough(db: Database, chat: ID16): Long = db.fetchOne(
            "SELECT max(coalesce((SELECT max(through) FROM chat_delete WHERE conversation = ?1), 0), coalesce((SELECT cleared_seq FROM conversation WHERE server_id = ?1), 0))", arguments(chat.uuidString),
        ) { it.long(0) }!!

        /** It leaves the list, but a group that was left stays one that was left. A request in it is refused, and an accept that is owed is not sent any more. */
        fun hide(db: Database, chat: Long) = db.execute(
            "UPDATE conversation SET state = ${ChatState.DELETED}, unread_count = 0, accept_owed = 0, accepted_contact_id = 0, accept_refused = 1 WHERE id = ? AND state IN (${ChatState.ACTIVE}, ${ChatState.REQUEST})",
            arguments(chat),
        )

        /** The envelope as its sender signed it, without padding: `H || body || sig`. */
        fun signed(p: EnvelopePlaintext): ByteArray = p.headerBytes + p.body + p.sig
    }
}
