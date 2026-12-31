package sp2

import java.math.BigInteger
import javax.security.auth.Destroyable
import org.bouncycastle.crypto.hpke.HPKE
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** What Bouncy Castle itself does and does not do. The seam and docs/research/sp2-crypto-2026-12-27.md rest on these. */
class BouncyCastleTest {
    private val crypto = BouncyCastleCrypto()
    private val raw = testKey("prekey of ben")
    private val key = testSecret("prekey of ben")
    private val info = "info".toByteArray()

    @Test fun `X25519 refuses points of low order, with and without the unused bit`() {
        val points = lowOrderPoints()
        assertEquals(7, points.size)
        for (point in points + points.map { p -> p.clone().also { it[31] = (it[31].toInt() or 0x80).toByte() } }) {
            val out = ByteArray(32) { 7 }
            assertThrows(IllegalStateException::class.java) { X25519PrivateKeyParameters(raw).generateSecret(X25519PublicKeyParameters(point), out, 0) }
            assertArrayEquals(ByteArray(32) { 7 }, out, "nothing of the failed agreement gets out")
            assertThrows(CryptoException::class.java) { crypto.seal(ByteArray(1), point, info) }
            assertThrows(CryptoException::class.java) { crypto.open(Sealed(point, ByteArray(17)), key, info) }
        }
    }

    @Test fun `keys of a wrong length and a PSK without an id are refused by the seam`() {
        val pk = crypto.agreementPublicKey(key)
        for (n in listOf(0, 31, 33)) {
            assertThrows(CryptoException::class.java) { crypto.seal(ByteArray(1), ByteArray(n) { 9 }, info) }
            assertThrows(CryptoException::class.java) { crypto.open(Sealed(ByteArray(n) { 9 }, ByteArray(17)), key, info) }
        }
        // RFC 9180, 5.1.2 and 9.5: a PSK has 32 bytes or more, and an id. Bouncy Castle takes less; a `Secret` has 32 always.
        Inside.suite(HPKE.mode_psk).SetupPSKS(X25519PublicKeyParameters(pk), info, ByteArray(0), ByteArray(0))
        assertThrows(IllegalArgumentException::class.java) { Psk(testSecret("a secret"), ByteArray(0)) }
    }

    @Test fun `base mode takes a fixed ephemeral key in its public API`() {
        val e = X25519PrivateKeyParameters(testKey("ephemeral"))
        val pair = org.bouncycastle.crypto.AsymmetricCipherKeyPair(e.generatePublicKey(), e)
        val pk = crypto.agreementPublicKey(key)
        val context = Inside.suite(HPKE.mode_base).setupBaseS(X25519PublicKeyParameters(pk), info, pair)
        val ours = Inside.fixed(testKey("ephemeral")).seal(byteArrayOf(1, 2), pk, info)
        assertArrayEquals(ours.enc, context.getEncapsulation())
        assertArrayEquals(ours.ct, context.seal(ByteArray(0), byteArrayOf(1, 2)))
        assertTrue(HPKE::class.java.methods.none { it.name == "SetupPSKS" && it.parameterCount > 4 }, "PSK mode has no such call")
    }

    /** Nobody outside the tests gives the ephemeral key: with a known one, everybody opens the envelope. */
    @Test fun `the code under test has no door for an ephemeral key`() {
        val type = BouncyCastleCrypto::class.java
        assertEquals(listOf(0), type.declaredConstructors.map { it.parameterCount })
        assertEquals(MessagesCrypto::class.java.methods.map { it.name.substringBefore('$') }.toSet(), type.methods.filter { it.declaringClass == type && !it.isSynthetic }.map { it.name.substringBefore('$') }.toSet())
        assertTrue(type.declaredFields.none { HPKE::class.java.isAssignableFrom(it.type) || kotlin.Function::class.java.isAssignableFrom(it.type) })
    }

    @Test fun `a refusal of the seam has no cause in it`() {
        val pk = crypto.agreementPublicKey(key)
        val works = listOf<() -> Unit>(
            { crypto.open(Sealed(pk, ByteArray(17)), key, info) }, { crypto.open(Sealed(pk, ByteArray(3)), key, info) },
            { crypto.seal(ByteArray(1), lowOrderPoints().first(), info) }, { crypto.seal(ByteArray(1), ByteArray(31), info) },
        )
        for (work in works) assertThrows(CryptoException::class.java) { work() }.saysOnly("refused")
    }

    @Test fun `keys are not cleared by Bouncy Castle and cannot be`() {
        val context = Inside.suite(HPKE.mode_base).setupBaseS(X25519PublicKeyParameters(crypto.agreementPublicKey(key)), info)
        context.seal(ByteArray(0), byteArrayOf(1))
        assertFalse(Inside.keyOf(context).all { it == 0.toByte() })
        for (type in listOf(context.javaClass, X25519PrivateKeyParameters::class.java, Ed25519PrivateKeyParameters::class.java, KeyParameter::class.java)) {
            assertFalse(Destroyable::class.java.isAssignableFrom(type) || AutoCloseable::class.java.isAssignableFrom(type), type.name)
        }
    }

    @Test fun `signatures are repeatable and strict`() {
        val seed = testSecret("device key of ana")
        val pk = crypto.signingPublicKey(seed)
        val message = "message".toByteArray()
        val sig = crypto.sign(message, seed)
        assertArrayEquals(sig, crypto.sign(message, seed))
        assertTrue(crypto.verify(sig, message, pk))
        // The same signature with the group's order added to S (RFC 8032, 5.1.7 refuses it).
        val order = BigInteger.TWO.pow(252) + BigInteger("27742317777372353535851937790883648493")
        val s = BigInteger(1, sig.copyOfRange(32, 64).reversedArray()) + order
        val twin = sig.copyOf(32) + s.toByteArray().reversedArray().copyOf(32)
        assertFalse(crypto.verify(twin, message, pk))
        for (n in listOf(0, 63, 65)) assertFalse(crypto.verify(sig.copyOf(n), message, pk))
        for (n in listOf(0, 31, 33)) assertFalse(crypto.verify(sig, message, pk.copyOf(n)))
    }
}
