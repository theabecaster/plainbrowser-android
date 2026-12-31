package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.messagesHeldCommitMaxAge
import com.plainbrowser.core.browsercore.messagesHeldEnvelopesPerConversation
import com.plainbrowser.core.browsercore.messagesWaitingBytesOfFriends
import com.plainbrowser.core.browsercore.messagesWaitingBytesOfStrangers
import com.plainbrowser.core.browsercore.messagesWaitingBytesPerAccount
import com.plainbrowser.core.browsercore.messagesWaitingGroupsOfFriends
import com.plainbrowser.core.browsercore.messagesWaitingGroupsOfStrangers
import com.plainbrowser.core.browsercore.messagesWaitingGroupsPerAccount
import com.plainbrowser.core.browsercore.messagesWaitingRowBytes
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.KeyState
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.arguments

/**
 * How much may wait, and for how long, in one transaction of the store. Nobody has checked what waits, so it is counted by the account that the server names: that of whoever sent
 * an envelope, and of whoever put this account into a group. Friends and the account's own phones share one room and strangers another, so nobody of one ever costs somebody of the other anything.
 * When a room is full, whoever would hold the most in it loses the newest.
 */
internal class StoreWaiting(private val db: Database, private val nowMs: Long) {
    // Envelopes

    /** Which envelopes have to go, by their ids, for one of [sender] with [size] bytes to wait. [behind]: the chat in which it waits for a commit. Null: it may not wait, and nobody loses anything for it. */
    fun roomFor(sender: ID16, size: Int, behind: ID16?): List<Long>? {
        val gone = roomFor(sender, size) ?: return null
        return if (behind == null) gone else gone + (placeIn(behind, sender, gone) ?: return null)
    }

    /**
     * Only so many wait for the commits of one [chat], since they are all looked at together. When it is full the rule of the rooms counts here too, by the number of each. The room of strangers
     * goes first for a friend: whoever holds the most of them loses the newest.
     */
    private fun placeIn(chat: ID16, sender: ID16, gone: List<Long>): List<Long>? {
        class Share(val account: String, val count: Long, val newest: Long, val isFriend: Boolean)
        val all = db.fetchAll(
            """
            SELECT e.sender_account, count(*), max(e.id), ${friend("e.sender_account")} FROM held_envelope e
            WHERE e.conversation_server_id = ? AND e.reason = ${StoreChains.BEHIND_COMMITS} AND e.id NOT IN (${gone.joinToString()}) GROUP BY e.sender_account
            """,
            arguments(chat.uuidString),
        ) { Share(it.text(0)!!, it.long(1), it.long(2), it.long(3) == 1L) }
        if (all.sumOf { it.count } < FixedChoices.messagesHeldEnvelopesPerConversation) return emptyList()
        val name = sender.uuidString
        val isFriend = isFriend(name)
        val strangers = all.filter { !it.isFriend }.takeIf { isFriend && it.isNotEmpty() }
        val held = (strangers ?: all.filter { it.isFriend == isFriend }).associateTo(HashMap()) { it.account to it.count }
        if (strangers == null) held[name] = (held[name] ?: 0) + 1
        val loser = loser(held, name)
        return if (loser == name) null else listOf(all.first { it.account == loser }.newest)
    }

    private fun roomFor(sender: ID16, size: Int): List<Long>? {
        val name = sender.uuidString
        val isFriend = isFriend(name)
        val held = db.fetchAll("SELECT b.account, b.bytes FROM android_held_by b WHERE ${friend("b.account")} = ?", arguments(if (isFriend) 1L else 0L)) { it.text(0)!! to it.long(1) }
            .toMap(HashMap())
        held[name] = (held[name] ?: 0) + size + FixedChoices.messagesWaitingRowBytes
        if (held.getValue(name) > FixedChoices.messagesWaitingBytesPerAccount) return null
        val newest = HashMap<String, Iterator<Pair<Long, Long>>>()
        val gone = ArrayList<Long>()
        while (held.values.sum() > if (isFriend) FixedChoices.messagesWaitingBytesOfFriends else FixedChoices.messagesWaitingBytesOfStrangers) {
            val loser = loser(held, name)
            if (loser == name) return null
            val rows = newest.getOrPut(loser) {
                db.fetchAll("SELECT id, length(plaintext) + ${FixedChoices.messagesWaitingRowBytes} FROM held_envelope WHERE sender_account = ? ORDER BY id DESC", arguments(loser)) { it.long(0) to it.long(1) }.iterator()
            }
            if (!rows.hasNext()) {
                // More is counted than is there. With the right numbers this cannot come again.
                countAnew(db)
                return roomFor(sender, size)
            }
            val (id, bytes) = rows.next()
            gone += id
            held[loser] = held.getValue(loser) - bytes
        }
        return gone
    }

