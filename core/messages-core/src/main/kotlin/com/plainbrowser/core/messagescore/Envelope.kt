package com.plainbrowser.core.messagescore

/** An envelope as it travels: the encapsulated key of HPKE and the ciphertext. */
class SealedEnvelope(val enc: Bytes32, ct: ByteArray) {
    private val value = ct.clone()
    val ct: ByteArray get() = value.clone()

    override fun equals(other: Any?) = other is SealedEnvelope && enc == other.enc && value.contentEquals(other.value)
    override fun hashCode() = 31 * enc.hashCode() + value.contentHashCode()
    override fun toString() = "SealedEnvelope"
}

/** Why an envelope was not sealed: a mistake of the caller, or a prekey that is no key. */
enum class SealError { BodyLength, HeaderMismatch, Crypto }

class SealException(val error: SealError) : MessagesRefusal(error.name)

/** Why an envelope did not open, before anything in it is known to be true (protocol 8 "Opening", steps 1 to 3). */
enum class DecryptFailure {
    /** HPKE did not open it. A wrong recipient, a changed byte and a bad key all look the same, also in the exception. */
    Undecryptable,

    /** It opened, and is no well-formed plaintext. */
    Malformed,
}

class DecryptException(val failure: DecryptFailure) : MessagesRefusal(failure.name)

/**
 * What was inside an envelope, taken apart: `H || body || sig` without its padding. Nothing of it is true before [Opening] has checked it.
 * Only [Envelope.parse] makes one, so the header and its bytes belong together.
 */
class EnvelopePlaintext internal constructor(
    val header: EnvelopeHeader,
    private val headerValue: ByteArray,
    private val bodyValue: ByteArray,
    private val sigValue: ByteArray,
    /** The length with the padding. */
    val bucket: Int,
) {
    /** The exact bytes of the header: the signature and a report cover these. */
    val headerBytes: ByteArray get() = headerValue.clone()
    val body: ByteArray get() = bodyValue.clone()
    val bodySize: Int get() = bodyValue.size
    val sig: ByteArray get() = sigValue.clone()

    /** `S`, what the sender's device signed. */
    val signedBytes: ByteArray get() = Envelope.signedBytes(headerValue)

    fun isSigned(deviceKey: Bytes32): Boolean = Crypto.verify(sigValue, signedBytes, deviceKey)
    internal fun isBodyOfHeader(): Boolean = Crypto.sha256(bodyValue) == header.bodyHash

    override fun equals(other: Any?) = other is EnvelopePlaintext && bucket == other.bucket && headerValue.contentEquals(other.headerValue) &&
        bodyValue.contentEquals(other.bodyValue) && sigValue.contentEquals(other.sigValue)
    override fun hashCode() = 31 * headerValue.contentHashCode() + sigValue.contentHashCode()
    override fun toString() = "EnvelopePlaintext"
}

/** Sign, pad and seal, and the way back (protocol 8). */
object Envelope {
    private const val TAG_SIZE = 16

    fun signedBytes(header: ByteArray): ByteArray = ByteWriter().apply { label("plain.envelope.v1"); bytes(header) }.data

    /** Binds an envelope to one device and one of its prekeys: another one does not open it. */
    fun info(recipientAccount: ID16, recipientDevice: ID16, prekeyID: ID16): ByteArray =
        ByteWriter().apply { label("plain.hpke.v1"); id(recipientAccount); id(recipientDevice); id(prekeyID) }.data

    /** The smallest size that holds [length] bytes, null when none does. Only a resend may have the largest, and an ephemeral one has one size. */
    fun bucket(length: Int, resend: Boolean = false, ephemeral: Boolean = false): Int? = when {
        ephemeral -> MessagesRules.ephemeralBucket.takeIf { length <= it }
        else -> MessagesRules.paddingBuckets.firstOrNull { length <= it } ?: MessagesRules.resendBucket.takeIf { resend && length <= it }
    }

    fun isBucket(length: Int): Boolean = length in MessagesRules.paddingBuckets || length == MessagesRules.resendBucket

    /** The lengths that a `ct` may have: a bucket and the tag. */
    fun isCiphertextLength(length: Int): Boolean = isBucket(length - TAG_SIZE)

