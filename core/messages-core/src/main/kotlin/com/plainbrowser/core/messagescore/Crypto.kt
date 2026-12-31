package com.plainbrowser.core.messagescore

import java.security.MessageDigest
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.bouncycastle.crypto.AsymmetricCipherKeyPair
import org.bouncycastle.crypto.InvalidCipherTextException
import org.bouncycastle.crypto.RuntimeCryptoException
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.hpke.HPKE
import org.bouncycastle.crypto.hpke.HPKEContextWithEncapsulation
import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.bouncycastle.math.ec.rfc8032.Ed25519

/**
 * Hashes and AES from the platform, Ed25519, X25519 and HPKE from Bouncy Castle's lightweight API (SP-2, docs/decisions.md). Safe on any thread. Bouncy
 * Castle copies every secret it gets, and its copies cannot be cleared.
 */
object Crypto {
    fun sha256(data: ByteArray): Bytes32 = checkNotNull(Bytes32.of(MessageDigest.getInstance("SHA-256").digest(data)))
    fun sha512(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-512").digest(data)

    /**
     * Says what CryptoKit says, also for keys and signatures that no honest signer makes ([OddSignatures]); false for a signature that has
     * not 64 bytes and for a key that is none. Signatures are never compared with each other: CryptoKit's differ each time.
     */
    fun verify(signature: ByteArray, message: ByteArray, key: Bytes32): Boolean {
        if (signature.size != SIGNATURE_SIZE) return false
        val raw = key.raw
        if (OddSignatures.concerns(signature, raw)) return OddSignatures.verify(signature, message, raw)
        return Ed25519.verify(signature, 0, raw, 0, message, 0, message.size)
    }

    internal fun sign(message: ByteArray, seed: Secret): ByteArray = seed.read {
        Ed25519Signer().run {
            init(true, Ed25519PrivateKeyParameters(it))
            update(message, 0, message.size)
            generateSignature()
        }
    }

    internal fun signingPublicKey(seed: Secret): Bytes32 = seed.read { publicKey(Ed25519PrivateKeyParameters(it).generatePublicKey().encoded) }
    internal fun agreementPublicKey(raw: Secret): Bytes32 = raw.read { publicKey(X25519PrivateKeyParameters(it).generatePublicKey().encoded) }

    /** The key schedule copies the secret, and that copy cannot be cleared. */
    internal fun hmacSHA256(key: Secret, message: ByteArray): Bytes32 = checkNotNull(Bytes32.of(mac(key, message)))

    /** The same for what is a key itself. */
    internal fun hmacSecret(key: Secret, message: ByteArray): Secret = Secret.owning(mac(key, message))

    private fun mac(key: Secret, message: ByteArray): ByteArray = key.read {
        Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(it, "HmacSHA256")); doFinal(message) }
    }

    /** 32 bytes of HKDF-SHA256 (RFC 5869) from the seed of [key]. */
    internal fun derive(key: SigningKey, salt: ByteArray, info: ByteArray): Secret = key.readSeed {
        val out = ByteArray(Secret.SIZE)
        HKDFBytesGenerator(SHA256Digest()).run { init(HKDFParameters(it, salt, info)); generateBytes(out, 0, out.size) }
        Secret.owning(out)
    }

    /**
     * HPKE of RFC 9180, without AAD: in base mode (protocol 8), or in the mode with a secret that both sides have, [psk] (protocol 6A). Each call has
     * a context of its own, so its one nonce is used once, and Bouncy Castle makes a new ephemeral key for it: there is no way to give either. Null
     * for a [recipient] that is no key.
     */
    internal fun seal(plaintext: ByteArray, recipient: Bytes32, info: ByteArray, psk: SharedSecret? = null): SealedEnvelope? =
        if (psk == null) hpkeSealed(plaintext, recipient) { hpke(HPKE.mode_base).setupBaseS(it, info) }
        else psk.secret.read { secret -> hpkeSealed(plaintext, recipient) { hpke(HPKE.mode_psk).SetupPSKS(it, info, secret, psk.id) } }

    private inline fun hpkeSealed(plaintext: ByteArray, recipient: Bytes32, setup: (X25519PublicKeyParameters) -> HPKEContextWithEncapsulation): SealedEnvelope? = orNull {
        val context = setup(X25519PublicKeyParameters(recipient.raw))
        SealedEnvelope(checkNotNull(Bytes32.of(context.encapsulation)), context.seal(NO_AAD, plaintext))
    }

    /** The way back. Null when it does not open, and nothing says why. The caller clears what it gets. */
    internal fun open(sealed: SealedEnvelope, prekey: PrekeyPrivate, info: ByteArray, psk: SharedSecret? = null): ByteArray? = prekey.read { raw ->
        val pair = X25519PrivateKeyParameters(raw).let { AsymmetricCipherKeyPair(it.generatePublicKey(), it) }
        if (psk == null) orNull { hpke(HPKE.mode_base).setupBaseR(sealed.enc.raw, pair, info).open(NO_AAD, sealed.ct) }
        else psk.secret.read { secret -> orNull { hpke(HPKE.mode_psk).setupPSKR(sealed.enc.raw, pair, info, secret, psk.id).open(NO_AAD, sealed.ct) } }
    }

    /** A secret that both sides have, with the name that says what it is for. */
    internal class SharedSecret(val secret: Secret, val id: ByteArray)

    /** ChaCha20-Poly1305 over the whole of [plaintext]: as many bytes, and the tag. Never twice with one [nonce] under one key. */
    internal fun sealBox(key: Secret, nonce: ByteArray, aad: ByteArray, plaintext: ByteArray): ByteArray = key.read {
        ByteArray(plaintext.size + TAG_SIZE).also { out -> chacha(true, it, nonce, aad, plaintext, plaintext.size, out) }
    }

    /** The way back. Null when the tag is wrong or there is none. The caller clears what it gets. */
    internal fun openBox(key: Secret, nonce: ByteArray, aad: ByteArray, sealed: ByteArray): ByteArray? {
        if (sealed.size < TAG_SIZE) return null
        val out = ByteArray(sealed.size - TAG_SIZE)
        try {
            key.read { chacha(false, it, nonce, aad, sealed, sealed.size, out) }
        } catch (_: InvalidCipherTextException) {
            out.fill(0)
            return null
        }
        return out
    }

    /** AES-256-GCM of `nonce || ciphertext || tag`. Null when it does not open. The caller clears what it gets. */
    internal fun openAESGCM(key: Secret, aad: ByteArray, sealed: ByteArray): ByteArray? {
        if (sealed.size < GCM_NONCE_SIZE + TAG_SIZE) return null
        return try {
            Cipher.getInstance("AES/GCM/NoPadding").run {
                key.read { init(Cipher.DECRYPT_MODE, SecretKeySpec(it, "AES"), GCMParameterSpec(TAG_BITS, sealed, 0, GCM_NONCE_SIZE)) }
                updateAAD(aad)
                doFinal(sealed, GCM_NONCE_SIZE, sealed.size - GCM_NONCE_SIZE)
            }
        } catch (_: AEADBadTagException) {
            null
        }
    }

    /** Seals one part of an attachment into [out] and says its length, 16 bytes more. [AttachmentCipher] gives each key and nonce once. */
    internal fun sealChunk(key: Bytes32, nonce: ByteArray, aad: ByteArray, plaintext: ByteArray, length: Int, out: ByteArray): Int =
        chunk(true, key, nonce, aad, plaintext, length, out)

    /** The way back. Null when the tag is wrong, and then nothing of it stays in [out], where Bouncy Castle writes before it knows. */
    internal fun openChunk(key: Bytes32, nonce: ByteArray, aad: ByteArray, sealed: ByteArray, length: Int, out: ByteArray): Int? = try {
        chunk(false, key, nonce, aad, sealed, length, out)
    } catch (_: InvalidCipherTextException) {
        out.fill(0)
        null
    }

    private fun chunk(seals: Boolean, key: Bytes32, nonce: ByteArray, aad: ByteArray, input: ByteArray, length: Int, out: ByteArray): Int {
        val raw = key.raw
        try {
            return chacha(seals, raw, nonce, aad, input, length, out)
        } finally {
            raw.fill(0)
        }
    }

    private fun chacha(seals: Boolean, raw: ByteArray, nonce: ByteArray, aad: ByteArray, input: ByteArray, length: Int, out: ByteArray): Int {
        val cipher = ChaCha20Poly1305()
        cipher.init(seals, AEADParameters(KeyParameter(raw), TAG_BITS, nonce, aad))
        val written = cipher.processBytes(input, 0, length, out, 0)
        return written + cipher.doFinal(out, written)
    }

    /** An `HPKE` keeps state between calls, so nobody shares one. */
    private fun hpke(mode: Byte) = HPKE(mode, HPKE.kem_X25519_SHA256, HPKE.kdf_HKDF_SHA256, HPKE.aead_CHACHA20_POLY1305)

    /**
     * Bouncy Castle says a wrong length, a shared secret of zero and a wrong tag with the first three. The last is the parent of its other
     * complaints about lengths: a stranger's envelope must not stop the app. Anything else is a mistake of ours and
     * passes. Its exception goes no further. A [Secret] is read outside of this, so that the use of a cleared one is seen as the mistake it is.
     */
    private inline fun <T : Any> orNull(work: () -> T): T? = try {
        work()
    } catch (_: InvalidCipherTextException) {
        null
    } catch (_: IllegalStateException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: RuntimeCryptoException) {
        null
    }

    private val NO_AAD = ByteArray(0)
    private const val TAG_SIZE = 16
    private const val TAG_BITS = TAG_SIZE * 8
    private const val GCM_NONCE_SIZE = 12

    private fun publicKey(raw: ByteArray) = checkNotNull(Bytes32.of(raw))

    const val SIGNATURE_SIZE = 64
}
