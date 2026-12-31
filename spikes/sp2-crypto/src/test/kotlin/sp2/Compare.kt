package sp2

import java.io.File
import java.math.BigInteger
import java.math.BigInteger.ONE
import java.math.BigInteger.TWO
import java.math.BigInteger.ZERO
import java.security.MessageDigest
import java.util.Random
import java.util.stream.IntStream
import kotlin.system.exitProcess
import org.bouncycastle.math.ec.rfc8032.Ed25519

/**
 * Signatures that are made to be judged differently, judged by CryptoKit (compare/verify.swift), by the seam and by [OddSignatures]
 * alone. Every byte comes from the seed, so a run can be repeated. Test keys only.
 */
private class Case(val kind: String, val key: ByteArray, val message: ByteArray, val signature: ByteArray)

/** Curve arithmetic of its own, slow and plain, so that a fault in [OddSignatures] does not also shape what it is asked. */
private object Curve {
    val P: BigInteger = TWO.pow(255) - 19.toBigInteger()
    val L: BigInteger = TWO.pow(252) + BigInteger("27742317777372353535851937790883648493")
    private val D = ((-121665).toBigInteger() * 121666.toBigInteger().modInverse(P)).mod(P)

    data class Point(val x: BigInteger, val y: BigInteger)

    val neutral = Point(ZERO, ONE)

    fun add(a: Point, b: Point): Point {
        val m = D * a.x * b.x % P * a.y % P * b.y % P
        val both = ((ONE + m) * (ONE - m)).modInverse(P)
        return Point(((a.x * b.y + b.x * a.y) % P * both % P * (ONE - m)).mod(P), ((a.y * b.y + a.x * b.x) % P * both % P * (ONE + m)).mod(P))
    }

    fun times(n: BigInteger, p: Point): Point = (n.bitLength() - 1 downTo 0).fold(neutral) { sum, i ->
        add(sum, sum).let { if (n.testBit(i)) add(it, p) else it }
    }

    /** The point with this y and the even x; null when there is none. */
    fun at(y: BigInteger): Point? {
        val square = ((y * y - ONE) * (D * y * y + ONE).modInverse(P)).mod(P)
        val root = square.modPow((P + 3.toBigInteger()) / 8.toBigInteger(), P)
        val x = listOf(root, root * TWO.modPow((P - ONE) / 4.toBigInteger(), P) % P).find { it * it % P == square } ?: return null
        return Point(if (x.testBit(0)) P - x else x, y)
    }

    val base = checkNotNull(at((4.toBigInteger() * 5.toBigInteger().modInverse(P)).mod(P)))
    private val doubled = generateSequence(base) { add(it, it) }.take(253).toList()
    fun timesBase(n: BigInteger) = doubled.indices.filter(n::testBit).fold(neutral) { sum, i -> add(sum, doubled[i]) }

    /** The eight points of low order, the neutral one first. */
    val low: List<Point> = generateSequence(TWO) { it + ONE }.mapNotNull { at(it) }.map { times(L, it) }
        .first { times(4.toBigInteger(), it) != neutral }.let { eighth -> (0 until 8).map { times(it.toBigInteger(), eighth) } }

    fun bytes(n: BigInteger) = ByteArray(32) { n.shiftRight(8 * it).toInt().toByte() }
    fun number(raw: ByteArray) = BigInteger(1, raw.reversedArray())
    fun encode(p: Point) = bytes(if (p.x.testBit(0)) p.y.setBit(255) else p.y)
}

private class Signer(val a: BigInteger, val point: Curve.Point)

/** One block of cases, with a seed of its own, so that the blocks are made side by side and are still the same each time. */
private class Maker(seed: Long, private val signers: List<Signer>) {
    private val random = Random(seed)
    val cases = mutableListOf<Case>()

    private fun bytes(n: Int) = ByteArray(n).also(random::nextBytes)
    private fun scalar() = Curve.number(bytes(64)).mod(Curve.L)
    private fun message() = bytes(random.nextInt(300))
    private fun k(r: ByteArray, key: ByteArray, message: ByteArray) =
        Curve.number(MessageDigest.getInstance("SHA-512").run { update(r); update(key); digest(message) }).mod(Curve.L)

