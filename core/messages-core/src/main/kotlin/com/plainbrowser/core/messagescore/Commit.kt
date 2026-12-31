package com.plainbrowser.core.messagescore

enum class ConversationKind(val raw: Int) {
    Dm(1), Group(2);

    companion object {
        fun of(raw: Int): ConversationKind? = entries.firstOrNull { it.raw == raw }
    }
}

enum class MemberRole(val raw: Int) {
    Member(1), Admin(2);

    companion object {
        fun of(raw: Int): MemberRole? = entries.firstOrNull { it.raw == raw }
    }
}

enum class CommitOp(val raw: Int) {
    Create(1), Add(2), Remove(3), Leave(4), Promote(5), Demote(6);

    companion object {
        fun of(raw: Int): CommitOp? = entries.firstOrNull { it.raw == raw }
    }
}

data class Member(val account: ID16, val role: MemberRole) {
    override fun toString() = "Member"
}

/**
 * `C` of protocol 10: one change of who is in a conversation. [members] is everybody after it, sorted by account, at most 32; [targets] are
 * those it is about, sorted, at most 31. Whether the change is allowed is for [CommitRules].
 */
class Commit private constructor(
    val conversationID: ID16, val kind: ConversationKind, val predVersion: ULong, val predHash: Bytes32, val op: CommitOp, val actorAccount: ID16,
    val actorDevice: ID16, val issuedAt: ULong, targets: List<ID16>, members: List<Member>,
) {
    val targets: List<ID16> = java.util.List.copyOf(targets)
    val members: List<Member> = java.util.List.copyOf(members)

    init {
        if (predVersion == ULong.MAX_VALUE) throw CanonicalException(CanonicalError.BadValue)
        if (targets.size > MAX_TARGETS || members.size > MessagesRules.maxGroupMembers) throw CanonicalException(CanonicalError.BadCount)
        if (targets.zipWithNext().any { (a, b) -> a >= b }) throw CanonicalException(CanonicalError.Unsorted)
        if (members.zipWithNext().any { (a, b) -> a.account >= b.account }) throw CanonicalException(CanonicalError.Unsorted)
        // A create, and only a create, comes after nothing: version 0 and 32 zero bytes say so.
        if ((op == CommitOp.Create) != (predVersion == 0uL) || predVersion == 0uL && !predHash.isZero) throw CanonicalException(CanonicalError.BadValue)
    }

    val newVersion: ULong get() = predVersion + 1uL
    fun role(account: ID16): MemberRole? = members.firstOrNull { it.account == account }?.role

    fun encoded(): ByteArray = ByteWriter().apply {
        label(LABEL)
        id(conversationID)
        u8(kind.raw)
        u64(predVersion)
        b32(predHash)
        u64(newVersion)
        u8(op.raw)
        id(actorAccount)
        id(actorDevice)
        u64(issuedAt)
        u8(targets.size)
        targets.forEach(::id)
        u8(members.size)
        for (m in members) {
            id(m.account)
            u8(m.role.raw)
        }
    }.data

    private fun parts() = listOf(conversationID, kind, predVersion, predHash, op, actorAccount, actorDevice, issuedAt, targets, members)
    override fun equals(other: Any?) = other is Commit && parts() == other.parts()
    override fun hashCode() = parts().hashCode()
    override fun toString() = "Commit"

    companion object {
        private const val LABEL = "plain.commit.v1"
        private const val MAX_TARGETS = 31

        /** Puts targets and members in order. Refuses what no commit may say, one of them twice also. */
        fun of(
            conversationID: ID16, kind: ConversationKind, predVersion: ULong, predHash: Bytes32, op: CommitOp, actorAccount: ID16, actorDevice: ID16,
            issuedAt: ULong, targets: List<ID16>, members: List<Member>,
        ) = Commit(conversationID, kind, predVersion, predHash, op, actorAccount, actorDevice, issuedAt, targets.sorted(), members.sortedBy { it.account })

        /** The counts are judged before what they count is read. */
        fun parse(bytes: ByteArray): Commit = ByteReader(bytes).run {
            label(LABEL)
            val conversation = id()
            val kind = ConversationKind.of(u8()) ?: throw CanonicalException(CanonicalError.BadEnum)
            val predVersion = u64()
            val predHash = b32()
            val newVersion = u64()
            if (predVersion == ULong.MAX_VALUE || newVersion != predVersion + 1uL) throw CanonicalException(CanonicalError.BadValue)
            val op = CommitOp.of(u8()) ?: throw CanonicalException(CanonicalError.BadEnum)
            val account = id()
            val device = id()
            val issuedAt = u64()
            val targets = List(count(MAX_TARGETS)) { id() }
            val members = List(count(MessagesRules.maxGroupMembers)) { Member(id(), MemberRole.of(u8()) ?: throw CanonicalException(CanonicalError.BadEnum)) }
            finish()
            Commit(conversation, kind, predVersion, predHash, op, account, device, issuedAt, targets, members)
        }

        private fun ByteReader.count(most: Int): Int = u8().also { if (it > most) throw CanonicalException(CanonicalError.BadCount) }
    }
}

class SignedCommit(c: ByteArray, sig: ByteArray) : Signed(c, sig) {
    val c: ByteArray get() = bytes

    /** Read from the bytes that are kept ([SignedDeviceList.list]). */
    val commit = Commit.parse(bytes)

    /** `SHA-256(C || sig)`: the name of the membership after it. */
    val commitHash: Bytes32 = hashOfAll()

    fun isSignedBy(deviceKey: Bytes32): Boolean = verifies(deviceKey)

    companion object {
        fun signing(commit: Commit, key: DeviceKey): SignedCommit = commit.encoded().let { SignedCommit(it, key.sign(it)) }
    }
}
