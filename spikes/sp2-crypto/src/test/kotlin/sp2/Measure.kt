package sp2

import java.io.File
import java.util.jar.JarFile

/** Times and sizes on the JVM of a Mac. They say nothing about a phone. */
private fun time(name: String, work: () -> Unit) {
    val until = System.nanoTime() + 1_500_000_000
    while (System.nanoTime() < until) work()
    val runs = LongArray(3000) { val t = System.nanoTime(); work(); System.nanoTime() - t }.also { it.sort() }
    println("%-42s p50 %7.1f us   p95 %7.1f us".format(name, runs[1500] / 1000.0, runs[2850] / 1000.0))
}

fun main(args: Array<String>) {
    val start = System.nanoTime()
    val crypto = BouncyCastleCrypto()
    val file = json(File(vectors, "hpke-seal.json"))
    val seed = file.secret("sender_device_key_seed")
    val envelope = Envelope(crypto)
    val prekey = file.secret("recipient_prekey_private")
    val account = file.value("recipient_account")
    val device = file.value("recipient_device")
    val first = file.list("envelopes").first()
    val cold = System.nanoTime()
    envelope.seal(header(first, file), first.body(), seed, file.value("recipient_prekey"))
    println("JVM %s, %s".format(System.getProperty("java.version"), System.getProperty("os.arch")))
    println("first seal in a new JVM: %.1f ms (after %.0f ms of start)".format((System.nanoTime() - cold) / 1e6, (cold - start) / 1e6))
    for (name in listOf("text", "largest body, reply", "largest resend")) {
        val e = file.list("envelopes").first { it.text("name") == name }
        val h = header(e, file)
        val body = e.body()
        val sealed = Sealed(e.hex("enc"), e.hex("ct"))
        val recipient = file.value("recipient_prekey")
        time("sign, pad and seal, P of ${e.number("bucket")}") { envelope.seal(h, body, seed, recipient, e.flag("resend")) }
        time("open and parse, P of ${e.number("bucket")}") { Envelope.parse(envelope.decrypt(sealed, prekey, account, device)) }
        if (name == "text") {
            val p = Envelope.parse(envelope.decrypt(sealed, prekey, account, device))
            time("verify the signature") { check(envelope.isSigned(p, file.value("sender_device_key"))) }
            val odd = json(File(vectors, "signatures.json")).list("cases")[2]
            val (sig, message, key) = listOf("signature", "message", "public_key").map(odd::hex)
            time("verify a signature with a part of low order") { check(crypto.verify(sig, message, key)) }
            time("sign") { crypto.sign(p.headerBytes, seed) }
        }
    }
    val answer = json(File(vectors, "device-join.json")).list("answers").first()
    val code = DeviceJoin.Code.read(answer.text("code"))!!
    val join = DeviceJoin(crypto)
    time("join answer: seal (PSK)") { join.seal(payload(answer), code) }
    time("join answer: open (PSK)") { join.open(Sealed(answer.hex("enc"), answer.hex("blob")), code, answer.secret("recipient_private")) }

    // The tag is compared in constant time in the source; this looks for a gross difference only.
    val good = Sealed(first.hex("enc"), first.hex("ct"))
    for ((name, i) in listOf("first" to good.ct.size - 16, "last" to good.ct.size - 1)) {
        val bad = Sealed(good.enc, good.ct.flip(i))
        time("refuse, $name byte of the tag wrong") { try { envelope.decrypt(bad, prekey, account, device) } catch (_: EnvelopeException) { } }
    }

    val jar = File(org.bouncycastle.crypto.hpke.HPKE::class.java.protectionDomain.codeSource.location.toURI())
    println("${jar.name}: ${jar.length()} bytes")
    println("${File(org.conscrypt.Conscrypt::class.java.protectionDomain.codeSource.location.toURI()).let { "${it.name}: ${it.length()} bytes" }}")
    // An estimate of what stays after shrinking: the classes that this run loaded. R8 on a device build decides.
    val loaded = File(args[0]).readLines().mapNotNull { Regex("(org\\.bouncycastle\\.[^ ]+) source:").find(it)?.groupValues?.get(1) }.toSet()
    JarFile(jar).use { j ->
        val entries = loaded.mapNotNull { j.getEntry(it.replace('.', '/') + ".class") }
        println("classes loaded from it: ${entries.size}, ${entries.sumOf { it.size }} bytes, ${entries.sumOf { it.compressedSize }} compressed")
    }
}