    private fun add(kind: String, key: ByteArray, message: ByteArray, signature: ByteArray) { cases += Case(kind, key, message, signature) }

    private fun signer() = signers[random.nextInt(signers.size)]

    /** Made for these very bytes of key and `R`: the equation with the cofactor holds, the one without it only now and then. */
    private fun signed(kind: String, a: BigInteger, key: ByteArray, r: BigInteger, first: ByteArray) {
        val m = message()
        add(kind, key, m, first + Curve.bytes((r + k(first, key, m) * a).mod(Curve.L)))
    }

    private fun honest(kind: String): Case {
        val s = signer()
        val r = scalar()
        signed(kind, s.a, Curve.encode(s.point), r, Curve.encode(Curve.timesBase(r)))
        return cases.removeAt(cases.size - 1)
    }

    fun honest() = repeat(300) { cases += honest("honest") }

    fun oneBit() {
        for (bit in 0 until 256) {
            honest("one bit of R").let { add(it.kind, it.key, it.message, it.signature.bit(bit)) }
            honest("one bit of S").let { add(it.kind, it.key, it.message, it.signature.bit(256 + bit)) }
            honest("one bit of the key").let { add(it.kind, it.key.bit(bit), it.message, it.signature) }
            val c = generateSequence { honest("one bit of the message") }.first { it.message.isNotEmpty() }
            add(c.kind, c.key, c.message.bit(random.nextInt(8 * c.message.size)), c.signature)
        }
    }

    /** `t` is added to the key, and each of the eight to `R`. */
    fun lowOrder(t: Curve.Point) {
        for (u in Curve.low) {
            repeat(100) { signedWith(t, u) }
            repeat(20) {
                val (s, r) = signer() to scalar()
                val (point, m) = Curve.timesBase(r) to message()
                val (key, first) = Curve.encode(s.point) to Curve.encode(point)
                val last = Curve.bytes((r + k(first, key, m) * s.a).mod(Curve.L))
                add("signed, then low-order points added", Curve.encode(Curve.add(s.point, t)), m, Curve.encode(Curve.add(point, u)) + last)
                signed("low-order key, any R", ZERO, Curve.encode(t), r, Curve.encode(Curve.add(point, u)))
                signed("low-order key and R, S = 0", ZERO, Curve.encode(t), ZERO, Curve.encode(u))
            }
        }
    }

    private fun signedWith(t: Curve.Point, u: Curve.Point) {
        val (s, r) = signer() to scalar()
        signed("low-order points added, then signed", s.a, Curve.encode(Curve.add(s.point, t)), r, Curve.encode(Curve.add(Curve.timesBase(r), u)))
    }

    /** S + L, S + 2L and so on, as far as 32 bytes go: usual signatures, and those with low-order points. */
    fun plusL() = repeat(250) {
        for (usual in listOf(true, false)) {
            if (usual) cases += honest("S plus L") else signedWith(Curve.low[random.nextInt(8)], Curve.low[random.nextInt(8)])
            val c = cases.removeAt(cases.size - 1)
            val s = Curve.number(c.signature.copyOfRange(32, 64)) + Curve.L * (1 + random.nextInt(14)).toBigInteger()
            add("S plus L", c.key, c.message, c.signature.copyOf(32) + Curve.bytes(s))
        }
    }

