package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.messagesWaitingPause
import com.plainbrowser.core.browsercore.messagesWaitingTries
import com.plainbrowser.core.messagescore.AcceptMark
import com.plainbrowser.core.messagescore.AcceptProof
import com.plainbrowser.core.messagescore.AcceptRules
import com.plainbrowser.core.messagescore.AcceptVerdict
import com.plainbrowser.core.messagescore.BodyReader
import com.plainbrowser.core.messagescore.BootstrapKeys
import com.plainbrowser.core.messagescore.Bytes32
import com.plainbrowser.core.messagescore.Commit
import com.plainbrowser.core.messagescore.CommitOp
import com.plainbrowser.core.messagescore.CommitRowOutcome
import com.plainbrowser.core.messagescore.ContactTrust
import com.plainbrowser.core.messagescore.ConversationAnswer
import com.plainbrowser.core.messagescore.ConversationKind
import com.plainbrowser.core.messagescore.ConversationState
import com.plainbrowser.core.messagescore.CurrentKeys
import com.plainbrowser.core.messagescore.Envelope
import com.plainbrowser.core.messagescore.EnvelopeClass
import com.plainbrowser.core.messagescore.EnvelopeHeader
import com.plainbrowser.core.messagescore.EnvelopePlaintext
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.Identifiers
import com.plainbrowser.core.messagescore.KeyState
import com.plainbrowser.core.messagescore.MembershipChain
import com.plainbrowser.core.messagescore.MembershipVerdict
import com.plainbrowser.core.messagescore.MessagesRefusal
import com.plainbrowser.core.messagescore.OpenFailure
import com.plainbrowser.core.messagescore.OpenOutcome
import com.plainbrowser.core.messagescore.OpenedEnvelope
import com.plainbrowser.core.messagescore.Opening
import com.plainbrowser.core.messagescore.OpeningContext
import com.plainbrowser.core.messagescore.OwnIdentity
import com.plainbrowser.core.messagescore.Place
import com.plainbrowser.core.messagescore.QueuePlace
import com.plainbrowser.core.messagescore.QueueRow
import com.plainbrowser.core.messagescore.QueueRowFields
import com.plainbrowser.core.messagescore.ReplayKey
import com.plainbrowser.core.messagescore.SenderDevice
import com.plainbrowser.core.messagescore.SignedCommit
import com.plainbrowser.core.messagescore.StrictJSON
import com.plainbrowser.core.messagescore.TrustEvent
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.arguments
import com.plainbrowser.core.storage.SecretRead
import kotlin.time.Duration

/** What a row changed that others act on, told once it is on the disk. */
internal sealed class RowNews {
    final override fun toString(): String = javaClass.simpleName

    /** Devices of [account] are new here: a friend's hear this account's name and its groups', one's own get the groups' photos. */
    data class NewDevices(val account: ID16) : RowNews()
    data class AccountGone(val account: ID16) : RowNews()
    /** The state of a chat, or that it is quiet. [isCleared]: all in it is gone. */
    data class Chat(val chat: ID16, val isCleared: Boolean) : RowNews()
    /** The other one accepted this account's request. */
    data class Accepted(val chat: ID16) : RowNews()
    data class Block(val account: ID16, val isBlocked: Boolean) : RowNews()
    /** A chat that this phone did not have. */
    data class NewChat(val chat: ID16) : RowNews()
    /** Somebody else's message is in [chat]: they hear that it is here, and what they were typing is done. */
    data class Landed(val chat: ID16, val from: ID16, val message: ID16, val seq: ULong) : RowNews()
    /** Something else changed in [chat]. */
    data class Changed(val chat: ID16) : RowNews()
    /** This account's photo did not go to [chat], and somebody there has spoken: it may go now. */
    data class PhotoOwed(val chat: ID16) : RowNews()
    /** [from] says that they scanned the code [nonce] of this phone. */
    data class Scanned(val chat: ID16, val from: ID16, val nonce: String) : RowNews()
    /** Another phone of the account has given it a new name. */
    data object OwnName : RowNews()
    /** [commit] counts from now on. Null: its chat cannot be verified any more. */
    data class Members(val chat: ID16, val commit: SignedCommit?) : RowNews()
    /** The first commit of a chat made none. [isComplete]: all that it needed was there, and it does not hold. Otherwise the server knows no such chat, or something of it could not be had in all the time that a commit waits. */
    data class Dropped(val chat: ID16, val isComplete: Boolean) : RowNews()
}

/**
 * What came for this device, opened with its own keys. Null: it does not open, now or later. It throws when the key cannot be read now, and the row waits.
 */
internal fun interface EnvelopeOpener { suspend fun open(row: QueueRow.Envelope): EnvelopePlaintext? }

/** The phone may be locked, or its Keystore failed. It is asked again with the next reading. */
internal class KeyNotReadable : Exception("a key cannot be read now")

/** With the prekeys of [custody]. [isExpected]: this device has published that one. */
internal class OwnPrekeys(private val own: OwnIdentity, private val custody: KeyCustody, private val isExpected: suspend (ID16) -> Boolean) : EnvelopeOpener {
    override suspend fun open(row: QueueRow.Envelope): EnvelopePlaintext? {
        val (id, sealed) = try { row.prekey() to row.sealed() } catch (_: MessagesRefusal) { return null }
        return when (val key = custody.prekey(id, isExpected(id))) {
            is SecretRead.Present -> key.value.use { prekey ->
                try { Envelope.open(sealed, prekey, own.account, own.device) } catch (_: MessagesRefusal) { null }
            }
            // Its message is lost, as the key is.
            is SecretRead.Absent, is SecretRead.Lost -> null
            is SecretRead.Unavailable -> throw KeyNotReadable()
        }
    }
}

/**
 * What the server says of accounts and chats, the commits of their members, and what people send (docs/plan/05, MS-048, 203 and 205; `handle` in `MessagesEngine+Receive.swift`). The
 * server's own word is never enough to take a chat's history away or to let somebody in: that needs what the people signed.
 */
