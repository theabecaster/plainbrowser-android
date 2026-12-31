package com.plainbrowser.core.shared

/** Reads a contract file into maps, lists, texts, booleans and null, which is all these files hold. Anything else throws, a name given twice too. */
internal class StrictJson(private val text: String) {
    private var at = 0

    fun read(): Any? = value().also { space(); check(at == text.length) { "more text at $at" } }

    private fun value(): Any? {
        space()
        return when (val c = text[at]) {
            '{' -> LinkedHashMap<String, Any?>().also { fields ->
                items('}') {
                    space()
                    val name = string()
                    space()
                    take(':')
                    check(name !in fields) { "\"$name\" twice" }
                    fields[name] = value()
                }
            }
            '[' -> ArrayList<Any?>().also { list -> items(']') { list += value() } }
            '"' -> string()
            else -> when {
                word("true") -> true
                word("false") -> false
                word("null") -> null
                else -> error("'$c' at $at")
            }
        }
    }

    private fun items(end: Char, item: () -> Unit) {
        at++
        space()
        if (text[at] == end) { at++; return }
        while (true) {
            item()
            space()
            if (text[at] == end) { at++; return }
            take(',')
        }
    }

    private fun string(): String {
        take('"')
        val out = StringBuilder()
        while (true) {
            when (val c = text[at++]) {
                '"' -> return out.toString()
                '\\' -> out.append(when (val escaped = text[at++]) {
                    '"', '\\', '/' -> escaped
                    'n' -> '\n'
                    't' -> '\t'
                    'r' -> '\r'
                    'b' -> '\b'
                    'f' -> '\u000C'
                    'u' -> text.substring(at, at + 4).toInt(16).toChar().also { at += 4 }
                    else -> error("escape '$escaped'")
                })
                else -> out.append(c)
            }
        }
    }

    private fun word(word: String) = text.startsWith(word, at).also { if (it) at += word.length }
    private fun take(c: Char) = check(text[at++] == c) { "no '$c' at ${at - 1}" }
    private fun space() { while (at < text.length && text[at] in " \n\r\t") at++ }
}
