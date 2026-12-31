package com.plainbrowser.engine.browserimport

import com.plainbrowser.core.browsercore.ImportRules
import com.plainbrowser.core.browsercore.isSwiftSpace

/**
 * A title that is too long to be taken into memory: its white space is folded, and its tags fall out, while it is read. So neither a million spaces nor
 * a million tags before a word hide the word. What is left is cut far behind the letters that a title keeps, and then follows the rules of every title.
 */
internal class Title(private val hasTags: Boolean) {
    private val out = StringBuilder()

    /** From a "<" on, which is text if no ">" follows. */
    private val tag = StringBuilder()
    private var isInTag = false

    fun add(text: String) {
        for (sign in text) when {
            !hasTags -> put(out, sign)
            isInTag -> if (sign == '>') isInTag = false else put(tag, sign)
            sign == '<' -> {
                isInTag = true
                tag.setLength(0)
                put(tag, sign)
            }
            else -> put(out, sign)
        }
    }

    private fun put(into: StringBuilder, sign: Char) {
        if (into.length >= LONGEST) return
        if (!sign.toString().isSwiftSpace()) into.append(sign) else if (into.isEmpty() || into.last() != ' ') into.append(' ')
    }

    fun text(): String? {
        if (isInTag) out.append(tag)
        // The cut may lie in the middle of a letter.
        if (out.isNotEmpty() && out.last().isHighSurrogate()) out.setLength(out.length - 1)
        return if (hasTags) ImportRules.title(out.toString()) else ImportRules.plainTitle(out.toString())
    }

    companion object {
        /** Bytes, or letters once it is read. A title keeps 1,000 characters, and each may be an entity of ten letters. */
        const val LONGEST = 64 * 1024
    }
}
