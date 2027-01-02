package com.plainbrowser.engine.web

/**
 * What sites take Plain for (docs/plan/02, WE-007; iOS: `EngineChoices.applicationNameForUserAgent`): the browser whose engine it is, not a page inside an app. Sign-ins
 * refuse those.
 */
object PageAgent {
    /** The brand by which the engine tells sites that an app shows them. */
    private const val EMBEDDED = "Android WebView"
    private val version = Regex("""\bChrome/(\d+)""")

    /**
     * Chrome's own text on every phone: it names no system and no model.
     *
     * @param engine the agent that WebView has by itself, or one from here
     * @param isDesktop the text with which Chrome asks for desktop pages, on Android too
     * @return null when that names no version: it stays as it is then
     */
    fun of(engine: String, isDesktop: Boolean = false): String? = version.find(engine)?.let {
        if (isDesktop) "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/${it.groupValues[1]}.0.0.0 Safari/537.36"
        else "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/${it.groupValues[1]}.0.0.0 Mobile Safari/537.36"
    }

    /** The engine's own `Accept-Language`, which it tells nobody. @param tags the person's languages, the first one first */
    fun languages(tags: List<String>): String {
        val asked = (tags + "en-US").distinct()
        // After the last one in a row of one language comes the language alone.
        val all = asked.flatMapIndexed { at, tag -> tag.substringBefore('-').let { if (asked.getOrNull(at + 1)?.substringBefore('-') == it) listOf(tag) else listOf(tag, it) } }
        return all.distinct().withIndex().joinToString(",") { (at, tag) -> if (at == 0) tag else "$tag;q=0.${(10 - at).coerceAtLeast(1)}" }
    }

    /** The brands beside it (`Sec-CH-UA`). No other browser's name is put in: "Chromium" is true. */
    fun <T> brands(engine: List<T>, name: (T) -> String): List<T> = engine.filter { name(it) != EMBEDDED }
}
