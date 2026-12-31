package com.plainbrowser.core.messagescore

import java.math.BigInteger
import java.math.BigInteger.ONE
import java.math.BigInteger.TWO
import java.math.BigInteger.ZERO
import java.security.MessageDigest
import org.bouncycastle.math.ec.rfc8032.Ed25519

/**
 * Ed25519 verification as CryptoKit does it, for keys and signatures with a part of low order, where Bouncy Castle judges otherwise.
 * No honest signer makes them, and Bouncy Castle judges all others. CryptoKit takes only the one spelling of the key and of `S`,
 * takes keys of low order, and asks for `S·B - k·A` to have the very bytes of `R`, with `k` reduced by the order of the group
 * (contract/vectors/messages/signatures.json).
 *
 * It does not run in constant time: `S` and `k` reach branches, and the numbers are `BigInteger`. No private key comes here. But not
 * everything here is public: the message of an envelope is its header, which is decrypted text, and `k` is a hash with that header in
 * it. Bouncy Castle's own verification also works with `k` in variable time (`Ed25519.implVerify`, `scalarMultStraus128Var`).
 */
internal object OddSignatures {
    private val P = TWO.pow(255) - 19.toBigInteger()
    private val L = TWO.pow(252) + BigInteger("27742317777372353535851937790883648493")
    private val D = (-121665).toBigInteger().multiply(121666.toBigInteger().modInverse(P)).mod(P)
    private val ROOT = TWO.modPow((P - ONE) / 4.toBigInteger(), P)      // of -1

    /** x = X/Z, y = Y/Z, xy = T/Z (RFC 8032, 5.1.4). */
    private class Point(val x: BigInteger, val y: BigInteger, val z: BigInteger, val t: BigInteger) {
        operator fun plus(o: Point): Point {
            val a = (y - x) * (o.y - o.x) % P
            val b = (y + x) * (o.y + o.x) % P
            val c = t * TWO * D % P * o.t % P
            val d = z * TWO * o.z % P
            return Point(((b - a) * (d - c)).mod(P), ((d + c) * (b + a)).mod(P), ((d - c) * (d + c)).mod(P), ((b - a) * (b + a)).mod(P))
        }

        fun negated() = Point((P - x).mod(P), y, z, (P - t).mod(P))

        fun encoded(): ByteArray {
            val one = z.modInverse(P)
            val y = little(y * one % P)
            if ((x * one % P).testBit(0)) y[31] = (y[31].toInt() or 0x80).toByte()
            return y
        }
    }

    private val NEUTRAL = Point(ZERO, ONE, ONE, ZERO)
    private val BASE = checkNotNull(point(little(4.toBigInteger().multiply(5.toBigInteger().modInverse(P)).mod(P))))

    private fun little(n: BigInteger) = ByteArray(32) { n.shiftRight(8 * it).toInt().toByte() }
    private fun number(raw: ByteArray) = BigInteger(1, raw.reversedArray())

    /** Null when the bytes are no point, or not the one spelling of it. */
    private fun point(raw: ByteArray): Point? {
        val sign = raw[31] < 0
        val y = number(raw).clearBit(255)
        if (y >= P) return null
        val square = ((y * y - ONE) * (D * y * y + ONE).modInverse(P)).mod(P)
        var x = square.modPow((P + 3.toBigInteger()) / 8.toBigInteger(), P)
        if (x * x % P != square) x = x * ROOT % P
        if (x * x % P != square || (x.signum() == 0 && sign)) return null
        if (x.testBit(0) != sign) x = P - x
        return Point(x, y, ONE, x * y % P)
    }

    /**
     * Whether Bouncy Castle may judge otherwise than CryptoKit. It multiplies by the cofactor and CryptoKit does not, which shows only
     * when the key or `R`, the first half of the signature, is outside the group of prime order. Both need their full length.
     */
    fun concerns(signature: ByteArray, key: ByteArray): Boolean = !Ed25519.validatePublicKeyFull(key, 0) || !Ed25519.validatePublicKeyFull(signature, 0)

    fun verify(signature: ByteArray, message: ByteArray, key: ByteArray): Boolean {
        if (signature.size != 64) return false
        val r = signature.copyOf(32)
        val s = number(signature.copyOfRange(32, 64))
        val a = (if (key.size == 32) point(key) else null)?.negated() ?: return false
        if (s >= L) return false
        val k = number(MessageDigest.getInstance("SHA-512").run { update(r); update(key); digest(message) }) % L
        val both = BASE + a
        var sum = NEUTRAL
        for (i in 252 downTo 0) {
            sum += sum
            when {
                s.testBit(i) && k.testBit(i) -> sum += both
                s.testBit(i) -> sum += BASE
                k.testBit(i) -> sum += a
            }
        }
        return sum.encoded().contentEquals(r)
    }
}
