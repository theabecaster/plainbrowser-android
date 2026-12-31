package com.plainbrowser.core.messagescore

import java.io.Serializable
import java.util.Random
import org.bouncycastle.math.ec.rfc8032.Ed25519
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows

/** What SP-2 chose, at its place in the app (spikes/sp2-crypto, docs/decisions.md): secrets, signatures and what CryptoKit says to odd ones. */
class CryptoTests {
    private fun seed(n: Int) = ByteArray(32) { (it * 7 + n).toByte() }
    private fun ByteArray.flip(at: Int) = clone().also { it[at] = (it[at].toInt() xor 1).toByte() }

    @Test fun `hashes of the published examples`() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Crypto.sha256("abc".toByteArray()).hex)
        assertEquals(
            "ddaf35a193617abacc417349ae20413112e6fa4e89a97ea20a9eeee64b55d39a2192992a274fc1a836ba3c23a3feebbd454d4423643ce80e2a9ac94fa54ca49f",
            hexOf(Crypto.sha512("abc".toByteArray())),
        )
    }

    /** RFC 8032, 7.1, test 2. */
    @Test fun `a key and a signature of the published example`() {
        val key = DeviceKey(Secret.owning(unhex("4ccd089b28ff96da9db6c346ec114e0f5b8a319f35aba624da8cf6ed4fb8a6fb")))
        assertEquals("3d4017c3e843895a92b70aa74d1b7ebc9c982ccf2ec4968cc0cd55f12af4660c", key.publicKey.hex)
        val sig = "92a009a9f0d4cab8720e820b5f642540a2b27b5416503f8fb3762223ebdb69da085ac1e43e15996e458f3613d0f11d8c387b2eaeb4302aeeb00d291612bb0c00"
        assertEquals(sig, hexOf(key.sign(unhex("72"))))
        expect(Crypto.verify(unhex(sig), unhex("72"), key.publicKey))
    }

    @Test fun `odd signatures are judged as CryptoKit judges them`() = vectors("signatures.json") { file ->
        assertEquals(35, file.rows("cases").size)
        val differ = mutableListOf<String>()
        file.each("cases") {
            val name = it.text("name")
            val good = it.on("good")
            val (signature, message, key) = listOf("signature", "message", "public_key").map(it::hex)
            assertEquals(good, Crypto.verify(signature, message, need(Bytes32.of(key))), name)
            assertEquals(good, OddSignatures.verify(signature, message, key), "$name, by our own check alone")
            if (Ed25519.verify(signature, 0, key, 0, message, 0, message.size) != good) differ += name
        }
        // Why there is a check of our own. When a new version of the library agrees with CryptoKit this fails, and the check can go.
        assertEquals(
            listOf(0, 1, 4, 5).map { "speccheck $it" } + listOf("order 8", "order 8, the other sign", "order 4", "order 2").map { "$it: holds with k mod L only" } +
                "the neutral point: holds",
            differ,
        )
    }

    @Test fun `usual signatures hold, and with any byte changed they do not`() {
        val key = DeviceKey(Secret.owning(seed(1)))
        val public = key.publicKey
        for (n in 0 until 8) {
            val message = seed(n).copyOf(4 * n)
            val sig = key.sign(message)
            expect(Crypto.verify(sig, message, public) && OddSignatures.verify(sig, message, public.raw))
            for (i in n until 64 step 8) {
                expect(!Crypto.verify(sig.flip(i), message, public), "byte $i")
                expect(!OddSignatures.verify(sig.flip(i), message, public.raw), "byte $i, by our own check")
            }
            expect(!Crypto.verify(sig, message + 1, public) && !OddSignatures.verify(sig, message + 1, public.raw))
            expect(!Crypto.verify(sig, message, DeviceKey(Secret.owning(seed(2))).publicKey))
        }
    }

    @Test fun `any bytes as a key or a signature are judged and never throw`() {
        val random = Random(20261227)
        fun bytes(n: Int) = ByteArray(n).also(random::nextBytes)
        val honest = DeviceKey(Secret.owning(seed(3)))
        repeat(400) {
            val message = bytes(random.nextInt(50))
            expect(!Crypto.verify(bytes(64), message, need(Bytes32.of(bytes(32)))))
            expect(!Crypto.verify(honest.sign(message), message, need(Bytes32.of(bytes(32)))))
            expect(!Crypto.verify(bytes(64), message, honest.publicKey))
        }
        for (n in listOf(0, 1, 32, 63, 65, 128)) expect(!assertDoesNotThrow<Boolean> { Crypto.verify(bytes(n), ByteArray(0), honest.publicKey) }, "$n bytes")
        for (fill in listOf(0, 1, 0x7F, 0xFF)) {
            val same = need(Bytes32.of(ByteArray(32) { fill.toByte() }))
            Crypto.verify(ByteArray(64) { fill.toByte() }, ByteArray(0), same)
        }
    }

    // Secrets

    @Test fun `a secret shows nothing, equals no other and cannot be copied`() {
        val secret = Secret.owning(seed(1))
        assertEquals("Secret", secret.toString())
        assertNotEquals(secret, Secret.owning(seed(1)))
        expect(!Serializable::class.java.isInstance(secret))
        val open = Secret::class.java.methods.filter { it.declaringClass == Secret::class.java }.map { it.name }.toSet()
        assertEquals(setOf("read", "close", "toString"), open)
        expect(Secret.random().read { it.clone() }.toList() != Secret.random().read { it.clone() }.toList())
    }

    @Test fun `a secret has 32 bytes, and an array of another length is cleared and refused`() {
        for (n in listOf(0, 31, 33, 64)) {
            val wrong = ByteArray(n) { 7 }
            refuses(CanonicalError.BadLength) { Secret.owning(wrong) }
            assertTrue(wrong.all { it == 0.toByte() })
            val kept = ByteArray(n) { 7 }
            refuses(CanonicalError.BadLength) { Secret.copyOf(kept) }
            assertTrue(kept.all { it == 7.toByte() }, "the caller's own array is the caller's")
        }
    }

    @Test fun `closing clears the one array there is, and then nothing is read`() {
        val mine = seed(1)
        val key = AccountKey(Secret.owning(mine))
        val public = key.publicKey
        key.readSeed { assertTrue(it === mine) }
        key.close()
        assertTrue(mine.all { it == 0.toByte() })
        assertThrows<IllegalStateException> { key.readSeed { } }
        assertThrows<IllegalStateException>("a cleared key signs nothing") { key.sign(ByteArray(1)) }
        key.close()
        assertEquals(public, key.publicKey)
        val prekey = seed(2)
        PrekeyPrivate(Secret.owning(prekey)).close()
        assertTrue(prekey.all { it == 0.toByte() })
        val cleared = Secret.owning(seed(4)).also { it.close() }
        assertThrows<IllegalStateException>("a key of zeros is everybody's") { DeviceKey(cleared) }
        assertThrows<IllegalStateException> { PrekeyPrivate(cleared) }
    }

    /** The lock lets the thread that reads in again, so only a count of the readers keeps a key from being zeros while it is used. */
    @Test fun `a secret is not cleared while it is read, and is right after`() {
        val mine = seed(1)
        val secret = Secret.owning(mine)
        secret.read { bytes ->
            assertThrows<IllegalStateException>("a mistake of ours, said aloud") { secret.close() }
            assertArrayEquals(seed(1), bytes, "nobody works with zeros")
        }
        assertTrue(mine.all { it == 0.toByte() }, "closed at the end of the read")
        assertThrows<IllegalStateException> { secret.read { } }
        secret.close()
    }

    @Test fun `a secret closed in a read inside a read is cleared at the end of the outer one`() {
        val mine = seed(1)
        val secret = Secret.owning(mine)
        secret.read { outer ->
            secret.read { assertThrows<IllegalStateException> { secret.close() } }
            assertArrayEquals(seed(1), outer)
            assertThrows<IllegalStateException>("no new read of what is closed") { secret.read { } }
            assertArrayEquals(seed(1), outer)
        }
        assertTrue(mine.all { it == 0.toByte() })
    }

    @Test fun `an exception in a read leaves nothing uncleared`() {
        class Broken : RuntimeException()
        val mine = seed(1)
        val secret = Secret.owning(mine)
        assertThrows<IllegalStateException> { secret.read { secret.close() } }
        assertTrue(mine.all { it == 0.toByte() }, "the refused close itself ends the read")
        val other = seed(2)
        assertThrows<Broken> { Secret.owning(other).use { it.read { throw Broken() } } }
        assertTrue(other.all { it == 0.toByte() })
        val kept = Secret.owning(seed(3))
        assertThrows<Broken> { kept.read { throw Broken() } }
        kept.read { assertArrayEquals(seed(3), it, "a read that failed closes nothing") }
        kept.close()
        assertThrows<IllegalStateException> { kept.read { } }
    }

    @Test fun `a copy leaves the caller's array alone`() {
        val mine = seed(1)
        Secret.copyOf(mine).use { secret -> secret.read { assertArrayEquals(mine, it) } }
        assertArrayEquals(seed(1), mine)
    }

    /** A key in a log is a key that is gone. */
    @Test fun `nothing prints a key, a list or a pin`() {
        val ana = TestAccount(1)
        val pin = ContactTrust.firstContact(ana.head)
        val waits = pin.offer(listOf(ana.copy().replaceKey(id(2))), row(1)).pin
        val prekey = Prekey(ana.id, id(2), 1u, PrekeyPrivate().publicKey, 5u)
        val entry = TrustEntry(pin.pinnedKey, TrustMark.Checked)
        val things = mapOf(
            ana.key to "AccountKey", DeviceKey() to "DeviceKey", PrekeyPrivate() to "PrekeyPrivate", ana.head to "SignedDeviceList", ana.head.list to "DeviceList",
            pin to "ContactTrust", waits.candidate to "Candidate", prekey to "Prekey", SignedPrekey.signing(prekey, DeviceKey()) to "SignedPrekey",
            entry to "TrustEntry", TrustChoice(pin.pinnedKey, TrustMark.Auto, entry) to "TrustChoice", pin.pinnedKey to "Bytes32",
        )
        for ((thing, text) in things) assertEquals(text, thing.toString())
    }
}
