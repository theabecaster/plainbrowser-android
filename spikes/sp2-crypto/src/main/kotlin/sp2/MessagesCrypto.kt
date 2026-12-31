package sp2

/** HPKE's pre-shared key: only who has the secret seals or opens. RFC 9180, 5.1.2 and 9.5, asks for 32 bytes or more, and an id. */
class Psk(val secret: Secret, val id: ByteArray) {
    init { require(id.isNotEmpty()) { "a PSK has an id" } }
}

class Sealed(val enc: ByteArray, val ct: ByteArray)

/** Not sealed or not opened. It has no reason and no cause in it, for logs as little as for anyone else. */
class CryptoException : Exception("refused")

/**
 * The crypto seam: raw keys in, raw bytes out. One HPKE suite, DHKEM(X25519, HKDF-SHA256), HKDF-SHA256, ChaCha20-Poly1305,
 * in base mode or PSK mode, one message for each context, no associated data. The caller owns what it gives and gets, and clears
 * the secrets and the plaintexts.
 */
interface MessagesCrypto {
    fun agreementPublicKey(privateKey: Secret): ByteArray

    fun seal(plaintext: ByteArray, recipient: ByteArray, info: ByteArray, psk: Psk? = null): Sealed

    fun open(sealed: Sealed, privateKey: Secret, info: ByteArray, psk: Psk? = null): ByteArray

    fun signingPublicKey(seed: Secret): ByteArray

    fun sign(message: ByteArray, seed: Secret): ByteArray

    /** Says what CryptoKit says, also for keys and signatures that no honest signer makes ([OddSignatures]). */
    fun verify(signature: ByteArray, message: ByteArray, key: ByteArray): Boolean
}
