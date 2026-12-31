package sp2

import java.io.File
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.TestFactory

/** Sizes and padding that the pinned Swift wrote (contract/vectors/messages/padding.json). */
class PaddingTest {
    private val file = json(File(vectors, "padding.json"))
    private val seal = json(File(vectors, "hpke-seal.json"))

    /** `Envelope.seal` with a crypto that only looks at `P`, so that the limits and the padding of the real path are tested. */
    private class Look(val sig: ByteArray) : MessagesCrypto by BouncyCastleCrypto() {
        var p: ByteArray? = null
        override fun sign(message: ByteArray, seed: Secret) = sig
        override fun seal(plaintext: ByteArray, recipient: ByteArray, info: ByteArray, psk: Psk?): Sealed {
            p = plaintext.clone()
            return Sealed(ByteArray(32), ByteArray(plaintext.size + 16))
        }
    }

    /**
     * The header of an entry. A body above every limit has a length that no parser takes, so 1 is read there and the length put
     * back after. An empty body has no header in the file: it is refused before anything looks at one.
     */
    private fun header(e: JsonObject, body: ByteArray): EnvelopeHeader {
        if ("h" !in e) return Envelope.parse(file.list("plaintexts").first().hex("p")).header
        val h = e.hex("h")
        val one = h.clone().also { byteArrayOf(0, 0, 0, 1).copyInto(it, it.size - 36) }
        return EnvelopeHeader.read(ByteReader(one)).copy(bodyLen = body.size.toUInt()).also { assertArrayEquals(h, it.encoded()) }
    }

    @TestFactory fun `every size gets its bucket or is refused`() = each(file.list("sizes"), 62) { e ->
        val body = ByteArray(e.number("body_length")) { 0x20 }
        val header = header(e, body)
        val look = Look(file.hex("signature"))
        fun work() = Envelope(look).seal(header, body, testSecret("any"), seal.value("recipient_prekey"), e.flag("resend"))
        if ("refused" in e) {
            assertEquals(e.text("refused"), assertThrows(EnvelopeException::class.java) { work() }.failure.wireName)
            assertNull(look.p)
        } else {
            assertEquals(e.number("ct_length"), work().ct.size)
            assertEquals(e.number("bucket"), look.p!!.size)
            assertEquals(e.text("p_sha256"), sha256(look.p!!).hex)
            assertArrayEquals(body, Envelope.parse(look.p!!).body)
        }
    }

    @TestFactory fun `legal ciphertext lengths`() = each(file.list("ciphertext_lengths"), 19) { e ->
        assertEquals(e.flag("legal"), Envelope.isCiphertextLength(e.number("length")))
    }

    @TestFactory fun `every plaintext is parsed or malformed`() = each(file.list("plaintexts"), 20) { e ->
        val got = try { Envelope.parse(e.hex("p")); "parsed" } catch (x: EnvelopeException) { x.failure.wireName }
        assertEquals(e.text("expect"), got)
    }
}
