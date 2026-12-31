package sp2

import java.io.File
import org.bouncycastle.math.ec.rfc8032.Ed25519
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory

/** Signatures that no honest signer makes, with what CryptoKit says to each (contract/vectors/messages/signatures.json). */
class SignaturesTest {
    private val cases = json(File(vectors, "signatures.json")).list("cases")
    private val crypto = BouncyCastleCrypto()

    @TestFactory fun `the seam says what CryptoKit says`() = each(cases, 35) { e ->
        assertEquals(e.flag("good"), crypto.verify(e.hex("signature"), e.hex("message"), e.hex("public_key")))
    }

    /** Our own check by itself, also where the seam asks Bouncy Castle. */
    @TestFactory fun `our own check says what CryptoKit says`() = each(cases, 35) { e ->
        assertEquals(e.flag("good"), OddSignatures.verify(e.hex("signature"), e.hex("message"), e.hex("public_key")))
    }

    /** Why there is a check in front of Bouncy Castle. When a new version agrees with CryptoKit, this fails and the check can go. */
    @Test fun `Bouncy Castle alone differs on these`() {
        val differ = cases.filter { e ->
            val (sig, message, key) = listOf("signature", "message", "public_key").map(e::hex)
            Ed25519.verify(sig, 0, key, 0, message, 0, message.size) != e.flag("good")
        }
        assertEquals(
            listOf(0, 1, 4, 5).map { "speccheck $it" } + listOf("order 8", "order 8, the other sign", "order 4", "order 2").map { "$it: holds with k mod L only" } +
                "the neutral point: holds",
            differ.map { it.text("name") },
        )
    }

    /** The two ways to verify agree where both may be asked: good signatures, and each changed in one byte. */
    @Test fun `our own check agrees with Bouncy Castle on usual signatures`() {
        val seed = testSecret("device key of ana")
        val key = crypto.signingPublicKey(seed)
        for (n in 0 until 8) {
            val message = testKey("message $n").copyOf(4 * n)
            val sig = crypto.sign(message, seed)
            assertTrue(OddSignatures.verify(sig, message, key))
            for (i in n until 64 step 8) {
                val changed = sig.flip(i)
                assertEquals(Ed25519.verify(changed, 0, key, 0, message, 0, message.size), OddSignatures.verify(changed, message, key), "byte $i")
            }
            assertEquals(false, OddSignatures.verify(sig, message + 1, key))
            assertEquals(false, OddSignatures.verify(sig, message, key.flip(n)))
        }
        for (n in listOf(0, 63, 65)) assertEquals(false, OddSignatures.verify(ByteArray(n), key, key))
        for (n in listOf(0, 31, 33)) assertEquals(false, OddSignatures.verify(ByteArray(64), key, ByteArray(n)))
    }
}
