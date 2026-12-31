package com.plainbrowser.core.messagescore

/**
 * An Ed25519 key pair, held as its seed of 32 bytes. It takes [seed] over, and [close] clears it; the public key stays. There is no way to
 * get the seed out but [readSeed], for the store and for the keys that are derived from it.
 */
sealed class SigningKey(private val seed: Secret) : AutoCloseable {
    val publicKey: Bytes32 = Crypto.signingPublicKey(seed)

    internal fun sign(message: ByteArray): ByteArray = Crypto.sign(message, seed)

    /** Lends the bytes, as [Secret.read]. */
    fun <T> readSeed(use: (ByteArray) -> T): T = seed.read(use)
    override fun close() = seed.close()
    override fun toString(): String = javaClass.simpleName
}

/** Signs device lists and nothing else (protocol 4 and 5). */
class AccountKey(seed: Secret = Secret.random()) : SigningKey(seed)

/** Signs prekeys, envelopes, commits and reports (protocol 4). */
class DeviceKey(seed: Secret = Secret.random()) : SigningKey(seed)

/** The private half of a prekey, X25519, which opens what was sealed to it (protocol 7). It takes [raw] over, and [close] clears it. */
class PrekeyPrivate(private val raw: Secret = Secret.random()) : AutoCloseable {
    val publicKey: Bytes32 = Crypto.agreementPublicKey(raw)
    val prekeyID: ID16 get() = Identifiers.prekeyID(publicKey)

    /** Lends the bytes, as [Secret.read]. */
    fun <T> read(use: (ByteArray) -> T): T = raw.read(use)
    override fun close() = raw.close()
    override fun toString() = "PrekeyPrivate"
}
