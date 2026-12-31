package com.plainbrowser.engine.messages

import com.plainbrowser.core.messagescore.ByteReader
import com.plainbrowser.core.messagescore.ByteWriter
import com.plainbrowser.core.messagescore.CanonicalException
import com.plainbrowser.core.messagescore.ChangePrompt
import com.plainbrowser.core.messagescore.CheckedSignatures
import com.plainbrowser.core.messagescore.ContactTrust
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.JSONValue
import com.plainbrowser.core.messagescore.KeyState
import com.plainbrowser.core.messagescore.MessagesRefusal
import com.plainbrowser.core.messagescore.Place
import com.plainbrowser.core.messagescore.SignedDeviceList
import com.plainbrowser.core.messagescore.StoredPin
import com.plainbrowser.core.messagescore.StoredPinException
import com.plainbrowser.core.messagescore.StrictJSON
import com.plainbrowser.core.messagescore.TrustChoice
import com.plainbrowser.core.messagescore.TrustContext
import com.plainbrowser.core.messagescore.TrustDecision
import com.plainbrowser.core.messagescore.TrustEntry
import com.plainbrowser.core.messagescore.TrustEvent
import com.plainbrowser.core.messagescore.TrustMark
import com.plainbrowser.core.messagescore.TrustRule
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.arguments

/** The numbers of `contact.state`. */
internal object ContactState {
    const val FRIEND = 1L
    const val DELETED = 3L
}

/** Something signed as the store keeps it: its length, its bytes, then the signature. */
internal object SignedBlob {
    fun encode(signed: ByteArray, sig: ByteArray): ByteArray = ByteWriter(4 + signed.size + sig.size).apply { u32(signed.size.toUInt()); bytes(signed); bytes(sig) }.data

    /** Null when it is no such thing. */
    fun <T> decode(blob: ByteArray, read: (ByteArray, ByteArray) -> T): T? = try {
        val r = ByteReader(blob)
        val size = r.u32()
        if (size > r.remaining.toUInt()) null else read(r.bytes(size.toInt()), r.bytes(r.remaining))
    } catch (_: CanonicalException) {
        null
    }
}

/** The settings record of the account cannot be read. That is never "nobody checked this friend", so whatever asks it waits. */
internal class SettingsUnreadable : Exception()

/**
 * What this phone knows of the keys of other accounts and of its own, in one transaction of the store. Only this changes a pin, by [TrustRule]: it reads the pin and the account's record,
 * asks, and writes the pin with all that shows it (`MessagesEngine+TrustDecide.swift`). Nothing is kept in memory, so a transaction that is undone leaves nothing behind.
 */
internal class StorePins(private val db: Database, private val own: ID16, private val nowMs: Long) {
    fun contact(account: ID16): Long {
        db.execute("INSERT INTO contact (account_id, updated_at) VALUES (?, ?) ON CONFLICT (account_id) DO NOTHING", arguments(account.uuidString, nowMs))
        return db.fetchOne("SELECT id FROM contact WHERE account_id = ?", arguments(account.uuidString)) { it.long(0) }!!
    }

    private class Stored(val record: ByteArray?, val candidate: ByteArray?, val id: Long, val keyState: Long, val isDeleted: Boolean)

    private fun stored(account: ID16): Stored? =
        db.fetchOne("SELECT trust_record, candidate_list, id, key_state, state FROM contact WHERE account_id = ?", arguments(account.uuidString)) {
            Stored(it.blob(0), it.blob(1), it.long(2), it.long(3), it.long(4) == ContactState.DELETED)
        }

    /** Null: no list of this account ever came here. */
    fun pin(account: ID16): ContactTrust? = stored(account)?.let { pin(account, it) }

    private fun pin(account: ID16, from: Stored): ContactTrust? {
        if (from.record == null) return null
        try { return StoredPin.decode(from.record).takeIf { it.accountID == account } ?: throw StoredPinException() } catch (_: StoredPinException) {}
        // The record is damaged. The lists beside it are signed, so the pin is made again of them; a change that waits goes on waiting.
        val chain = db.fetchAll("SELECT list FROM contact_list WHERE contact_id = ? AND current_chain = 1 ORDER BY version", arguments(from.id)) { list(it.blob(0)!!) }.filterNotNull()
        val removed = db.fetchAll("SELECT device_id FROM contact_device WHERE contact_id = ? AND removed != 0", arguments(from.id)) { ID16.parse(it.text(0)!!) }.filterNotNull()
        val state = if (from.keyState == KeyState.Verified.ordinal.toLong()) KeyState.Verified else KeyState.Tofu
        var pin = try { StoredPin.ofChain(chain, state, removed.toSet()) } catch (_: StoredPinException) { return null }
        if (pin.accountID != account) return null
        if (from.keyState == KeyState.Changed.ordinal.toLong()) {
            from.candidate?.let(::list)?.let { pin = pin.offer(listOf(it), Place.Asked(0u)).pin }
            if (pin.state != KeyState.Changed) pin = pin.heldAsChanged()
        }
        return if (from.isDeleted) pin.markedDeleted() else pin
    }