    /** The other spellings: y + p for y below 19, and the sign bit where x is 0. With `a` = 0 and `r` = 0 the low-order ones are signed for. */
    fun spellings() {
        val large = (0 until 19).map { it.toBigInteger() }.filter { Curve.at(it) != null }.flatMap { y -> listOf(Curve.P + y, (Curve.P + y).setBit(255)) }
        val zero = listOf(ONE.setBit(255), (Curve.P - ONE).setBit(255))
        for ((kind, list) in listOf("y not below p" to large, "sign bit with x = 0" to zero)) {
            for (raw in list.map(Curve::bytes)) {
                repeat(10) {
                    val r = scalar()
                    val s = signer()
                    signed("$kind, in the key", ZERO, raw, r, Curve.encode(Curve.add(Curve.timesBase(r), Curve.low[random.nextInt(8)])))
                    signed("$kind, in R", s.a, Curve.encode(Curve.add(s.point, Curve.low[random.nextInt(8)])), ZERO, raw)
                    signed("$kind, in both", ZERO, raw, ZERO, raw)
                }
            }
        }
    }

    fun randomBytes() = repeat(200) {
        val c = honest("random bytes")
        add(c.kind, bytes(32), c.message, bytes(63) + (random.nextInt(16)).toByte())
        add(c.kind, bytes(32), c.message, c.signature)
        add(c.kind, c.key, c.message, bytes(32) + c.signature.copyOfRange(32, 64))
    }

    fun lengths() = repeat(20) {
        for (n in listOf(0, 31, 33, 63, 65)) {
            val c = honest("length")
            add("length of the signature", c.key, c.message, c.signature.copyOf(n))
            add("length of the key", c.key.copyOf(n), c.message, c.signature)
            for (o in listOf(0, 31, 33, 63, 65)) add("length of both", c.key.copyOf(n), c.message, c.signature.copyOf(o))
        }
    }

    companion object {
        fun all(seed: Long): List<Case> {
            val signers = Maker(seed, emptyList()).run { List(16) { scalar().let { Signer(it, Curve.timesBase(it)) } } }
            val blocks = List<Maker.() -> Unit>(10) { { honest() } } + List(8) { { oneBit() } } + Curve.low.map { { lowOrder(it) } } +
                List(4) { { plusL() } } + List(5) { { spellings() } } + List(5) { { randomBytes() } } + listOf<Maker.() -> Unit>({ lengths() })
            return IntStream.range(0, blocks.size).parallel().mapToObj { i -> Maker(seed * 1_000 + i + 1, signers).apply(blocks[i]).cases }.toList().flatten()
        }
    }

    private fun ByteArray.bit(n: Int) = clone().also { it[n / 8] = (it[n / 8].toInt() xor (1 shl n % 8)).toByte() }
}

/** CryptoKit's verdict on each: several processes side by side. */
private fun cryptoKit(cases: List<Case>, folder: File, tool: File): List<Boolean> {
    val parts = cases.chunked(cases.size / 6 + 1).mapIndexed { i, part ->
        val file = File(folder, "cases-$i.txt")
        file.writeText(part.joinToString("") { "${it.key.toHex()} ${it.message.toHex()} ${it.signature.toHex()}\n" })
        val out = File(folder, "verdicts-$i.txt")
        ProcessBuilder(tool.path, file.path).redirectOutput(out).redirectError(ProcessBuilder.Redirect.INHERIT).start() to (file to out)
    }
    return parts.flatMap { (process, files) ->
        val (file, out) = files
        check(process.waitFor() == 0) { "compare/verify.swift ended with ${process.exitValue()}" }
        out.readText().map { when (it) { '1' -> true; '0' -> false; else -> error("no verdict: $it") } }.also { file.delete(); out.delete() }
    }.also { check(it.size == cases.size) { "${it.size} verdicts for ${cases.size} cases" } }
}

private fun bouncyCastle(c: Case) = c.signature.size == 64 && c.key.size == 32 && Ed25519.verify(c.signature, 0, c.key, 0, c.message, 0, c.message.size)
private fun isOdd(c: Case) = c.signature.size == 64 && c.key.size == 32 && OddSignatures.concerns(c.signature, c.key)

private inline fun nanos(work: () -> Unit): Long { val t = System.nanoTime(); work(); return System.nanoTime() - t }
private fun List<Long>.show() = sorted().let { "p50 %.2f ms, longest %.2f ms".format(it[size / 2] / 1e6, it.last() / 1e6) }

