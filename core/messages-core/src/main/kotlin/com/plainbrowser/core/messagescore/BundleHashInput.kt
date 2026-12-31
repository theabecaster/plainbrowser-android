package com.plainbrowser.core.messagescore

/**
 * What one message is on its way to the server: an envelope for each device, and what the hash of all of it covers (wire 5). The request is
 * written from the same object, so that both say the same. The server makes the hash again and refuses another.
 */
class BundleHashInput(
    val clientID: ID16,
    val conversationID: ID16,
    val membershipVersion: ULong,
    val membershipHash: Bytes32,
    /** The message that an unsend takes away. The hash of none is that of 0. */
    val retractSeq: ULong?,
    excluded: List<ID16>,
    envelopes: List<Envelope>,
) {
    /** In the order given, both. The hash sorts them. */
    val excluded: List<ID16> = java.util.List.copyOf(excluded)
    val envelopes: List<Envelope> = java.util.List.copyOf(envelopes)

    data class Envelope(val deviceID: ID16, val prekeyID: ID16, val envelopeClass: EnvelopeClass, val notify: Notify, val sealed: SealedEnvelope) {
        override fun toString() = "Envelope"
    }

    /** Refuses a bundle that has none: no envelope or more than 160, two for one device, more than 255 left out, or one of them twice. */
    fun hash(): Bytes32 {
        val out = excluded.sorted()
        val all = envelopes.sortedBy { it.deviceID }
        if (out.size > MAX_EXCLUDED || all.size !in 1..MessagesRules.maxEnvelopesPerBundle) throw CanonicalException(CanonicalError.BadCount)
        if (out.zipWithNext().any { (a, b) -> a == b }) throw CanonicalException(CanonicalError.Unsorted)
        if (all.zipWithNext().any { (a, b) -> a.deviceID == b.deviceID }) throw CanonicalException(CanonicalError.Unsorted)
        return Crypto.sha256(ByteWriter().apply {
            label("plain.bundle.v1")
            id(clientID)
            id(conversationID)
            u64(membershipVersion)
            b32(membershipHash)
            u64(retractSeq ?: 0uL)
            u8(out.size)
            out.forEach(::id)
            u16(all.size)
            for (e in all) {
                val ct = e.sealed.ct
                id(e.deviceID)
                id(e.prekeyID)
                u8(e.envelopeClass.raw)
                u8(e.notify.raw)
                b32(e.sealed.enc)
                u32(ct.size.toUInt())
                bytes(ct)
            }
        }.data)
    }

    override fun toString() = "BundleHashInput"

    private companion object {
        /** One byte counts them. */
        const val MAX_EXCLUDED = 255
    }
}
