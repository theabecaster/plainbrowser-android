package sp2

import java.io.File
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory

/** Envelopes that the pinned Swift sealed (contract/vectors/messages/hpke-seal.json). */
class EnvelopeTest {
    private val file = json(File(vectors, "hpke-seal.json"))
    private val crypto = BouncyCastleCrypto()
    private val envelope = Envelope(crypto)
    private val prekey = file.secret("recipient_prekey_private")
    private val seed = file.secret("sender_device_key_seed")
    private val account = file.value("recipient_account")
    private val device = file.value("recipient_device")
    private val sender = file.value("sender_device_key")

    private fun failure(work: () -> Unit) = assertThrows(EnvelopeException::class.java) { work() }.failure.wireName

    @Test fun `the suite, the public keys, the prekey id and info`() {
        assertEquals(listOf("base", "32", "1", "3", ""), listOf("mode", "kem_id", "kdf_id", "aead_id", "aad").map { file.obj("suite").text(it) })
        assertEquals(file.text("recipient_prekey"), crypto.agreementPublicKey(prekey).toHex())
        assertEquals(file.text("sender_device_key"), crypto.signingPublicKey(seed).toHex())
        assertEquals(file.value("prekey_id"), Envelope.prekeyId(file.value("recipient_prekey")))
        assertEquals(file.text("info"), Envelope.info(account, device, file.value("prekey_id")).toHex())
    }

    @TestFactory fun `every envelope opens, and its signature is the sender's`() = each(file.list("envelopes"), 9) { e ->
        val p = envelope.decrypt(e.sealed(), prekey, account, device)
        assertEquals(e.text("p_sha256"), sha256(p).hex)
        val parsed = Envelope.parse(p)
        assertEquals(header(e, file), parsed.header)
        assertEquals(e.text("h"), parsed.headerBytes.toHex())
        assertEquals(e.text("h"), parsed.header.encoded().toHex())
        assertArrayEquals(e.body(), parsed.body)
        assertEquals(e.text("sig"), parsed.sig.toHex())
        assertEquals(e.number("bucket"), parsed.bucket)
        assertTrue(envelope.isSigned(parsed, sender))
    }

    @TestFactory fun `with its ephemeral key an envelope is made again byte for byte`() =
        each(file.list("envelopes").filter { "ephemeral_private" in it }, 6) { e ->
            val p = Envelope.plaintext(header(e, file).encoded(), e.body(), e.hex("sig"), e.flag("resend"), e.text("class") == "ephemeral")
            assertEquals(e.text("p_sha256"), sha256(p).hex)
            val info = Envelope.info(account, device, file.value("prekey_id"))
            val steps = Inside.steps(file.hex("recipient_prekey"), info, null, e.hex("ephemeral_private"))
            assertEquals(e.obj("steps").text("shared_secret"), steps.sharedSecret.toHex())
            assertEquals(e.obj("steps").text("key"), steps.key.toHex())
            assertEquals(e.obj("steps").text("base_nonce"), steps.baseNonce.toHex())
            val sealed = Inside.fixed(e.hex("ephemeral_private")).seal(p, file.hex("recipient_prekey"), info)
            assertEquals(e.text("enc"), sealed.enc.toHex())
            assertEquals(e.text("ct"), sealed.ct.toHex())
        }

    @TestFactory fun `every changed envelope is refused`() = each(file.list("refused"), 21) { e ->
        assertEquals(e.text("expect"), failure {
            envelope.decrypt(e.sealed(), e.secret("recipient_prekey_private"), e.value("recipient_account"), e.value("recipient_device"))
        })
    }

    @TestFactory fun `nothing is sealed to a key of low order`() = each(file.list("refused_keys"), 7) { e ->
        val key = e.value("recipient_prekey")
        val sample = file.list("envelopes").first()
        val header = header(sample, file).copy(prekeyId = Envelope.prekeyId(key))
        assertEquals(e.text("expect"), failure { envelope.seal(header, sample.body(), seed, key) })
    }

    @TestFactory fun `an envelope that Kotlin seals opens in Kotlin, each time with other bytes`() = each(file.list("envelopes"), 9) { e ->
        val made = List(2) { envelope.seal(header(e, file), e.body(), seed, file.value("recipient_prekey"), e.flag("resend")) }
        made.forEach {
            assertEquals(e.number("bucket") + 16, it.ct.size)
            val parsed = Envelope.parse(envelope.decrypt(it, prekey, account, device))
            assertEquals(header(e, file), parsed.header)
            assertArrayEquals(e.body(), parsed.body)
            assertTrue(envelope.isSigned(parsed, sender))
        }
        assertNotEquals(made[0].enc.toHex(), made[1].enc.toHex())
        assertNotEquals(made[0].ct.toHex(), made[1].ct.toHex())
    }