    /**
     * Signs [header] with the sender's device key, pads, and seals to the prekey of one device, each time with a key of its own that nobody can
     * give. [header] names the recipient and the prekey; it must agree with [body] and [recipientPrekey].
     */
    fun seal(header: EnvelopeHeader, body: ByteArray, deviceKey: DeviceKey, recipientPrekey: Bytes32, resend: Boolean = false): SealedEnvelope {
        // Of one state: what is hashed is what is sealed.
        val content = body.clone()
        try {
            if (content.size !in 1..(if (resend) MessagesRules.maxResendBodyBytes else MessagesRules.maxBodyBytes)) throw SealException(SealError.BodyLength)
            val fits = header.bodyLen == content.size.toUInt() && header.bodyHash == Crypto.sha256(content) &&
                header.prekeyID == Identifiers.prekeyID(recipientPrekey) && Identifiers.clientIDTimestamp(header.clientID) == header.senderTs
            if (!fits) throw SealException(SealError.HeaderMismatch)
            val h = header.encoded()
            val sig = deviceKey.sign(signedBytes(h))
            return padded(h, content, sig, resend, header.envelopeClass == EnvelopeClass.Ephemeral) {
                Crypto.seal(it, recipientPrekey, info(header.recipientAccount, header.recipientDevice, header.prekeyID))
            } ?: throw SealException(SealError.Crypto)
        } finally {
            content.fill(0)
        }
    }

    /** Lends `P` = `H || body || sig` and zeros up to its bucket, and clears it after [use], however that ends. */
    internal fun <T> padded(header: ByteArray, body: ByteArray, sig: ByteArray, resend: Boolean, ephemeral: Boolean, use: (ByteArray) -> T): T {
        val size = bucket(header.size + body.size + sig.size, resend, ephemeral) ?: throw SealException(SealError.BodyLength)
        val p = ByteArray(size)
        try {
            header.copyInto(p)
            body.copyInto(p, header.size)
            sig.copyInto(p, header.size + body.size)
            return use(p)
        } finally {
            p.fill(0)
        }
    }

    /** Steps 1 to 3 of "Opening": opens [sealed] with the ids of this device, and takes it apart. Nothing in it is checked yet ([Opening]). */
    fun open(sealed: SealedEnvelope, prekey: PrekeyPrivate, recipientAccount: ID16, recipientDevice: ID16): EnvelopePlaintext =
        decrypted(sealed, prekey, recipientAccount, recipientDevice, ::parse)

    /** Step 2. Lends `P`, and clears it after [use], however that ends. */
    internal fun <T> decrypted(sealed: SealedEnvelope, prekey: PrekeyPrivate, recipientAccount: ID16, recipientDevice: ID16, use: (ByteArray) -> T): T {
        val p = Crypto.open(sealed, prekey, info(recipientAccount, recipientDevice, prekey.prekeyID)) ?: throw DecryptException(DecryptFailure.Undecryptable)
        try {
            return use(p)
        } finally {
            p.fill(0)
        }
    }

    /** Step 3: [p] has the length of a bucket, begins with a header, holds its body and 64 bytes of signature, and the rest is zeros. */
    fun parse(p: ByteArray): EnvelopePlaintext {
        if (!isBucket(p.size)) throw DecryptException(DecryptFailure.Malformed)
        try {
            val r = ByteReader(p)
            val header = EnvelopeHeader.read(r)
            val body = r.bytes(header.bodyLen.toInt())
            val sig = r.bytes(Crypto.SIGNATURE_SIZE)
            if (r.bytes(r.remaining).any { it != 0.toByte() }) throw CanonicalException(CanonicalError.TrailingBytes)
            // That only a resend may be larger is decided with the body, in step 9.
            if (header.envelopeClass == EnvelopeClass.Ephemeral && p.size != MessagesRules.ephemeralBucket) throw CanonicalException(CanonicalError.BadLength)
            // Written again, not cut out: there is one spelling of a header.
            return EnvelopePlaintext(header, header.encoded(), body, sig, p.size)
        } catch (_: CanonicalException) {
            throw DecryptException(DecryptFailure.Malformed)
        }
    }
}
