package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.messagesHeldCommitsPerConversation
import com.plainbrowser.core.messagescore.BootstrapKeys
import com.plainbrowser.core.messagescore.Commit
import com.plainbrowser.core.messagescore.CommitOp
import com.plainbrowser.core.messagescore.ContactTrust
import com.plainbrowser.core.messagescore.ConversationKind
import com.plainbrowser.core.messagescore.Envelope
import com.plainbrowser.core.messagescore.EnvelopeHeader
import com.plainbrowser.core.messagescore.EnvelopePlaintext
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.MemberRole
import com.plainbrowser.core.messagescore.MembershipChain
import com.plainbrowser.core.messagescore.Place
import com.plainbrowser.core.messagescore.QueueRowFields
import com.plainbrowser.core.messagescore.SignedCommit
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.DatabaseException
import com.plainbrowser.core.sqlite.Row
import com.plainbrowser.core.sqlite.arguments
import com.plainbrowser.core.sqlite.longOrNull
import com.plainbrowser.engine.messages.QueuePlaces.Companion.place

/** A commit row that waits for the key of whoever signed it. */
internal class HeldCommit(val id: Long, val place: Place.Row, val seq: ULong, val change: ByteArray)

/** An envelope that waits, with the place where it stood. */
internal class HeldEnvelope(val place: Place.Row, val seq: ULong, val plaintext: EnvelopePlaintext, val at: ULong, val isBehind: Boolean) {
    val chat get() = plaintext.header.conversationID
}

/** Envelopes that wait hold readable words, and this is the one way in which any of them goes: [drop] tells that the write has to be a [Write.WIPING] one. */
internal object HeldWords {
    fun drop(db: Database, wipes: () -> Unit, which: String, vararg values: Any?) {
        db.execute("DELETE FROM held_envelope WHERE $which", arguments(*values))
        if (db.changesCount > 0) wipes()
    }
}

/**
 * Who is in which chat, in one transaction of the store: the commits that count, the members that they name, and the commits that wait
 * (`saveChain`, `insertConversation` and `chain(of:)` in `MessagesEngine+Trust.swift`; the held ones in `+Receive.swift`). Nothing is kept in memory.
 * [wipes]: words or keys went, so the write has to be a [Write.WIPING] one. [frees]: something waits no longer.
 */
