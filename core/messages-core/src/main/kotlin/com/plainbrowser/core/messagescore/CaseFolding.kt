package com.plainbrowser.core.messagescore

import java.text.Normalizer
import java.util.Locale

/**
 * Whether two texts are the same but for the size of their letters, as Foundation's `compare(_:options: .caseInsensitive)` says: by Unicode's full
 * case folding, in no language ("ß" is "SS", "ς" is "σ", a dotless "ı" is only itself). Java has no such folding of its own, and
 * `equals(ignoreCase = true)` goes letter by letter. Small, large and small again gives the same for every character but "ı".
 */
internal object CaseFolding {
    fun same(a: String, b: String): Boolean = a == b || folded(a) == folded(b)

    private fun folded(text: String): String {
        val out = StringBuilder(text.length)
        for (point in text.codePoints()) out.append(character(point))
        return Normalizer.normalize(out, Normalizer.Form.NFC)
    }

    /** What one character becomes, up to three. */
    fun character(point: Int): String = if (point == DOTLESS_I) "\u0131" else each(each(each(Character.toString(point), ::small), ::large), ::small)

    /** Each character alone: "Σ" at the end of a word would become "ς". */
    private inline fun each(text: String, change: (String) -> String): String = buildString { text.codePoints().toArray().forEach { append(change(Character.toString(it))) } }

    private fun small(text: String) = text.lowercase(Locale.ROOT)
    private fun large(text: String) = text.uppercase(Locale.ROOT)

    private const val DOTLESS_I = 0x131
}
