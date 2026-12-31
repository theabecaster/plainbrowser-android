package sp2

import java.io.File
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The two envelopes, the three changed ones and the signatures of the published protocol-vectors.json, made by Go and checked by CryptoKit. */
class PublishedVectorsTest {
    private val file = json(File(repo, "contract/messages-fixtures/protocol-vectors.json"))
    private val crypto = BouncyCastleCrypto()
    private val envelope = Envelope(crypto)
    private val account = file.obj("prekey").value("account_id")
    private val device = file.obj("prekey").value("device_id")

    private fun open(e: JsonObject, enc: String = e.text("enc"), ct: String = e.text("ct"), device: Bytes = this.device) =
        envelope.decrypt(Sealed(enc.fromHex(), ct.fromHex()), e.secret("recipient_prekey_private"), account, device)

    @Test fun `envelope_text and envelope_reply open`() {
        for (name in listOf("envelope_text", "envelope_reply")) {
            val e = file.obj(name)
            val p = open(e)
            assertEquals(e.text("p"), p.toHex(), name)
            val parsed = Envelope.parse(p)
            assertEquals(e.text("h"), parsed.header.encoded().toHex(), name)
            assertEquals(e.text("s"), Envelope.signedBytes(parsed.headerBytes).toHex(), name)
            assertEquals(e.text("info"), Envelope.info(account, device, parsed.header.prekeyId).toHex(), name)
            assertEquals(e.text("body_utf8"), parsed.body.decodeToString(), name)
            assertTrue(envelope.isSigned(parsed, e.value("sender_device_key")), name)
        }
    }

    @Test fun `the three changed ones are refused`() {
        val e = file.obj("envelope_text")
        val bad = file.obj("envelope_tampered")
        val wrong = file.obj("device_list").obj("device_a1").value("device_id")
        assertEquals(bad.text("info_wrong_recipient_device"), Envelope.info(account, wrong, file.obj("prekey").value("prekey_id")).toHex())
        val cases = mapOf<String, () -> ByteArray>(
            "ct_flipped" to { open(e, ct = bad.text("ct_flipped")) },
            "enc_zero" to { open(e, enc = bad.text("enc_zero")) },
            "info_wrong_recipient_device" to { open(e, device = wrong) },
        )
        cases.forEach { (name, work) ->
            val refused = assertThrows(EnvelopeException::class.java, { val p = work(); check(p.isEmpty()) }, name)
            assertEquals(EnvelopeFailure.UNDECRYPTABLE, refused.failure, name)
        }
    }

    @Test fun `the signatures of lists, commits and the prekey verify, and a changed one does not`() {
        val list = file.obj("device_list")
        val a1 = list.obj("device_a1").hex("device_key")
        val signed = listOf(
            Triple(list.obj("v1").hex("sig"), list.obj("v1").hex("dl"), list.hex("account_key")),
            Triple(list.obj("v2").hex("sig"), list.obj("v2").hex("dl"), list.hex("account_key")),
            Triple(file.obj("device_list_rollback").obj("v3").hex("sig"), file.obj("device_list_rollback").obj("v3").hex("dl"), list.hex("account_key")),
            Triple(file.obj("commit_dm_create").hex("sig"), file.obj("commit_dm_create").hex("c"), a1),
            Triple(file.obj("commit_create").hex("sig"), file.obj("commit_create").hex("c"), a1),
            Triple(file.obj("commit_add").hex("sig"), file.obj("commit_add").hex("c"), a1),
            Triple(file.obj("prekey").hex("sig"), file.obj("prekey").hex("pk"), file.obj("prekey").hex("device_key")),
        )
        signed.forEachIndexed { i, (sig, message, key) ->
            assertTrue(crypto.verify(sig, message, key), "signature $i")
            assertFalse(crypto.verify(sig, message.flip(message.size - 1), key), "signature $i, message changed")
            assertFalse(crypto.verify(sig.flip(63), message, key), "signature $i changed")
        }
    }
}