    /** Both forms of the header: 200 bytes, and 232 with a reply target, whose bytes are signed too. */
    @TestFactory fun `a signature is good for one key and one header only`() = each(file.list("envelopes").filter { it.text("name") in listOf("text", REPLY) }, 2) { e ->
        val p = Envelope.parse(envelope.decrypt(e.sealed(), prekey, account, device))
        assertFalse(envelope.isSigned(p, Bytes(crypto.signingPublicKey(testSecret("device key of ben")))), "another sender's key")
        assertEquals(if (e.text("name") == REPLY) 232 else 200, p.headerBytes.size)
        fun with(header: ByteArray = p.headerBytes, sig: ByteArray = p.sig) = EnvelopePlaintext(p.header, header, p.body, sig, p.bucket)
        val swapped = p.header.copy(senderAccount = p.header.recipientAccount, recipientAccount = p.header.senderAccount)
        assertFalse(envelope.isSigned(with(header = swapped.encoded()), sender), "sender and recipient swapped")
        for (i in p.headerBytes.indices) assertFalse(envelope.isSigned(with(header = p.headerBytes.flip(i)), sender), "header byte $i")
        for (i in p.sig.indices) assertFalse(envelope.isSigned(with(sig = p.sig.flip(i)), sender), "signature byte $i")
    }

    @Test fun `a header that does not fit its body, prekey or time is not sealed`() {
        val e = file.list("envelopes").first()
        val h = header(e, file)
        fun seal(h: EnvelopeHeader, body: ByteArray = e.body()) = failure { envelope.seal(h, body, seed, file.value("recipient_prekey")) }
        assertEquals("headerMismatch", seal(h.copy(bodyLen = h.bodyLen + 1u)))
        assertEquals("headerMismatch", seal(h.copy(bodyHash = Bytes(ByteArray(32)))))
        assertEquals("headerMismatch", seal(h.copy(prekeyId = testId("another prekey"))))
        assertEquals("headerMismatch", seal(h.copy(senderTs = h.senderTs + 1u)))
        assertEquals("bodyLength", seal(h, ByteArray(0)))
    }

    @Test fun `the plaintext is cleared after sealing`() {
        val e = file.list("envelopes").first()
        val recording = Recording(crypto)
        Envelope(recording).seal(header(e, file), e.body(), seed, file.value("recipient_prekey"))
        assertEquals(1, recording.plaintexts.size)
        assertTrue(recording.plaintexts.single().all { it == 0.toByte() })
    }

    @Test fun `a refusal has no cause in it`() {
        val e = file.list("envelopes").first()
        val opened = assertThrows(EnvelopeException::class.java) { envelope.decrypt(e.sealed(), testSecret("a stranger"), account, device) }
        val malformed = assertThrows(EnvelopeException::class.java) { Envelope.parse(ByteArray(256)) }
        val low = Bytes(lowOrderPoints().first())
        val sealed = assertThrows(EnvelopeException::class.java) { envelope.seal(header(e, file).copy(prekeyId = Envelope.prekeyId(low)), e.body(), seed, low) }
        for ((refused, name) in listOf(opened to "undecryptable", malformed to "malformed", sealed to "crypto")) refused.saysOnly(name)
    }

    @Test fun `a header has no field of a wrong length`() {
        val h = header(file.list("envelopes").first(), file)
        val short = Bytes(ByteArray(15))
        for (work in listOf<() -> Unit>({ h.copy(conversationId = short) }, { h.copy(recipientDevice = short) }, { h.copy(clientId = short) }, { h.copy(bodyHash = short) })) {
            assertThrows(IllegalArgumentException::class.java) { work() }
        }
        assertThrows(IllegalArgumentException::class.java) { ReplyTarget(short, h.senderAccount) }
    }

    private companion object { const val REPLY = "reply" }
}

fun Throwable.saysOnly(name: String) {
    assertEquals(name, message)
    assertNull(cause, "the reason of the library")
    assertEquals(0, suppressed.size)
}

fun ByteArray.flip(i: Int) = clone().also { it[i] = (it[i].toInt() xor 1).toByte() }
