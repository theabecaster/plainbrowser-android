package sp2

import java.io.File
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory

/** Use Another Device: device-join.json and join/join-reject.json, written by the pinned Swift. */
class DeviceJoinTest {
    private val file = json(File(vectors, "device-join.json"))
    private val reject = json(File(vectors, "join/join-reject.json"))
    private val crypto = BouncyCastleCrypto()
    private val join = DeviceJoin(crypto)

    private fun failure(work: () -> Unit) = assertThrows(DeviceJoin.JoinException::class.java) { work() }.failure.wireName

    @Test fun `the suite and the psk id`() {
        assertEquals(listOf("psk", "32", "1", "3", ""), listOf("mode", "kem_id", "kdf_id", "aead_id", "aad").map { file.obj("suite").text(it) })
        assertEquals(file.text("psk_id"), DeviceJoin.pskId.toHex())
    }

    @TestFactory fun `every code is written, read, committed to and bound`() = each(file.list("codes"), 3) { e ->
        val code = code(e)
        assertEquals(e.text("text"), code.text())
        assertEquals(parts(code), parts(DeviceJoin.Code.read(e.text("text"))!!))
        assertEquals(e.text("commit"), code.commit.hex)
        assertEquals(e.text("info"), code.info.toHex())
    }

    @TestFactory fun `every answer opens`() = each(file.list("answers"), 4) { e ->
        val code = DeviceJoin.Code.read(e.text("code"))!!
        assertEquals(e.text("info"), code.info.toHex())
        assertEquals(parts(payload(e)), parts(join.open(e.sealed("blob"), code, e.secret("recipient_private"))))
    }

    @TestFactory fun `with its ephemeral key an answer is made again byte for byte`() =
        each(file.list("answers").filter { "ephemeral_private" in it }, 2) { e ->
            val code = DeviceJoin.Code.read(e.text("code"))!!
            val steps = Inside.steps(code.recipient.raw, code.info, Psk(code.secret, DeviceJoin.pskId), e.hex("ephemeral_private"))
            assertEquals(e.obj("steps").text("shared_secret"), steps.sharedSecret.toHex())
            assertEquals(e.obj("steps").text("key"), steps.key.toHex())
            assertEquals(e.obj("steps").text("base_nonce"), steps.baseNonce.toHex())
            val sealed = DeviceJoin(Inside.fixed(e.hex("ephemeral_private"))).seal(payload(e), code)
            assertEquals(e.text("enc"), sealed.enc.toHex())
            assertEquals(e.text("blob"), sealed.ct.toHex())
        }

    @TestFactory fun `an answer that Kotlin seals opens in Kotlin, each time with other bytes`() = each(file.list("answers"), 4) { e ->
        val code = DeviceJoin.Code.read(e.text("code"))!!
        val made = List(2) { join.seal(payload(e), code) }
        made.forEach {
            assertEquals(88, it.ct.size)
            assertEquals(parts(payload(e)), parts(join.open(it, code, e.secret("recipient_private"))))
        }
        assertNotEquals(made[0].enc.toHex(), made[1].enc.toHex())
    }

    @TestFactory fun `every text that is no code is refused`() = each(reject.list("texts"), 20) { e ->
        assertNull(DeviceJoin.Code.read(e.text("text")))
    }

    @Test fun `the good answer opens`() {
        val good = reject.obj("good")
        val payload = join.open(good.sealed("blob"), DeviceJoin.Code.read(good.text("code"))!!, good.secret("recipient_private"))
        assertEquals(good.text("plaintext"), ByteWriter(72).secret(payload.seed).u64(payload.listVersion).b32(payload.listHash).done().toHex())
    }

    @TestFactory fun `every changed answer is refused`() = each(reject.list("answers"), 25) { e ->
        val code = DeviceJoin.Code.read(e.text("code"))!!
        assertEquals(e.text("expect"), failure { join.open(e.sealed("blob"), code, e.secret("recipient_private")) })
    }

    @TestFactory fun `nothing is sealed to a code whose key is of low order`() = each(reject.list("recipients"), 7) { e ->
        assertEquals(e.text("expect"), failure { join.seal(payload(file.list("answers").first()), DeviceJoin.Code.read(e.text("code"))!!) })
    }

    /** HPKE opens this one. Only the check of the pinned DeviceJoin.swift, line 176, refuses it. */
    @Test fun `an answer sealed to another key under the code's info and secret is refused`() {
        val good = reject.obj("good")
        val code = DeviceJoin.Code.read(good.text("code"))!!
        val otherKey = testSecret("a stranger")
        val psk = Psk(code.secret, DeviceJoin.pskId)
        val sealed = crypto.seal(good.hex("plaintext"), crypto.agreementPublicKey(otherKey), code.info, psk)
        assertArrayEquals(good.hex("plaintext"), crypto.open(sealed, otherKey, code.info, psk), "HPKE itself opens it")
        assertEquals("open", failure { join.open(sealed, code, otherKey) })
    }

