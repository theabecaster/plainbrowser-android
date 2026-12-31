package sp2

enum class EnvelopeClass(val raw: Int, val wireName: String) {
    MESSAGE(1, "message"), CONTROL(2, "control"), SELF(3, "self"), EPHEMERAL(4, "ephemeral")
}

enum class Notify(val raw: Int, val wireName: String) {
    NONE(0, "none"), NORMAL(1, "normal"), QUIET(2, "quiet"), PING(3, "ping"), RETRACT(4, "retract")
}

data class ReplyTarget(val clientId: Bytes, val senderAccount: Bytes) {
    init { require(clientId.size == 16 && senderAccount.size == 16) { "an id has 16 bytes" } }
}

/** The header `H` (protocol 8): 200 bytes, or 232 with a reply target. It travels inside the sealed bytes. */
data class EnvelopeHeader(
    val envelopeClass: EnvelopeClass, val notify: Notify, val conversationId: Bytes, val membershipVersion: ULong,
    val membershipHash: Bytes, val senderAccount: Bytes, val senderDevice: Bytes, val recipientAccount: Bytes,
    val recipientDevice: Bytes, val prekeyId: Bytes, val clientId: Bytes, val senderTs: ULong, val reply: ReplyTarget?,
    val bodyLen: UInt, val bodyHash: Bytes,
) {
    init {
        val ids = listOf(conversationId, senderAccount, senderDevice, recipientAccount, recipientDevice, prekeyId, clientId)
        require(ids.all { it.size == 16 } && membershipHash.size == 32 && bodyHash.size == 32) { "a field of the header has a wrong length" }
    }

    fun encoded(): ByteArray = ByteWriter(232).apply {
        u8(1).u8(envelopeClass.raw).u8(notify.raw).id(conversationId).u64(membershipVersion).b32(membershipHash)
        id(senderAccount).id(senderDevice).id(recipientAccount).id(recipientDevice).id(prekeyId).id(clientId).u64(senderTs)
        if (reply == null) u8(0) else u8(1).id(reply.clientId).id(reply.senderAccount)
        u32(bodyLen.toInt()).b32(bodyHash)
    }.done()

    companion object {
        fun read(r: ByteReader): EnvelopeHeader {
            if (r.u8() != 1) throw CanonicalException("version")
            val envelopeClass = r.u8().let { raw -> EnvelopeClass.entries.find { it.raw == raw } } ?: throw CanonicalException("class")
            val notify = r.u8().let { raw -> Notify.entries.find { it.raw == raw } } ?: throw CanonicalException("notify")
            val header = EnvelopeHeader(
                envelopeClass, notify, conversationId = r.id(), membershipVersion = r.u64(), membershipHash = r.b32(),
                senderAccount = r.id(), senderDevice = r.id(), recipientAccount = r.id(), recipientDevice = r.id(),
                prekeyId = r.id(), clientId = r.id(), senderTs = r.u64(),
                reply = when (r.u8()) {
                    0 -> null
                    1 -> ReplyTarget(r.id(), r.id())
                    else -> throw CanonicalException("reply")
                },
                bodyLen = r.u32(), bodyHash = r.b32(),
            )
            if (header.bodyLen !in 1u..Envelope.MAX_RESEND_BODY.toUInt()) throw CanonicalException("body_len")
            if (Envelope.clientIdTimestamp(header.clientId) != header.senderTs) throw CanonicalException("sender_ts")
            return header
        }
    }
}

class EnvelopePlaintext(val header: EnvelopeHeader, val headerBytes: ByteArray, val body: ByteArray, val sig: ByteArray, val bucket: Int)

/** The reasons of the pinned Swift: `SealError` and `DecryptFailure`, with the names the vectors use. */
enum class EnvelopeFailure(val wireName: String) {
    BODY_LENGTH("bodyLength"), HEADER_MISMATCH("headerMismatch"), CRYPTO("crypto"), UNDECRYPTABLE("undecryptable"), MALFORMED("malformed")
}

class EnvelopeException(val failure: EnvelopeFailure) : Exception(failure.wireName)

/**
 * Sign, pad, seal, and back (protocol 8). [seal] clears its padded plaintext. The body given to it, the plaintext of [decrypt] and
 * the parts that [parse] takes out of it are the caller's.
 */
