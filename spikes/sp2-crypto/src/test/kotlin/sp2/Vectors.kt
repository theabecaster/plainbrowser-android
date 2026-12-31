package sp2

import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.bouncycastle.crypto.AsymmetricCipherKeyPair
import org.bouncycastle.crypto.CryptoServicesRegistrar
import org.bouncycastle.crypto.hpke.AEAD
import org.bouncycastle.crypto.hpke.HPKE
import org.bouncycastle.crypto.hpke.HPKEContext
import org.bouncycastle.crypto.params.AsymmetricKeyParameter
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DynamicTest

val repo = File(System.getProperty("sp2.repo"))
val vectors = File(repo, "contract/vectors/messages")
val writtenByKotlin = File(repo, "contract-android/messages")

/** ASCII hexadecimal digits only, like `Hex` of the pinned Swift: `toInt(16)` alone also takes "+1", "-1" and digits of other scripts. */
fun String.fromHex(): ByteArray {
    require(length % 2 == 0 && all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) { "no hexadecimal text" }
    return ByteArray(length / 2) { substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}

fun json(file: File): JsonObject = Json.parseToJsonElement(file.readText()).jsonObject
fun JsonObject.text(name: String): String = getValue(name).jsonPrimitive.content
fun JsonObject.hex(name: String): ByteArray = text(name).fromHex()
fun JsonObject.value(name: String): Bytes = Bytes(hex(name))
fun JsonObject.secret(name: String): Secret = Secret.owning(hex(name))
fun JsonObject.number(name: String): Int = getValue(name).jsonPrimitive.int
fun JsonObject.flag(name: String): Boolean = getValue(name).jsonPrimitive.boolean
fun JsonObject.obj(name: String): JsonObject = getValue(name).jsonObject
fun JsonObject.list(name: String): List<JsonObject> = getValue(name).jsonArray.map { it.jsonObject }

/**
 * One test for each entry, named after the function that asks for it: the negative controls name the tests that must fail. A file
 * that lost entries fails: the counts are those of the pinned files.
 */
fun each(entries: List<JsonObject>, atLeast: Int, test: (JsonObject) -> Unit): List<DynamicTest> {
    assertTrue(entries.size >= atLeast) { "${entries.size} entries, at least $atLeast expected" }
    val asking = StackWalker.getInstance().walk { it.skip(1).findFirst() }.get().methodName
    return entries.map { e -> DynamicTest.dynamicTest("$asking: ${e["name"]?.jsonPrimitive?.content ?: e.toString().take(90)}") { test(e) } }
}

/** The made-up keys and ids of tools/ios-overlay/. For tests only. */
fun testKey(name: String): ByteArray = MessageDigest.getInstance("SHA-256").digest("Plain test key, never a real one: $name".toByteArray())
fun testSecret(name: String) = Secret.owning(testKey(name))
fun testId(name: String) = Bytes(testKey(name).copyOf(16))

/** The body of an envelope: hex, or one byte repeated. */
fun JsonObject.body(): ByteArray = when (val b = getValue("body")) {
    is JsonObject -> ByteArray(b.number("count")) { b.number("byte").toByte() }
    else -> b.jsonPrimitive.content.fromHex()
}

/** The header an entry of hpke-seal.json should have, made from its fields and never read from its `h`. */
fun header(entry: JsonObject, file: JsonObject): EnvelopeHeader {
    val body = entry.body()
    val ana = testId("account ana")
    val ben = testId("account ben")
    return EnvelopeHeader(
        envelopeClass = EnvelopeClass.entries.single { it.wireName == entry.text("class") },
        notify = Notify.entries.single { it.wireName == entry.text("notify") },
        // Protocol 4: the first 16 bytes of the hash, with the version nibble 8 and the variant 10.
        conversationId = Bytes(
            sha256(ByteWriter(64).label("plain.dm.v1").id(ana).id(ben).done()).raw.copyOf(16).also {
                it[6] = (it[6].toInt() and 0x0F or 0x80).toByte()
                it[8] = (it[8].toInt() and 0x3F or 0x80).toByte()
            },
        ),
        membershipVersion = 1u, membershipHash = Bytes(testKey("membership")),
        senderAccount = ana, senderDevice = testId("device ana"), recipientAccount = ben, recipientDevice = testId("device ben"),
        prekeyId = file.value("prekey_id"), clientId = Bytes(entry.text("client_id").replace("-", "").fromHex()),
        senderTs = entry.text("sender_ts").toULong(),
        reply = if (entry.text("name").contains("reply")) ReplyTarget(testId("message replied to"), ben) else null,
        bodyLen = body.size.toUInt(), bodyHash = sha256(body),
    )
}

/** Bouncy Castle's inside, and a fixed ephemeral key. In the tests only: the code under test has no such door. */
object Inside {
    private fun field(owner: Class<*>, name: String) = owner.getDeclaredField(name).apply { isAccessible = true }

    private fun pair(privateKey: ByteArray) = X25519PrivateKeyParameters(privateKey).let { AsymmetricCipherKeyPair(it.generatePublicKey(), it) }

    fun suite(mode: Byte) = HPKE(mode, HPKE.kem_X25519_SHA256, HPKE.kdf_HKDF_SHA256, HPKE.aead_CHACHA20_POLY1305)

    /** Gives out one ephemeral key, and fails when it is asked for anything else or twice. */
    private class Once(private val key: ByteArray) : SecureRandom() {
        var used = false
        override fun nextBytes(bytes: ByteArray) {
            check(!used && bytes.size == key.size) { "more than one ephemeral key was asked for" }
            used = true
            key.copyInto(bytes)
        }
    }

    /**
     * Runs the real code with a fixed ephemeral key, through the source of randomness that Bouncy Castle has for the whole process.
     * The tests of a process run one after the other. A key is clamped before use, which changes nothing in what it gives.
     */
    fun <T> withEphemeral(ephemeral: ByteArray, work: () -> T): T {
        val once = Once(ephemeral)
        CryptoServicesRegistrar.setSecureRandom(once)
        try {
            return work().also { check(once.used) { "the ephemeral key was not used" } }
        } finally {
            CryptoServicesRegistrar.setSecureRandom(null)
        }
    }

    /** The seam itself, only that its ephemeral key is fixed. */
    fun fixed(ephemeral: ByteArray): MessagesCrypto = object : MessagesCrypto by BouncyCastleCrypto() {
        override fun seal(plaintext: ByteArray, recipient: ByteArray, info: ByteArray, psk: Psk?) =
            withEphemeral(ephemeral) { BouncyCastleCrypto().seal(plaintext, recipient, info, psk) }
    }

    class Steps(val sharedSecret: ByteArray, val key: ByteArray, val baseNonce: ByteArray)

    fun steps(recipient: ByteArray, info: ByteArray, psk: Psk?, ephemeral: ByteArray): Steps = withEphemeral(ephemeral) {
        val hpke = suite(if (psk == null) HPKE.mode_base else HPKE.mode_psk)
        val pk = X25519PublicKeyParameters(recipient)
        val kem = field(HPKE::class.java, "kem").get(hpke)
        val encap = kem.javaClass.getDeclaredMethod("Encap", AsymmetricKeyParameter::class.java, AsymmetricCipherKeyPair::class.java)
        encap.isAccessible = true
        val shared = (encap.invoke(kem, pk, pair(ephemeral)) as Array<*>)[0] as ByteArray
        val context = if (psk == null) hpke.setupBaseS(pk, info) else psk.secret.read { hpke.SetupPSKS(pk, info, it, psk.id) }
        Steps(shared, keyOf(context), field(AEAD::class.java, "baseNonce").get(aead(context)) as ByteArray)
    }

    private fun aead(context: HPKEContext) = field(HPKEContext::class.java, "aead").get(context)
    fun keyOf(context: HPKEContext) = field(AEAD::class.java, "key").get(aead(context)) as ByteArray
}

/** Points whose shared secret is all zero for every private key (RFC 7748, 6.1), from the vectors. */
fun lowOrderPoints(): List<ByteArray> = json(File(vectors, "hpke-seal.json")).list("refused_keys").map { it.hex("recipient_prekey") }

fun JsonObject.sealed(member: String = "ct") = Sealed(hex("enc"), hex(member))

/** Tests look inside a secret. The app never does. */
val Secret.hex: String get() = read { it.toHex() }

/** The seam, with a note of every plaintext and every secret that the code above it gave or got. */
class Recording(private val inner: MessagesCrypto) : MessagesCrypto by inner {
    val plaintexts = mutableListOf<ByteArray>()
    val secrets = mutableListOf<Secret>()

    override fun seal(plaintext: ByteArray, recipient: ByteArray, info: ByteArray, psk: Psk?): Sealed {
        plaintexts += plaintext
        psk?.let { secrets += it.secret }
        return inner.seal(plaintext, recipient, info, psk)
    }

    override fun open(sealed: Sealed, privateKey: Secret, info: ByteArray, psk: Psk?): ByteArray {
        psk?.let { secrets += it.secret }
        return inner.open(sealed, privateKey, info, psk).also { plaintexts += it }
    }
}
