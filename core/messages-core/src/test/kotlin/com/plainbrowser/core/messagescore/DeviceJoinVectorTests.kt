package com.plainbrowser.core.messagescore

import java.io.File
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * Use Another Device (protocol 6A): `device-join.json`, `join/join-reject.json`, `join/join-commit.json`, what Kotlin wrote for the iPhone, and the
 * cases of `DeviceJoinTests.swift`.
 */
class DeviceJoinVectorTests {
    private fun Row.b32(name: String) = need(Bytes32.of(hex(name)))
    private fun Row.id(name: String) = need(ID16.of(hex(name)))
    private fun Row.code(name: String = "code") = need(DeviceJoin.Code.read(text(name)))
    private fun Row.sealed() = SealedEnvelope(b32("enc"), hex("blob"))
    private fun key(row: Row) = PrekeyPrivate(Secret.owning(row.hex("recipient_private")))
    private fun hexOfSecret(secret: Secret) = secret.read(::hexOf)

    private fun fails(error: JoinError, message: String = "", work: () -> Unit) = assertEquals(error, assertThrows<JoinException>(message) { work() }.error, message)

    // The key schedule of RFC 9180, 4 and 5.1, for DHKEM(X25519), HKDF-SHA256 and ChaCha20-Poly1305 in the PSK mode.

    private val kemSuite = "KEM".toByteArray() + byteArrayOf(0, 0x20)
    private val suite = "HPKE".toByteArray() + byteArrayOf(0, 0x20, 0, 1, 0, 3)