class Envelope(private val crypto: MessagesCrypto) {
    fun seal(header: EnvelopeHeader, body: ByteArray, deviceSeed: Secret, recipientPrekey: Bytes, resend: Boolean = false): Sealed {
        if (body.size !in 1..(if (resend) MAX_RESEND_BODY else MAX_BODY)) throw EnvelopeException(EnvelopeFailure.BODY_LENGTH)
        val fits = header.bodyLen == body.size.toUInt() && header.bodyHash == sha256(body) &&
            header.prekeyId == prekeyId(recipientPrekey) && clientIdTimestamp(header.clientId) == header.senderTs
        if (!fits) throw EnvelopeException(EnvelopeFailure.HEADER_MISMATCH)
        val h = header.encoded()
        return try {
            val p = plaintext(h, body, crypto.sign(signedBytes(h), deviceSeed), resend, header.envelopeClass == EnvelopeClass.EPHEMERAL)
            try {
                crypto.seal(p, recipientPrekey.raw, info(header.recipientAccount, header.recipientDevice, header.prekeyId))
            } finally {
                p.fill(0)
            }
        } catch (_: CryptoException) {
            throw EnvelopeException(EnvelopeFailure.CRYPTO)
        }
    }

    /** Step 2 of "Opening". A wrong recipient, a changed byte and an `enc` of low order all fail here, and all look the same. */
    fun decrypt(sealed: Sealed, prekey: Secret, recipientAccount: Bytes, recipientDevice: Bytes): ByteArray = try {
        val prekeyId = prekeyId(Bytes(crypto.agreementPublicKey(prekey)))
        crypto.open(sealed, prekey, info(recipientAccount, recipientDevice, prekeyId))
    } catch (_: CryptoException) {
        throw EnvelopeException(EnvelopeFailure.UNDECRYPTABLE)
    }

    fun isSigned(p: EnvelopePlaintext, deviceKey: Bytes): Boolean = crypto.verify(p.sig, signedBytes(p.headerBytes), deviceKey.raw)

    companion object {
        const val MAX_BODY = 15_000
        const val MAX_RESEND_BODY = 21_000
        private const val EPHEMERAL_BUCKET = 512
        private const val RESEND_BUCKET = 32_768
        private const val SIGNATURE = 64
        private const val TAG = 16
        private val BUCKETS = listOf(256, 512, 1024, 2048, 4096, 8192, 16_384)

        fun signedBytes(header: ByteArray): ByteArray = ByteWriter(256).label("plain.envelope.v1").bytes(header).done()

        fun info(recipientAccount: Bytes, recipientDevice: Bytes, prekeyId: Bytes): ByteArray =
            ByteWriter(62).label("plain.hpke.v1").id(recipientAccount).id(recipientDevice).id(prekeyId).done()

        fun prekeyId(prekey: Bytes): Bytes = Bytes(sha256(ByteWriter(64).label("plain.prekeyid.v1").b32(prekey).done()).raw.copyOf(16))

        /** The 48 bits of time in a UUIDv7, or null when the id is not one. */
        fun clientIdTimestamp(id: Bytes): ULong? {
            val r = ByteReader(id.raw)
            val hi = r.u64()
            val lo = r.u64()
            return (hi shr 16).takeIf { (hi shr 12) and 0xFu == 7uL && lo shr 62 == 2uL }
        }

        private fun bucket(length: Int, resend: Boolean, ephemeral: Boolean): Int? =
            if (ephemeral) EPHEMERAL_BUCKET.takeIf { length <= it }
            else BUCKETS.firstOrNull { length <= it } ?: RESEND_BUCKET.takeIf { resend && length <= it }

        private fun isBucket(length: Int) = length in BUCKETS || length == RESEND_BUCKET

        fun isCiphertextLength(length: Int): Boolean = isBucket(length - TAG)

        /** `P` = `H || body || sig`, then zeros to the bucket. */
        fun plaintext(header: ByteArray, body: ByteArray, sig: ByteArray, resend: Boolean, ephemeral: Boolean): ByteArray {
            val bucket = bucket(header.size + body.size + sig.size, resend, ephemeral) ?: throw EnvelopeException(EnvelopeFailure.BODY_LENGTH)
            val p = ByteArray(bucket)
            header.copyInto(p)
            body.copyInto(p, header.size)
            sig.copyInto(p, header.size + body.size)
            return p
        }

        /** Step 3 of "Opening": a bucket long, a version 1 header, the body, 64 bytes of signature, and only zeros after them. */
        fun parse(p: ByteArray): EnvelopePlaintext {
            if (!isBucket(p.size)) throw EnvelopeException(EnvelopeFailure.MALFORMED)
            try {
                val r = ByteReader(p)
                val header = EnvelopeHeader.read(r)
                val headerBytes = p.copyOf(r.offset)
                val body = r.bytes(header.bodyLen.toInt())
                val sig = r.bytes(SIGNATURE)
                if ((r.offset until p.size).any { p[it] != 0.toByte() }) throw CanonicalException("padding")
                if (header.envelopeClass == EnvelopeClass.EPHEMERAL && p.size != EPHEMERAL_BUCKET) throw CanonicalException("ephemeral")
                return EnvelopePlaintext(header, headerBytes, body, sig, p.size)
            } catch (_: CanonicalException) {
                throw EnvelopeException(EnvelopeFailure.MALFORMED)
            }
        }
    }
}
