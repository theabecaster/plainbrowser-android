package sp2

import java.io.File
import org.conscrypt.Conscrypt
import org.conscrypt.HpkeContextRecipient
import org.conscrypt.HpkeContextSender
import org.conscrypt.HpkeDecryptException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.security.InvalidKeyException
import java.security.KeyFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec

/** The fallback the plan names, tried on the same files: base mode works, PSK mode does not exist. */
class ConscryptTest {
    private val provider = Conscrypt.newProvider()
    private val suite = "DHKEM_X25519_HKDF_SHA256/HKDF_SHA256/CHACHA20POLY1305"
    private val factory = KeyFactory.getInstance("XDH", provider)
    private fun privateKey(raw: ByteArray) = factory.generatePrivate(PKCS8EncodedKeySpec("302e020100300506032b656e04220420".fromHex() + raw))
    private fun publicKey(raw: ByteArray) = factory.generatePublic(X509EncodedKeySpec("302a300506032b656e032100".fromHex() + raw))

    @Test fun `base mode opens every envelope and refuses every changed one`() {
        val file = json(File(vectors, "hpke-seal.json"))
        val prekey = privateKey(file.hex("recipient_prekey_private"))
        for (e in file.list("envelopes")) {
            val context = HpkeContextRecipient.getInstance(suite, provider).apply { init(e.hex("enc"), prekey, file.hex("info")) }
            assertEquals(e.text("p_sha256"), sha256(context.open(e.hex("ct"), ByteArray(0))).hex)
        }
        // Everything is made ready first, and each case has the one call that has to refuse it, and how. So a file that cannot be read,
        // or a key that cannot be built, is no refusal.
        val low = file.list("refused").count { e ->
            val raw = e.secret("recipient_prekey_private")
            val key = privateKey(raw.read { it.clone() })
            val id = Envelope.prekeyId(Bytes(BouncyCastleCrypto().agreementPublicKey(raw)))
            val info = Envelope.info(e.value("recipient_account"), e.value("recipient_device"), id)
            val (enc, ct) = e.hex("enc") to e.hex("ct")
            val context = HpkeContextRecipient.getInstance(suite, provider)
            val name = e.text("name")
            val lowOrder = name.startsWith("enc is a point of low order")
            val refused = if (lowOrder) {
                assertThrows(InvalidKeyException::class.java, { context.init(enc, key, info) }, name)
            } else {
                context.init(enc, key, info)
                assertThrows(HpkeDecryptException::class.java, { context.open(ct, ByteArray(0)) }, name)
            }
            assertEquals(if (lowOrder) "INVALID_PEER_KEY" else "BAD_DECRYPT", refused.message!!.substringAfterLast(':'), name)
            lowOrder
        }
        assertEquals(listOf(21, 7), listOf(file.list("refused").size, low))
    }

    @Test fun `PSK mode is not supported, neither to seal nor to open`() {
        val e = json(File(vectors, "device-join.json")).list("answers").first()
        val code = DeviceJoin.Code.read(e.text("code"))!!
        val sender = assertThrows(UnsupportedOperationException::class.java) {
            HpkeContextSender.getInstance(suite, provider).init(publicKey(code.recipient.raw), code.info, code.secret.read { it.clone() }, DeviceJoin.pskId)
        }
        assertEquals("PSK authentication not supported", sender.message)
        assertThrows(UnsupportedOperationException::class.java) {
            HpkeContextRecipient.getInstance(suite, provider).init(e.hex("enc"), privateKey(e.hex("recipient_private")), code.info, code.secret.read { it.clone() }, DeviceJoin.pskId)
        }
    }
}