internal class ServerRows(
    private val own: OwnIdentity, private val bodies: BodyReader, private val mark: AcceptMark, private val opener: EnvelopeOpener,
    pause: Duration = FixedChoices.messagesWaitingPause, private val news: suspend (RowNews) -> Unit,
) : RowWorks {
    private val account get() = own.account

    val attempts = Attempts(pause)

    override suspend fun of(row: QueueRow): RowWork = when (row) {
        is QueueRow.Envelope -> opener.open(row).let { p -> work({ lost(row.fields, row.at) }) { envelope(row, p) } }
        is QueueRow.Unreadable -> row.message.let { message -> if (message == null) PASS else work { lost(message, row.at) } }
        is QueueRow.DeviceList -> {
            val list = orNull(row::signed)?.takeIf { it.list.accountID == row.accountID }
            if (list == null) PASS else work {
                val before = pins.pin(row.accountID)?.head?.list?.deviceIDs.orEmpty()
                facts.takeIn(pins, now, goesOn = true)
                val _ = facts.decide(pins, row.accountID, list.listHash) { TrustEvent.NewList(list, Place.Row(row.q, beginning), it) }
                val after = pins.pin(row.accountID)?.head?.list?.deviceIDs.orEmpty()
                if (before.isNotEmpty() && !before.containsAll(after)) tell(RowNews.NewDevices(row.accountID))
                goOn(row.accountID)
            }
        }
        is QueueRow.AccountDeleted -> work {
            val _ = pins.decide(row.accountID, TrustEvent.Deleted(null))
            tell(RowNews.AccountGone(row.accountID))
        }
        is QueueRow.State -> work { state(row) }
        is QueueRow.RequestAccepted -> work { accepted(row) }
        is QueueRow.Block -> work { block(row) }
        is QueueRow.Commit -> {
            val commit = orNull(row::signed)?.takeIf { it.commit.conversationID == row.conversationID }
            if (commit == null) PASS else work { commit(row, commit) }
        }
        is QueueRow.Void, is QueueRow.Unknown -> PASS
    }

    private var isSwept = false
    /** Who holds how much of what waits was counted by what is there, and that is on the disk. */
    private var isCounted = false

    /** What has been kept too long. A commit that waits is none of it: what lets it go on may be in the queue. */
    override fun atStart(): RowWork? {
        attempts.drainBegins()
        return if (isSwept) null else work {
            if (StoreEvidence.dropOld(db, now)) batch.wipes = true
            count()
            batch.afterwards { isSwept = true }
        }
    }

    override fun atHead(isAll: Boolean): RowWork = work {
        if (chains.isAnythingHeld()) {
            waiting.forgetLaterTimes()
            tryAll(isAll)
            // What lets it go on may have come meanwhile, so its age counts only after it was tried.
            if (waiting.oldChats().isNotEmpty() || waiting.old().isNotEmpty()) batch.then(work { dropOld() })
        }
        if (isAll) {
            for (chat in db.fetchAll("SELECT DISTINCT conversation_id FROM pending_effect") { it.long(0) }) batch.then(work { ledger(chat) { applyBesidePlaceholders() } })
        }
    }

    /** A person has accepted the new key of [account]: what waited for that goes on. Whoever stores the answer runs this right after it ([QueueDrain.goOn]): else it waits for its next turn. */
    fun afterAccept(account: ID16): RowWork = work { goOn(account) }

    /**
     * [refused]: what stays of the row when it is refused for good, and [dropped] when the store takes not even that. They ask nothing. [attempt]: the one that this is a step of.
     */
    private fun work(
        refused: (Turn.() -> Unit)? = null, dropped: Turn.() -> Unit = {}, attempt: Attempts.Attempt? = null, facts: RowFacts = RowFacts(), does: Turn.() -> Unit,
    ): RowWork = object : RowWork {
        override fun store(batch: QueueBatch): Errand? {
            attempt?.runs(batch.nowMs)
            return try { Turn(batch, facts, attempt).runs(does); null } catch (missing: Missing) { missing.errand }
        }
        override fun refused(batch: QueueBatch) { refused?.let { Turn(batch, RowFacts(), attempt).runs(it) } }
        override fun dropped(batch: QueueBatch) = Turn(batch, RowFacts(), attempt).runs(dropped)
        override fun ended(how: WorkEnd) {
            // Refused, and nothing was to become of it: then nothing is known.
            attempt?.ends(isDecided = how == WorkEnd.Stored || how == WorkEnd.Answered || how == WorkEnd.Refused && refused != null)
        }
    }

    /** A commit was taken in. [back]: this account came back into the group with it, or with one that was fetched before it. */
    private class Moved(val chain: MembershipChain, val outcome: CommitRowOutcome, val back: Back?)
    /** [state] null: and it is out again. */
    private class Back(val state: Long?, val adder: ID16, val seq: ULong)

    /** One envelope as it is filed when it does not open. */
    private class Sent(val chat: ID16, val sender: ID16, val device: ID16, val clientID: ID16, val seq: ULong, val at: ULong, val isMessage: Boolean) {
        constructor(f: QueueRowFields, at: ULong) : this(f.conversationID, f.senderAccount, f.senderDevice, f.clientID, f.seq, at, f.envelopeClass == EnvelopeClass.Message)
        constructor(held: HeldEnvelope) : this(held.plaintext.header, held.seq, held.at)
        private constructor(h: EnvelopeHeader, seq: ULong, at: ULong) : this(h.conversationID, h.senderAccount, h.senderDevice, h.clientID, seq, at, h.envelopeClass == EnvelopeClass.Message)
    }

    /** How this account stands to a group after the last commit that the server has. */
    private enum class Standing {
        In, Out,
        /** One of the later commits, or the list of who signed it, is nothing that can be had. */
        Unread,
        /** They are all here, and do not hold. */
        Wrong,
    }

    private enum class End { /** Its words are a message now. */ Here, Gone, Waits }

    /** What became of a chat whose first commit was tried. */
    private enum class Beginning {
        Here,
        /** All was read, and there is none for this account. */
        None,
        /** The server knows none. */
        Unknown,
        /** Something of it is there and cannot be read or checked now. A later version of Plain may read it. */
        Waits,
        /** All is here, and does not hold. */
        Wrong,
    }

    /** One try to store one row, or one step of an [attempt]. */
    private inner class Turn(val batch: QueueBatch, val facts: RowFacts, val attempt: Attempts.Attempt?) {
        val db: Database get() = batch.db
        val now get() = batch.nowMs
        val pins = StorePins(db, account, now)
        /** Something waits no longer. */
        private var isLess = false
        private val woken = HashSet<ID16>()
        val chains = StoreChains(db, pins, account, now, { isLess = true }) { batch.wipes = true }
        val waiting = StoreWaiting(db, now)

        fun runs(what: Turn.() -> Unit) {
            what()
            // The one place where a chat is forgotten: nobody asks for the turn of one where nothing waits.
            if (isLess) (attempts.chats + woken).filter { !chains.hasHeld(it) && !chains.isWaiting(it) }.let { over -> batch.afterwards { attempts.forget(over) } }
        }

        /** Who holds how much is counted once in each process, in the first transaction that needs it or before. */
        fun count() {
            if (isCounted || batch.isCounted) return
            StoreWaiting.countAnew(db)
            batch.isCounted = true
            batch.afterwards { isCounted = true }
        }

        /** Whose key the row waits for that this turn looks at. */
        private val missed = HashSet<ID16>()
        /** Whether the row was judged on all commits that it needs. Null, and so no: not one of them was looked at. */
        private var sawAll: Boolean? = null

        /** Commits that the row needs were looked at, and [missed] has those of their signers that it waits for. [isAll]: none of these commits is missing. */
        private fun looked(isAll: Boolean) { sawAll = sawAll != false && isAll }

        /** The one place that says for whom a row waits. Only when it was judged on all that it needs does that take the place of what was found before. Else it is added to it. */
        private fun note(table: String, id: Long) = waiting.note(table, id, missed, isAll = sawAll == true)

        /** Something is missing because a page did not come, by [error]. A row stays in the queue for it. What waits already has had its turn with this answer, unless nobody answers anything now. */
        private fun stop(error: ServerError) { if (attempt == null || error.isOfAll) throw error }

        /** Whether [all] has every commit above [after] up to [through]. */
        private fun hasAll(all: Commits, after: ULong, through: ULong): Boolean = all.hasAll(after, through).also { if (!it) all.error?.let(::stop) }

        /** Which queue the rows of now are in. */
        val beginning by lazy { QueuePlaces.beginning(db) }

        fun tell(what: RowNews) = batch.afterwards { news(what) }

        /**
         * Unsigned, so it never takes away what a person has: `deleted` clears only a request that another phone of the account deleted, and a chat that was accepted is made a request again
         * only while it is empty and was never answered. The deletion of a whole chat comes signed, as a `sync`.
         */
        fun state(row: QueueRow.State) {
            val chat = chains.conversation(row.conversationID) ?: return
            val isOpen = chat.state == ChatState.REQUEST || chat.state == ChatState.DELETED
            val next = when (row.state) {
                ConversationState.Accepted -> ChatState.ACTIVE
                ConversationState.Request -> ChatState.REQUEST
                ConversationState.Deleted -> ChatState.DELETED
            }
            val moves = isOpen || next == ChatState.REQUEST && chat.state == ChatState.ACTIVE && isNeverAnswered(chat.id)
            if (moves) {
                db.execute("UPDATE conversation SET state = ? WHERE id = ?", arguments(next, chat.id))
                // Another request than the one that a person accepted here.
                if (next == ChatState.REQUEST && chat.state != ChatState.REQUEST) db.execute("UPDATE conversation SET accept_owed = 0 WHERE id = ?", arguments(chat.id))
                // Refused on another phone is refused here.
                if (next == ChatState.DELETED) db.execute("UPDATE conversation SET accept_owed = 0, accepted_contact_id = 0, accept_refused = 1 WHERE id = ?", arguments(chat.id))
                pins.noteWaiting(chat.id)
            }
            db.execute(
                "UPDATE conversation SET muted_until = ?, request_generation = coalesce(?, request_generation) WHERE id = ?",
                arguments(row.mutedUntil?.toLong(), row.generation?.toLong(), chat.id),
            )
            val clears = moves && next == ChatState.DELETED
            if (clears) {
                ledger(chat.id) { clearAll() }
            }
            tell(RowNews.Chat(row.conversationID, clears))
        }

        /** The server says "accepted" of a chat that somebody else began, until its first message comes. */
        private fun isNeverAnswered(chat: Long) = db.fetchOne(
            """
            SELECT 1 FROM conversation c JOIN contact p ON p.id = c.peer_contact_id
            WHERE c.id = ? AND c.kind = 0 AND p.state != ${ContactState.FRIEND} AND NOT EXISTS (SELECT 1 FROM message m WHERE m.conversation_id = c.id)
            """,
            arguments(chat),
        ) { true } == true

        fun block(row: QueueRow.Block) {
            val who = row.accountID.uuidString
            if (row.blocked) {
                db.execute("INSERT OR IGNORE INTO block (account_id, blocked_at) VALUES (?, ?)", arguments(who, now))
                db.execute("UPDATE conversation SET accept_owed = 0 WHERE accept_owed != 0 AND kind = 0 AND peer_contact_id IN (SELECT id FROM contact WHERE account_id = ?)", arguments(who))
            } else {
                db.execute("DELETE FROM block WHERE account_id = ?", arguments(who))
            }
            tell(RowNews.Block(row.accountID, row.blocked))
        }

        fun accepted(row: QueueRow.RequestAccepted) {
            facts.takeIn(pins, now, goesOn = false)
            val peer = row.accountID
            if (peer == account || Identifiers.dmConversationID(account, peer) != row.conversationID) return
            val chat = chains.conversation(row.conversationID)
            val verdict = judge(row.proof, row.conversationID, (chat?.let(::chain) as? StoreChains.Stored.Here)?.chain?.receive?.first()?.commit, peer)
            if (!verdict.isAccept(mark) || chat == null) return
            if (StoredAccepts(db, now).note(chat.id, isProven = verdict == AcceptVerdict.Proven, mark)) tell(RowNews.Accepted(row.conversationID))
        }

        /** Looks for the device that signed in all lists of [peer] before it says no. */
        private fun judge(proof: AcceptProof?, chat: ID16, create: SignedCommit?, peer: ID16): AcceptVerdict {
            fun verdict() = AcceptRules.judge(proof, chat, create, account, peer, now.toULong(), pins.pin(peer))
            if (verdict() == AcceptVerdict.UnknownDevice) facts.needDevices(listOf(peer))
            if (verdict() == AcceptVerdict.UnknownDevice) earlier(peer)
            return verdict()
        }

        /** The lists before the first one here, for what was signed long ago. False: they do not lead to it, or the server does not say them. */
        private fun earlier(account: ID16): Boolean {
            val pin = pins.pin(account) ?: return false
            val first = first(pin)
            val lists = facts.history(account, upTo = first - 1uL) ?: return false
            if (lists.none { it.list.version < first }) return true
            return !pins.decide(account, TrustEvent.EarlierLists(lists)).isStale
        }

        /** The version of the first list that is here. */
        private fun first(pin: ContactTrust) = (pin.history.firstOrNull() ?: pin.chain[0]).list.version

        fun commit(row: QueueRow.Commit, commit: SignedCommit) {
            facts.takeIn(pins, now, goesOn = false)
            val chat = chains.conversation(row.conversationID)
            if (chat != null && chat.isUnverifiable) return
            val stored = chat?.let(::chain) ?: StoreChains.Stored.None
            if (chat == null || stored !is StoreChains.Stored.Here) {
                val isFirst = chat == null && !chains.hasHeld(row.conversationID)
                if (hold(row, commit, chat, chat?.ingestSeq ?: 0uL)) decide(row.conversationID, chat.takeIf { stored == StoreChains.Stored.Unread }, isFirst)
                return
            }
            val chain = stored.chain
            // What stands behind one that waits, waits with it.
            val isBehind = chains.hasHeld(row.conversationID)
            val moved = if (isBehind) null else apply(chain, commit, row.seq, Place.Row(row.q, beginning), isHeld = false)
            if (moved == null) {
                if (hold(row, commit, chat, chain.lastRowSeq)) {
                    // It may be the one that was missing, and what waited before it may go on. What the server has said just now is not asked for again.
                    wake(row.conversationID, facts.answers)
                }
                return
            }
            store(chat, moved, commit)
            if (moved.chain.unverifiable) return
            chains.admit(chat, row.seq)
            pins.noteWaiting(chat.id)
            if (chains.isWaiting(row.conversationID)) wake(row.conversationID, facts.answers)
        }

        /** False: it does not wait, and there is nothing more to do for it. */
        private fun hold(row: QueueRow.Commit, commit: SignedCommit, chat: StoreChains.Conversation?, last: ULong): Boolean {
            val held = chains.hold(commit, row.q, row.seq, chat, last)
            if (held == StoreChains.Hold.Full) giveUp(row.conversationID)
            return held == StoreChains.Hold.Kept
        }

        /** What is stored of [chat] cannot be read. A commit that puts this account in or out begins it anew. One that is as old as what is stored does not: a person may have left since. */
        private fun isWayOut(chat: StoreChains.Conversation, commit: Commit) =
            commit.newVersion > chat.version && (putsIn(commit) || commit.kind == ConversationKind.Group && commit.members.none { it.account == account })

        private fun store(chat: StoreChains.Conversation, moved: Moved, commit: SignedCommit) {
            val name = commit.commit.conversationID
            val chain = moved.chain
            if (chain.unverifiable) return giveUp(name)
            chains.save(chat, chain)
            moved.back?.let { chains.readmit(chat, it.state, it.adder, it.seq) }
            if (moved.outcome == CommitRowOutcome.Applied) tellMembers(chat, chain, commit, isIn = moved.back?.state != null)
        }

        /** Every commit that is new here since [before], [commit] at least. While a chat is one that was left there is nothing to hear of it. [isIn]: whoever put this account in last did so for now. */
        private fun tellMembers(before: StoreChains.Conversation, chain: MembershipChain, commit: SignedCommit, isIn: Boolean) {
            val new = chain.receive.filter { it.state.version > before.version }.map { it.commit }.ifEmpty { listOf(commit) }
            val last = new.lastOrNull { putsIn(it.commit) }
            var isOut = before.state == ChatState.LEFT
            for (one in new) {
                val wasOut = isOut
                if (one.commit.role(account) == null) isOut = true else if (putsIn(one.commit)) isOut = one !== last || !isIn
                if (!wasOut || !isOut) tell(RowNews.Members(commit.commit.conversationID, one))
            }
        }

        /** The chain, also when one of its first commits is of a device from before all lists that are here. */
        private fun chain(chat: StoreChains.Conversation): StoreChains.Stored {
            val stored = chains.chain(chat)
            if (stored != StoreChains.Stored.Unread) return stored
            val _ = learn(chains.signed(chat).filterNotNull())
            // It reads, so nothing waits for whoever was looked for.
            return chains.chain(chat).also { if (it is StoreChains.Stored.Here) missed.clear() }
        }

        /** Looks for the devices that signed [commits], in the present lists and then in those before the first ones here. False: the server lacks some of these lists, or one of them waits for a person. */
        private fun learn(commits: List<Commit>): Boolean {
            fun unknown() = commits.filter { pins.pin(it.actorAccount)?.historicalDeviceKey(it.actorDevice) == null }.map { it.actorAccount }.toSet()
            facts.needDevices(unknown())
            val still = unknown()
            facts.needHistories(still.mapNotNull { who -> pins.pin(who)?.let { who to first(it) - 1uL } }.toMap())
            val isAsked = commits.any { pins.pin(it.actorAccount)?.state == KeyState.Changed }
            val isWhole = still.map { earlier(it) && !facts.isRefused(it) }.all { it }
            missed += unknown()
            missed += commits.map { it.actorAccount }.filter { pins.pin(it)?.state == KeyState.Changed }
            return isWhole && !isAsked
        }

        /**
         * One commit at its place in the queue. The key of whoever signed it is the one of that place, so a device that was removed before it, and one of a change that nobody accepted, moves
         * nothing. Null: there is no such key yet, or something else of it is not known, and the commit waits.
         */
        private fun apply(chain: MembershipChain, commit: SignedCommit, seq: ULong, place: Place.Row, isHeld: Boolean): Moved? {
            val moved = step(chain, commit, seq, place, isHeld) ?: return null
            return moved(chain, moved.chain, moved.outcome)
        }

        /** [from] became [to]. Null: whether this account is back in cannot be told now. */
        private fun moved(from: MembershipChain, to: MembershipChain, outcome: CommitRowOutcome): Moved? {
            val add = if (to.unverifiable) null else added(to, from.receiveState.version)
            return Moved(to, outcome, add?.let { (commit, seq) ->
                val standing = back(to) ?: return null
                Back(standing.takeIf { it != ChatState.LEFT }, commit.commit.actorAccount, seq)
            })
        }

        private fun step(chain: MembershipChain, commit: SignedCommit, seq: ULong, place: Place.Row, isHeld: Boolean): MembershipChain.Moved<CommitRowOutcome>? {
            val actor = commit.commit.actorAccount
            val device = commit.commit.actorDevice
            fun key() = pins.pin(actor)?.commitActorKey(device, place, now.toULong())
            var moved = chain.applyCommitRow(commit, seq, key(), isHeld)
            if (moved.outcome is CommitRowOutcome.NeedActorList) facts.needDevices(listOf(actor))
            val gap = moved.outcome
            if (gap !is CommitRowOutcome.Gap) looked(isAll = true) else {
                val all = facts.commits(commit.commit.conversationID, gap.after)
                val missing = all?.between(gap.after, gap.through).orEmpty()
                val isAll = all?.hasAll(gap.after, gap.through) == true
                if (!isAll) all?.error?.let(::stop)
                // These have no place in the queue, so only a device of now may have signed them. Whoever signed those that are here is asked for also when one is missing: the commit waits then, and
                // in the end its age decides.
                val isKnown = isKnown(all?.toSign(gap.after, gap.through).orEmpty(), actor.takeIf { key() == null })
                looked(isAll)
                if (!isAll || !isKnown) return null
                val filled = chain.fillGap(missing, seq, CurrentKeys.of(pins::pin))
                if (!filled.outcome) return MembershipChain.Moved(filled.chain, CommitRowOutcome.Invalid)
                moved = filled.chain.applyCommitRow(commit, seq, key(), isHeld)
            }
            if (moved.outcome !is CommitRowOutcome.NeedActorList) return moved
            val pin = pins.pin(actor)
            val old = pin?.historicalDeviceKey(device)
            val keys = listOfNotNull(pin?.candidate?.head?.list?.device(device)?.deviceKey, old)
            // No key of that device made the signature, or one did that was removed before this place. Neither gets better with time.
            if (keys.isNotEmpty() && keys.none(commit::isSignedBy)) return moved.chain.refuseActor()
            if (pin != null && pin.state != KeyState.Changed && old != null && commit.isSignedBy(old)) return moved.chain.refuseActor()
            missed += actor
            return null
        }

        /** The devices that signed [commits] are known here, those of now and those that are gone, each account looked for once, and [other] with them. False: one is not, or a change of one of them waits for a person, and these wait with it. */
        private fun isKnown(commits: List<Commit>, other: ID16?): Boolean {
            facts.needDevices(commits.filter(::isUnknown).map { it.actorAccount }.toSet() + listOfNotNull(other))
            val waited = commits.filter(::isUnsure)
            missed += waited.map { it.actorAccount }
            return waited.isEmpty()
        }

        private fun isUnknown(commit: Commit) = pins.pin(commit.actorAccount)?.knowsDevice(commit.actorDevice) != true
        private fun isUnsure(commit: Commit) = isUnknown(commit) || pins.pin(commit.actorAccount)?.state == KeyState.Changed

        /**
         * The first commit of a chat that this phone does not have. All that it needs is asked for before anything is believed of it. There is no chat with whoever is no member any more: the
         * chain says so, or the server, which shows it to members only. [unread]: the chat that is here, whose stored commits cannot be read. The new ones take their place only if they are all there.
         */
        private fun begin(commit: SignedCommit, seq: ULong, unread: StoreChains.Conversation?): Beginning {
            val name = commit.commit.conversationID
            val isOfTwo = commit.commit.kind == ConversationKind.Dm
            val last = commit.commit.newVersion
            val fetched = facts.commits(name, 0u)
            // A chat of two has only first commits, and the one of this row counts.
            val from = if (isOfTwo) fetched?.creates.orEmpty().filter { it.commit.commitHash == commit.commitHash } else fetched?.between(0u, last).orEmpty()
            val isWhole = when {
                fetched == null -> false
                !isOfTwo -> hasAll(fetched, 0u, last)
                from.isNotEmpty() -> true
                // Another one that is there says that this one is none.
                fetched.isReadable && fetched.creates.isNotEmpty() -> true
                else -> { fetched.error?.let(::stop); false }
            }
            val isLearned = learn((if (isOfTwo) from.map { it.commit.commit } else fetched?.toSign(0u, last).orEmpty()) + commit.commit)
            val hasStored = unread == null || chains.isIn(unread, from)
            looked(isWhole && hasStored)
            val chain = if (!hasStored) null else MembershipChain.bootstrap(from, commit, seq, BootstrapKeys.fetched(pins::pin))
            if (chain == null) return when {
                // The server knows no such chat of this account.
                fetched == null -> Beginning.Unknown
                // What is stored is not in this answer, which says nothing of the commit then.
                !hasStored || !isLearned || !isWhole -> Beginning.Waits
                else -> Beginning.Wrong
            }
            val known = chains.conversation(name)
            val isOpen = known != null && known.state != ChatState.LEFT && known.state != ChatState.DELETED
            if (chain.receiveState.role(account) == null) {
                // One whose chain had to be made again.
                if (known == null || known.state == ChatState.DELETED) return Beginning.None
                chains.admit(chains.insert(chain, ChatState.LEFT, null, null), seq)
                if (isOpen) tellMembers(known, chain, commit, isIn = false)
                return Beginning.Here
            }
            // Back in, a chat that is here is a request when the server finds nothing. A new one is none.
            val isBack = known != null && added(chain, known.version) != null
            val says = facts.conversation(name)
            if (says == null && !isBack) return Beginning.None
            val standing = if (says == null) Standing.In else standing(chain, says)
            if (standing == Standing.Unread) return Beginning.Waits
            if (standing == Standing.Wrong) return if (unread == null) Beginning.Wrong else Beginning.Waits
            val isOut = standing == Standing.Out
            val members = chain.receiveState.members.map { it.account }
            if (!isOut) facts.needDevices(members.filter { pins.pin(it) == null }, goesOn = true)
            val state = when (says?.members?.firstOrNull { it.accountID == account }?.state) {
                // Not said, which is no accept. Whoever made it needs none.
                null -> if (commit.commit.op == CommitOp.Create && commit.commit.actorAccount == account) ChatState.ACTIVE else ChatState.REQUEST
                ConversationState.Accepted -> ChatState.ACTIVE
                ConversationState.Request -> ChatState.REQUEST
                ConversationState.Deleted -> if (isBack) ChatState.REQUEST else ChatState.DELETED
            }
            var asks = isOfTwo && state == ChatState.ACTIVE && says?.members.orEmpty().any { it.accountID != account && it.state == ConversationState.Request }
            var isProven = false
            if (isOfTwo && commit.commit.actorAccount == account) {
                // This account asked. That the other one accepted is the server's word, and their own statement counts more than it, for and against.
                val peer = members.firstOrNull { it != account }
                val them = says?.members?.firstOrNull { it.accountID == peer }
                val verdict = if (peer == null) AcceptVerdict.Refused else judge(them?.proof, name, chain.receive.first().commit, peer)
                isProven = verdict == AcceptVerdict.Proven
                asks = !isProven && (verdict != AcceptVerdict.Bare || them == null || them.state == ConversationState.Request)
            }
            val chat = chains.insert(chain, state, says?.mutedUntil, says?.generation, isBack)
            chains.admit(chat, seq)
            if (isOut) chains.leave(chat)
            // Who put this account in.
            val adder = chain.receive.map { it.commit.commit }.lastOrNull { (it.op == CommitOp.Create || account in it.targets) && it.actorAccount != account }?.actorAccount
            if (adder != null) db.execute("UPDATE conversation SET added_by_contact_id = ? WHERE id = ?", arguments(pins.contact(adder), chat.id))
            if (asks) db.execute("UPDATE conversation SET outgoing_request = 1 WHERE id = ?", arguments(chat.id))
            if (isProven) db.execute("UPDATE conversation SET accept_proven = 1 WHERE id = ?", arguments(chat.id))
            // One that was closed and stays so is no news.
            if (isOpen) tellMembers(known, chain, commit, isIn = !isOut) else if (!isOut && chains.conversation(name)?.state != ChatState.DELETED) tell(RowNews.NewChat(name))
            return Beginning.Here
        }

        /** [commit] puts this account into the group. */
        private fun putsIn(commit: Commit) = commit.kind == ConversationKind.Group && commit.op == CommitOp.Add && account in commit.targets

        /** The newest commit of [chain] above [version] that put this account into the group where it is now. */
        private fun added(chain: MembershipChain, version: ULong): MembershipChain.Entry? =
            if (chain.receiveState.role(account) == null) null else chain.receive.lastOrNull { it.state.version > version && putsIn(it.commit.commit) }

        /** The state of a group that this account is back in, as the server has it: a request, unless it accepted whoever put it in. Null: what came after cannot be told, and the commit waits. */
        private fun back(chain: MembershipChain): Long? {
            val says = facts.conversation(chain.conversationID) ?: return ChatState.REQUEST
            return when (standing(chain, says)) {
                Standing.In -> if (says.members.firstOrNull { it.accountID == account }?.state == ConversationState.Accepted) ChatState.ACTIVE else ChatState.REQUEST
                Standing.Out -> ChatState.LEFT
                Standing.Unread, Standing.Wrong -> null
            }
        }

        /**
         * Whether a commit after [chain] took this account out of the group again. The server shows it to them as of that commit, with nobody else in it. So it shows a group that all others have
         * left, and only the commits tell the two apart: all of them up to the version that the server names, and checked, whoever else is named. As long as one is missing the row waits.
         */
        private fun standing(chain: MembershipChain, says: ConversationAnswer): Standing {
            val version = chain.receiveState.version
            if (chain.kind != ConversationKind.Group) return Standing.In
            // It has the commit of this row, and now it knows only of earlier ones.
            if (says.membershipVersion < version) throw ServerError.Unreadable()
            if (says.membershipVersion == version) return Standing.In
            val all = facts.commits(chain.conversationID, version) ?: throw ServerError.Unreadable()
            val isAll = hasAll(all, version, says.membershipVersion)
            val later = all.between(version, says.membershipVersion)
            val before = missed.toSet()
            val isLearned = learn(all.toSign(version, says.membershipVersion))
            looked(isAll)
            if (!isAll) return Standing.Unread
            val whole = chain.withAhead(later.map { it.commit }, BootstrapKeys.fetched(pins::pin)) ?: return if (isLearned) Standing.Wrong else Standing.Unread
            val _ = missed.retainAll(before)
            return if (whole.sendState.role(account) == null) Standing.Out else Standing.In
        }

        // Envelopes

        /** The checks of protocol 8 at the place of the row, and what they lead to. */
        fun envelope(row: QueueRow.Envelope, p: EnvelopePlaintext?) {
            facts.takeIn(pins, now, goesOn = false)
            val f = row.fields
            val chat = chains.conversation(f.conversationID)
            val stored = chat?.let(::chain) ?: StoreChains.Stored.None
            // Each chat goes forward only.
            if (stored == StoreChains.Stored.Unread && f.seq <= chat!!.ingestSeq) return
            var chain = if (stored is StoreChains.Stored.Here) stored.chain.admit(f.seq) ?: return else null
            val isMessage = f.envelopeClass == EnvelopeClass.Message
            fun fail(why: Long, isShown: Boolean = false): Unit = fail(Sent(f, row.at), chat, why, isShown)
            // In a chat that is closed for good nothing waits, and neither does what was deleted before it came.
            fun hold(reason: Int) = when {
                chat?.isUnverifiable == true -> fail(OpenFailure.NotMember.number)
                f.seq.toLong() <= StoreLedger.deletedThrough(db, f.conversationID) -> if (chat != null) chains.admit(chat, f.seq) else Unit
                chains.isHeld(f) -> if (chat != null) chains.admit(chat, f.seq) else Unit
                else -> {
                    count()
                    val gone = waiting.roomFor(f.senderAccount, StoreLedger.signed(checkNotNull(p)).size, f.conversationID.takeIf { reason == StoreChains.BEHIND_COMMITS })
                    if (gone == null) miss(Sent(f, row.at), chat) else {
                        gone.forEach(::push)
                        note(StoreWaiting.ENVELOPES, chains.hold(f, row.at, p, reason, chat))
                    }
                }
            }
            if (p == null) return fail(UNREADABLE, isMessage)
            // A version no server can have is refused, and nobody is asked for it.
            if (p.header.membershipVersion > StrictJSON.MAX_WHOLE) return fail(OpenFailure.MembershipFork.number)
            if (chat == null || stored == StoreChains.Stored.Unread || chains.hasHeld(f.conversationID)) {
                // Without its chat nothing is known of it: who may speak there comes with the invitation. It is checked when the commits before it can be. What the row says of it can only be compared now.
                if (!Opening.bindingsHold(p, f, own, row.prekey())) return fail(OpenFailure.Malformed.number)
                return hold(StoreChains.BEHIND_COMMITS)
            }
            fun check() = Opening.check(p, f, own, row.prekey(), now.toULong(), bodies, State(chain, beginning))
            var outcome = check()
            if (outcome is OpenOutcome.Unverified) {
                facts.needDevices(listOf(f.senderAccount))
                outcome = check()
            }
            chain?.let { stored -> outcome = judged(chat, stored, p.header.membershipVersion, f.seq, outcome) { chain = it; check() } ?: return hold(StoreChains.BEHIND_COMMITS) }
            if (end(Sent(f, row.at), chat, chain, outcome) == End.Waits) hold(if (outcome is OpenOutcome.Held) StoreChains.CHANGED_KEY else StoreChains.UNKNOWN_DEVICE)
        }

        /** The one way in which an envelope ends, whether it waited or not. */
        private fun end(sent: Sent, chat: StoreChains.Conversation?, chain: MembershipChain?, outcome: OpenOutcome): End {
            when (outcome) {
                // [Sent.at]: when the server took it, since a countdown counts from there.
                is OpenOutcome.Accepted -> return if (arrive(chat!!, chain!!, outcome.envelope, sent.seq, sent.at)) End.Here else End.Gone
                is OpenOutcome.Unverified, is OpenOutcome.Held -> return End.Waits
                // There are none, or they do not lead there.
                is OpenOutcome.NeedCommits -> fail(sent, chat, OpenFailure.MembershipFork.number)
                is OpenOutcome.Failed -> if (outcome.why != OpenFailure.Duplicate) fail(sent, chat, outcome.why.number) else if (chat != null) chains.admit(chat, sent.seq)
            }
            return End.Gone
        }

        private fun fail(sent: Sent, chat: StoreChains.Conversation?, why: Long, isShown: Boolean = false) {
            if (chat == null) StoreLedger.noteFailure(db, sent.chat, sent.sender, sent.device, sent.clientID, why, null, now)
            else ledger(chat.id) { if (takeUndecryptable(sent.sender, sent.device, sent.clientID, sent.seq, sent.at, why, isShown)) news += RowNews.Changed(sent.chat) }
        }

        /** A message whose row does not read, or was refused for good, shows as one that did not open. */
        fun lost(f: QueueRowFields, at: ULong) {
            val chat = chains.conversation(f.conversationID)
            if (chat != null && f.seq <= chat.ingestSeq) return
            lost(Sent(f, at), chat)
        }

        private fun lost(sent: Sent, chat: StoreChains.Conversation?) = fail(sent, chat, UNREADABLE, sent.isMessage)

        /** [sent] may not wait, or has waited too long. One message of the chat says it for all of them, with their number beside it: nobody fills the store by being refused. */
        private fun miss(sent: Sent, chat: StoreChains.Conversation?) {
            val isNew = !StoreLedger.isKnown(db, sent.chat, sent.sender, sent.device, sent.clientID, sent.seq)
            if (chat != null) chains.admit(chat, sent.seq)
            if (!isNew) return
            if (chat == null || !sent.isMessage || sent.sender == account) return StoreWaiting.countUnseen(db, now)
            if (waiting.countUnopened(sent.chat, sent.seq)) return
            lost(sent, chat)
            // Without a reason it was one too many of its account, and is counted already.
            val reason = db.fetchOne(
                "SELECT message_id FROM receive_failure WHERE conversation_server_id = ? AND sender_account = ? AND sender_device = ? AND client_id = ?",
                arguments(sent.chat.uuidString, sent.sender.uuidString, sent.device.uuidString, sent.clientID.bytes),
            ) { it.long(0) } ?: return
            // A chat that was deleted shows none.
            if (reason == NOWHERE) StoreWaiting.countUnseen(db, now) else waiting.beginUnopened(sent.chat, sent.seq, reason)
        }

        /** The envelope [id] waits no longer: another needs its room, its time is over, or its chat is given up. */
        private fun push(id: Long) {
            val held = chains.anyEnvelope(id)
            chains.releaseEnvelope(id)
            if (held == null) StoreWaiting.countUnseen(db, now) else miss(Sent(held), chains.conversation(held.chat))
        }

        /** The numbers of `receive_failure.result`. */
        private val OpenFailure.number get() = when (this) {
            OpenFailure.Malformed, OpenFailure.Duplicate -> 1L
            OpenFailure.Forged -> 2L
            OpenFailure.Stale -> 3L
            OpenFailure.NotMember -> 4L
            OpenFailure.MembershipFork -> 5L
        }

        /** [beginning]: the queue in which the envelope stands. */
        private inner class State(private val chain: MembershipChain?, private val beginning: ULong) : OpeningContext {
            override fun senderDevice(account: ID16, device: ID16, queue: ULong?) = pins.pin(account)?.senderDevice(device, queue?.let { Place.Row(it, beginning) }, now.toULong()) ?: SenderDevice.Unknown
            override fun hasReplay(key: ReplayKey) = db.fetchOne(
                "SELECT 1 FROM replay WHERE sender_account = ? AND sender_device = ? AND client_id = ?", arguments(key.senderAccount.uuidString, key.senderDevice.uuidString, key.clientID.bytes),
            ) { true } == true
            override fun membership(conversation: ID16, version: ULong, hash: Bytes32, sender: ID16, seq: ULong?) = chain?.check(version, hash, sender, seq) ?: MembershipVerdict.NotMember
            override fun isGroup(conversation: ID16) = chain?.kind == ConversationKind.Group
        }

        /** [chain] has all commits that count for an envelope, or the server has no more. [isWrong]: the next one does not hold. */
        private inner class Filled(val chain: MembershipChain, val isWrong: Boolean = false)

        /** What an envelope at the place [seq] comes to by all commits that count there, when [stored] is what it comes to by those of [chain]. Null: it waits for one of them. [check]: once more, by more commits. */
        private fun judged(chat: StoreChains.Conversation, chain: MembershipChain, version: ULong, seq: ULong, stored: OpenOutcome, check: (MembershipChain) -> OpenOutcome): OpenOutcome? {
            // What fails by the commits that are stored fails by more of them too.
            if (stored is OpenOutcome.Failed) return stored
            val filled = filled(chat, chain, version, seq) ?: return null
            return if (filled.isWrong) OpenOutcome.Failed(OpenFailure.MembershipFork) else if (filled.chain === chain) stored else check(filled.chain)
        }

        /**
         * [chain] as an envelope at the place [seq] is judged by it: with every commit that stands before it, whatever [version] it names itself. So one that names an earlier membership than that of its
         * place is refused, whichever of them is looked at first. Null: one of these cannot be had or checked now, and the envelope waits. The server is asked when this one, or any that
         * waits behind commits, names one that is not here. These commits are not in the queue, or not yet. They count as far as they can be read, their signers are known, and they hold, and do what their rows would have done.
         */
        private fun filled(chat: StoreChains.Conversation, chain: MembershipChain, version: ULong, seq: ULong): Filled? {
            val from = chain.receiveState.version
            // Where the newest commit here stands behind the envelope, none is missing before it.
            val mayLack = chain.kind == ConversationKind.Group && chain.receive.last().seq < seq
            val all = if (mayLack && (version > from || chains.isNamedAbove(from, chain.conversationID) || facts.said(chain.conversationID) != null)) facts.commits(chain.conversationID, from, ofEnvelope = true) else null
            if (all == null || version > from && all.version != null && version > all.version) { looked(isAll = true); return Filled(chain) }
            val hasAll = all.hasAllBefore(from, seq)
            if (!hasAll) all.error?.let(::stop)
            val some = all.before(from, seq)
            val _ = isKnown(all.toSign(from, seq = seq), null)
            looked(hasAll)
            var to = chain
            var isWrong = false
            for (one in some) {
                if (isUnsure(one.commit.commit)) break
                val next = to.fillGap(listOf(one), seq, CurrentKeys.of(pins::pin))
                isWrong = !next.outcome
                if (isWrong) break
                to = next.chain
            }
            if (to !== chain) {
                store(chat, moved(chain, to, CommitRowOutcome.Applied) ?: return null, to.receive.last().commit)
                pins.noteWaiting(chat.id)
                // Others of the chat may need these too.
                if (attempt == null && chains.isWaiting(chain.conversationID)) wake(chain.conversationID, facts.answers)
            }
            return if (isWrong || hasAll && to.receiveState.version == from + some.size.toULong()) Filled(to, isWrong) else null
        }

        /** What somebody of the chat has said, checked. True: it is a message that is here now, words and all. */
        private fun arrive(chat: StoreChains.Conversation, chain: MembershipChain, e: OpenedEnvelope, seq: ULong, at: ULong): Boolean = ledger(chat.id) {
            val name = e.header.conversationID
            if (e.header.senderAccount != account && seq.toLong() > clearedSeq) {
                // Who writes in a chat of two has accepted it: their device signed this for the very chat that this account asked for.
                val isAnswer = chain.kind == ConversationKind.Dm && e.header.envelopeClass == EnvelopeClass.Message && chain.receive.first().hash == e.header.membershipHash
                if (isAnswer && StoredAccepts(db, now).note(chat.id, isProven = true, mark)) tell(RowNews.Accepted(name))
                if (db.fetchOne("SELECT profile_sent FROM conversation WHERE id = ?", arguments(chat.id)) { it.long(0) } == PHOTO_OWED) tell(RowNews.PhotoOwed(name))
            }
            val _ = take(Arrival(e.plaintext, e.body, seq, at, e.mentionRanges, e.notify, isOfBefore = seq < (chain.receive.lastOrNull { it.state.role(account) == null }?.seq ?: 0uL)))
            news += RowNews.Changed(name)
            news.any { it is RowNews.Landed && it.message == e.header.clientID }
        }

        fun <T> ledger(chat: Long, does: StoreLedger.() -> T): T {
            val ledger = StoreLedger(db, chat, own, bodies, now)
            val done = ledger.does()
            if (ledger.hasRemoved) { batch.wipes = true; isLess = true }
            ledger.news.forEach(::tell)
            return done
        }

        /**
         * One look at all envelopes that wait in a chat, in the order of the queue, each judged by the commits that are here at its own place. What the server said ([Answers]) is all that one step
         * leaves to the next beside the store.
         */
        private fun look(chat: ID16) {
            val (all, damaged) = chains.waiting(chat).partition { it.header != null }
            for (one in damaged) step({ chains.releaseEnvelope(one.id) }) { push(one.id) }
            val version = (chains.conversation(chat)?.let(chains::chain) as? StoreChains.Stored.Here)?.chain?.receiveState?.version
            val asked = all.filter { it.isBehind }.map { it.header!!.senderAccount }.toSet()
            for (one in all) {
                val header = one.header!!
                val isKnown = header.senderAccount in asked || pins.pin(header.senderAccount)?.knowsDevice(header.senderDevice) == true
                // Said in the store before the server is asked: without an answer nothing else would look at it before the next start.
                if (!one.isBehind && (version == null || isKnown && header.membershipVersion > version)) chains.setReason(one.id, StoreChains.BEHIND_COMMITS)
                opens(one)
            }
            // Another one, or a commit, has brought the list of a device for which one before it waits.
            step { for (one in chains.waiting(chat)) if (!one.isBehind && one.header?.let { pins.pin(it.senderAccount)?.knowsDevice(it.senderDevice) } == true) opens(one) }
        }

        private fun opens(one: StoreChains.Waiting) = step({ refused(one.id) }, { chains.releaseEnvelope(one.id) }) { open(one.id) }

        /** One more step of the [attempt] that this one belongs to. */
        private fun step(refused: (Turn.() -> Unit)? = null, dropped: Turn.() -> Unit = {}, does: Turn.() -> Unit) = step(checkNotNull(attempt), facts.answers, refused, dropped, does)

        private fun step(attempt: Attempts.Attempt, answers: Answers, refused: (Turn.() -> Unit)? = null, dropped: Turn.() -> Unit = {}, does: Turn.() -> Unit) {
            batch.afterwards { attempt.adds() }
            batch.then(work(refused, dropped, attempt, RowFacts(answers, isTry = true), does))
        }

        /** The store refused the values of one that waited. It leaves what its row would have left. */
        private fun refused(id: Long) {
            val held = chains.envelope(id) ?: return
            lost(Sent(held), chains.conversation(held.chat))
            chains.releaseEnvelope(id)
        }

        /** As of the place where it stood, never as of now (protocol 10, rule 3). */
        private fun check(held: HeldEnvelope, chain: MembershipChain) =
            Opening.check(held.plaintext, null, own, held.plaintext.header.prekeyID, now.toULong(), bodies, State(chain, held.place.beginning), QueuePlace(held.place.q, held.seq))

        /**
         * The envelope [id] stays while it cannot be decided, and goes with its effect or its failure. For a device that no list here names the server is asked once, and then the row with that list
         * lets it go on, or the next start ([StoreChains.askAgain]).
         */
        private fun open(id: Long) {
            facts.takeIn(pins, now, goesOn = false)
            val held = chains.envelope(id) ?: return
            val chat = chains.conversation(held.chat) ?: return
            val reason = decided(id, held, chat) ?: return
            note(StoreWaiting.ENVELOPES, id)
            chains.setReason(id, reason)
        }

        /** [held], the envelope [id], goes, and the answer is null, or it says for what it waits from now on. */
        private fun decided(id: Long, held: HeldEnvelope, chat: StoreChains.Conversation): Int? {
            var chain = (chain(chat) as? StoreChains.Stored.Here)?.chain ?: return StoreChains.BEHIND_COMMITS
            var outcome = check(held, chain)
            if (outcome is OpenOutcome.Unverified && held.isBehind) facts.needDevices(listOf(held.plaintext.header.senderAccount))
            outcome = judged(chat, chain, held.plaintext.header.membershipVersion, held.seq, outcome) { chain = it; check(held, it) } ?: return StoreChains.BEHIND_COMMITS
            val end = end(Sent(held), chat, chain, outcome)
            if (end == End.Waits) return if (outcome is OpenOutcome.Held) StoreChains.CHANGED_KEY else StoreChains.UNKNOWN_DEVICE
            chains.releaseEnvelope(id, isHere = end == End.Here)
            return null
        }

        // What waits

        /** What has waited too long goes, when its chat was tried in this drain and could not go on, or when there is nothing to try. */
        fun dropOld() {
            for (chat in waiting.oldChats()) if (attempts.hasEnded(chat)) giveUp(chat)
            for ((id, chat) in waiting.old()) if (attempts.hasEnded(chat) || !chains.canGoOn(chat)) push(id)
        }

        /** No commit waits in [name] any more. One that is here can't be verified from now on, and nothing waits there. */
        private fun giveUp(name: ID16) {
            if (chains.conversation(name) == null) {
                chains.dropHeld(name)
                return tell(RowNews.Dropped(name, isComplete = false))
            }
            chains.heldIn(name).forEach(::push)
            chains.giveUp(name)
            tell(RowNews.Members(name, null))
        }

        /** Nothing begins or goes on with the commits that wait in [name]. Where the chat is here, nothing that was said there opens any more. */
        private fun drop(name: ID16) {
            if (chains.conversation(name) != null) chains.heldIn(name).forEach(::push)
            chains.dropHeld(name)
        }

        /** What waited goes on, each chat by itself, so that one that cannot go on keeps no other back. Those whose turn it is, the longest untried first, and no more than the server should be asked about at once.
         * [isAll]: all of them have a turn, some of them later. */
        fun tryAll(isAll: Boolean) {
            if (isAll) chains.askAgain()
            // What waits for a row or a person asks nothing, and is looked at once more before it goes for its age.
            val all = (chains.chatsWaiting() + waiting.old().map { it.second }.filter(chains::canGoOn)).distinct()
            batch.afterwards { attempts.keep(all, isAll) }
            for (chat in attempts.due(all, now, isAll).take(FixedChoices.messagesWaitingTries)) wake(chat)
        }

        /** A list of [who] is here, or a person has said something of their key: every chat that waits for it goes on. */
        fun goOn(who: ID16) = waiting.chatsWaitingFor(who).forEach { wake(it) }

        /**
         * The one way in which what waits in [chat] is tried: its turn has come, or something came for which it may have waited. It has a turn beside the others then, and with the next reading
         * again if this one does not come to its end. [answers]: what the server has said of it just now.
         */
        private fun wake(chat: ID16, answers: Answers = Answers()) {
            if (!chains.canGoOn(chat)) return
            val attempt = attempts.Attempt(chat)
            woken += chat
            batch.afterwards { attempt.begins() }
            if (chains.hasHeld(chat)) resumed(attempt, chat, answers) else step(attempt, answers) { look(chat) }
        }

        private fun resumed(attempt: Attempts.Attempt, name: ID16, answers: Answers) = step(attempt, answers, { refused(name) }) { resume(name) }

        /** The next commit of [name], in this attempt or, when a row has let it go on, in one of its own. */
        private fun goesOn(name: ID16) = if (attempt != null) resumed(attempt, name, facts.answers) else wake(name, facts.answers)

        /** The store refused the commit of [name] that was tried. It goes, as its row would have. */
        private fun refused(name: ID16) {
            val chat = chains.conversation(name)
            val stored = chat?.let(chains::chain) ?: StoreChains.Stored.None
            if (stored is StoreChains.Stored.Here) release(name, chains.held(name).firstOrNull() ?: return)
            else over(name, next(name, chat)?.first ?: return, chat, isComplete = false)
        }

        private fun release(name: ID16, held: HeldCommit) {
            chains.release(held)
            // Those of the chat that waited for a device may need these commits too.
            if (chains.hasHeld(name)) goesOn(name) else step { look(name) }
        }

        /** The first commit that waits in [chat]. The next one follows when it is done, so they go on up to the first one whose signer is still not known. */
        private fun resume(name: ID16) {
            facts.takeIn(pins, now, goesOn = false)
            val held = chains.held(name).firstOrNull() ?: return
            val chat = chains.conversation(name)
            val stored = chat?.let(::chain) ?: StoreChains.Stored.None
            if (chat == null || stored == StoreChains.Stored.Unread) return decide(name, chat)
            if (stored !is StoreChains.Stored.Here) {
                // Nothing is applied to a chat that is gone.
                if (chat.isUnverifiable || chat.state == ChatState.DELETED) drop(name)
                return
            }
            val commit = SignedBlob.decode(held.change, ::SignedCommit)
            if (commit != null) {
                val moved = apply(stored.chain, commit, held.seq, held.place, isHeld = true) ?: return note(StoreWaiting.COMMITS, held.id)
                store(chat, moved, commit)
                pins.noteWaiting(chat.id)
            }
            release(name, held)
        }

        /**
         * The one way in which a chat begins from its commits: there is none yet, or [unread], whose stored ones cannot be read. All that came of it waits, and one of these is tried, whatever came first.
         * In a group it is the newest one, since it brings all before it, so an add never counts without the removal behind it. In a chat of two each stands for itself, and the first place comes first.
         * What still waits is looked at after it. [isFirst]: the group came just now. Only then others may have to go for it: a further try takes no more room.
         */
        private fun decide(name: ID16, unread: StoreChains.Conversation?, isFirst: Boolean = false) {
            val (one, commit) = next(name, unread) ?: return note(StoreWaiting.COMMITS, chains.held(name).first().id)
            val beginning = begin(commit, one.seq, unread)
            when {
                beginning == Beginning.Here -> goesOn(name)
                beginning == Beginning.None -> drop(name)
                beginning == Beginning.Wrong -> over(name, one, unread, isComplete = true)
                // What is stored stays until there is something better, and so does what waits there for a server that knows no such chat.
                beginning == Beginning.Waits || unread != null -> {
                    note(StoreWaiting.COMMITS, one.id)
                    if (isFirst) for (chat in waiting.groupsTooMany(name)) giveUp(chat)
                    // A row has just tried it, and what the server has said is not asked for again.
                    if (attempt == null) wake(name, facts.answers)
                }
                else -> {
                    chains.dropHeld(name)
                    tell(RowNews.Dropped(name, isComplete = false))
                }
            }
        }

        /** The one of all that wait in [name] that [decide] tries. */
        private fun next(name: ID16, unread: StoreChains.Conversation?): Pair<HeldCommit, SignedCommit>? {
            val held = chains.held(name).mapNotNull { one -> SignedBlob.decode(one.change, ::SignedCommit)?.let { one to it } }
            val isOfTwo = held.any { (_, commit) -> commit.commit.kind == ConversationKind.Dm }
            val some = if (isOfTwo) held else held.sortedByDescending { (_, commit) -> commit.commit.newVersion }
            return some.firstOrNull { (_, commit) -> unread == null || isWayOut(unread, commit.commit) }
        }

        /** No chat begins with [one]. The next one is tried by itself, so what is decided here stays so however many there are. */
        private fun over(name: ID16, one: HeldCommit, unread: StoreChains.Conversation?, isComplete: Boolean) {
            chains.release(one)
            if (chains.hasHeld(name)) return goesOn(name)
            if (unread != null) return
            chains.dropHeld(name)
            tell(RowNews.Dropped(name, isComplete))
        }
    }

    private companion object {
        /** It has its place, and that is all. */
        val PASS = RowWork { null }
        /** No row of `message` has this id, and it is what a missing one reads as. */
        const val NOWHERE = 0L
        /** `receive_failure.result` of one that did not open. */
        const val UNREADABLE = 0L
        /** `conversation.profile_sent`: this account's photo could not go there yet. */
        const val PHOTO_OWED = 2L
        fun <T> orNull(read: () -> T): T? = try { read() } catch (_: MessagesRefusal) { null }
    }
}