    private fun list(blob: ByteArray) = SignedBlob.decode(blob, ::SignedDeviceList)

    fun noteHandle(account: ID16, handle: String) = db.execute("UPDATE contact SET handle = ?1 WHERE id = ?2 AND handle IS NOT ?1", arguments(handle, contact(account)))

    /** The account was deleted, whether there is a pin or not. */
    fun isDeleted(account: ID16) = stored(account)?.isDeleted == true

    /**
     * Decides about [event] and writes what comes of it. A decision with a [TrustDecision.need] wrote nothing: that is fetched outside of the transaction and handed in with the event.
     * @throws SettingsUnreadable and nothing was written
     */
    fun decide(account: ID16, event: TrustEvent, signed: CheckedSignatures = CheckedSignatures()): TrustDecision {
        val stored = stored(account)
        val before = stored?.let { pin(account, it) }
        val context = TrustContext(nowMs.toULong(), account == own, signed, { sharesActiveChat(account) }) { entry(account, isPersons = event is TrustEvent.Accept || event is TrustEvent.Code || event is TrustEvent.Add) }
        var decision = TrustRule.decide(before, event, context)
        if (decision.need != null) return decision
        // The mark came before there was a pin to bear it.
        if (stored?.isDeleted == true && decision.pin?.deleted == false) decision = decision.copy(pin = decision.pin?.markedDeleted())
        val pin = decision.pin
        if (pin != null && (pin != before || decision.notice != null)) write(pin, before, decision.notice)
        if (event is TrustEvent.Deleted && pin == null) db.execute("UPDATE contact SET state = ${ContactState.DELETED} WHERE id = ?", arguments(contact(account)))
        if (event is TrustEvent.Code && !decision.isStale && pin?.state == KeyState.Verified) {
            db.execute("UPDATE contact SET verified_at = ?, verified_method = 1 WHERE account_id = ? AND key_state = 1", arguments(nowMs, account.uuidString))
        }
        decision.choice?.let { TrustChoices.keep(db, account, it) }
        return decision
    }

    /**
     * What the account's record says of this friend, with this phone's choices that the server has not yet. [isPersons]: somebody has just decided here. That goes on without a record that
     * cannot be read, as if nobody had chosen before, which never replaces another phone's check. A list waits.
     */
    fun entry(account: ID16, isPersons: Boolean = false): TrustEntry? {
        val recorded = try { TrustChoices.recorded(db, account) } catch (error: SettingsUnreadable) { if (isPersons) null else throw error }
        return TrustChoices.appliedTo(recorded, db, account)
    }

    private fun sharesActiveChat(account: ID16) = db.fetchOne(
        """
        SELECT 1 FROM conversation c JOIN contact p ON p.account_id = ? WHERE c.state = ${ChatState.ACTIVE} AND ($SHARED) LIMIT 1
        """,
        arguments(account.uuidString),
    ) { true } == true