fun main(args: Array<String>) {
    val (seed, folder, tool) = Triple(args[0].toLong(), File(args[1]).also { it.mkdirs() }, File(args[2]))
    val start = System.nanoTime()
    val cases = Maker.all(seed)
    val digest = sha256(cases.joinToString("") { "${it.kind} ${it.key.toHex()} ${it.message.toHex()} ${it.signature.toHex()}\n" }.toByteArray()).hex
    println("compare: seed $seed, ${cases.size} cases, sha256 ${digest.take(16)}")
    val swift = cryptoKit(cases, folder, tool)
    println("compare: verdicts of CryptoKit on macOS ${ProcessBuilder("sw_vers", "-productVersion").start().inputStream.bufferedReader().readText().trim()}")
    val seam = BouncyCastleCrypto()
    class Verdicts(val apple: Boolean, val seam: Boolean, val own: Boolean, val library: Boolean, val odd: Boolean)
    val all = IntStream.range(0, cases.size).parallel().mapToObj { i ->
        val c = cases[i]
        Verdicts(swift[i], seam.verify(c.signature, c.message, c.key), OddSignatures.verify(c.signature, c.message, c.key), bouncyCastle(c), isOdd(c))
    }.toList()

    println("%-40s %6s %6s %6s %6s | %s".format("kind", "cases", "good", "seam", "own", "Bouncy Castle and own differ: sent to own, sent to Bouncy Castle"))
    for ((kind, rows) in cases.indices.groupBy { cases[it].kind }) {
        val differ = rows.filter { all[it].library != all[it].own }
        val sent = "%d: %d, %d".format(differ.size, differ.count { all[it].odd }, differ.count { !all[it].odd })
        println("%-40s %6d %6d %6d %6d | %s".format(kind, rows.size, rows.count { all[it].apple }, rows.count { all[it].seam != all[it].apple }, rows.count { all[it].own != all[it].apple }, sent))
    }
    val wrong = cases.indices.filter { all[it].seam != all[it].apple || all[it].own != all[it].apple }
    for (i in wrong.take(40)) {
        val c = cases[i]
        println("DIFFERENT $i (${c.kind}): CryptoKit ${all[i].apple}, seam ${all[i].seam}, own ${all[i].own}\n  key ${c.key.toHex()}\n  message ${c.message.toHex()}\n  signature ${c.signature.toHex()}")
    }
    val misrouted = all.count { it.library != it.own && !it.odd }
    println("compare: seam differs from CryptoKit in ${all.count { it.seam != it.apple }}, own check alone in ${all.count { it.own != it.apple }}, " +
        "Bouncy Castle alone in ${all.count { it.library != it.apple }} of ${cases.size}; sent to the wrong one: $misrouted; own check judged ${all.count { it.odd }}")

    // One after the other in this thread, after the warm-up above. The slowest of the first round are timed again: what stays is the case, not the machine.
    val once = cases.map { c -> nanos { seam.verify(c.signature, c.message, c.key) } }
    val slowest = once.indices.sortedByDescending { once[it] }.take(20)
    val again = slowest.map { i -> i to List(50) { nanos { seam.verify(cases[i].signature, cases[i].message, cases[i].key) } }.sorted()[25] }.maxBy { it.second }
    println("compare: one verify over the set: ${once.show()} (${cases[slowest[0]].kind}); slowest again, p50 of 50: %.2f ms (${cases[again.first].kind})".format(again.second / 1e6))
    val header = Envelope.signedBytes(ByteArray(232) { -1 })
    for ((name, i) in listOf("Bouncy Castle" to all.indices.first { !all[it].odd && all[it].apple }, "own check" to all.indices.first { all[it].odd && all[it].apple })) {
        val c = cases[i]
        println("compare: largest signed header (${header.size} bytes), judged by $name: ${List(2000) { nanos { seam.verify(c.signature, header, c.key) } }.show()}")
    }
    println("compare: took %.0f s".format((System.nanoTime() - start) / 1e9))
    if (wrong.isNotEmpty() || misrouted > 0) exitProcess(1)
}