    /** Envelopes that have waited too long. */
    fun old(): List<Pair<Long, ID16>> = db.fetchAll(
        """
        SELECT e.id, e.conversation_server_id FROM held_envelope e WHERE e.received_at < ?
          AND NOT ${isAsked("e", ENVELOPES)}
        """,
        arguments(oldest),
    ) { it.long(0) to ID16.parse(it.text(1)!!)!! }

    // Groups

    /**
     * The groups that wait without being here and have to go, now that [name] is one of them. A commit of such a group is stored only when the group was tried with it, so none is counted out that
     * could begin.
     */
    fun groupsTooMany(name: ID16): List<ID16> {
        class Group(val id: ID16, val by: String, val since: Long)
        // The other columns are of the line with the lowest id: the first commit that came is the one that put this account in.
        val all = db.fetchAll(
            "SELECT conversation_server_id, actor_account, min(id) FROM held_commit h WHERE NOT EXISTS (SELECT 1 FROM conversation c WHERE c.server_id = h.conversation_server_id) GROUP BY conversation_server_id",
        ) { Group(ID16.parse(it.text(0)!!)!!, it.text(1)!!, it.long(2)) }.sortedBy { it.since }
        val newcomer = all.firstOrNull { it.id == name }?.by ?: return emptyList()
        val isFriend = isFriend(newcomer)
        val held = all.groupBy { it.by }.filterKeys { isFriend(it) == isFriend }.mapValuesTo(HashMap()) { (_, theirs) -> theirs.toMutableList() }
        val gone = ArrayList<ID16>()
        held.getValue(newcomer).let { theirs -> if (theirs.size > FixedChoices.messagesWaitingGroupsPerAccount) return listOf(theirs.last().id) }
        while (held.values.sumOf { it.size } > if (isFriend) FixedChoices.messagesWaitingGroupsOfFriends else FixedChoices.messagesWaitingGroupsOfStrangers) {
            val loser = loser(held.mapValues { it.value.size.toLong() }, newcomer)
            val theirs = held.getValue(loser)
            if (loser == newcomer) return listOf(theirs.last().id)
            gone += theirs.removeLast().id
        }
        return gone
    }

    /** Chats with a commit that has waited too long. */
    fun oldChats(): List<ID16> =
        db.fetchAll("SELECT DISTINCT h.conversation_server_id FROM held_commit h WHERE h.received_at < ? AND NOT ${isAsked("h", COMMITS)}", arguments(oldest)) { ID16.parse(it.text(0)!!)!! }

    private val oldest get() = nowMs - FixedChoices.messagesHeldCommitMaxAge.inWholeMilliseconds

    /** What came when the clock was ahead has come now. It would wait for as long as the clock was wrong, and thirty days more. */
    fun forgetLaterTimes() {
        for (table in listOf("held_commit", "held_envelope")) db.execute("UPDATE $table SET received_at = ?1 WHERE received_at > ?1", arguments(nowMs))
    }

    /** A person is asked in some chat about a key that [row] waits for, and that may take as long as they like. */
    private fun isAsked(row: String, table: String) = """
        EXISTS (SELECT 1 FROM key_notice k JOIN contact p ON p.id = k.contact_id JOIN conversation a ON a.id = k.conversation_id
          WHERE k.accepted_at IS NULL AND p.key_state = ${KeyState.Changed.ordinal} AND a.state != ${ChatState.DELETED} AND (${waitsFor(row, table, "p.account_id")}))
    """.trim()

    // For whom a row waits

    /** The row [id] of [table] waits for the keys of [accounts]. [isAll]: for nobody else, since all that it needs was read. Else there may be more, and those that were found before stay. */
    fun note(table: String, id: Long, accounts: Set<ID16>, isAll: Boolean) {
        if (isAll) db.execute("DELETE FROM android_${table}_for WHERE held_id = ?", arguments(id))
        for (who in accounts) db.execute("INSERT OR IGNORE INTO android_${table}_for VALUES (?, ?)", arguments(id, who.uuidString))
    }

    /** Chats that may go on with a list of [account], or with a person's word about it. An envelope behind a commit that waits goes on with that one. */
    fun chatsWaitingFor(account: ID16): List<ID16> = db.fetchAll(
        """
        SELECT c.conversation_server_id FROM held_commit c WHERE ${waitsFor("c", COMMITS, "?1")}
        UNION SELECT e.conversation_server_id FROM held_envelope e WHERE (${waitsFor("e", ENVELOPES, "?1")})
          AND NOT EXISTS (SELECT 1 FROM held_commit h WHERE h.conversation_server_id = e.conversation_server_id) ORDER BY 1
        """,
        arguments(account.uuidString),
    ) { ID16.parse(it.text(0)!!)!! }

    // What did not open and shows once