    @Test fun `the encoded payload is cleared, and the secret is lent and not copied`() {
        val good = reject.obj("good")
        val code = DeviceJoin.Code.read(good.text("code"))!!
        val recording = Recording(crypto)
        val payload = DeviceJoin(recording).open(good.sealed("blob"), code, good.secret("recipient_private"))
        DeviceJoin(recording).seal(payload, code)
        assertEquals(2, recording.plaintexts.size)
        assertTrue(recording.plaintexts.all { a -> a.all { it == 0.toByte() } }, "the encoded payload is cleared")
        assertEquals(2, recording.secrets.size)
        assertTrue(recording.secrets.all { it === code.secret }, "the secret is lent and not copied")
    }

    @Test fun `closing a code or a payload clears its secret`() {
        val code = code(file.list("codes").first())
        val payload = payload(file.list("answers").first())
        code.close()
        payload.close()
        assertThrows(IllegalStateException::class.java) { code.text() }
        assertThrows(IllegalStateException::class.java) { payload.seed.hex }
        assertThrows(IllegalStateException::class.java) { join.seal(payload, code) }
    }

    @Test fun `neither a code nor a payload shows its secret, or is equal to a twin`() {
        val e = file.list("codes").first()
        val a = file.list("answers").first()
        for ((one, twin) in listOf(code(e) to code(e), payload(a) to payload(a))) {
            assertNotEquals(one, twin)
            assertTrue(one.javaClass.methods.none { it.name.startsWith("copy") || it.name.startsWith("component") }, one.javaClass.name)
        }
        val shown = "${code(e)} ${payload(a)}"
        for (secret in listOf(e.text("secret"), a.text("seed"))) assertFalse(shown.contains(secret), shown)
    }

    @Test fun `a code or payload with a field of a wrong length cannot be made`() {
        val good = code(file.list("codes").first())
        val short = Bytes(ByteArray(15))
        val works = listOf<() -> Unit>(
            { DeviceJoin.Code(short, good.join, good.secret, good.recipient, good.deviceKey, good.kind) },
            { DeviceJoin.Code(good.account, short, good.secret, good.recipient, good.deviceKey, good.kind) },
            { DeviceJoin.Code(good.account, good.join, good.secret, short, good.deviceKey, good.kind) },
            { DeviceJoin.Code(good.account, good.join, good.secret, good.recipient, short, good.kind) },
            { DeviceJoin.Payload(good.secret, 1u, short) },
        )
        works.forEachIndexed { i, work -> assertThrows(IllegalArgumentException::class.java, { work() }, "field $i") }
        assertEquals(listOf(1, 2), DeviceJoin.Kind.entries.map { it.raw })
    }

    @Test fun `a refusal has no cause in it`() {
        val good = reject.obj("good")
        val code = DeviceJoin.Code.read(good.text("code"))!!
        val key = good.secret("recipient_private")
        val changed = Sealed(good.hex("enc"), good.hex("blob").flip(0))
        val low = DeviceJoin.Code(code.account, code.join, code.secret, Bytes(lowOrderPoints().first()), code.deviceKey, code.kind)
        val short = crypto.seal(ByteArray(71), code.recipient.raw, code.info, Psk(code.secret, DeviceJoin.pskId))
        for (sealed in listOf(changed, short)) assertThrows(DeviceJoin.JoinException::class.java) { join.open(sealed, code, key) }.saysOnly("open")
        assertThrows(DeviceJoin.JoinException::class.java) { join.seal(payload(file.list("answers").first()), low) }.saysOnly("seal")
    }
}

fun code(e: JsonObject) = DeviceJoin.Code(
    e.value("account_id"), e.value("join_id"), e.secret("secret"), e.value("recipient"), e.value("device_key"),
    DeviceJoin.Kind.entries.single { it.raw == e.number("kind") },
)

fun payload(e: JsonObject) = DeviceJoin.Payload(e.secret("seed"), e.text("list_version").toULong(), e.value("list_hash"))

/** What is compared: the types themselves have no equality. */
fun parts(c: DeviceJoin.Code) = listOf(c.account, c.join, c.secret.hex, c.recipient, c.deviceKey, c.kind)
fun parts(p: DeviceJoin.Payload) = listOf(p.seed.hex, p.listVersion, p.listHash)
