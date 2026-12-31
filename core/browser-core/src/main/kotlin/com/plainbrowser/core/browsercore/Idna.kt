package com.plainbrowser.core.browsercore

import java.text.Normalizer

/**
 * International hosts as the iPhone's Foundation reads them: UTS #46 without its transitional part, with hyphens, bidi and joiners checked.
 *
 * `java.net.IDN` follows the rules of 2003, which make another host of "faß.de". Android's own newer class is not here, in a module without
 * Android, and its Unicode version is the phone's. So Plain brings the table (`IdnaData.kt`): one host is one host on every phone.
 *
 * Only a host with a letter outside ASCII, or with an `xn--` label, comes here. The table is unpacked the first time.
 */
object Idna {
    private const val PREFIX = "xn--"
    private const val LONGEST_LABEL = 63
    private const val LONGEST_HOST = 253
    /** Bytes of UTF-8 that Foundation has room for, for the host that comes in and the one that is read. */
    private const val ROOM = 2048

    /** The host as the web knows it ("bücher.de" is "xn--bcher-kva.de"), or null when it can't be a host. */
    fun toAscii(host: String): String? {
        if (!hasRoom(host)) return null
        val written = mapped(host)?.split('.') ?: return null
        // Before anything is decoded or encoded, which takes the square of a label's length.
        if (written.any { !fitsALabel(it) }) return null
        val labels = written.map { decoded(it) ?: return null }
        // An ASCII name, its dot, and then only signs that map to nothing: Foundation refuses it, and only this one.
        val other = host.indexOfFirst { it >= '\u0080' }
        if (labels.last().isEmpty() && other > 0 && host[other - 1] == '.' && labels.size == host.substring(0, other).split('.').size) return null
        if (!directionsFit(labels)) return null
        val out = StringBuilder()
        for ((at, label) in labels.withIndex()) {
            // The root's empty label may only come last, after a name.
            if (label.isEmpty() && (at < labels.lastIndex || at == 0)) return null
            if (at > 0) out.append('.')
            val start = out.length
            if (isAscii(label)) out.append(label) else out.append(PREFIX).append(Punycode.encode(label))
            if (out.length - start > LONGEST_LABEL) return null
        }
        if (out.length - (if (out.endsWith('.')) 1 else 0) > LONGEST_HOST) return null
        // A wide slash or space is a plain one by now.
        return out.toString().takeIf(WebAddress::isHost)
    }

    private fun hasRoom(host: String) = host.length <= ROOM && host.toByteArray().size <= ROOM

    /** Whether a mapped label can be one of 63 signs in its ASCII form, where each letter outside ASCII takes one at least. */
    private fun fitsALabel(label: String): Boolean =
        if (isAscii(label)) label.length <= LONGEST_LABEL else label.codePointCount(0, label.length) + PREFIX.length <= LONGEST_LABEL

    /**
     * The host with its `xn--` labels as they are read ("bücher.de"), or null when one of them is no name. As on the iPhone a label may be longer
     * here than a name's can be, but no host longer than Foundation's room for one.
     */
    internal fun toUnicode(host: String): String? {
        if (!hasRoom(host)) return null
        val labels = mapped(host)?.split('.')?.map { if (it.startsWith(PREFIX)) decoded(it, isToRead = true) ?: return null else it } ?: return null
        if (!directionsFit(labels)) return null
        return labels.joinToString(".").takeIf(::hasRoom)
    }

    /** Whether a host may have [point], or what it becomes. */
    internal fun allows(point: Int): Boolean = Table.map(point, StringBuilder())

    /** Whether a label of an ASCII host is an international name's ASCII form. */
    internal fun hasEncodedLabel(host: String): Boolean {
        var at = host.indexOf(PREFIX, ignoreCase = true)
        while (at > 0 && host[at - 1] != '.') at = host.indexOf(PREFIX, at + 1, ignoreCase = true)
        return at >= 0
    }

    /** Each code point as the table maps it, then in one spelling. */
    private fun mapped(host: String): String? {
        val out = StringBuilder(host.length)
        var at = 0
        while (at < host.length) {
            val point = host.codePointAt(at)
            at += Character.charCount(point)
            if (!Table.map(point, out)) return null
        }
        return if (isAscii(out)) out.toString() else Normalizer.normalize(out, Normalizer.Form.NFC)
    }

    /** A mapped label as it is read, checked; null when it can't be one. As on the iPhone hyphens may stand anywhere in a name that [isToRead] only. */
    private fun decoded(label: String, isToRead: Boolean = false): String? {
        val name = if (label.startsWith(PREFIX)) unpacked(label) ?: return null else label
        val fits = name.isEmpty() || (isToRead || name[0] != '-' && !name.endsWith('-') && !name.startsWith("--", 2)) && !Table.marks.has(name.codePointAt(0)) && joinersFit(name)
        return if (fits) name else null
    }

