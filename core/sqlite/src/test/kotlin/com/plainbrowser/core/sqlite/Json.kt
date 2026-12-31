package com.plainbrowser.core.sqlite

/** As much of JSON as the recorded values need: objects, lists and texts. This module has no library for it. */
class Json private constructor(private val value: Any) {
    val text: String get() = value as String
    val list: List<Json> get() = (value as List<*>).map { it as Json }
    val entries: Map<String, Json> get() = (value as Map<*, *>).entries.associate { (name, part) -> name as String to part as Json }

    operator fun get(name: String): Json = entries[name] ?: error("there is no $name")

    private class Reader(private val text: String) {
        private var at = 0

        private fun next(): Char {
            while (text[at].isWhitespace()) at++
            return text[at]
        }

        private fun take(character: Char) = (next() == character).also { if (it) at++ }

        private fun expect(character: Char) = check(take(character)) { "no $character at $at" }

        fun read(): Json = Json(
            when (next()) {
                '{' -> buildMap { all('}') { string().also { expect(':') }.let { put(it, read()) } } }
                '[' -> buildList { all(']') { add(read()) } }
                else -> string()
            },
        )

        private fun all(end: Char, part: () -> Unit) {
            at++
            while (!take(end)) {
                part()
                val _ = take(',')
            }
        }

        private fun string(): String = buildString {
            expect('"')
            while (text[at] != '"') {
                val character = text[at++]
                if (character != '\\') {
                    append(character)
                    continue
                }
                when (val escaped = text[at++]) {
                    'u' -> append(text.substring(at, at + 4).toInt(16).toChar()).also { at += 4 }
                    'n' -> append('\n')
                    't' -> append('\t')
                    '"', '\\', '/' -> append(escaped)
                    else -> error("an escape that is not known: $escaped")
                }
            }
            at++
        }
    }

    companion object {
        fun resource(name: String): Json =
            Reader(Json::class.java.getResource("/$name")!!.readText()).read()
    }
}
