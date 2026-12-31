package sp2

import java.io.File
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** What Kotlin seals, in the form of docs/development.md, "Files that Kotlin writes and the pinned Swift opens". Test keys only. */
object ForSwift {
    private const val NOTE = "Written by Kotlin (spikes/sp2-crypto) with Bouncy Castle, for the import run: the pinned Swift must open it. " +
        "Every key is a test key, never a real one. Random seals stay as they are while they are right."

    @OptIn(ExperimentalSerializationApi::class)
    private val pretty = Json { prettyPrint = true; prettyPrintIndent = "  " }

    private fun text(root: JsonObject) = pretty.encodeToString(JsonElement.serializer(), root) + "\n"

    fun hpkeSeal(old: JsonObject?): String {
        val swift = json(File(vectors, "hpke-seal.json"))
        val seed = swift.secret("sender_device_key_seed")
        val prekey = swift.value("recipient_prekey")
        val account = swift.value("recipient_account")
        val device = swift.value("recipient_device")

        /** The plaintext when this is the message `e` with a good signature, else null. */
        fun opened(sealed: Sealed, e: JsonObject): ByteArray? = try {
            val p = Envelope(BouncyCastleCrypto()).decrypt(sealed, swift.secret("recipient_prekey_private"), account, device)
            val parsed = Envelope.parse(p)
            val right = parsed.header == header(e, swift) && parsed.body.contentEquals(e.body()) &&
                Envelope(BouncyCastleCrypto()).isSigned(parsed, swift.value("sender_device_key"))
            p.takeIf { right }
        } catch (_: EnvelopeException) { null }

        return text(buildJsonObject {
            put("_note", NOTE)
            put("suite", swift.obj("suite"))
            putJsonArray("envelopes") {
                for (e in swift.list("envelopes")) {
                    val ephemeral = if ("ephemeral_private" in e) e.hex("ephemeral_private") else null
                    val kept = old?.list("envelopes")?.firstOrNull { ephemeral == null && it.text("name") == e.text("name") }
                        ?.let { it.sealed() }?.takeIf { opened(it, e) != null }
                    val crypto = ephemeral?.let(Inside::fixed) ?: BouncyCastleCrypto()
                    val sealed = kept ?: Envelope(crypto).seal(header(e, swift), e.body(), seed, prekey, e.flag("resend"))
                    val p = checkNotNull(opened(sealed, e)) { "${e.text("name")}: Kotlin does not open its own envelope" }
                    val parsed = Envelope.parse(p)
                    add(buildJsonObject {
                        put("name", e.text("name"))
                        put("resend", e.getValue("resend"))
                        put("h", parsed.header.encoded().toHex())
                        put("body", e.getValue("body"))
                        put("sig", parsed.sig.toHex())
                        put("bucket", parsed.bucket)
                        put("p_sha256", sha256(p).hex)
                        put("enc", sealed.enc.toHex())
                        put("ct", sealed.ct.toHex())
                        ephemeral?.let { put("ephemeral_private", it.toHex()) }
                    })
                }
            }
        })
    }

    fun deviceJoin(old: JsonObject?): String {
        val swift = json(File(vectors, "device-join.json"))
        return text(buildJsonObject {
            put("_note", NOTE)
            put("suite", swift.obj("suite"))
            put("psk_id", DeviceJoin.pskId.toHex())
            putJsonArray("codes") {
                for (e in swift.list("codes")) {
                    val c = code(e)
                    add(buildJsonObject {
                        put("name", e.text("name"))
                        put("text", c.text())
                        put("account_id", c.account.hex)
                        put("join_id", c.join.hex)
                        put("secret", c.secret.hex)
                        put("recipient", c.recipient.hex)
                        put("device_key", c.deviceKey.hex)
                        put("kind", c.kind.raw)
                        put("commit", c.commit.hex)
                        put("info", c.info.toHex())
                    })
                }
            }
            putJsonArray("answers") {
                // The answer made by Go is no case of the import run.
                for (e in swift.list("answers").filter { it.text("name") != "opensAnIndependentlySealedFixture" }) {
                    val c = checkNotNull(DeviceJoin.Code.read(e.text("code")))
                    val key = e.secret("recipient_private")
                    fun right(s: Sealed) = try { DeviceJoin(BouncyCastleCrypto()).open(s, c, key).let(::parts) == parts(payload(e)) } catch (_: DeviceJoin.JoinException) { false }
                    val ephemeral = if ("ephemeral_private" in e) e.hex("ephemeral_private") else null
                    val kept = old?.list("answers")?.firstOrNull { ephemeral == null && it.text("name") == e.text("name") }
                        ?.let { it.sealed("blob") }?.takeIf(::right)
                    val sealed = kept ?: DeviceJoin(ephemeral?.let(Inside::fixed) ?: BouncyCastleCrypto()).seal(payload(e), c)
                    check(right(sealed)) { "${e.text("name")}: Kotlin does not open its own answer" }
                    add(buildJsonObject {
                        put("name", e.text("name"))
                        put("code", c.text())
                        put("recipient_private", key.hex)
                        put("enc", sealed.enc.toHex())
                        put("blob", sealed.ct.toHex())
                        put("plaintext", payload(e).let { ByteWriter(72).secret(it.seed).u64(it.listVersion).b32(it.listHash).done() }.toHex())
                        ephemeral?.let { put("ephemeral_private", it.toHex()) }
                    })
                }
            }
        })
    }
}

fun main() {
    writtenByKotlin.mkdirs()
    for ((name, write) in listOf("hpke-seal.json" to ForSwift::hpkeSeal, "device-join.json" to ForSwift::deviceJoin)) {
        val file = File(writtenByKotlin, name)
        val text = write(if (file.exists()) json(file) else null)
        val changed = !file.exists() || file.readText() != text
        if (changed) file.writeText(text)
        println("$name: ${if (changed) "written" else "unchanged"}, sha256 ${sha256(text.toByteArray()).hex}")
    }
}