    /** The name in an `xn--` label. It must be one that is written this way: mapped already, in one spelling, not plain ASCII. */
    private fun unpacked(label: String): String? {
        val name = Punycode.decode(label.substring(PREFIX.length)) ?: return null
        val good = !isAscii(name) && mapped(name) == name
        return if (good) name else null
    }

    private fun isAscii(text: CharSequence) = text.all { it < '\u0080' }

    // Joiners (RFC 5892, appendix A)

    /** A joiner stands only after a sign that binds two consonants; the one that keeps letters apart also between letters that would join. */
    private fun joinersFit(name: String): Boolean = name.indices.all { at ->
        when (name[at]) {
            '\u200C' -> isAfterVirama(name, at) || joins(name, at, -1, LEFT, DUAL) && joins(name, at, 1, RIGHT, DUAL)
            '\u200D' -> isAfterVirama(name, at)
            else -> true
        }
    }

    private fun isAfterVirama(name: String, at: Int) = at > 0 && Table.viramas.has(name.codePointBefore(at))

    /** Whether the next letter on one side, past the marks that join nothing, is of the kind [one] or [other]. */
    private fun joins(name: String, from: Int, step: Int, one: Int, other: Int): Boolean {
        var at = if (step > 0) from + 1 else from
        while (if (step > 0) at < name.length else at > 0) {
            val point = if (step > 0) name.codePointAt(at) else name.codePointBefore(at)
            val kind = Table.joining.of(point)
            if (kind != TRANSPARENT) return kind == one || kind == other
            at += step * Character.charCount(point)
        }
        return false
    }

    // Text that runs from right to left (RFC 5893): one such label puts every label of the host under the rule.

    private fun directionsFit(labels: List<String>) = labels.none(::hasBidi) || labels.all(::isBidiLabel)

    private fun hasBidi(name: String) = !isAscii(name) && name.codePoints().anyMatch { Table.bidi.of(it).let { kind -> kind == RTL || kind == ARABIC_NUMBER } }

    private fun isBidiLabel(name: String): Boolean {
        if (name.isEmpty()) return true
        val kinds = name.codePoints().map { Table.bidi.of(it) }.toArray()
        val last = kinds.lastOrNull { it != MARK } ?: return false
        return when (kinds[0]) {
            RTL -> kinds.none { it == LTR } && last != OTHER && !(EUROPEAN_NUMBER in kinds && ARABIC_NUMBER in kinds)
            LTR -> kinds.none { it == RTL || it == ARABIC_NUMBER } && last != OTHER
            else -> false
        }
    }

    // The kinds, by their number in the table.
    private const val LEFT = 0
    private const val RIGHT = 1
    private const val DUAL = 2
    private const val TRANSPARENT = 3
    private const val LTR = -1
    private const val RTL = 0
    private const val ARABIC_NUMBER = 1
    private const val EUROPEAN_NUMBER = 2
    private const val MARK = 3
    private const val OTHER = 4

    /** `IdnaData` unpacked. */
    private object Table {
        private const val VALID = 0
        private const val DISALLOWED = 1
        private const val IGNORED = 2
        private const val SHIFTED = 3
        private const val EVERY_SECOND = 4
        private const val KINDS = 6

        /** Each run's first code point, its kind, and what it needs: the distance to the code point it becomes, or where its text is. */
        private val starts: IntArray
        private val kinds: ByteArray
        private val values: IntArray
        private val texts = ArrayList<String>()

        init {
            val packed = PackedNumbers(IdnaData.MAPPING)
            var starts = IntArray(RUNS)
            var kinds = ByteArray(RUNS)
            var values = IntArray(RUNS)
            var count = 0
            var next = 0
            while (packed.hasMore) {
                val head = packed.next()
                if (count == starts.size) {
                    starts = starts.copyOf(count * 2)
                    kinds = kinds.copyOf(count * 2)
                    values = values.copyOf(count * 2)
                }
                starts[count] = next
                next += head / KINDS + 1
                kinds[count] = (head % KINDS).toByte()
                values[count] = when (head % KINDS) {
                    VALID, DISALLOWED, IGNORED -> 0
                    SHIFTED, EVERY_SECOND -> packed.next().let { if (it % 2 == 0) it / 2 else -(it + 1) / 2 }
                    else -> {
                        val text = StringBuilder()
                        repeat(packed.next()) { text.appendCodePoint(packed.next()) }
                        texts += text.toString()
                        texts.lastIndex
                    }
                }
                count++
            }
            this.starts = starts.copyOf(count)
            this.kinds = kinds
            this.values = values
        }

