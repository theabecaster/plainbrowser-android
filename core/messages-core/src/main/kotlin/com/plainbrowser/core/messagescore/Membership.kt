package com.plainbrowser.core.messagescore

/** Who is in a conversation at one version (protocol 10). [members] are sorted by account. */
class MembershipState(val kind: ConversationKind, val version: ULong, val hash: Bytes32, members: List<Member>) {
    val members: List<Member> = java.util.List.copyOf(members)

    fun role(account: ID16): MemberRole? = members.firstOrNull { it.account == account }?.role
    fun isAdmin(account: ID16): Boolean = role(account) == MemberRole.Admin

    private fun parts() = listOf(kind, version, hash, members)
    override fun equals(other: Any?) = other is MembershipState && parts() == other.parts()
    override fun hashCode() = parts().hashCode()
    override fun toString() = "MembershipState"

    companion object {
        fun after(c: SignedCommit) = MembershipState(c.commit.kind, c.commit.newVersion, c.commitHash, c.commit.members)
    }
}

/** What a commit may do (protocol 10). It carries everybody after it, so the one list it may carry is computed and compared. */
object CommitRules {
    /** [prev] is null for the first commit of a conversation. The signature is not looked at here. */
    fun isValid(c: Commit, prev: MembershipState?): Boolean = (if (prev == null) isFirst(c) else c.members == membersAfter(c, prev))

    private fun isFirst(c: Commit): Boolean {
        if (c.op != CommitOp.Create || c.targets.isNotEmpty()) return false
        return when (c.kind) {
            ConversationKind.Dm -> c.members.size == 2 && c.members.all { it.role == MemberRole.Admin } && c.role(c.actorAccount) != null &&
                c.conversationID == Identifiers.dmConversationID(c.members[0].account, c.members[1].account)
            ConversationKind.Group -> c.role(c.actorAccount) == MemberRole.Admin
        }
    }

    /** Null when the actor may not do this here. Nothing follows the first commit of a chat of two. */
    private fun membersAfter(c: Commit, prev: MembershipState): List<Member>? {
        if (prev.kind != ConversationKind.Group || c.kind != ConversationKind.Group || c.predVersion != prev.version || c.predHash != prev.hash) return null
        val areMembers = c.targets.all { prev.role(it) != null }
        return when (c.op) {
            CommitOp.Create -> null
            CommitOp.Add -> {
                if (!prev.isAdmin(c.actorAccount) || c.targets.any { prev.role(it) != null }) return null
                (prev.members + c.targets.map { Member(it, MemberRole.Member) }).sortedBy { it.account }
            }
            CommitOp.Remove -> {
                if (!prev.isAdmin(c.actorAccount) || !areMembers || c.actorAccount in c.targets) return null
                prev.members.filter { it.account !in c.targets }
            }
            CommitOp.Leave -> {
                if (c.targets != listOf(c.actorAccount) || !areMembers) return null
                val rest = prev.members.filter { it.account != c.actorAccount }
                // The only admin leaves: the lowest id that remains becomes admin.
                if (rest.isEmpty() || rest.any { it.role == MemberRole.Admin }) rest else listOf(rest[0].copy(role = MemberRole.Admin)) + rest.drop(1)
            }
            CommitOp.Promote, CommitOp.Demote -> {
                if (!prev.isAdmin(c.actorAccount) || !areMembers) return null
                val role = if (c.op == CommitOp.Promote) MemberRole.Admin else MemberRole.Member
                prev.members.map { if (it.account in c.targets) it.copy(role = role) else it }.takeIf { next -> next.any { it.role == MemberRole.Admin } }
            }
        }
    }
}

sealed interface CommitRowOutcome {
    data object Applied : CommitRowOutcome

    /** One that the chain has: a phone that was away gets the head again. */
    data object Skipped : CommitRowOutcome

    /** Commits are missing: fetch those above [after] up to [through], call [MembershipChain.fillGap], then apply the row again. */
    data class Gap(val after: ULong, val through: ULong) : CommitRowOutcome