internal class StoreChains(
    private val db: Database, private val pins: StorePins, private val own: ID16, private val nowMs: Long, private val frees: () -> Unit = {}, private val wipes: () -> Unit,
) {
    class Conversation(val id: Long, val state: Long, val ingestSeq: ULong, val version: ULong) {
        /** "Can't verify this group.", for good. */
        val isUnverifiable get() = state == ChatState.UNVERIFIABLE
    }

    fun conversation(chat: ID16): Conversation? =
        db.fetchOne("SELECT id, state, ingest_seq, membership_version FROM conversation WHERE server_id = ?", arguments(chat.uuidString)) {
            Conversation(it.long(0), it.long(1), it.long(2).toULong(), it.long(3).toULong())
        }

    /** The commits of a chat as they are stored here. */
    sealed interface Stored {
        data object None : Stored
        /** They are there, and cannot be read now: a key is missing, or one of them is damaged. Nothing may be saved over them. */
        data object Unread : Stored
        class Here(val chain: MembershipChain) : Stored
    }

    /** The commits that are stored, for whoever looks for the devices that signed them. Null in place of one that does not read. */
    fun signed(chat: Conversation): List<Commit?> = commits(chat).map { it?.second?.commit }

    /** Whether each commit that is stored, read or not, is one of [commits]. */
    fun isIn(chat: Conversation, commits: List<MembershipChain.Fetched>): Boolean {
        val all = commits.map { it.commit.commitHash.raw.toList() }.toSet()
        return db.fetchAll("SELECT commit_hash FROM membership_change WHERE conversation_id = ?", arguments(chat.id)) { it.blob(0)!!.toList() }.all { it in all }
    }

    private fun commits(chat: Conversation): List<Triple<ULong, SignedCommit, Boolean>?> = db.fetchAll(
        "SELECT seq, change, received FROM membership_change WHERE conversation_id = ? ORDER BY version, seq", arguments(chat.id),
    ) { row -> SignedBlob.decode(row.blob(1)!!, ::SignedCommit)?.let { Triple(row.long(0).toULong(), it, row.long(2) == 1L) } }

    /** The chain as this phone checked and stored it, whole. None is ever left out: what is saved after it would lose that one. */
    fun chain(chat: Conversation): Stored {
        if (chat.isUnverifiable) return Stored.None
        val all = commits(chat)
        if (all.isEmpty()) return Stored.None
        val whole = all.filterNotNull()
        if (whole.size != all.size) return Stored.Unread
        return chain(chat, whole)?.let(Stored::Here) ?: Stored.Unread
    }

    private fun chain(chat: Conversation, all: List<Triple<ULong, SignedCommit, Boolean>>): MembershipChain? {
        val seen = HashMap<ID16, ContactTrust?>()
        fun pin(account: ID16) = seen.getOrPut(account) { pins.pin(account) }
        fun key(c: SignedCommit) = pin(c.commit.actorAccount)?.historicalDeviceKey(c.commit.actorDevice)
        val (received, others) = all.partition { it.third }
        val first = (received.firstOrNull() ?: others.first()).second
        val ahead = others.map { it.second }.drop(if (received.isEmpty()) 1 else 0)
        val made = if (first.commit.kind == ConversationKind.Dm || received.isEmpty()) {
            var made = MembershipChain.created(first, key(first) ?: return null) ?: return null
            for ((seq, commit) in received) made = made.applyCommitRow(commit, seq, key(commit) ?: return null).chain
            made
        } else {
            val (seq, last) = received.last()
            MembershipChain.bootstrap(received.map { MembershipChain.Fetched(it.first, it.second) }, last, seq, BootstrapKeys.stored(::pin)) ?: return null
        }
        val chain = made.withAhead(ahead, BootstrapKeys.stored(::pin)) ?: return null
        return chain.admit(chat.ingestSeq) ?: chain
    }

    /** Makes the chat, or gives one that was left or deleted its new beginning. [isBack]: this account came back in with it, so [state] counts in any case. */
    fun insert(chain: MembershipChain, state: Long, mutedUntil: ULong?, generation: ULong?, isBack: Boolean = false): Conversation {
        val isNew = conversation(chain.conversationID).let { it == null || it.state == ChatState.LEFT || it.state == ChatState.DELETED }
        val peer = if (chain.kind == ConversationKind.Dm) chain.receiveState.members.map { it.account }.firstOrNull { it != own } else null
        db.execute(
            """
            INSERT INTO conversation (server_id, kind, state, muted_until, request_generation, last_activity_at, created_at, peer_contact_id, cleared_seq) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?6, ?7, ?8)
            ON CONFLICT (server_id) DO UPDATE SET peer_contact_id = excluded.peer_contact_id
            """,
            arguments(
                chain.conversationID.uuidString, if (chain.kind == ConversationKind.Dm) 0L else 1L, state, mutedUntil?.toLong(), generation?.toLong(), nowMs, peer?.let(pins::contact),
                StoreLedger.deletedThrough(db, chain.conversationID),
            ),
        )
        val chat = conversation(chain.conversationID)!!
        save(chat, chain)
        if (isBack || isNew) enter(chat, state, cameIn(chain))
        return conversation(chain.conversationID)!!
    }

    /** The place of the commit that put this account where it is now. 0: it has none yet, or none here says so. */
    private fun cameIn(chain: MembershipChain): ULong =
        chain.receive.lastOrNull { (commit) -> commit.commit.let { it.op == CommitOp.Create && it.role(own) != null || it.op == CommitOp.Add && own in it.targets } }?.seq ?: 0uL

    /** This account is in [chat] since [seq], with [state]. A deletion covers whoever put it in before that place: then the chat stays gone until something is said after it. */
    private fun enter(chat: Conversation, state: Long, seq: ULong) {
        db.execute("UPDATE conversation SET state = ? WHERE id = ?", arguments(state, chat.id))
        if (seq in 1uL..StoreLedger.deletedThrough(db, ID16.parse(name(chat))!!).toULong()) StoreLedger.hide(db, chat.id)
    }

    private fun name(chat: Conversation) = db.fetchOne("SELECT server_id FROM conversation WHERE id = ?", arguments(chat.id)) { it.text(0)!! }!!

    /** What [chain] says from now on: its commits, its versions and its members. Commits that are new here are gone through one by one, whether their rows came or not. */
    fun save(chat: Conversation, chain: MembershipChain) {
        db.execute("DELETE FROM membership_change WHERE conversation_id = ?", arguments(chat.id))
        for ((entries, isReceived) in listOf(chain.receive to true, chain.ahead to false)) for (e in entries) db.execute(
            "INSERT OR REPLACE INTO membership_change (conversation_id, version, seq, received, actor_id, commit_hash, change) VALUES (?, ?, ?, ?, ?, ?, ?)",
            arguments(
                chat.id, e.state.version.toLong(), e.seq.toLong(),
                // One's own first commit has no place until its row comes.
                if (isReceived && e.seq > 0uL) 1L else 0L,
                pins.contact(e.commit.commit.actorAccount), e.hash.raw, SignedBlob.encode(e.commit.c, e.commit.sig),
            ),
        )
        db.execute("UPDATE conversation SET membership_version = ?, send_version = ? WHERE id = ?", arguments(chain.receiveState.version.toLong(), chain.sendState.version.toLong(), chat.id))
        val open = db.fetchAll("SELECT contact_id, role FROM member WHERE conversation_id = ? AND left_version IS NULL", arguments(chat.id)) { it.long(0) to it.long(1) }.toMap(HashMap())
        val contacts = HashMap<ID16, Long>()
        // A chat that is new here begins with its members of now.
        val new = if (chat.version == 0uL) emptyList() else chain.receive.map { it.state }.filter { it.version > chat.version }
        for (state in new.ifEmpty { listOf(chain.receiveState) }) {
            val version = state.version.toLong()
            val members = state.members.associate { contacts.getOrPut(it.account) { pins.contact(it.account) } to if (it.role == MemberRole.Admin) 1L else 0L }
            for (contact in open.keys - members.keys) {
                db.execute("UPDATE member SET left_version = ? WHERE conversation_id = ? AND contact_id = ? AND left_version IS NULL", arguments(version, chat.id, contact))
            }
            for ((contact, role) in members) {
                val was = open[contact]
                if (was == null) db.execute("INSERT OR REPLACE INTO member (conversation_id, contact_id, joined_version, role) VALUES (?, ?, ?, ?)", arguments(chat.id, contact, version, role))
                else if (was != role) db.execute("UPDATE member SET role = ? WHERE conversation_id = ? AND contact_id = ? AND left_version IS NULL", arguments(role, chat.id, contact))
            }
            open.clear()
            open += members
            if (state.role(own) == null) leave(chat)
        }
    }

    /** This account is out of [chat], as one of its commits says, or the server before that commit is here. The name and the photo of the group go. Nobody can accept or write there. */
    fun leave(chat: Conversation) {
        db.execute("UPDATE conversation SET state = ${ChatState.LEFT} WHERE id = ? AND state IN (${ChatState.ACTIVE}, ${ChatState.REQUEST})", arguments(chat.id))
        if (StoreNames(db, nowMs).forget(chat.id)) wipes()
    }

    /** This account is back in since [seq], by the hand of [adder]. One that a person left on this phone is held as deleted, and it comes back too. Null as [state]: it is out again already. */
    fun readmit(chat: Conversation, state: Long?, adder: ID16, seq: ULong) {
        if (state == null) leave(chat) else enter(chat, state, seq)
        db.execute("UPDATE conversation SET added_by_contact_id = ? WHERE id = ?", arguments(pins.contact(adder), chat.id))
    }

    /** Nothing is taken or sent there any more, and what waited there goes. */
    fun giveUp(chat: ID16) {
        db.execute("UPDATE conversation SET state = ${ChatState.UNVERIFIABLE} WHERE server_id = ?", arguments(chat.uuidString))
        dropHeld(chat)
    }

    fun admit(chat: Conversation, seq: ULong) = db.execute("UPDATE conversation SET ingest_seq = max(ingest_seq, ?) WHERE id = ?", arguments(seq.toLong(), chat.id))

    // Commits that wait

    fun hasHeld(chat: ID16) = db.fetchOne("SELECT 1 FROM held_commit WHERE conversation_server_id = ? LIMIT 1", arguments(chat.uuidString)) { true } == true

    /** [last] is the highest place that the chat has let in: a row at or below it is refused, as it would be now. [chat]: null while it is not here. */
    fun hold(commit: SignedCommit, q: ULong, seq: ULong, chat: Conversation?, last: ULong): Hold {
        val name = commit.commit.conversationID.uuidString
        val change = SignedBlob.encode(commit.c, commit.sig)
        if (seq <= last || db.fetchOne("SELECT 1 FROM held_commit WHERE conversation_server_id = ? AND (change = ? OR seq = ?)", arguments(name, change, seq.toLong())) { true } == true) return Hold.Old
        // A server that goes on sending what cannot be applied fills nothing here.
        if (db.fetchOne("SELECT count(*) FROM held_commit WHERE conversation_server_id = ?", arguments(name)) { it.long(0) }!! >= FixedChoices.messagesHeldCommitsPerConversation) return Hold.Full
        db.execute(
            "INSERT INTO held_commit (queue_number, seq, conversation_server_id, actor_account, change, received_at) VALUES (?, ?, ?, ?, ?, ?)",
            arguments(q.toLong(), seq.toLong(), name, commit.commit.actorAccount.uuidString, change, nowMs),
        )
        noteQueue("held_commit")
        if (chat != null) admit(chat, seq)
        return Hold.Kept
    }

    enum class Hold {
        Kept,
        /** Its place is not a new one, or it waits already. */
        Old,
        /** Too many wait, and the chat has to be given up. */
        Full,
    }

    /** Something waits, whatever it is. */
    fun isAnythingHeld() = db.fetchOne("SELECT EXISTS (SELECT 1 FROM held_commit) OR EXISTS (SELECT 1 FROM held_envelope)") { it.long(0) } == 1L

    /** There is something to try in [chat]: it is here, or a commit waits for it to begin. An envelope alone waits for that one. */
    fun canGoOn(chat: ID16) = hasHeld(chat) || conversation(chat) != null

    /** An envelope waits in [chat], whatever it waits for. */
    fun isWaiting(chat: ID16) = db.fetchOne("SELECT 1 FROM held_envelope WHERE conversation_server_id = ? LIMIT 1", arguments(chat.uuidString)) { true } == true

    /** Chats that go on with an answer of the server: a commit waits there, or an envelope behind one. */
    fun chatsWaiting(): List<ID16> = db.fetchAll(
        """
        SELECT conversation_server_id FROM held_commit UNION SELECT conversation_server_id FROM held_envelope e WHERE $BEHIND
          AND EXISTS (SELECT 1 FROM conversation c WHERE c.server_id = e.conversation_server_id AND c.state != ${ChatState.UNVERIFIABLE}) ORDER BY 1
        """,
    ) { ID16.parse(it.text(0)!!)!! }

    /** Envelopes that wait for a list or a person's word are looked at as those behind a commit are, once: what let them go on may have come and not run. */
    fun askAgain() = db.execute("UPDATE held_envelope SET reason = $BEHIND_COMMITS WHERE reason != $BEHIND_COMMITS")

    /** In the order of their places in the chat. The queue has the same one, unless the server mixed it while there was no chat. */
    fun held(chat: ID16): List<HeldCommit> =
        db.fetchAll("SELECT id, queue_number, ${queueOf("held_commit")}, seq, change FROM held_commit h WHERE conversation_server_id = ? ORDER BY seq", arguments(chat.uuidString)) {
            HeldCommit(it.long(0), it.placeOfRow(1), it.long(3).toULong(), it.blob(4)!!)
        }

    /** The row that was just put into [table] stands in the queue of now. */
    private fun noteQueue(table: String) = db.execute("INSERT INTO android_$table VALUES (last_insert_rowid(), ?)", arguments(QueuePlaces.beginning(db).toLong()))

    private fun queueOf(table: String) = "(SELECT beginning FROM android_$table WHERE held_id = h.id)"

    /** The number at [column] and the queue behind it. One without a queue is from before they were counted. */
    private fun Row.placeOfRow(column: Int) = Place.Row(place(column).toULong(), if (isNull(column + 1)) 0uL else place(column + 1).toULong())

    // Envelopes that wait

    /** What waits is not checked, so it says nothing of another chat. */
    fun isHeld(row: QueueRowFields) = db.fetchOne(
        "SELECT 1 FROM held_envelope WHERE conversation_server_id = ? AND sender_account = ? AND sender_device = ? AND client_id = ?",
        arguments(row.conversationID.uuidString, row.senderAccount.uuidString, row.senderDevice.uuidString, row.clientID.bytes),
    ) { true } == true

    /** One that does not wait yet ([isHeld]). [at]: the server's time of it. Returns its id. */
    fun hold(row: QueueRowFields, at: ULong, p: EnvelopePlaintext, reason: Int, chat: Conversation?): Long {
        db.execute(
            """
            INSERT INTO held_envelope (queue_number, seq, conversation_server_id, sender_account, sender_device, client_id, reason, plaintext, received_at, server_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """,
            arguments(
                row.q.toLong(), row.seq.toLong(), row.conversationID.uuidString, row.senderAccount.uuidString, row.senderDevice.uuidString, row.clientID.bytes, reason.toLong(),
                StoreLedger.signed(p), nowMs, at.toLong(),
            ),
        )
        noteQueue("held_envelope")
        if (chat != null) admit(chat, row.seq)
        return db.fetchOne("SELECT max(id) FROM held_envelope") { it.long(0) }!!.also { noteVersion(db, it, p.header.membershipVersion) }
    }

    /** One that waits, by what its [header] says. Null: what is stored of it is damaged. */
    class Waiting(val id: Long, val isBehind: Boolean, val header: EnvelopeHeader?)

    /** All that wait in [chat], in the order in which they came, if something can be said of them now. */
    fun waiting(chat: ID16): List<Waiting> {
        if (hasHeld(chat) || conversation(chat)?.isUnverifiable != false) return emptyList()
        return all(chat)
    }

    private fun all(chat: ID16) = db.fetchAll("SELECT $ENVELOPE, id, $BEHIND FROM held_envelope h WHERE conversation_server_id = ? ORDER BY id", arguments(chat.uuidString)) { row ->
        Waiting(row.long(6), row.long(7) == 1L, row.envelope()?.plaintext?.header)
    }

    /** Whether one that waits behind commits in [chat] names a version above [version]. What waits for a list or a person was judged by all commits that the server has. */
    fun isNamedAbove(version: ULong, chat: ID16) = db.fetchOne(
        "SELECT 1 FROM android_held_envelope_version v JOIN held_envelope h ON h.id = v.held_id WHERE v.chat = ? AND v.version > ? AND h.$BEHIND LIMIT 1", arguments(chat.uuidString, version.toLong()),
    ) { true } == true

    /** All that wait in [chat], whatever they wait for. */
    fun heldIn(chat: ID16): List<Long> = db.fetchAll("SELECT id FROM held_envelope WHERE conversation_server_id = ? ORDER BY id", arguments(chat.uuidString)) { it.long(0) }

    /** Null: it is gone meanwhile, is damaged, or waits behind a commit again. */
    fun envelope(id: Long): HeldEnvelope? = anyEnvelope(id)?.takeUnless { hasHeld(it.chat) }

    /** The same, whatever its chat waits for. */
    fun anyEnvelope(id: Long): HeldEnvelope? = db.fetchAll("SELECT $ENVELOPE FROM held_envelope h WHERE id = ?", arguments(id)) { it.envelope() }.singleOrNull()

    /** The one reader of what waits. Null: its bytes are damaged, and stay so. An error of the store is none of the bytes, and is thrown. */
    private fun Row.envelope(): HeldEnvelope? = try {
        val p = parse(blob(3)!!)
        HeldEnvelope(placeOfRow(0), long(2).toULong(), p, longOrNull(4)?.toULong() ?: p.header.senderTs, isBehind = long(5) == BEHIND_COMMITS.toLong())
    } catch (error: Exception) {
        if (error is DatabaseException) throw error
        null
    }

    /** What it waits for now: [BEHIND_COMMITS] is asked for when its chat has its turn, [UNKNOWN_DEVICE] at a start and when a list comes. */
    fun setReason(id: Long, reason: Int) = db.execute("UPDATE held_envelope SET reason = ? WHERE id = ?", arguments(reason.toLong(), id))

    /** [isHere]: its words are a message now. They may stay in the files as long as that does, and whatever deletes it wipes the files. */
    fun releaseEnvelope(id: Long, isHere: Boolean = false) {
        HeldWords.drop(db, if (isHere) ({}) else wipes, "id = ?", id)
        frees()
    }

    fun release(held: HeldCommit) {
        db.execute("DELETE FROM held_commit WHERE id = ?", arguments(held.id))
        frees()
    }

    /**
     * No commit waits in [chat] any more. One that is here is closed, and keeps nothing that waits. In one that never began the envelopes are those of whoever sent them: they have their own limits
     * and their own age, and open if it begins after all.
     */
    fun dropHeld(chat: ID16) {
        val name = chat.uuidString
        db.execute("DELETE FROM held_commit WHERE conversation_server_id = ?", arguments(name))
        if (conversation(chat) != null) HeldWords.drop(db, wipes, "conversation_server_id = ?", name)
        frees()
    }

    companion object {
        private fun parse(signed: ByteArray) = Envelope.parse(signed.copyOf(Envelope.bucket(signed.size, resend = true)!!))

        /** The version that the envelope [signed] of a row names. Null: its bytes are damaged. */
        fun version(signed: ByteArray): ULong? = try { parse(signed).header.membershipVersion } catch (_: Exception) { null }

        /** The envelope [id] waits and names [version]. One above all that the store can count names more than any chat has. */
        fun noteVersion(db: Database, id: Long, version: ULong) = db.execute(
            "INSERT INTO android_held_envelope_version SELECT id, conversation_server_id, ? FROM held_envelope WHERE id = ?", arguments(minOf(version, Long.MAX_VALUE.toULong()).toLong(), id),
        )

        /** `held_envelope.reason`: no list here names the device that signed it. */
        const val UNKNOWN_DEVICE = 0
        /** Its sender's key has changed, and a person has to say whether they accept it. */
        const val CHANGED_KEY = 1
        /** Something that the server has is missing: a commit of its chat, whoever signed one, or the list of whoever sent it. */
        const val BEHIND_COMMITS = 2
        const val BEHIND = "reason = $BEHIND_COMMITS"
        /** The columns that [envelope] reads, of `held_envelope h`. */
        private const val ENVELOPE = "queue_number, (SELECT beginning FROM android_held_envelope WHERE held_id = h.id), seq, plaintext, server_at, reason"
    }
}