    /** The one at [seq] did not open in [chat] either. False: there is no message yet that says so. */
    fun countUnopened(chat: ID16, seq: ULong): Boolean {
        db.execute("UPDATE android_unopened SET count = count + 1, last = max(last, ?) WHERE chat = ? AND message_id IS NOT NULL", arguments(seq.toLong(), chat.uuidString))
        return db.changesCount > 0
    }

    /** [message] says it for all that follow in [chat], and for those that were counted beside one that opened after all. */
    fun beginUnopened(chat: ID16, seq: ULong, message: Long) = db.execute(
        """
        INSERT INTO android_unopened VALUES (?, 1, ?, ?, ?)
        ON CONFLICT (chat) DO UPDATE SET count = count + 1, message_id = excluded.message_id, last = max(last, excluded.last), at = excluded.at
        """,
        arguments(chat.uuidString, message, seq.toLong(), nowMs),
    )

    private fun isFriend(account: String) =
        db.fetchOne("SELECT ${friend("?1")}", arguments(account)) { it.long(0) } == 1L

    companion object {
        /** Whether [account] is a friend. This account is one of its own ([enroll]). */
        private fun friend(account: String) = "EXISTS (SELECT 1 FROM contact f WHERE f.account_id = $account AND f.state = ${ContactState.FRIEND})"

        const val COMMITS = "held_commit"
        const val ENVELOPES = "held_envelope"

        /**
         * The one answer to whether [row] of [table] waits for the key of [account]: whoever sent an envelope, whom its own look found ([note]), and all that the commits wait for that wait in its chat,
         * since those go first. A commit has the time of a question about any present member too, whoever signed it: its age closes the group for good, and that must not happen while a person is still
         * asked about somebody in it.
         */
        private fun waitsFor(row: String, table: String, account: String): String {
            val itself = if (table == ENVELOPES) "$row.sender_account = $account OR $row.id IN (SELECT held_id FROM android_held_envelope_for WHERE account = $account) OR " else ""
            return itself + """
                $row.conversation_server_id IN (SELECT w.conversation_server_id FROM held_commit w
                  WHERE w.actor_account = $account OR w.id IN (SELECT held_id FROM android_held_commit_for WHERE account = $account)
                    OR EXISTS (SELECT 1 FROM conversation c JOIN member m ON m.conversation_id = c.id JOIN contact q ON q.id = m.contact_id
                      WHERE c.server_id = w.conversation_server_id AND m.left_version IS NULL AND q.account_id = $account))
            """.trim()
        }

        /** A person has said what they think of the key of [account]. All that waited for it waits from now on like any other: its age counts from here. */
        fun renew(db: Database, account: ID16, nowMs: Long) {
            for (table in listOf(COMMITS, ENVELOPES)) db.execute("UPDATE $table AS r SET received_at = ?1 WHERE ${waitsFor("r", table, "?2")}", arguments(nowMs, account.uuidString))
        }

        /** The bytes that each account holds, by what is there. */
        fun countAnew(db: Database) {
            db.execute("DELETE FROM android_held_by")
            db.execute("INSERT INTO android_held_by SELECT sender_account, sum(length(plaintext) + ${FixedChoices.messagesWaitingRowBytes}) FROM held_envelope GROUP BY sender_account")
        }

        /** [message] has its words now, or was taken back. The others that were counted beside it have no message until the next one that does not open. */
        fun opened(db: Database, message: Long) {
            db.execute("UPDATE android_unopened SET count = count - 1, message_id = NULL WHERE message_id = ?", arguments(message))
            if (db.changesCount > 0) db.execute("DELETE FROM android_unopened WHERE count = 0")
        }

        /**
         * [chat] is deleted up to [through], before its messages go: those that were counted up to there with it. Only the last place is known of them, so where some stand behind [through] the number
         * may say too many, never too few.
         */
        fun clear(db: Database, chat: ID16, through: Long) {
            db.execute("DELETE FROM android_unopened WHERE chat = ? AND last <= ?", arguments(chat.uuidString, through))
            db.execute(
                """
                UPDATE android_unopened SET count = min(count, last - ?1), message_id = (SELECT m.id FROM message m WHERE m.id = android_unopened.message_id AND m.seq > ?1)
                WHERE chat = ?2
                """,
                arguments(through, chat.uuidString),
            )
        }

        /** [count] more did not open that show nowhere: their chats are not here, or a reason for each would be too many. */
        fun countUnseen(db: Database, nowMs: Long, count: Long = 1) {
            if (count > 0) db.execute("INSERT INTO android_unopened VALUES ('', ?, NULL, 0, ?) ON CONFLICT (chat) DO UPDATE SET count = count + excluded.count, at = excluded.at", arguments(count, nowMs))
        }

        /** Who loses the newest when a room is full, by what each would hold with what [newcomer] brings: whoever holds the most. Who came last counts only among those who hold as much. */
        fun loser(shares: Map<String, Long>, newcomer: String): String = shares.maxWith(compareBy({ it.value }, { it.key == newcomer }, { it.key })).key
    }
}
