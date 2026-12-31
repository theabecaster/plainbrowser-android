package com.plainbrowser.core.messagescore

import java.util.Base64

// The only two places of Messages that read base64. The JDK's decoders take a missing padding and stray bits at the end, so that one value
// would have several texts; these take only the text that they write themselves.

/** Base64url without padding: binary values on the wire and in bodies. */
object Base64URL {
    fun encode(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    /**
     * Null when [text] is not the one spelling of its bytes. Read by hand: attachment keys and codes with a secret come this way, and so no
     * copy of them is made but the result.
     */
    fun decode(text: String): ByteArray? {
        if (text.length % 4 == 1) return null
        val out = ByteArray(text.length / 4 * 3 + text.length % 4 * 3 / 4)
        var at = 0
        var bits = 0
        var held = 0
        for (c in text) {
            val six = value(c)
            if (six < 0) return refused(out)
            held = held shl 6 or six
            bits += 6
            if (bits < 8) continue
            bits -= 8
            out[at++] = (held shr bits).toByte()
            held = held and ((1 shl bits) - 1)
        }
        // Bits that are left over belong to no byte.
        return if (held == 0) out else refused(out)
    }

    private fun refused(out: ByteArray): ByteArray? {
        out.fill(0)
        return null
    }

    private fun value(c: Char): Int = when (c) {
        in 'A'..'Z' -> c - 'A'
        in 'a'..'z' -> c - 'a' + 26
        in '0'..'9' -> c - '0' + 52
        '-' -> 62
        '_' -> 63
        else -> -1
    }
}

/** Standard base64 with its padding: the `sha256` of an attachment for its store, and the `thumb` in its ref. */
object Base64Padded {
    fun encode(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    /**
     * What the pinned iPhone's Foundation makes of [text], for the thumb of a photo only (`bodies.json` has its answers). The bits of the last
     * character that belong to no byte may be anything, and there may be more padding than needed. Padding alone, four signs or more, is one byte
     * of zero. In a last group like `QR=/` the last character is the second byte.
     */
    fun decodeLoosely(text: String): ByteArray? {
        val said = text.trimEnd('=')
        if (said.isEmpty()) return if (text.isEmpty()) ByteArray(0) else if (text.length >= 4) ByteArray(1) else null
        val length = (said.length + 3) / 4 * 4
        if (length > text.length) return null
        val last = text.substring(length - 4, length)
        val hasGap = last[2] == '=' && last[3] != '='
        return try {
            val bytes = Base64.getDecoder().decode(text.substring(0, length - 4) + if (hasGap) last.substring(0, 2) + "A" + last[3] else last)
            // The third byte of the group stands in the place of its second.
            if (hasGap) bytes.copyOf(bytes.size - 1).also { it[it.lastIndex] = bytes.last() } else bytes
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    /** Null when [text] is not the one spelling of its bytes. */
    fun decode(text: String): ByteArray? = decodeLoosely(text)?.takeIf { encode(it) == text }
}
