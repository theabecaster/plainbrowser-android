package com.plainbrowser.core.browsercore

/** Whether a page's language is one that the person reads, by the languages of the phone. */
object PageLanguage {
    /** Not one with an accent on it: the iPhone leaves that alone. */
    private val underscore = Regex("""_(?![\p{Mn}\p{Me}])""")

    /**
     * Whether [page] (a code such as "fr", "pt-BR", "zh-Hant") is the same language as one of [preferred]. The region doesn't matter: a reader of
     * "en-US" reads "en-GB". The Chinese script does.
     */
    fun isRead(page: String, preferred: List<String>): Boolean = key(page).let { key -> preferred.any { sameText(key(it), key) } }

    /** The language, and for Chinese the script: "zh-TW" and "zh-Hant-HK" are both "zh-hant". */
    fun key(code: String): String {
        val parts = code.replace(underscore, "-").swiftLowercase().splitAt { it == "-" }
        val language = parts.firstOrNull() ?: return ""
        return when {
            language != "zh" -> language
            "hant" in parts -> "zh-hant"
            "hans" in parts -> "zh-hans"
            parts.any { it == "tw" || it == "hk" || it == "mo" } -> "zh-hant"
            else -> "zh-hans"
        }
    }

    /** The value of `<html lang>` as the code of a language, or null when it is none ("", "x-default", "und"). */
    fun declared(lang: String): String? {
        val trimmed = lang.swiftSpacesTrimmed()
        val key = key(trimmed)
        val language = key.characters().takeWhile { it != "-" }
        val isLanguage = language.size in 2..3 && key != "und" && key.characters().all { it == "-" || isSwiftLetter(it.codePointAt(0)) }
        return if (isLanguage) trimmed else null
    }
}