    /** The actor's device is not known at this place of the queue: fetch the list of [account] and try again. The row cannot be left out. */
    data class NeedActorList(val account: ID16) : CommitRowOutcome {
        override fun toString() = "NeedActorList"
    }

    /** Its `seq` does not go up. Nothing changes. */
    data object RefusedSeq : CommitRowOutcome

    /** Another commit at a version that this phone has. The conversation is unverifiable. */
    data object Fork : CommitRowOutcome

    /** Its signature or what it does is wrong. The server's chain goes on with it and ours cannot, so the conversation is unverifiable. */
    data object Invalid : CommitRowOutcome

    /** The conversation was unverifiable before. */
    data object Unverifiable : CommitRowOutcome
}

enum class StaleDecision {
    /** Seal the same message for the members there are now, with the same client id. */
    Reseal,
    CannotVerify,
}

enum class NotFoundDecision {
    /** A chat of two: sign a new create, and send again. */
    RecreateDM,
    CannotVerify,
}

enum class SendRefusal { CannotVerify, NotMember }

/**
 * Whose signatures count for the commits a conversation begins with: every device its account ever had, since these are the past. Only
 * [MembershipChain.bootstrap] takes them; what moves a chain later asks for [CurrentKeys], and the one cannot be handed over as the other.
 */
class BootstrapKeys internal constructor(internal val of: (account: ID16, device: ID16) -> Bytes32?) {
    companion object {
        /** For what a server sends. Nothing from a pin whose own key is the question. */
        fun fetched(pin: (ID16) -> ContactTrust?) = BootstrapKeys { account, device -> pin(account)?.bootstrapDeviceKey(device) }

        /** For the chain that this phone checked and stored itself: it opens again also while a change of its members waits for a person. */
        fun stored(pin: (ID16) -> ContactTrust?) = BootstrapKeys { account, device -> pin(account)?.historicalDeviceKey(device) }
    }
}

/**
 * Whose signatures count for commits that were fetched and move a chain this phone has, for a gap or after a 409: the devices in the accepted
 * list of now (protocol 5 "Verification over time", 10 rule 4). Such a commit has no place in the queue, so nothing says that it was signed
 * before its device was removed: a stolen phone could add somebody. Null for all devices of an account while a change of it waits.
 */
class CurrentKeys internal constructor(internal val of: (account: ID16, device: ID16) -> Bytes32?) {
    companion object {
        fun of(pin: (ID16) -> ContactTrust?) = CurrentKeys { account, device -> pin(account)?.currentDeviceKey(device) }

        /**
         * For the commit that this phone has just signed and the server took. Nobody else can hand one in here, so it holds also when this phone
         * was removed from its account's list meanwhile: that comes by the queue, and the conversation does not break over it.
         */
        fun ofThisDevice(account: ID16, device: ID16, key: Bytes32) = CurrentKeys { a, d -> key.takeIf { a == account && d == device } }
    }
}

/**
 * The memberships of one conversation (protocol 10, "Recipient rules"): [receive], built from the `commit` rows of the queue in their order,
 * and [ahead] of it what the server gave after a 409, to seal for. A value: every step makes a new one.
 *
 * What the caller bounds, since the server names the numbers: how many commits it fetches, and how long a row waits (MS-204).
 */
