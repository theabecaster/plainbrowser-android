package com.plainbrowser.core.browsercore

/** What Plain keeps as JSON in the iPhone's form: the search engine of one's own, the selectors of hidden items, the rows of the widget's file, and a saved address. */
object StoredJson {
    fun engine(engine: SearchEngine): String = """{"name":${quoted(engine.name)},"template":${quoted(engine.template)}}"""

    /** Checked like one that is typed; null when it is damaged or no longer valid. */
    fun engine(json: String?): SearchEngine? {
        val fields = read(json) as? Map<*, *> ?: return null
        return try {
            SearchEngine.custom(fields["name"] as? String ?: return null, fields["template"] as? String ?: return null)
        } catch (_: SearchEngine.TemplateException) {
            null
        }
    }

    fun texts(texts: List<String>): String = texts.joinToString(",", "[", "]", transform = ::quoted)

    /** Null when it is no list of texts. */
    fun texts(json: String?): List<String>? = (read(json) as? List<*>)?.map { it as? String ?: return null }

    /** A field that is null is left out. */
    fun rows(rows: List<Map<String, String?>>): String = rows.joinToString(",", "[", "]", transform = ::fields)

    /** Null when it is no list of rows. What a field holds is for the caller to look at. */
    fun rows(json: String): List<Map<*, *>>? = (read(json) as? List<*>)?.map { it as? Map<*, *> ?: return null }

    /** A field that is null is left out. */
    fun fields(fields: Map<String, String?>): String =
        fields.entries.filter { it.value != null }.joinToString(",", "{", "}") { (name, value) -> "${quoted(name)}:${quoted(value!!)}" }

    /** Null when it is no object. What a field holds is for the caller to look at. */
    fun fields(json: String): Map<*, *>? = read(json) as? Map<*, *>

    private fun read(json: String?): Any? = try {
        json?.let { JsonText(it).read() }
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun quoted(text: String) = buildString(text.length + 2) {
        append('"')
        for (c in text) when {
            c == '"' || c == '\\' -> append('\\').append(c)
            c < ' ' -> append("\\u").append(c.code.toString(16).padStart(4, '0'))
            else -> append(c)
        }
        append('"')
    }
}