    /** The whole pin as it is read back, and beside it what lists and names are read from, with the lines that a change leaves in the chats. */
    private fun write(pin: ContactTrust, before: ContactTrust?, notice: TrustDecision.Notice?) {
        val contact = contact(pin.accountID)
        if (pin != before) {
            val state = pin.state.ordinal.toLong()
            val head = pin.head
            db.execute(
                """
                UPDATE contact SET account_key = ?1, key_state = ?2, device_list_version = ?3, device_list = ?4, candidate_list = ?5, trust_record = ?6,
                  state = CASE WHEN ?7 THEN ${ContactState.DELETED} ELSE state END, updated_at = ?8,
                  verified_at = CASE WHEN ?2 = 1 THEN verified_at END, verified_method = CASE WHEN ?2 = 1 THEN verified_method END
                WHERE id = ?9
                """,
                arguments(
                    pin.pinnedKey.raw, state, head.list.version.toLong(), SignedBlob.encode(head.dl, head.sig), pin.candidate?.head?.let { SignedBlob.encode(it.dl, it.sig) },
                    StoredPin.encode(pin), if (pin.deleted) 1L else 0L, nowMs, contact,
                ),
            )
            db.execute("DELETE FROM contact_list WHERE contact_id = ?", arguments(contact))
            for (list in pin.chain) db.execute(
                "INSERT OR REPLACE INTO contact_list (contact_id, list_hash, version, list, current_chain) VALUES (?, ?, ?, ?, 1)",
                arguments(contact, list.listHash.raw, list.list.version.toLong(), SignedBlob.encode(list.dl, list.sig)),
            )
            val live = head.list.deviceIDs
            for ((device, key) in pin.knownDevices) {
                val place = pin.removed[device]
                db.execute(
                    """
                    INSERT INTO contact_device (contact_id, device_id, signing_key, added_in, removed, removed_at_q, removal_learned_at) VALUES (?, ?, ?, 0, ?, ?, ?)
                    ON CONFLICT (contact_id, device_id) DO UPDATE SET signing_key = excluded.signing_key, removed = excluded.removed,
                      removed_at_q = excluded.removed_at_q, removal_learned_at = excluded.removal_learned_at
                    """,
                    arguments(
                        contact, device.uuidString, key.raw, if (device in live) 0L else 2L, (place as? Place.Row)?.q?.toLong(), (place as? Place.Asked)?.atMs?.toLong(),
                    ),
                )
            }
            // Records of the account's history that wait for this sender are read again.
            db.execute("UPDATE history_wait SET ready = 1 WHERE sender_account = ? AND ready = 0", arguments(pin.accountID.uuidString))
        }
        when {
            pin.state == KeyState.Changed -> noteChange(contact, pin.candidate?.prompt == ChangePrompt.DevicesChanged)
            before?.state == KeyState.Changed -> {
                // All that waited for this answer waits from now on like any other: its age counts from here, also that of what stands behind a commit of theirs.
                db.execute(
                    """
                    UPDATE held_commit SET received_at = ? WHERE conversation_server_id IN (
                      SELECT conversation_server_id FROM held_commit WHERE actor_account = ?
                      UNION SELECT c.server_id FROM conversation c JOIN member m ON m.conversation_id = c.id WHERE m.contact_id = ?)
                    """,
                    arguments(nowMs, pin.accountID.uuidString, contact),
                )
                db.execute(
                    "UPDATE key_notice SET accepted_at = ?, quiet = ? WHERE contact_id = ? AND accepted_at IS NULL",
                    arguments(nowMs, if (notice?.isQuiet == true) 1L else 0L, contact),
                )
            }
            notice != null -> db.execute(
                """
                INSERT INTO key_notice (conversation_id, contact_id, sort_key, at, devices, accepted_at, quiet)
                SELECT c.id, p.id, c.ingest_seq, ?, ?, ?, ? FROM conversation c JOIN contact p ON p.id = ? WHERE c.state = ${ChatState.ACTIVE} AND ($SHARED)
                """,
                arguments(nowMs, if (notice.isDevicesOnly) 1L else 0L, nowMs, if (notice.isQuiet) 1L else 0L, contact),
            )
        }
    }

    /** A chat is open since now, or somebody came into it: a change of a member that waited before has its line there too. */
    fun noteWaiting(chat: Long) {
        val changed = db.fetchAll(
            "SELECT p.id, p.account_id FROM contact p JOIN conversation c ON c.id = ? WHERE p.key_state = ${KeyState.Changed.ordinal} AND p.account_id != ? AND ($SHARED)", arguments(chat, own.uuidString),
        ) { it.long(0) to ID16.parse(it.text(1)!!)!! }
        for ((contact, account) in changed) noteChange(contact, pin(account)?.candidate?.prompt == ChangePrompt.DevicesChanged)
    }

