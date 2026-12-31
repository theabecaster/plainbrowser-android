package sp2

import java.io.File
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The files Kotlin wrote for the pinned Swift: complete, right, and what the code of today writes. */
class WrittenForSwiftTest {
    private val sealFile = File(writtenByKotlin, "hpke-seal.json")
    private val joinFile = File(writtenByKotlin, "device-join.json")

    @Test fun `writing again changes nothing`() {
        assertEquals(sealFile.readText(), ForSwift.hpkeSeal(json(sealFile)))
        assertEquals(joinFile.readText(), ForSwift.deviceJoin(json(joinFile)))
    }

    @Test fun `every envelope is Kotlin's own and opens`() {
        val swift = json(File(vectors, "hpke-seal.json"))
        val kotlin = json(sealFile).list("envelopes")
        assertEquals(swift.list("envelopes").map { it.text("name") }, kotlin.map { it.text("name") })
        val envelope = Envelope(BouncyCastleCrypto())
        kotlin.zip(swift.list("envelopes")).forEach { (k, s) ->
            val p = envelope.decrypt(k.sealed(), swift.secret("recipient_prekey_private"), swift.value("recipient_account"), swift.value("recipient_device"))
            assertEquals(k.text("p_sha256"), sha256(p).hex)
            val parsed = Envelope.parse(p)
            assertEquals(s.text("h"), k.text("h"))
            assertEquals(s.text("h"), parsed.headerBytes.toHex())
            assertArrayEquals(s.body(), parsed.body)
            assertArrayEquals(s.body(), k.body())
            assertEquals(k.text("sig"), parsed.sig.toHex())
            assertEquals(s.number("bucket"), k.number("bucket"))
            assertTrue(envelope.isSigned(parsed, swift.value("sender_device_key")))
            for (own in listOf("sig", "ct")) assertNotEquals(s.text(own), k.text(own), "${k.text("name")}: $own is copied")
            assertEquals("ephemeral_private" in s, "ephemeral_private" in k)
        }
    }

    @Test fun `every code and answer is right`() {
        val swift = json(File(vectors, "device-join.json"))
        val kotlin = json(joinFile)
        assertEquals(swift.list("codes"), kotlin.list("codes"))
        assertEquals(listOf("fixed ephemeral key, phone", "fixed ephemeral key, tablet", "sealed by the app's own code"), kotlin.list("answers").map { it.text("name") })
        kotlin.list("answers").forEach { k ->
            val s = swift.list("answers").single { it.text("name") == k.text("name") }
            val opened = DeviceJoin(BouncyCastleCrypto()).open(k.sealed("blob"), DeviceJoin.Code.read(k.text("code"))!!, k.secret("recipient_private"))
            assertEquals(parts(payload(s)), parts(opened))
            // A fixed ephemeral key and the same payload give the bytes of the Swift file. A random one never does.
            if ("ephemeral_private" in k) assertEquals(s.text("blob"), k.text("blob")) else assertNotEquals(s.text("blob"), k.text("blob"))
        }
    }

    @Test fun `every random seal has bytes of its own, none of them Swift's`() {
        for ((file, list, sealed) in listOf(Triple("hpke-seal.json", "envelopes", "ct"), Triple("device-join.json", "answers", "blob"))) {
            fun random(root: File) = json(File(root, file)).list(list).filter { "ephemeral_private" !in it }
            for (member in listOf("enc", sealed)) {
                val own = random(writtenByKotlin).map { it.text(member) }
                val swift = json(File(vectors, file)).list(list).map { it.text(member) }
                assertTrue(own.isNotEmpty())
                assertEquals(own.size, own.toSet().size, "$file: $member is used twice")
                assertTrue(own.none { it in swift }, "$file: $member is copied")
            }
        }
    }
}
