package com.plainbrowser.core.messagescore

/** What an envelope is for the server (protocol 8). [raw] is its byte in the header, [wireName] its name in JSON. */
enum class EnvelopeClass(val raw: Int, val wireName: String) {
    Message(1, "message"), Control(2, "control"), SelfCopy(3, "self"), Ephemeral(4, "ephemeral");

    companion object {
        fun of(raw: Int): EnvelopeClass? = entries.firstOrNull { it.raw == raw }
        fun named(wireName: String): EnvelopeClass? = entries.firstOrNull { it.wireName == wireName }
    }
}

/** What the sender asks the server to push to one recipient (protocol 8). */
enum class Notify(val raw: Int, val wireName: String) {
    None(0, "none"), Normal(1, "normal"), Quiet(2, "quiet"), Ping(3, "ping"), Retract(4, "retract");

    companion object {
        fun of(raw: Int): Notify? = entries.firstOrNull { it.raw == raw }
        fun named(wireName: String): Notify? = entries.firstOrNull { it.wireName == wireName }
    }
}

/** The message that is answered: its id and who wrote it. */
data class ReplyTarget(val clientID: ID16, val senderAccount: ID16) {
    override fun toString() = "ReplyTarget"
}

/**
 * The header `H` of an envelope (protocol 8): 200 bytes, or 232 with a reply. It travels inside the sealed bytes, so nobody on the way sees
 * who writes to whom. It prints only its name.
 */
data class EnvelopeHeader(
    val envelopeClass: EnvelopeClass,
    val notify: Notify,
    val conversationID: ID16,
    val membershipVersion: ULong,
    val membershipHash: Bytes32,
    val senderAccount: ID16,
    val senderDevice: ID16,
    val recipientAccount: ID16,
    val recipientDevice: ID16,
    val prekeyID: ID16,
    val clientID: ID16,
    val senderTs: ULong,
    val reply: ReplyTarget?,
    val bodyLen: UInt,
    val bodyHash: Bytes32,
) {
    override fun toString() = "EnvelopeHeader"

    fun encoded(): ByteArray = ByteWriter(LENGTH_WITH_REPLY).apply {
        u8(MessagesRules.protocolVersion)
        u8(envelopeClass.raw)
        u8(notify.raw)
        id(conversationID)
        u64(membershipVersion)
        b32(membershipHash)
        id(senderAccount)
        id(senderDevice)
        id(recipientAccount)
        id(recipientDevice)
        id(prekeyID)
        id(clientID)
        u64(senderTs)
        if (reply == null) {
            u8(0)
        } else {
            u8(1)
            id(reply.clientID)
            id(reply.senderAccount)
        }
        u32(bodyLen)
        b32(bodyHash)
    }.data

    companion object {
        const val LENGTH = 200
        const val LENGTH_WITH_REPLY = 232

        /** A header alone, as a report carries it (protocol 12): nothing may follow. */
        fun parse(bytes: ByteArray): EnvelopeHeader = ByteReader(bytes.clone()).let { r -> read(r).also { r.finish() } }

        /** The header at the front of [r]. The caller decides what may follow. */
        internal fun read(r: ByteReader): EnvelopeHeader {
            if (r.u8() != MessagesRules.protocolVersion) throw CanonicalException(CanonicalError.BadValue)
            val header = EnvelopeHeader(
                envelopeClass = EnvelopeClass.of(r.u8()) ?: throw CanonicalException(CanonicalError.BadEnum),
                notify = Notify.of(r.u8()) ?: throw CanonicalException(CanonicalError.BadEnum),
                conversationID = r.id(), membershipVersion = r.u64(), membershipHash = r.b32(),
                senderAccount = r.id(), senderDevice = r.id(), recipientAccount = r.id(), recipientDevice = r.id(),
                prekeyID = r.id(), clientID = r.id(), senderTs = r.u64(),
                reply = when (r.u8()) {
                    0 -> null
                    1 -> ReplyTarget(r.id(), r.id())
                    else -> throw CanonicalException(CanonicalError.BadEnum)
                },
                bodyLen = r.u32().also { if (it !in 1u..MessagesRules.maxResendBodyBytes.toUInt()) throw CanonicalException(CanonicalError.BadCount) },
                bodyHash = r.b32(),
            )
            // The time is the one in the id, so the signature fixes it twice.
            if (Identifiers.clientIDTimestamp(header.clientID) != header.senderTs) throw CanonicalException(CanonicalError.BadValue)
            return header
        }
    }
}
