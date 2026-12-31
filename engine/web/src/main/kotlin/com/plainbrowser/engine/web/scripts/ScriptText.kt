package com.plainbrowser.engine.web.scripts

/** Writes values into a script. */
object ScriptText {
    /** A value as a JavaScript literal that is JSON too. Safe in a script, in a `<script>` element and in an attribute's quotes. */
    fun literal(value: Any?): String = buildString { write(value) }

    /** `(async (a, b) => { <body> })` and the arguments' literals, for the wrapper of each engine. The names must be names. */
    fun function(body: String, arguments: Map<String, Any?>): Pair<String, String> {
        for (name in arguments.keys) require(NAME.matches(name)) { "no name of an argument: $name" }
        // A body may end in a comment.
        return "async (${arguments.keys.joinToString()}) => {\n$body\n}" to literal(arguments.values.toList())
    }

    private fun StringBuilder.write(value: Any?) {
        when (value) {
            null -> append("null")
            is Boolean, is Int, is Long -> append(value)
            is Double -> append(requireNotNull(value.takeIf { it.isFinite() }) { "JSON has no $value" })
            is String -> text(value)
            is List<*> -> value.joinTo(this, ",", "[", "]") { literal(it) }
            is Map<*, *> -> value.entries.joinTo(this, ",", "{", "}") { (key, item) -> literal(key as String) + ":" + literal(item) }
            else -> throw IllegalArgumentException("no literal for ${value::class}")
        }
    }

    private fun StringBuilder.text(value: String) {
        append('"')
        for (c in value) when {
            c == '"' -> append("\\\"")
            c == '\\' -> append("\\\\")
            c == '\n' -> append("\\n")
            // Line ends of old JavaScript, the start of `</script>`, control characters, and halves of a pair, which no other text form carries.
            c < ' ' || c == '<' || c == '\u2028' || c == '\u2029' || c.isSurrogate() -> append("\\u").append(c.code.toString(16).padStart(4, '0'))
            else -> append(c)
        }
        append('"')
    }

    private val NAME = Regex("[A-Za-z_][A-Za-z0-9_]*")
}
