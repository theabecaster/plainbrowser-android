package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.messagesParkedEffectLife
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.arguments
import kotlin.time.Duration.Companion.days

/** What the list of chats shows of one, worked out from its messages (`bumpConversation`, `listTime` and `recountUnread` in `MessagesEngine+Apply.swift`). */
internal class StoreChat(private val db: Database, private val conversation: Long) {
    /** A message has its place at [seq]. One that the account has read up to already, on another device, is not unread. */
    fun landed(seq: Long, isUnread: Boolean) {
        db.execute(
            "UPDATE conversation SET unread_count = unread_count + CASE WHEN ?1 AND ?2 > read_seq THEN 1 ELSE 0 END, last_seq = max(last_seq, ?2) WHERE id = ?3",
            arguments(if (isUnread) 1L else 0L, seq, conversation),
        )
        date()
    }

    /**
     * Its time: that of the newest message that is there, by the server's order and clock, or of an own one still on its way. Lines about the group are no messages. With none, the time the
     * chat was made here, never that of a message that is gone.
     */
    fun date() = db.execute(
        """
        UPDATE conversation SET last_activity_at = coalesce(nullif(max(
          coalesce((SELECT coalesce(m.server_at, m.sent_at) FROM message m WHERE m.conversation_id = conversation.id AND m.sort_key < $ON_ITS_WAY AND m.kind != ${MessageKind.SYSTEM.stored}
            ORDER BY m.sort_key DESC LIMIT 1), 0),
          coalesce((SELECT max(m.sent_at) FROM message m WHERE m.conversation_id = conversation.id AND m.sort_key >= $ON_ITS_WAY AND m.kind != ${MessageKind.SYSTEM.stored}), 0)), 0), created_at)
        WHERE id = ?
        """,
        arguments(conversation),
    )

    fun recount() = db.execute(
        """
        UPDATE conversation SET unread_count = (SELECT count(*) FROM message m
          WHERE m.conversation_id = conversation.id AND m.counted = 1 AND m.state = ${MessageState.RECEIVED} AND m.seq > conversation.read_seq) WHERE id = ?
        """,
        arguments(conversation),
    )

    companion object {
        /** `message.sort_key` of an own message that has no place yet begins here. */
        const val ON_ITS_WAY = 1L shl 62
    }
}

/**
 * What proves to a moderator that somebody said it: the envelope as they signed it. It is kept for 30 days, for a report, and never of this account's own words
 * (docs/plan/05, M5.3; `message_evidence` and `reaction.evidence`).
 */
internal object StoreEvidence {
    fun until(nowMs: Long) = nowMs + 30.days.inWholeMilliseconds

    fun keep(db: Database, message: Long, e: Arrival, nowMs: Long) = db.execute(
        "INSERT INTO message_evidence (message_id, seq, author_device, evidence, keep_until) VALUES (?, ?, ?, ?, ?)",
        arguments(message, e.seq.toLong(), e.header.senderDevice.uuidString, StoreLedger.signed(e.plaintext), until(nowMs)),
    )

    /** What was kept for a report and what waits for a message that never came go when their time is over. True: something went. */
    fun dropOld(db: Database, nowMs: Long): Boolean = listOf(
        "DELETE FROM message_evidence WHERE keep_until <= ?" to nowMs,
        "UPDATE reaction SET evidence = NULL, keep_until = NULL WHERE keep_until <= ?" to nowMs,
        "DELETE FROM pending_effect WHERE parked_at < ?" to nowMs - FixedChoices.messagesParkedEffectLife.inWholeMilliseconds,
    ).map { (sql, time) ->
        db.execute(sql, arguments(time))
        db.changesCount > 0
    }.any { it }
}
