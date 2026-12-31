package sp2

import org.bouncycastle.crypto.AsymmetricCipherKeyPair
import org.bouncycastle.crypto.InvalidCipherTextException
import org.bouncycastle.crypto.hpke.HPKE
import org.bouncycastle.crypto.hpke.HPKEContextWithEncapsulation
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.bouncycastle.math.ec.rfc8032.Ed25519

/**
 * The seam with Bouncy Castle's lightweight API. An `HPKE` object keeps state between calls, so each call gets a new one, and
 * this class may be used from any thread. The ephemeral key is always Bouncy Castle's own, a new one for each seal: there is no
 * way to give one. Bouncy Castle copies every secret it gets, and its copies cannot be cleared.
 */
class BouncyCastleCrypto : MessagesCrypto {
    override fun agreementPublicKey(privateKey: Secret): ByteArray =
        privateKey.read { raw -> refusing { X25519PrivateKeyParameters(raw).generatePublicKey().encoded } }

    override fun seal(plaintext: ByteArray, recipient: ByteArray, info: ByteArray, psk: Psk?): Sealed {
        fun with(setup: (X25519PublicKeyParameters) -> HPKEContextWithEncapsulation) = refusing {
            val context = setup(X25519PublicKeyParameters(recipient))
            Sealed(context.getEncapsulation(), context.seal(NO_AAD, plaintext))
        }
        if (psk == null) return with { suite(HPKE.mode_base).setupBaseS(it, info) }
        return psk.secret.read { secret -> with { suite(HPKE.mode_psk).SetupPSKS(it, info, secret, psk.id) } }
    }

    override fun open(sealed: Sealed, privateKey: Secret, info: ByteArray, psk: Psk?): ByteArray = privateKey.read { raw ->
        val pair = X25519PrivateKeyParameters(raw).let { AsymmetricCipherKeyPair(it.generatePublicKey(), it) }
        if (psk == null) refusing { suite(HPKE.mode_base).setupBaseR(sealed.enc, pair, info).open(NO_AAD, sealed.ct) }
        else psk.secret.read { secret -> refusing { suite(HPKE.mode_psk).setupPSKR(sealed.enc, pair, info, secret, psk.id).open(NO_AAD, sealed.ct) } }
    }

    override fun signingPublicKey(seed: Secret): ByteArray = seed.read { Ed25519PrivateKeyParameters(it).generatePublicKey().encoded }

    override fun sign(message: ByteArray, seed: Secret): ByteArray = seed.read {
        Ed25519Signer().run {
            init(true, Ed25519PrivateKeyParameters(it))
            update(message, 0, message.size)
            generateSignature()
        }
    }

    override fun verify(signature: ByteArray, message: ByteArray, key: ByteArray): Boolean {
        if (signature.size != Ed25519.SIGNATURE_SIZE || key.size != Ed25519.PUBLIC_KEY_SIZE) return false
        val usual = !OddSignatures.concerns(signature, key)
        return if (usual) Ed25519.verify(signature, 0, key, 0, message, 0, message.size) else OddSignatures.verify(signature, message, key)
    }

    /**
     * Bouncy Castle says a wrong length, a zero shared secret and a wrong tag with three exceptions. Anything else is a bug and passes.
     * Its exception is dropped here. Reading a [Secret] is outside of this, so that the use of a cleared one is seen as the bug it is.
     */
    private inline fun <T> refusing(work: () -> T): T {
        try {
            return work()
        } catch (_: InvalidCipherTextException) {
        } catch (_: IllegalStateException) {
        } catch (_: IllegalArgumentException) {
        }
        throw CryptoException()
    }

    private companion object {
        val NO_AAD = ByteArray(0)

        fun suite(mode: Byte) = HPKE(mode, HPKE.kem_X25519_SHA256, HPKE.kdf_HKDF_SHA256, HPKE.aead_CHACHA20_POLY1305)
    }
}
