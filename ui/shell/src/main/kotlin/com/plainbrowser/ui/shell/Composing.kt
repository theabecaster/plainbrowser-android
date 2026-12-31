package com.plainbrowser.ui.shell

import android.icu.util.ULocale
import java.lang.Character.UnicodeScript

/**
 * Whether composing text is on its way to other letters. The iPhone completes nothing while an input method composes; there only those keyboards do that need it.
 * Many of Android's compose every plain word too, to correct it later, so here the script decides.
 */
object Composing {
    /** Alphabets whose letters stand as they are typed. Hangul, kana and the Indian scripts still build their letters while they compose. */
    private val alphabets = mapOf("Latn" to UnicodeScript.LATIN, "Cyrl" to UnicodeScript.CYRILLIC, "Grek" to UnicodeScript.GREEK)

    /** [script]: that of the keyboard's language ([scriptOf]); null when it does not say. Latin letters on a Japanese keyboard are on their way to kana. */
    fun isForeign(text: String, script: String?): Boolean {
        val scripts = text.codePoints().toArray().map(UnicodeScript::of).filter { it != UnicodeScript.COMMON && it != UnicodeScript.INHERITED }.toSet()
        if (scripts.isEmpty()) return false
        val alphabet = scripts.singleOrNull()?.takeIf { it in alphabets.values } ?: return true
        return script != null && alphabets[script] != alphabet
    }

    /** The script that [language], a tag such as "pt-BR", is written in. */
    fun scriptOf(language: String?): String? =
        language?.takeIf { it.isNotEmpty() && it != "und" }?.let { ULocale.addLikelySubtags(ULocale.forLanguageTag(it)).script }?.takeIf(String::isNotEmpty)
}
