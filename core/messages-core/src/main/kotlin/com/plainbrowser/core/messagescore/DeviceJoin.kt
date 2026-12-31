package com.plainbrowser.core.messagescore

import java.nio.ByteBuffer

enum class JoinError {
    /** The code has a key that nobody can seal to. */
    Seal,

    /** The answer to another code, a changed byte, or an answer of somebody who did not see the code. All look the same. */
    Open,
}

class JoinException(val error: JoinError) : MessagesRefusal(error.name)

/**
 * Use Another Device (protocol 6A). The new device shows a code, and the old one answers through the server with the account key, sealed to the code.
 * The secret of the code goes only from screen to camera: the server knows the join id and the [Code.commit], can open nothing and can forge no
 * answer. The answer also names the newest device list, so that the server cannot hand the new device an older one.
 */
object DeviceJoin {
    /** How a scanner knows a code of this kind, with its version. */
    const val PREFIX = "plainjoin1:"
    private const val CODE_BYTES = 2 * ID16.SIZE + 3 * 32 + 1
    private const val ANSWER_BYTES = Secret.SIZE + 8 + Bytes32.SIZE
    private val pskID = ByteWriter(32).apply { label("plain.devicejoin.psk.v1") }.data

    enum class Kind(val raw: Int) {
        Phone(1), Tablet(2);

        companion object {
            fun of(raw: Int): Kind? = entries.firstOrNull { it.raw == raw }
        }
    }

    /**
     * What the code holds. [recipient] is a key for this one answer and [deviceKey] the one the new device will sign with. It takes [secret] over, and
     * [close] clears it. What [text] gave out cannot be cleared: ask for it only to draw it.
     */
    class Code(val account: ID16, val join: ID16, private val secret: Secret, val recipient: Bytes32, val deviceKey: Bytes32, val kind: Kind) : AutoCloseable {
        /** The text of the QR code. */
        fun text(): String {
            val raw = ByteArray(CODE_BYTES)
            try {
                secret.read {
                    ByteBuffer.wrap(raw).put(account.bytes).put(join.bytes).put(it).put(recipient.raw).put(deviceKey.raw).put(kind.raw.toByte())
                }
                return PREFIX + Base64URL.encode(raw)
            } finally {
                raw.fill(0)
            }
        }

        /** What the new device tells the server, and what the old one compares with the code it scanned. There is no secret in it. */
        val commit: Bytes32
            get() = Crypto.sha256(ByteWriter(128).apply { label("plain.devicejoin.commit.v1"); id(join); b32(recipient); b32(deviceKey); u8(kind.raw) }.data)

        internal val info: ByteArray
            get() = ByteWriter(128).apply { label("plain.devicejoin.v1"); id(account); id(join); b32(deviceKey); b32(recipient) }.data

        internal val psk get() = Crypto.SharedSecret(secret, pskID.copyOf())

        override fun close() = secret.close()
        override fun toString() = "Code"

        companion object {
            /** Null for everything that is not exactly a code of version 1. */
            fun read(text: String): Code? {
                if (!text.startsWith(PREFIX)) return null
                val raw = Base64URL.decode(text.substring(PREFIX.length)) ?: return null
                try {
                    if (raw.size != CODE_BYTES) return null
                    val kind = Kind.of(raw.last().toInt()) ?: return null
                    val r = ByteReader(raw)
                    return Code(r.id(), r.id(), Secret.owning(r.bytes(Secret.SIZE)), r.b32(), r.b32(), kind)
                } finally {
                    raw.fill(0)
                }
            }
        }
    }

    /** What the answer holds: the seed of the account key, and the device list that the old device had accepted. [close] clears the seed. */
    class Answer(val seed: Secret, val listVersion: ULong, val listHash: Bytes32) : AutoCloseable {
        override fun close() = seed.close()
        override fun toString() = "Answer"
    }

    /** The step of the old device. [answer] stays the caller's. */
    fun seal(answer: Answer, code: Code): SealedEnvelope {
        val plain = ByteArray(ANSWER_BYTES)
        try {
            answer.seed.read { ByteBuffer.wrap(plain).put(it).putLong(answer.listVersion.toLong()).put(answer.listHash.raw) }
            return Crypto.seal(plain, code.recipient, code.info, code.psk) ?: throw JoinException(JoinError.Seal)
        } finally {
            plain.fill(0)
        }
    }

    /** The step of the new device, with the code it showed and the private half of its [Code.recipient]. */
    fun open(sealed: SealedEnvelope, code: Code, privateKey: PrekeyPrivate): Answer {
        // A closed key is a mistake of the caller whatever the answer is.
        privateKey.read { }
        code.psk.secret.read { }
        if (privateKey.publicKey != code.recipient) throw JoinException(JoinError.Open)
        val plain = Crypto.open(sealed, privateKey, code.info, code.psk) ?: throw JoinException(JoinError.Open)
        try {
            if (plain.size != ANSWER_BYTES) throw JoinException(JoinError.Open)
            val r = ByteReader(plain)
            return Answer(Secret.owning(r.bytes(Secret.SIZE)), r.u64(), r.b32())
        } finally {
            plain.fill(0)
        }
    }
}
