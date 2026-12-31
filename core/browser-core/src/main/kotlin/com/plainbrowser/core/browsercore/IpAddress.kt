package com.plainbrowser.core.browsercore

// Addresses written as numbers, read as the C functions of the iPhone read them. Java's `InetAddress` may ask the network for a name instead.

/**
 * The four bytes of an IPv4 address in any spelling that the iPhone's `inet_aton` takes: decimal, hex, octal, and short forms ("127.1"). Null for
 * another text. A number too large for 64 bits begins again at zero there, so it does here.
 */
internal fun readIPv4(text: String): ByteArray? {
    val c = text.substringBefore('\u0000')
    val parts = ArrayList<ULong>(4)
    var at = 0
    while (true) {
        val part = PART.matchAt(c, at) ?: return null
        val isHex = part.value.startsWith("0x", ignoreCase = true)
        val base = if (isHex) 16 else if (part.value[0] == '0') 8 else 10
        val digits = if (isHex) part.value.substring(2) else part.value
        if (digits.any { digit(it, base) < 0 }) return null
        parts += digits.fold(0uL) { sum, it -> sum * base.toULong() + digit(it, base).toULong() }
        at = part.range.last + 1
        if (at == c.length || c[at] in C_SPACES) {
            // A lone "0x" is a zero, but not at the end.
            if (digits.isEmpty()) return null
            break
        }
        if (c[at] != '.' || parts.size == 4) return null
        at++
    }
    // Each part before the last is one byte; the last one fills the rest. Alone it is cut to 32 bits instead of refused.
    val last = parts.removeAt(parts.lastIndex).let { if (parts.isEmpty()) it and 0xFFFFFFFFuL else it }
    if (parts.any { it > 0xFFuL } || last > (0xFFFFFFFFuL shr (8 * parts.size))) return null
    val whole = parts.foldIndexed(last) { place, sum, part -> sum or (part shl (24 - 8 * place)) }
    return ByteArray(4) { (whole shr (24 - 8 * it)).toByte() }
}

private val PART = Regex("0[xX][0-9a-fA-F]*|[0-9]+")
private const val C_SPACES = " \t\n\u000B\u000C\r"

private fun digit(c: Char, base: Int): Int = if (c.code < 128) Character.digit(c, base) else -1

/** The sixteen bytes of an IPv6 address, as `inet_pton` reads it. Null for another text. */
internal fun readIPv6(text: String): ByteArray? {
    val c = text.substringBefore('\u0000')
    if (c.startsWith(":") && !c.startsWith("::")) return null
    val gap = c.indexOf("::")
    if (gap < 0) return readGroups(c)?.takeIf { it.size == 16 }
    val before = if (gap == 0) ByteArray(0) else readGroups(c.substring(0, gap)) ?: return null
    val rest = c.substring(gap + 2)
    val after = if (rest.isEmpty()) ByteArray(0) else readGroups(rest) ?: return null
    // An address of four stands only at the very end.
    if ('.' in c.substring(0, gap) || before.size + after.size > 14) return null
    return before + ByteArray(16 - before.size - after.size) + after
}

/** Groups of hex digits up to FFFF, the last two perhaps as an IPv4 address with four decimal numbers. Zeros before a number change nothing. */
private fun readGroups(text: String): ByteArray? {
    val groups = text.split(':')
    val bytes = ArrayList<Byte>(16)
    for ((place, group) in groups.withIndex()) {
        if (place == groups.lastIndex && '.' in group) {
            val four = group.split('.').mapNotNull { number(it, 10, 0xFF) }
            if (four.size != 4 || group.count { it == '.' } != 3) return null
            four.mapTo(bytes) { it.toByte() }
        } else {
            val value = number(group, 16, 0xFFFF) ?: return null
            bytes += (value shr 8).toByte()
            bytes += value.toByte()
        }
    }
    return bytes.toByteArray()
}

private fun number(text: String, base: Int, most: Int): Int? {
    if (text.isEmpty() || text.any { digit(it, base) < 0 }) return null
    val digits = text.trimStart('0')
    return if (digits.length > 4) null else digits.ifEmpty { "0" }.toInt(base).takeIf { it <= most }
}

/** The IPv4 address inside an IPv6 one that only stands for it ("::ffff:10.0.0.1"), or null. */
internal fun mappedIPv4(sixteen: ByteArray): ByteArray? =
    if ((0 until 10).all { sixteen[it] == 0.toByte() } && sixteen[10] == 0xFF.toByte() && sixteen[11] == 0xFF.toByte()) sixteen.copyOfRange(12, 16) else null

internal fun ByteArray.unsigned(at: Int): Int = this[at].toInt() and 0xFF
