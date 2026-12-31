package com.plainbrowser.core.messagescore

/**
 * `AP` of protocol 10A: the device on which a person accepted a request says so. It names the chat, the commit that made it (the request), who
 * asked and who accepted, so it holds for nothing else.
 */
data class AcceptStatement(
    val conversationID: ID16, val requestHash: Bytes32, val requesterAccount: ID16, val acceptorAccount: ID16, val acceptorDevice: ID16, val issuedAt: ULong,
) {
    fun encoded(): ByteArray = ByteWriter(ENCODED_LENGTH).apply {
        label(LABEL)
        id(conversationID)
        b32(requestHash)
        id(requesterAccount)
        id(acceptorAccount)
        id(acceptorDevice)
        u64(issuedAt)
    }.data

    override fun toString() = "AcceptStatement"

    companion object {
        private const val LABEL = "plain.accept.v1"
        const val ENCODED_LENGTH = 120

        fun parse(bytes: ByteArray): AcceptStatement = ByteReader(bytes).run {
            label(LABEL)
            AcceptStatement(id(), b32(), id(), id(), id(), u64()).also { finish() }
        }
    }
}

/** What the server says of an accept, beside its bare word. No proof at all is null, which is something else than one that cannot be read. */
sealed interface AcceptProof {
    data object Unreadable : AcceptProof

    companion object {
        /** The member `proof` of a row or of a member of a chat (wire 8). Null only when it is not there or `null`. */
        fun read(row: JSONObjectReader): AcceptProof? = row.optional("proof", nullIsAbsent = true) { name ->
            try {
                row.obj(name).let { SignedAccept(it.data("ap"), it.data("sig")) }
            } catch (_: MessagesRefusal) {
                Unreadable
            }
        }
    }
}

/** A statement with its signature, as it travels. */
class SignedAccept(ap: ByteArray, sig: ByteArray) : Signed(ap, sig), AcceptProof {
    val ap: ByteArray get() = bytes

    /** Read from the bytes that are kept ([SignedDeviceList.list]). */
    val statement = AcceptStatement.parse(bytes)

    fun isSignedBy(deviceKey: Bytes32): Boolean = verifies(deviceKey)

    /**
     * Rules 2, 3 and 5 of protocol 10A for the account that asked: the statement answers the commit with which [own] made this chat, and [peer]
     * accepted, not more than ten minutes before it or after now. Whose signature it is, [AcceptRules.judge] asks.
     */
    fun answers(create: SignedCommit, own: ID16, peer: ID16, nowMs: ULong): Boolean {
        val c = create.commit
        val s = statement
        if (c.kind != ConversationKind.Dm || c.op != CommitOp.Create || c.actorAccount != own || own == peer) return false
        if (c.conversationID != Identifiers.dmConversationID(own, peer) || s.conversationID != c.conversationID || s.requestHash != create.commitHash) return false
        if (s.requesterAccount != own || s.acceptorAccount != peer) return false
        val skew = MessagesRules.clockSkewAheadMs
        return s.issuedAt >= c.issuedAt - minOf(c.issuedAt, skew) && s.issuedAt - minOf(s.issuedAt, skew) <= nowMs
    }

    /** The body of `POST …/accept`. */
    fun request(): ByteArray = objectOf("proof" to objectOf("ap" to jsonOf(Base64URL.encode(ap)), "sig" to jsonOf(Base64URL.encode(sig)))).serialized()

    companion object {
        fun signing(statement: AcceptStatement, key: DeviceKey): SignedAccept = statement.encoded().let { SignedAccept(it, key.sign(it)) }
    }
}