class MembershipChain private constructor(
    val conversationID: ID16, val kind: ConversationKind, receive: List<Entry>, ahead: List<Entry>,
    /** "Can't verify this group.", for good: nothing more is taken or sent. */
    val unverifiable: Boolean,
    /** The highest `seq` of a row that was let in. */
    val lastRowSeq: ULong,
) {
    /**
     * By `seq`, going up. The versions of a group are 1, 2, 3 and so on; a chat of two has creates only: one, or more when it was made again
     * after the server lost it.
     */
    val receive: List<Entry> = java.util.List.copyOf(receive)

    /** They have `seq` 0 until their rows come. */
    val ahead: List<Entry> = java.util.List.copyOf(ahead)

    /** [seq] is the server's place of the commit. It covers the places above it, up to that of the next one. */
    data class Entry(val commit: SignedCommit, val seq: ULong) {
        val state: MembershipState = MembershipState.after(commit)
        val hash: Bytes32 get() = commit.commitHash
        override fun toString() = "Entry"
    }

    data class Fetched(val seq: ULong, val commit: SignedCommit) {
        override fun toString() = "Fetched"
    }

    /** The chain after a step, and what became of the step. */
    data class Moved<out T>(val chain: MembershipChain, val outcome: T)

    val receiveState: MembershipState get() = receive.last().state
    val sendState: MembershipState get() = (ahead.lastOrNull() ?: receive.last()).state

    private fun copy(receive: List<Entry> = this.receive, ahead: List<Entry> = this.ahead, unverifiable: Boolean = this.unverifiable, lastRowSeq: ULong = this.lastRowSeq) =
        MembershipChain(conversationID, kind, receive, ahead, unverifiable, lastRowSeq)

    private fun <T> lost(outcome: T) = Moved(copy(unverifiable = true), outcome)
    private fun <T> same(outcome: T) = Moved(this, outcome)

    /** The chain as it was stored, with the [commits] that are ahead of it. Null: one of them is of a device that nobody here knows, or does not follow. */
    fun withAhead(commits: List<SignedCommit>, keys: BootstrapKeys): MembershipChain? {
        var last = receiveState
        for (c in commits) {
            val follows = if (kind == ConversationKind.Dm) c.commit.members == last.members && holds(c, null, conversationID, keys.of) else holds(c, last, conversationID, keys.of)
            if (!follows) return null
            last = MembershipState.after(c)
        }
        return copy(ahead = commits.map { Entry(it, 0u) })
    }

    // Receiving

    /** For each `envelope` row when it comes first, not when a held one is checked again. Null: its `seq` does not go up, and it is refused. */
    fun admit(rowSeq: ULong): MembershipChain? = if (rowSeq > lastRowSeq) copy(lastRowSeq = rowSeq) else null

    /**
     * A `commit` row, in the order of the queue. [actorKey] is the key of the actor's device as of this place in the queue, null when it is
     * not known. [admitted]: the row waited for that key; [admit] took its place when it came, and later rows may have come since.
     */
    fun applyCommitRow(c: SignedCommit, seq: ULong, actorKey: Bytes32?, admitted: Boolean = false): Moved<CommitRowOutcome> {
        if (unverifiable) return same(CommitRowOutcome.Unverifiable)
        if (c.commit.conversationID != conversationID) return same(CommitRowOutcome.Invalid)
        val inOrder = admitted || seq > lastRowSeq
        // The maker's own create gets its place from the row.
        if (inOrder && receive.size == 1 && receive[0].seq == 0uL && receive[0].hash == c.commitHash) {
            return Moved(copy(receive = listOf(Entry(c, seq)), lastRowSeq = maxOf(lastRowSeq, seq)), CommitRowOutcome.Applied)
        }
        if (receive.any { it.hash == c.commitHash }) return same(CommitRowOutcome.Skipped)
        if (!inOrder) return same(CommitRowOutcome.RefusedSeq)
        val head = receiveState
        if (kind == ConversationKind.Dm) {
            // Its members never change, so another create of the same two may take the place of the first, from this row on.
            if (c.commit.kind != ConversationKind.Dm || !CommitRules.isValid(c.commit, null) || c.commit.members != head.members) return lost(CommitRowOutcome.Invalid)
        } else {
            if (c.commit.newVersion <= head.version) return lost(CommitRowOutcome.Fork)
            if (c.commit.predVersion > head.version) return same(CommitRowOutcome.Gap(head.version, c.commit.predVersion))
            if (c.commit.predHash != head.hash) return lost(CommitRowOutcome.Fork)
            if (ahead.isNotEmpty() && ahead[0].hash != c.commitHash) return lost(CommitRowOutcome.Fork)
        }
        if (actorKey == null) return same(CommitRowOutcome.NeedActorList(c.commit.actorAccount))
        val follows = kind == ConversationKind.Dm || CommitRules.isValid(c.commit, head)
        if (seq <= receive.last().seq || !follows || !c.isSignedBy(actorKey)) return lost(CommitRowOutcome.Invalid)
        val rest = if (kind == ConversationKind.Dm) emptyList() else ahead.drop(1)
        return Moved(copy(receive = receive + Entry(c, seq), ahead = rest, lastRowSeq = maxOf(lastRowSeq, seq)), CommitRowOutcome.Applied)
    }

    /** A `commit` row whose signer can never be trusted at its place: a device that was removed before it, or a signature that no key makes. */
    fun refuseActor(): Moved<CommitRowOutcome> = lost(CommitRowOutcome.Invalid)

    /**
     * The commits that this phone missed, with their places. All of them came before [rowSeq], the row that showed the gap. A gap is no fork.
     * False: they do not hold, and the conversation is unverifiable; that includes one signed by a device that was removed since. While a change
     * of a signer waits for a person, the caller waits too and does not ask.
     */
    fun fillGap(commits: List<Fetched>, rowSeq: ULong, keys: CurrentKeys): Moved<Boolean> {
        if (unverifiable || kind != ConversationKind.Group) return same(false)
        val entries = receive.toMutableList()
        var waiting = ahead
        // What fitted before the one that does not is taken from what waits, as on the iPhone; the received chain stays.
        fun broken() = Moved(copy(ahead = waiting, unverifiable = true), false)
        for (f in commits.sortedBy { it.commit.commit.newVersion }) {
            val last = entries.last()
            if (f.commit.commit.newVersion <= last.state.version) {
                if (entries.none { it.hash == f.commit.commitHash }) return broken()
                continue
            }
            if (f.seq <= last.seq || f.seq >= rowSeq || !holds(f.commit, last.state, conversationID, keys.of)) return broken()
            if (waiting.isNotEmpty()) {
                if (waiting[0].hash != f.commit.commitHash) return broken()
                waiting = waiting.drop(1)
            }
            entries += Entry(f.commit, f.seq)
        }
        return Moved(copy(receive = entries, ahead = waiting), true)
    }

    /**
     * Whether an envelope sealed for the membership [version] and [hash] fits its place: they are those of the commit that covers [seq], and
     * [sender] is a member there. [seq] is null for an ephemeral one, which is checked as of now.
     */
    fun check(version: ULong, hash: Bytes32, sender: ID16, seq: ULong?): MembershipVerdict {
        if (unverifiable) return MembershipVerdict.Fork
        if (seq != null && kind == ConversationKind.Group && version > receiveState.version) return MembershipVerdict.NeedCommits
        val entry = (if (seq == null) receive.last() else receive.lastOrNull { it.seq < seq }) ?: return MembershipVerdict.NotMember
        if (entry.state.version != version) return MembershipVerdict.NotMember
        if (entry.hash != hash) return MembershipVerdict.Fork
        return when (entry.state.role(sender)) {
            null -> MembershipVerdict.NotMember
            MemberRole.Member -> MembershipVerdict.Member
            MemberRole.Admin -> MembershipVerdict.Admin
        }
    }

    // Sending

    /** Null when [account] may seal a message now. */
    fun sendRefusal(account: ID16): SendRefusal? = when {
        unverifiable -> SendRefusal.CannotVerify
        sendState.role(account) == null -> SendRefusal.NotMember
        else -> null
    }

    /**
     * 409 `membership_stale`: the version of the server's head, and the commits above the one that was sealed for. A head below what this phone
     * has is a server that lost something: nobody goes back to an earlier version. A commit signed by a device that is not in its account's list
     * now does not hold here. The caller looks for one first and leaves it to the queue, which judges it at its place.
     */
    fun handleStale(headVersion: ULong, commits: List<SignedCommit>, keys: CurrentKeys): Moved<StaleDecision> {
        if (unverifiable) return same(StaleDecision.CannotVerify)
        if (kind == ConversationKind.Dm) {
            // The server has another create of the same two. Its row moves the received chain later.
            val c = commits.lastOrNull()
            val isSame = c != null && c.commit.kind == ConversationKind.Dm && c.commit.members == receiveState.members && holds(c, null, conversationID, keys.of)
            if (c == null || !isSame) return same(StaleDecision.CannotVerify)
            return if (c.commitHash == sendState.hash) same(StaleDecision.Reseal) else Moved(copy(ahead = listOf(Entry(c, 0u))), StaleDecision.Reseal)
        }
        if (headVersion < sendState.version) return lost(StaleDecision.CannotVerify)
        val known = (receive + ahead).toMutableList()
        for (c in commits.sortedBy { it.commit.newVersion }) {
            val last = known.last().state
            if (c.commit.newVersion <= last.version) {
                if (known.none { it.hash == c.commitHash }) return lost(StaleDecision.CannotVerify)
                continue
            }
            if (!holds(c, last, conversationID, keys.of)) return lost(StaleDecision.CannotVerify)
            known += Entry(c, 0u)
        }
        // A head that its own commits do not reach: there is nothing to seal for.
        if (known.last().state.version != headVersion) return lost(StaleDecision.CannotVerify)
        return Moved(copy(ahead = known.drop(receive.size)), StaleDecision.Reseal)
    }

    /** 404 for a conversation that this phone has. */
    fun handleNotFound(): Moved<NotFoundDecision> =
        if (kind == ConversationKind.Dm && !unverifiable) same(NotFoundDecision.RecreateDM) else lost(NotFoundDecision.CannotVerify)

    private fun parts() = listOf(conversationID, kind, receive, ahead, unverifiable, lastRowSeq)
    override fun equals(other: Any?) = this === other || other is MembershipChain && parts() == other.parts()
    override fun hashCode() = parts().hashCode()
    override fun toString() = "MembershipChain"

    companion object {
        /**
         * The first row of a conversation is a commit. [chain] is what the server has from version 1 up to it, each with its place; every
         * actor's key may be of any list of its account. Null when the chain does not hold: "Can't verify this group."
         */
        fun bootstrap(chain: List<Fetched>, row: SignedCommit, rowSeq: ULong, keys: BootstrapKeys): MembershipChain? {
            val last = chain.lastOrNull() ?: return null
            if (last.commit.commitHash != row.commitHash || last.seq != rowSeq) return null
            val entries = mutableListOf<Entry>()
            for (f in chain) {
                val before = entries.lastOrNull()
                if (before != null && before.seq >= f.seq || !holds(f.commit, before?.state, row.commit.conversationID, keys.of)) return null
                entries += Entry(f.commit, f.seq)
            }
            return MembershipChain(row.commit.conversationID, entries[0].state.kind, entries, emptyList(), false, rowSeq)
        }

        /** The maker's own conversation until its `commit` row comes. `seq` 0 covers every row. */
        fun created(commit: SignedCommit, actorKey: Bytes32): MembershipChain? {
            if (!CommitRules.isValid(commit.commit, null) || !commit.isSignedBy(actorKey)) return null
            return MembershipChain(commit.commit.conversationID, commit.commit.kind, listOf(Entry(commit, 0u)), emptyList(), false, 0u)
        }

        private fun holds(c: SignedCommit, prev: MembershipState?, conversation: ID16, key: (ID16, ID16) -> Bytes32?): Boolean {
            if (c.commit.conversationID != conversation || !CommitRules.isValid(c.commit, prev)) return false
            return c.isSignedBy(key(c.commit.actorAccount, c.commit.actorDevice) ?: return false)
        }
    }
}
