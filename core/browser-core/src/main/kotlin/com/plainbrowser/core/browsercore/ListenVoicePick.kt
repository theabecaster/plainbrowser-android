package com.plainbrowser.core.browsercore

/**
 * Which voice of the phone reads a page: one in the page's language, with the person's own accent of it where there is one, the best quality that
 * is installed.
 */
object ListenVoicePick {
    /**
     * @property language as the system names it ("en-US", "zh-TW").
     * @property quality 1 for a plain voice, 2 for a better and 3 for the best kind.
     * @property isNovelty a voice made for fun, or the person's own: never picked for someone else's words.
     */
    data class Voice(val id: String, val language: String, val quality: Int, val isNovelty: Boolean = false)

    /**
     * The language to read in: the one that was recognized in the text itself, else the one that the page says it is in. Null when neither is
     * known: the voice that the system would take reads it.
     */
    fun language(recognized: String?, page: String?): String? =
        if (recognized != null && PageLanguage.key(recognized).isNotEmpty()) recognized else page?.let(PageLanguage::declared)

    /**
     * The voice for [language], or null when none speaks it and the system's own reads it. The same language (for Chinese the same script). Among
     * those first the region that the page names, or, when it names none, the region of the person's own language; then the voice that the system
     * takes for the language ([systemDefault]); then the best quality; then the first in the list.
     */
    fun voice(language: String?, voices: List<Voice>, preferred: List<String>, systemDefault: String? = null): String? {
        val key = PageLanguage.key(language ?: return null)
        if (key.isEmpty()) return null
        val region = region(language) ?: preferred.firstOrNull { PageLanguage.key(it) == key }?.let(::region)
        fun place(voice: Voice) = when {
            region != null && region(voice.language) == region -> 3
            voice.id == systemDefault -> 2
            else -> 1
        }
        return voices.filter { !it.isNovelty && PageLanguage.key(it.language) == key }.maxWithOrNull(compareBy({ place(it) }, { it.quality }))?.id
    }

    /** The region of a language's code ("GB" of "en-GB", "TW" of "zh-Hant-TW", "419" of "es-419"), or null. */
    internal fun region(code: String): String? = code.replace('_', '-').splitAt { it == "-" }.drop(1).firstOrNull { part ->
        val signs = part.characters().map { it.codePointAt(0) }
        signs.size == 2 && signs.all(::isSwiftLetter) || signs.size == 3 && signs.all(::isSwiftNumber)
    }?.uppercase()
}
