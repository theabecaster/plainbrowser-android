package com.plainbrowser.engine.contentblocking

/**
 * An expression of the tracker index over a load's address. It knows what the index is written in and nothing else: characters, `[...]` for one of several, `.*`, `^`, `$` and the
 * beginning of a host, without regard to case. A page chooses its addresses, and an engine that goes back and tries again can be kept busy for seconds by one with several `.*` in the
 * rule. This one never goes back: behind a `.*` the first place where the next piece stands is as good as any later one. So the work ends at the address times the expression.
 */
internal class AddressExpression private constructor(private val start: Start, private val pieces: List<Piece>, private val isToEnd: Boolean) {
    private enum class Start { ANYWHERE, ADDRESS, HOST }

    /** What stands between two `.*`: for each place the characters that fit there. */
    private class Piece(private val places: List<String>) {
        val size get() = places.size
        fun isAt(address: String, from: Int) = from >= 0 && from + size <= address.length && places.indices.all { places[it].indexOf(address[from + it].lowercaseChar()) >= 0 }
    }

    fun isIn(address: String): Boolean {
        var from = 0
        for ((n, piece) in pieces.withIndex()) {
            val end = if (isToEnd && n == pieces.lastIndex) address.length - piece.size else null
            val at = when {
                n == 0 && start != Start.ANYWHERE -> starts(address).firstOrNull { (end == null || it == end) && piece.isAt(address, it) }
                end != null -> end.takeIf { it >= from && piece.isAt(address, it) }
                else -> (from..address.length - piece.size).firstOrNull { piece.isAt(address, it) }
            } ?: return false
            from = at + piece.size
        }
        return true
    }

    /** With [Start.HOST] the host and each of its parents. */
    private fun starts(address: String): Sequence<Int> {
        if (start == Start.ADDRESS) return sequenceOf(0)
        val scheme = address.indexOf("://")
        if (scheme < 1 || address.indexOf(':') < scheme) return emptySequence()
        var host = scheme + 3
        while (address.getOrNull(host) == '/') host++
        val end = address.indexOfAny(charArrayOf(':', '/'), host).let { if (it < 0) address.length else it }
        return sequenceOf(host) + (host + 1 until end).asSequence().filter { address[it] == '.' }.map { it + 1 }
    }

    companion object {
        private const val HOST = "^[^:]+://+([^:/]+\\.)?"
        private const val SIGNS = ".()|*+?{}[]^$\\"

        /** [rest] behind the host [domain] or one below it. */
        fun of(domain: String, rest: String) = of(HOST + domain.replace(".", "\\.") + rest)

        /** Null for one that has anything else in it. */
        fun of(text: String): AddressExpression? {
            val start = if (text.startsWith(HOST)) Start.HOST else if (text.startsWith("^")) Start.ADDRESS else Start.ANYWHERE
            var at = when (start) { Start.HOST -> HOST.length; Start.ADDRESS -> 1; Start.ANYWHERE -> 0 }
            val isToEnd = text.endsWith("$") && !text.endsWith("\\$")
            val end = if (isToEnd) text.length - 1 else text.length
            val pieces = mutableListOf(mutableListOf<String>())
            while (at < end) {
                val sign = text[at]
                when {
                    text.startsWith(".*", at) -> pieces += mutableListOf<String>().also { at += 2 }
                    sign == '\\' && at + 1 < end && !text[at + 1].isLetterOrDigit() -> pieces.last() += text[at + 1].toString().also { at += 2 }
                    sign == '[' -> {
                        val one = text.substring(at + 1, end).substringBefore(']', "")
                        if (one.isEmpty() || one.any { it in "^-[\\" } || "&&" in one) return null
                        pieces.last() += one.lowercase()
                        at += one.length + 2
                    }
                    sign in SIGNS -> return null
                    else -> pieces.last() += sign.lowercase().also { at++ }
                }
            }
            return AddressExpression(start, pieces.map { Piece(it) }, isToEnd)
        }
    }
}