        val joining = CodePointRanges(IdnaData.JOINING, IdnaData.RANGE_KINDS)
        val viramas = CodePointRanges(IdnaData.VIRAMAS, IdnaData.RANGE_KINDS)
        val bidi = CodePointRanges(IdnaData.BIDI, IdnaData.RANGE_KINDS)
        val marks = CodePointRanges(IdnaData.MARKS, IdnaData.RANGE_KINDS)

        /** Adds what [point] becomes. False: no host may have it. */
        fun map(point: Int, out: StringBuilder): Boolean {
            val run = starts.binarySearch(point).let { if (it < 0) -it - 2 else it }
            when (kinds[run].toInt()) {
                VALID -> out.appendCodePoint(point)
                DISALLOWED -> return false
                IGNORED -> Unit
                SHIFTED -> out.appendCodePoint(point + values[run])
                EVERY_SECOND -> out.appendCodePoint(if ((point - starts[run]) % 2 == 0) point + values[run] else point)
                else -> out.append(texts[values[run]])
            }
            return true
        }

        /** About as many as there are, so the arrays grow once at most. */
        private const val RUNS = 5200
    }
}

/** RFC 3492: a name of any letters in ASCII letters and digits. */
internal object Punycode {
    private const val BASE = 36
    private const val T_MIN = 1
    private const val T_MAX = 26
    private const val SKEW = 38
    private const val DAMP = 700
    private const val FIRST_BIAS = 72
    private const val FIRST_POINT = 128

    fun encode(name: String): String {
        val points = name.codePoints().toArray()
        val out = StringBuilder()
        for (point in points) if (point < FIRST_POINT) out.append(point.toChar())
        val plain = out.length
        var done = plain
        if (plain > 0) out.append('-')
        var next = FIRST_POINT
        var delta = 0
        var bias = FIRST_BIAS
        while (done < points.size) {
            val point = points.filter { it >= next }.min()
            delta += (point - next) * (done + 1)
            next = point
            for (other in points) {
                if (other < next) delta++
                if (other != next) continue
                var rest = delta
                var k = BASE
                while (true) {
                    val t = (k - bias).coerceIn(T_MIN, T_MAX)
                    if (rest < t) break
                    out.append(digit(t + (rest - t) % (BASE - t)))
                    rest = (rest - t) / (BASE - t)
                    k += BASE
                }
                out.append(digit(rest))
                bias = adapted(delta, done + 1, done == plain)
                delta = 0
                done++
            }
            delta++
            next++
        }
        return out.toString()
    }

    /** Null when [code] is no such text. Small letters and digits only behind the last hyphen, ASCII before it. */
    fun decode(code: String): String? {
        if (code.any { it.code >= FIRST_POINT }) return null
        val hyphen = code.lastIndexOf('-')
        val points = ArrayList<Int>()
        for (at in 0 until maxOf(hyphen, 0)) points += code[at].code
        var at = if (hyphen > 0) hyphen + 1 else 0
        var next = FIRST_POINT
        var i = 0
        var bias = FIRST_BIAS
        while (at < code.length) {
            val before = i
            var weight = 1L
            var k = BASE
            while (true) {
                val digit = if (at < code.length) value(code[at++]) else return null
                val sum = i + digit * weight
                if (digit < 0 || sum > Int.MAX_VALUE) return null
                i = sum.toInt()
                val t = (k - bias).coerceIn(T_MIN, T_MAX)
                if (digit < t) break
                weight *= BASE - t
                if (weight > Int.MAX_VALUE) return null
                k += BASE
            }
            val count = points.size + 1
            bias = adapted(i - before, count, before == 0)
            // Asked before it is added: the sum may be more than an Int holds.
            if (i / count > Character.MAX_CODE_POINT - next) return null
            next += i / count
            if (next in 0xD800..0xDFFF) return null
            i %= count
            points.add(i++, next)
        }
        return String(points.toIntArray(), 0, points.size)
    }

    private fun digit(value: Int): Char = if (value < 26) 'a' + value else '0' + (value - 26)

    private fun value(c: Char): Int = when (c) {
        in 'a'..'z' -> c - 'a'
        in '0'..'9' -> c - '0' + 26
        else -> -1
    }

    private fun adapted(delta: Int, count: Int, isFirst: Boolean): Int {
        var rest = if (isFirst) delta / DAMP else delta / 2
        rest += rest / count
        var k = 0
        while (rest > (BASE - T_MIN) * T_MAX / 2) {
            rest /= BASE - T_MIN
            k += BASE
        }
        return k + (BASE - T_MIN + 1) * rest / (rest + SKEW)
    }
}