/** That the other one of a chat accepted, in one transaction (`noteProvenAccept` and `applyAccept`). */
internal class StoredAccepts(private val db: Database, private val nowMs: Long) {
    /** Whether a wait of this account ended with it. */
    fun note(chat: Long, isProven: Boolean, mark: AcceptMark): Boolean {
        class Row(val waits: Boolean, val asks: Boolean)
        val row = db.fetchOne(
            """
            SELECT c.outgoing_request, ${UNPROVEN} FROM conversation c JOIN contact p ON p.id = c.peer_contact_id
            WHERE c.id = ? AND c.kind = 0 AND p.state != ${ContactState.DELETED}
            """,
            arguments(chat),
        ) { Row(it.long(0) == 1L || it.long(1) == 1L && mark.needsProof(), it.long(0) == 1L) } ?: return false
        if (isProven) db.execute("UPDATE conversation SET accept_proven = 1 WHERE id = ?", arguments(chat))
        // The server's bare word ends only a request that it knows of.
        if (if (isProven) !row.waits else !row.asks) return false
        db.execute("UPDATE conversation SET outgoing_request = 0 WHERE id = ?", arguments(chat))
        db.execute("UPDATE outbox SET state = 1, next_attempt_at = ? WHERE conversation_id = ? AND state = 0", arguments(nowMs, chat))
        // Photos and files that waited for it go up now.
        db.execute("UPDATE outbox SET last_error = 'request_pending' WHERE state = 6 AND last_error = 'upload_request_pending' AND conversation_id = ?", arguments(chat))
        db.execute("UPDATE contact SET state = ${ContactState.FRIEND} WHERE state = 0 AND id = (SELECT peer_contact_id FROM conversation WHERE id = ?)", arguments(chat))
        return true
    }

    private companion object {
        /** No statement was kept, the other one wrote nothing that this phone has, and did not make the chat ([com.plainbrowser.core.messagescore.StoredChat.isUnproven]). */
        const val UNPROVEN = """
            (c.accept_proven = 0
              AND NOT EXISTS (SELECT 1 FROM message m WHERE m.conversation_id = c.id AND m.author_id = c.peer_contact_id AND m.seq IS NOT NULL AND m.kind IN (0, 1, 2, 5, 6))
              AND NOT EXISTS (SELECT 1 FROM membership_change h WHERE h.conversation_id = c.id AND h.actor_id = c.peer_contact_id
                AND h.version = (SELECT min(version) FROM membership_change WHERE conversation_id = c.id)))
            """
    }
}