    /** One waiting line in each chat with them, behind the last message there. A chat that has one keeps it, with the words of the change that waits now. */
    private fun noteChange(contact: Long, isOfDevices: Boolean) {
        val devices = if (isOfDevices) 1L else 0L
        db.execute("UPDATE key_notice SET devices = ?1 WHERE contact_id = ?2 AND accepted_at IS NULL AND devices != ?1", arguments(devices, contact))
        db.execute(
            """
            INSERT INTO key_notice (conversation_id, contact_id, sort_key, at, devices)
            SELECT c.id, p.id, max(c.ingest_seq, c.last_seq), ?, ? FROM conversation c JOIN contact p ON p.id = ? WHERE c.state = ${ChatState.ACTIVE} AND ($SHARED)
              AND NOT EXISTS (SELECT 1 FROM key_notice k WHERE k.conversation_id = c.id AND k.contact_id = p.id AND k.accepted_at IS NULL)
            """,
            arguments(nowMs, devices, contact),
        )
    }

    private companion object {
        /** The chat `c` is one with the contact `p`, now. */
        const val SHARED = "c.peer_contact_id = p.id OR EXISTS (SELECT 1 FROM member m WHERE m.conversation_id = c.id AND m.contact_id = p.id AND m.left_version IS NULL)"
    }
}

/**
 * The part of the account's settings record about friends' keys. The record itself, and what takes the kept choices to the server, are M5.6's: it reads
 * `settings.record` and `settings.trust`, and this is their one form.
 */
internal object TrustChoices {
    private const val RECORD = "settings.record"
    private const val PENDING = "settings.trust"

    /** The entry in the record that the server gave last. */
    fun recorded(db: Database, account: ID16): TrustEntry? {
        val record = json(db, RECORD) ?: return null
        if (record !is JSONValue.Object) throw SettingsUnreadable()
        return entry(record.member("trust")?.member(account.uuidString))
    }

    /** [entry] with the choices of this phone on it that the server has not yet, in their order. */
    fun appliedTo(entry: TrustEntry?, db: Database, account: ID16): TrustEntry? =
        pending(db).filter { it.member("account") == JSONValue.Text(account.uuidString) }.mapNotNull(::choice).fold(entry) { now, choice ->
            // What a phone took by itself says nothing new about a key that is there already, and somebody may have accepted that one.
            if (choice.mark == TrustMark.Auto && now?.key == choice.key) now else choice.appliedTo(now)
        }

    /** In the transaction that wrote what was chosen. */
    fun keep(db: Database, account: ID16, choice: TrustChoice) {
        val new = objectOf(
            "account" to JSONValue.Text(account.uuidString), "is" to json(TrustEntry(choice.key, choice.mark)),
            "basis" to (choice.basis?.let(::json) ?: JSONValue.Null), "repair" to JSONValue.Bool(choice.isRepair),
        )
        db.execute(
            "INSERT INTO engine_value (key, value) VALUES (?, ?) ON CONFLICT (key) DO UPDATE SET value = excluded.value",
            arguments(PENDING, JSONValue.Array(pending(db) + new).serialized()),
        )
    }

    /** Those that cannot be read are put aside: nobody can say what they were, and they must not keep the next ones from being stored. */
    private fun pending(db: Database): List<JSONValue> = (try { json(db, PENDING) } catch (_: SettingsUnreadable) { null } as? JSONValue.Array)?.items.orEmpty()

    private fun choice(value: JSONValue): TrustChoice? {
        val chosen = entry(value.member("is")) ?: return null
        return TrustChoice(chosen.key, chosen.mark, entry(value.member("basis")), value.member("repair") == JSONValue.Bool(true))
    }

    /** As the record has it: `verified` before `auto`, and neither is a key that a person accepted. Null for one that names no key. */
    private fun entry(value: JSONValue?): TrustEntry? {
        val key = (value?.member("key") as? JSONValue.Text)?.text ?: return null
        fun says(name: String) = value.member(name) == JSONValue.Bool(true)
        return TrustEntry(key, if (says("verified")) TrustMark.Checked else if (says("auto")) TrustMark.Auto else TrustMark.Accepted)
    }

    private fun json(entry: TrustEntry) = objectOf(
        "key" to JSONValue.Text(entry.key), "verified" to JSONValue.Bool(entry.mark == TrustMark.Checked), "auto" to JSONValue.Bool(entry.mark == TrustMark.Auto),
    )

    private fun objectOf(vararg members: Pair<String, JSONValue>) = JSONValue.Object(members.map { (name, value) -> JSONValue.Member(name, value) })

    private fun json(db: Database, key: String): JSONValue? {
        val bytes = db.fetchOne("SELECT value FROM engine_value WHERE key = ?", arguments(key)) { it.blob(0) } ?: return null
        return try { StrictJSON.parseWire(bytes) } catch (_: MessagesRefusal) { throw SettingsUnreadable() }
    }
}
