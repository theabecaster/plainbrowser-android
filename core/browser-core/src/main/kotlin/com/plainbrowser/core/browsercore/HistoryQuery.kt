package com.plainbrowser.core.browsercore

/**
 * What is typed in the address bar, shaped like the history's index (History.swift). The scheme and the `www.` that people type are dropped,
 * because indexed addresses do not hold them: "https://www.swift.org/doc" searches for "swift.org/doc".
 */
class HistoryQuery(typed: String) {
    val text: String = OpenTabSearch.cleaned(typed)

    /** What the full-text index is asked for, or null when the text has nothing to search for. */
    val pattern: String?

    /** The text as the beginning of an address, or null when it cannot be one because it has spaces. */
    val addressPrefix: String? = text.ifEmpty { null }?.takeUnless { it.any(::isSwiftWhitespace) }

    /** [addressPrefix] for `LIKE ... ESCAPE '\'`. */
    val addressLike: String? = addressPrefix?.let { escaped(it) + "%" }

    /**
     * What the index of leads is asked for, to find addresses that begin with the text; null without an [addressPrefix]. It finds every address
     * that [addressLike] keeps, and some more.
     */
    val leadPattern: String?

    /** One letter: too short to mean a word in a title, so only addresses that begin with it are asked for. */
    val matchesAddressesOnly: Boolean = text.hasFewerCharactersThan(FixedChoices.minTitleSearchLength)

    /** The text as the picks before it are stored. */
    val inputKey: String = text.swiftLowercase()

    init {
        // Each word in quotes as the beginning of a phrase, `"github.com/ap"*`: that is always valid for FTS5, and finds the word's parts in
        // their order.
        val words = text.splitToWords().filter(OpenTabSearch::hasLetterOrNumber).map { quoted(it) + "*" }
        pattern = when {
            words.isEmpty() -> null
            matchesAddressesOnly -> "address : ^ " + words[0]
            else -> words.joinToString(" ")
        }
        val lead = lead(text)
        leadPattern = if (addressPrefix == null || words.isEmpty() || !OpenTabSearch.hasLetterOrNumber(lead.text)) null
        // Text that goes on past the lead names all of it.
        else "^ " + quoted(lead.text) + if (lead.isWhole) "*" else ""
    }

    /** The first word of an address, and whether nothing comes after it. */
    data class Lead(val text: String, val isWhole: Boolean) {
        override fun toString() = "Lead"
    }

    companion object {
        /** ASCII's punctuation, in ASCII's order: it ends an address's lead, and is skipped before it. */
        const val LEAD_ENDS = "!\"#\$%&'()*+,-./:;<=>?@[\\]^_`{|}~"
        private val WILDCARDS = Regex("[\\\\%_]")

        /** So that `LIKE ... ESCAPE '\'` finds [text] itself. */
        fun escaped(text: String): String = WILDCARDS.replace(text, "\\\\$0")

        /** The lead of typed text, cut as the index cuts an address: without an ASCII letter or digit in it, it is the whole text. */
        fun lead(text: String): Lead {
            val rest = text.trimStart { it in LEAD_ENDS }
            val word = rest.takeWhile { it !in LEAD_ENDS }
            val hasToken = word.any { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }
            return if (hasToken) Lead(word, word.length == rest.length) else Lead(text, true)
        }

        private fun quoted(text: String) = "\"" + text.replace("\"", "\"\"") + "\""
    }
}
