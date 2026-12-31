package sp2

/** Use Another Device (protocol 6A): the code a new device shows, and the sealed account key it gets back. */
class DeviceJoin(private val crypto: MessagesCrypto) {
    enum class Kind(val raw: Int) { PHONE(1), PAD(2) }

    /** What the code carries. It owns [secret]; [close] clears it. It has the equality of an object, and its `toString` shows nothing. */
    class Code(val account: Bytes, val join: Bytes, val secret: Secret, val recipient: Bytes, val deviceKey: Bytes, val kind: Kind) : AutoCloseable {
        init {
            require(account.size == 16 && join.size == 16 && recipient.size == 32 && deviceKey.size == 32) { "a field of the code has a wrong length" }
        }

        /** For the QR code. The secret is in it, and a `String` cannot be cleared: make it once, show it, let it go. */
        fun text(): String {
            val raw = ByteArray(CODE)
            try {
                ByteWriter(raw).id(account).id(join).secret(secret).b32(recipient).b32(deviceKey).u8(kind.raw).full()
                return PREFIX + Base64Url.encode(raw)
            } finally {
                raw.fill(0)
            }
        }

        /** What the server gets: no secret in it. `En` before `Dn`, as in the code. */
        val commit: Bytes
            get() = sha256(ByteWriter(128).label("plain.devicejoin.commit.v1").id(join).b32(recipient).b32(deviceKey).u8(kind.raw).done())

        /** `Dn` before `En`, the other way round than in the code and the commitment. */
        val info: ByteArray
            get() = ByteWriter(128).label("plain.devicejoin.v1").id(account).id(join).b32(deviceKey).b32(recipient).done()

        override fun close() = secret.close()
        override fun toString() = "Code"

        companion object {
            /** Null for anything that is not exactly a version 1 code. */
            fun read(text: String): Code? {
                if (!text.startsWith(PREFIX)) return null
                val raw = Base64Url.decode(text.substring(PREFIX.length)) ?: return null
                try {
                    if (raw.size != CODE) return null
                    val kind = Kind.entries.find { it.raw == raw.last().toInt() } ?: return null
                    val r = ByteReader(raw)
                    return Code(r.id(), r.id(), r.secret(), r.b32(), r.b32(), kind)
                } finally {
                    raw.fill(0)
                }
            }
        }
    }

    /** What the answer holds. It owns [seed], the private key of the account; [close] clears it. */
    class Payload(val seed: Secret, val listVersion: ULong, val listHash: Bytes) : AutoCloseable {
        init { require(listHash.size == 32) { "a hash has 32 bytes" } }

        override fun close() = seed.close()
        override fun toString() = "Payload"
    }

    /** The reasons of the pinned Swift, with the names the vectors use. */
    enum class Failure(val wireName: String) { SEAL("seal"), OPEN("open") }

    class JoinException(val failure: Failure) : Exception(failure.wireName)

    fun seal(payload: Payload, code: Code): Sealed {
        val plain = ByteArray(PAYLOAD)
        return try {
            ByteWriter(plain).secret(payload.seed).u64(payload.listVersion).b32(payload.listHash).full()
            crypto.seal(plain, code.recipient.raw, code.info, Psk(code.secret, pskId))
        } catch (_: CryptoException) {
            throw JoinException(Failure.SEAL)
        } finally {
            plain.fill(0)
        }
    }

    fun open(sealed: Sealed, code: Code, privateKey: Secret): Payload {
        var plain: ByteArray? = null
        try {
            // An answer sealed to another key, with this code's info and secret, opens in HPKE. Only this comparison refuses it.
            val isKeyOfCode = Bytes(crypto.agreementPublicKey(privateKey)) == code.recipient
            if (!isKeyOfCode) throw JoinException(Failure.OPEN)
            plain = crypto.open(sealed, privateKey, code.info, Psk(code.secret, pskId))
            // Before a seed is taken out of it, so that none is left behind.
            if (plain.size != PAYLOAD) throw JoinException(Failure.OPEN)
            val r = ByteReader(plain)
            return Payload(r.secret(), r.u64(), r.b32())
        } catch (_: CryptoException) {
            throw JoinException(Failure.OPEN)
        } finally {
            plain?.fill(0)
        }
    }

    companion object {
        const val PREFIX = "plainjoin1:"
        private const val CODE = 129
        private const val PAYLOAD = 72
        val pskId: ByteArray get() = ByteWriter(32).label("plain.devicejoin.psk.v1").done()
    }
}
