package com.plainbrowser.core.browsercore

/** Reads the numbers of a packed text one after the other: five bits a character, the lowest first, the sixth bit for "more follow". */
internal class PackedNumbers(private val text: String) {
    private var at = 0
    val hasMore get() = at < text.length

    fun next(): Int {
        var number = 0
        var shift = 0
        while (true) {
            val digit = DIGIT[text[at++].code].toInt()
            number = number or ((digit and 31) shl shift)
            if (digit < 32) return number
            shift += 5
        }
    }

    private companion object {
        val DIGIT = ByteArray(128).also { for ((value, c) in IdnaData.DIGITS.withIndex()) it[c.code] = value.toByte() }
    }
}

/** Ranges of code points, each of one of [kindCount] kinds, unpacked from a text that `tools/parity/idna-data.py` made. */
internal class CodePointRanges(text: String, kindCount: Int) {
    private val firsts: IntArray
    private val lasts: IntArray
    private val kinds: IntArray

    init {
        val packed = PackedNumbers(text)
        val rows = ArrayList<IntArray>()
        var before = 0
        while (packed.hasMore) {
            val first = before + packed.next()
            val head = packed.next()
            before = first + head / kindCount
            rows += intArrayOf(first, before, head % kindCount)
        }
        firsts = IntArray(rows.size) { rows[it][0] }
        lasts = IntArray(rows.size) { rows[it][1] }
        kinds = IntArray(rows.size) { rows[it][2] }
    }

    /** The kind of [point], or -1. */
    fun of(point: Int): Int {
        val at = firsts.binarySearch(point).let { if (it < 0) -it - 2 else it }
        return if (at >= 0 && point <= lasts[at]) kinds[at] else -1
    }

    fun has(point: Int) = of(point) >= 0
}
