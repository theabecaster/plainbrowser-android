package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.messagesHistoryReseedWindow
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.MessagesRules
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.arguments

/** The public half of a prekey that the new device has published. */
class NewPrekey(val id: ByteArray, val key: ByteArray, val notBefore: Long, val notAfter: Long) {
    override fun toString() = "NewPrekey"
}

/** The device that the server has just taken into the account. */
class NewDevice(
    val account: ID16, val device: ID16,
    /** The SHA-256 of its public key. */
    val keyHash: ByteArray,
    val handle: String, val memberNumber: Long, val listVersion: Long, val prekeys: List<NewPrekey>,
    /** The account's key came by a scan: what this phone wrote before stays its own, and nothing of it goes up. */
    val hasJoinedKey: Boolean,
) {
    override fun toString() = "NewDevice"
}

/**
 * `outbox.last_error` of a message that the device before had sent without an answer. It is a word of its own, because `no_answer` goes again at the next connect.
 *
 * Whoever puts a row with one of these two words back "to be sealed" leaves the word there until the server has answered that client id (M5.4). It is all that says that the message may
 * have arrived, and the next [enroll] looks for it whatever the row's state is.
 */
internal const val MAY_HAVE_ARRIVED = "plain.may_have_arrived"

/**
 * Makes the store that of [new], in the caller's one transaction: an empty one, or one that this phone kept from an earlier device of the same account, whose key
 * is lost (docs/plan/05, MS-183). As the iPhone's `enroll`: a returning device keeps its history, its messages that were not sent and its drafts. What
 * belonged to the device that is gone goes, and what was sealed by it is sealed anew before it is sent. What had been taken in stays known.
 *
 * A message that the old device had sent without an answer may have arrived. It is "Not Delivered", with Retry, and never goes again by itself ([MAY_HAVE_ARRIVED]).
 * An edit, a reaction or an unsend does go again: it carries its old client id, does nothing twice, and nobody would see that it is missing.
 *
 * [wipes] is told when words went: the transaction has to be a [Write.WIPING] one then.
 *
 * @throws StoreOfAnotherAccount and nothing was written
 */
internal fun enroll(db: Database, new: NewDevice, nowMs: Long, wipes: () -> Unit) {
    val _ = StoreFolder.owner(db, new.account)
    val account = new.account.uuidString
    db.execute("INSERT INTO contact (account_id, updated_at) VALUES (?, ?) ON CONFLICT (account_id) DO NOTHING", arguments(account, nowMs))
    val contact = db.fetchOne("SELECT id FROM contact WHERE account_id = ?", arguments(account)) { it.long(0) }!!
    db.execute(
        """
        INSERT INTO account (id, account_id, device_id, device_key_hash, self_contact_id, handle, member_number, device_list_version, queue_committed, queue_acked, created_at)
        VALUES (1, ?, ?, ?, ?, ?, ?, ?, 0, 0, ?)
        ON CONFLICT (id) DO UPDATE SET device_id = excluded.device_id, device_key_hash = excluded.device_key_hash, self_contact_id = excluded.self_contact_id,
          handle = excluded.handle, member_number = excluded.member_number, device_list_version = excluded.device_list_version
        """,
        arguments(account, new.device.uuidString, new.keyHash, contact, new.handle, new.memberNumber, new.listVersion, nowMs),
    )
    // The queue's numbers begin again under the new device's id.
    QueuePlaces.beginAnew(db)
    db.execute("UPDATE contact SET handle = ?, state = 1 WHERE id = ?", arguments(new.handle, contact))
    // Kind 0 is a message. Its row: 1 "to be sealed", 2 "sealed and on its way", 3 "failed". The message itself: 0 "on its way", 2 "failed", and an unsent one goes on, so that its
    // unsend can follow it.
    db.execute(
        """
        UPDATE outbox SET state = 3, last_error = ? WHERE kind = 0 AND (state = 2 OR last_error IN ('no_answer', ?))
          AND message_id IN (SELECT id FROM message WHERE state IN (0, 2))
        """,
        arguments(MAY_HAVE_ARRIVED, MAY_HAVE_ARRIVED),
    )
    db.execute("UPDATE message SET state = 2 WHERE state = 0 AND id IN (SELECT message_id FROM outbox WHERE kind = 0 AND last_error = ?)", arguments(MAY_HAVE_ARRIVED))
    db.execute("UPDATE outbox SET bundle = NULL, state = 1 WHERE state = 2")
    db.execute("UPDATE outbox SET bundle = NULL WHERE bundle IS NOT NULL")
    HeldWords.drop(db, wipes, "1")
    db.execute("DELETE FROM held_commit")
    // The account's log is read from its start, and what this phone has is skipped there. It may also have lost what this phone knows: that goes up again.
    db.execute("DELETE FROM engine_value WHERE key IN ('history.cursor', 'history.floor')")
    db.execute("INSERT OR REPLACE INTO engine_value (key, value) VALUES ('history.resend-deletions', ?)", arguments(byteArrayOf(1)))
    if (new.hasJoinedKey) db.execute("DELETE FROM history_seed")
    else db.execute(
        "INSERT OR IGNORE INTO history_seed (message_id) SELECT id FROM message WHERE seq IS NOT NULL AND kind IN (0, 2, 5) AND server_at >= ?",
        arguments(nowMs - FixedChoices.messagesHistoryReseedWindow.inWholeMilliseconds),
    )
    db.execute("DELETE FROM own_prekey")
    for (each in new.prekeys) db.execute(
        "INSERT OR REPLACE INTO own_prekey (prekey_id, public_key, not_before, not_after, state, delete_by) VALUES (?, ?, ?, ?, 0, ?)",
        arguments(each.id, each.key, each.notBefore, each.notAfter, each.notAfter + MessagesRules.prekeyHardDeleteMs.toLong()),
    )
}
