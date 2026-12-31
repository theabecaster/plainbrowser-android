package sp2

import java.io.Serializable
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The type for secrets, which C4 takes over, and the bytes around it. */
class SecretTest {
    private val raw = testKey("a secret")

    @Test fun `a secret shows nothing, equals no other and cannot be copied`() {
        val secret = testSecret("a secret")
        assertEquals("Secret", secret.toString())
        assertEquals("Psk", Psk(secret, byteArrayOf(1)).toString().substringBefore('@').substringAfterLast('.'))
        assertNotEquals(secret, testSecret("a secret"))
        assertFalse(Serializable::class.java.isInstance(secret))
        val open = Secret::class.java.methods.filter { it.declaringClass == Secret::class.java }.map { it.name }.toSet()
        assertEquals(setOf("read", "close", "toString"), open)
    }

    @Test fun `a secret has 32 bytes, and an array of another length is cleared and refused`() {
        for (n in listOf(0, 31, 33, 64)) {
            val wrong = ByteArray(n) { 7 }
            assertThrows(IllegalArgumentException::class.java) { Secret.owning(wrong) }
            assertTrue(wrong.all { it == 0.toByte() })
        }
    }

    @Test fun `closing clears the one array there is, and then nothing is read`() {
        val mine = raw.clone()
        val secret = Secret.owning(mine)
        secret.read { assertTrue(it === mine) }
        secret.close()
        assertTrue(mine.all { it == 0.toByte() })
        assertThrows(IllegalStateException::class.java) { secret.read { } }
        secret.close()
    }

    @Test fun `a copy leaves the caller's array alone`() {
        val mine = raw.clone()
        Secret.copyOf(mine).use { secret -> secret.read { assertArrayEquals(raw, it) } }
        assertArrayEquals(raw, mine)
    }

    /** With a zero key it would seal to a secret that everybody knows. */
    @Test fun `the seam does not work with a cleared secret, and does not call it a refusal`() {
        val crypto = BouncyCastleCrypto()
        val pk = crypto.agreementPublicKey(testSecret("prekey of ben"))
        val cleared = testSecret("a secret").also { it.close() }
        val sealed = crypto.seal(ByteArray(1), pk, ByteArray(1))
        val works = listOf<() -> Unit>(
            { crypto.agreementPublicKey(cleared) }, { crypto.signingPublicKey(cleared) }, { crypto.sign(ByteArray(1), cleared) },
            { crypto.open(sealed, cleared, ByteArray(1)) }, { crypto.seal(ByteArray(1), pk, ByteArray(1), Psk(cleared, byteArrayOf(1))) },
            { crypto.open(sealed, testSecret("prekey of ben"), ByteArray(1), Psk(cleared, byteArrayOf(1))) },
        )
        works.forEachIndexed { i, work -> assertThrows(IllegalStateException::class.java, { work() }, "call $i") }
    }

    @Test fun `a writer over an array of the caller makes no other`() {
        val mine = ByteArray(33)
        val writer = ByteWriter(mine).secret(testSecret("a secret"))
        assertThrows(IllegalStateException::class.java) { writer.full() }
        writer.u8(255).full()
        assertArrayEquals(raw + 255.toByte(), mine)
        for (wrong in listOf(-1, 256)) assertThrows(IllegalArgumentException::class.java) { ByteWriter(8).u8(wrong) }
    }

    @Test fun `hexadecimal is ASCII digits only`() {
        assertArrayEquals(byteArrayOf(0x0a, 0xBF.toByte()), "0abF".fromHex())
        for (text in listOf("+1", "-1", " 1", "1", "0g", "\uFF11\uFF12", "\u0661\u0662")) {
            assertThrows(IllegalArgumentException::class.java, { text.fromHex() }, text)
        }
    }

    @Test fun `base64url has one spelling for each byte string`() {
        for (n in 0..5) assertArrayEquals(raw.copyOf(n), Base64Url.decode(Base64Url.encode(raw.copyOf(n))))
        for (text in listOf("A", "AB", "AAB", "AA=", "AA==", "A+", "A/", "AA\n", "AAAAA")) assertEquals(null, Base64Url.decode(text), text)
    }
}