    private fun hmac(key: ByteArray, message: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(if (key.isEmpty()) ByteArray(32) else key, "HmacSHA256")); doFinal(message) }

    private fun extract(salt: ByteArray, label: String, ikm: ByteArray, suite: ByteArray) = hmac(salt, "HPKE-v1".toByteArray() + suite + label.toByteArray() + ikm)
    private fun expand(prk: ByteArray, label: String, info: ByteArray, size: Int, suite: ByteArray) =
        hmac(prk, byteArrayOf(0, size.toByte()) + "HPKE-v1".toByteArray() + suite + label.toByteArray() + info + 1).copyOf(size)

    private fun sharedSecret(ephemeral: ByteArray, enc: ByteArray, recipient: ByteArray): ByteArray {
        val dh = ByteArray(32)
        X25519PrivateKeyParameters(ephemeral).generateSecret(X25519PublicKeyParameters(recipient), dh, 0)
        return expand(extract(ByteArray(0), "eae_prk", dh, kemSuite), "shared_secret", enc + recipient, 32, kemSuite)
    }

    private fun keyAndNonce(shared: ByteArray, info: ByteArray, psk: ByteArray, pskID: ByteArray): Pair<ByteArray, ByteArray> {
        val context = byteArrayOf(1) + extract(ByteArray(0), "psk_id_hash", pskID, suite) + extract(ByteArray(0), "info_hash", info, suite)
        val secret = extract(shared, "secret", psk, suite)
        return expand(secret, "key", context, 32, suite) to expand(secret, "base_nonce", context, 12, suite)
    }

    /** Reads `codes` and `answers`, which the files of Swift and of Kotlin have alike. */
    private fun codesAndAnswers(file: Row, codes: Int, answers: Int) {
        file.row("suite").run {
            assertEquals(listOf("psk", "32", "1", "3", ""), listOf("mode", "kem_id", "kdf_id", "aead_id", "aad").map { raw(it).toString() })
            done()
        }
        assertEquals("\u0017plain.devicejoin.psk.v1", String(file.hex("psk_id"), Charsets.US_ASCII))
        assertEquals(codes to answers, file.rows("codes").size to file.rows("answers").size)
        file.each("codes") {
            val name = it.text("name")
            val code = it.code("text")
            assertEquals(listOf(it.id("account_id"), it.id("join_id")), listOf(code.account, code.join), name)
            assertEquals(listOf(it.b32("recipient"), it.b32("device_key")), listOf(code.recipient, code.deviceKey), name)
            assertEquals(it.int("kind"), code.kind.raw, name)
            assertEquals(it.text("secret"), hexOfSecret(code.psk.secret), name)
            assertEquals(file.text("psk_id"), hexOf(code.psk.id))
            assertEquals(it.text("text"), code.text(), name)
            assertEquals(it.text("commit"), code.commit.hex, name)
            assertEquals(it.text("info"), hexOf(code.info), name)
        }
        file.each("answers") {
            val name = it.text("name")
            if (it.has("made_by")) it.text("made_by")
            val code = it.code()
            if (it.has("info")) assertEquals(it.text("info"), hexOf(code.info), name)
            val answer = taken(name) { DeviceJoin.open(it.sealed(), code, key(it)) }
            val content = hexOfSecret(answer.seed) + "%016x".format(answer.listVersion.toLong()) + answer.listHash.hex
            assertEquals(it.text("plaintext"), content, name)
            if (it.has("seed")) assertEquals(listOf(it.text("seed"), it.text("list_version"), it.text("list_hash")), listOf(content.take(64), "${answer.listVersion}", content.takeLast(64)), name)
            // Sealed again it opens to the same, and with other bytes.
            val again = DeviceJoin.seal(answer, code)
            expect(again != it.sealed(), name)
            assertEquals(content.take(64), hexOfSecret(DeviceJoin.open(again, code, key(it)).seed), name)
            if (it.has("ephemeral_private")) assertEquals(it.text("enc"), PrekeyPrivate(Secret.owning(it.hex("ephemeral_private"))).publicKey.hex, name)
            if (it.has("steps")) it.row("steps").run {
                // Worked out again by the RFC, with nothing of the code under test.
                val shared = sharedSecret(it.hex("ephemeral_private"), it.hex("enc"), code.recipient.raw)
                assertEquals(text("shared_secret"), hexOf(shared), name)
                val (boxKey, nonce) = keyAndNonce(shared, code.info, code.psk.secret.read { s -> s.clone() }, file.hex("psk_id"))
                assertEquals(listOf(text("key"), text("base_nonce")), listOf(boxKey, nonce).map(::hexOf), name)
                val blob = Crypto.sealBox(Secret.owning(hex("key")), hex("base_nonce"), ByteArray(0), unhex(content))
                assertEquals(it.text("blob"), hexOf(blob), name)
                done()
            }
        }
    }

    @Test fun `each recorded code, answer and commitment`() {
        vectors("device-join.json") { codesAndAnswers(it, 3, 4) }
        vectors("join/join-commit.json") { file ->
            assertEquals(7, file.rows("codes").size)
            file.each("codes") { assertEquals(it.text("commit"), it.code("text").commit.hex, it.text("name")) }
            // The events are the stream's (M4.1); CaseFilesTests reads them.
            file.unused("events")
        }
    }

    /** The file that the pinned iPhone has opened (`contract-android/`). */
    @Test fun `what Kotlin sealed for the iPhone opens here`() {
        val folder = System.getenv("CONTRACT_FILES")?.let { "$it-android" } ?: "../../contract-android"
        val file = Row.of(File(folder, "messages/device-join.json").readText(), "device-join.json of Kotlin")
        file.unused("_note")
        codesAndAnswers(file, 3, 3)
        file.done()
    }

    @Test fun `each recorded refusal`() = vectors("join/join-reject.json") { file ->
        assertEquals(listOf(20, 25, 7), listOf("texts", "answers", "recipients").map { file.rows(it).size })
        file.each("texts") { assertEquals(null, taken(it.text("name")) { DeviceJoin.Code.read(it.text("text")) }) }
        val answer = file.row("good").let { good ->
            DeviceJoin.open(good.sealed(), good.code(), key(good)).also { assertEquals(good.text("plaintext").take(64), hexOfSecret(it.seed)); good.done() }
        }
        file.each("answers") {
            assertEquals("open", it.text("expect"))
            fails(JoinError.Open, it.text("name")) { DeviceJoin.open(it.sealed(), it.code(), key(it)) }
        }
        file.each("recipients") {
            assertEquals("seal", it.text("expect"))
            fails(JoinError.Seal, it.text("name")) { DeviceJoin.seal(answer, it.code()) }
        }
    }

    // DeviceJoinTests.swift

    private val answer get() = DeviceJoin.Answer(Secret.owning(ByteArray(32) { 7 }), 12u, need(Bytes32.of(ByteArray(32) { 9 })))
    private val mine = PrekeyPrivate()
    private val device = DeviceKey()

    private fun code(
        account: ID16 = id(1), join: ID16 = id(2), secret: Int = 3, recipient: Bytes32 = mine.publicKey, deviceKey: Bytes32 = device.publicKey,
        kind: DeviceJoin.Kind = DeviceJoin.Kind.Phone,
    ) = DeviceJoin.Code(account, join, Secret.owning(ByteArray(32) { secret.toByte() }), recipient, deviceKey, kind)

    @Test fun theAnswerOpensOnlyOnTheDeviceThatShowedTheCode() {
        val sealed = DeviceJoin.seal(answer, code())
        val opened = DeviceJoin.open(sealed, code(), mine)
        assertEquals(listOf(hexOfSecret(answer.seed), answer.listVersion, answer.listHash), listOf(hexOfSecret(opened.seed), opened.listVersion, opened.listHash))
        expect("07".repeat(32) !in hexOf(sealed.ct))
        assertEquals(72 + 16, sealed.ct.size)
        fails(JoinError.Open) { DeviceJoin.open(sealed, code(), PrekeyPrivate()) }
    }

    /** The server knows all of a code but its secret. */
    @Test fun aServerWithoutTheSecretCannotForgeAnAnswer() {
        fails(JoinError.Open) { DeviceJoin.open(DeviceJoin.seal(answer, code(secret = 0)), code(), mine) }
    }

    @Test fun anAnswerIsBoundToItsCode() {
        val sealed = DeviceJoin.seal(answer, code())
        for (other in listOf(code(join = id(9)), code(account = id(9)), code(deviceKey = DeviceKey().publicKey))) fails(JoinError.Open) { DeviceJoin.open(sealed, other, mine) }
        for (at in sealed.ct.indices) fails(JoinError.Open, "$at") { DeviceJoin.open(SealedEnvelope(sealed.enc, flipped(sealed.ct, at)), code(), mine) }
        fails(JoinError.Open) { DeviceJoin.open(SealedEnvelope(need(Bytes32.of(flipped(sealed.enc.raw, 0))), sealed.ct), code(), mine) }
    }

    @Test fun theCodeTextRoundTripsAndRefusesEverythingElse() {
        val text = code(kind = DeviceJoin.Kind.Tablet).text()
        assertEquals(text, need(DeviceJoin.Code.read(text)).text())
        val raw = need(Base64URL.decode(text.removePrefix(DeviceJoin.PREFIX)))
        for (kind in listOf(0, 3, 127, 128, 255)) {
            raw[raw.size - 1] = kind.toByte()
            assertEquals(null, DeviceJoin.Code.read(DeviceJoin.PREFIX + Base64URL.encode(raw)), "$kind")
        }
        for (bad in listOf(text.drop(11), "plainjoin2:" + text.drop(11), text + "A", text.dropLast(2), "https://plainbrowser.com/@ana")) assertEquals(null, DeviceJoin.Code.read(bad))
    }

    @Test fun theCommitmentHoldsNoSecretAndNamesTheCode() {
        assertEquals(code().commit, code(secret = 5).commit)
        assertEquals(code().commit, code(account = id(9)).commit)
        val others = listOf(code(), code(join = id(9)), code(recipient = Bytes32.zero), code(deviceKey = Bytes32.zero), code(kind = DeviceJoin.Kind.Tablet))
        assertEquals(5, others.map { it.commit }.toSet().size)
    }

    /** Who gets the name of the secret gets a copy: the name of the next code is not theirs to change. */
    @Test fun `the name of the secret cannot be changed`() {
        code().psk.id.fill(0)
        assertEquals("\u0017plain.devicejoin.psk.v1", String(code().psk.id, Charsets.US_ASCII))
        DeviceJoin.open(DeviceJoin.seal(answer, code()), code(), mine).close()
    }

    @Test fun `it prints nothing and clears its secrets`() {
        val (code, answer) = code() to answer
        assertEquals(listOf("Code", "Answer"), listOf("$code", "$answer"))
        val text = code.text()
        code.close()
        assertThrows<IllegalStateException> { code.text() }
        assertThrows<IllegalStateException> { DeviceJoin.seal(answer, code) }
        answer.close()
        assertThrows<IllegalStateException> { DeviceJoin.seal(answer, need(DeviceJoin.Code.read(text))) }
        // A closed key or code is a mistake also where the code is of another key, and for bytes that never open.
        val sealed = DeviceJoin.seal(this.answer, code())
        val closed = PrekeyPrivate()
        val its = code(recipient = closed.publicKey)
        closed.close()
        for (given in listOf(sealed, SealedEnvelope(Bytes32.zero, ByteArray(0)))) {
            for (shown in listOf(its, code())) assertThrows<IllegalStateException> { DeviceJoin.open(given, shown, closed) }
            for (private in listOf(mine, PrekeyPrivate())) assertThrows<IllegalStateException> { DeviceJoin.open(given, code, private) }
        }
        assertArrayEquals(ByteArray(32) { 3 }, need(DeviceJoin.Code.read(text)).psk.secret.read { it.clone() })
    }
}
