package com.plainbrowser.core.browsercore

/** What another app shared: one link, a list of links, or a text (iOS: PlainShare/SharedInput.swift). Nothing of it is trusted. */
sealed interface SharedInput {
    /** Nothing that Plain can take. */
    data object Nothing : SharedInput

    /** [title]: as the other app gave it; null when it gave none, or the address once more. */
    class Link(val url: String, val title: String?) : SharedInput {
        /** As the pill writes it, so that no look-alike letter shows. The whole address where there is no host. */
        val host: String get() = HostDisplay.host(url)?.removePrefix("www.") ?: url.take(MAX_TITLE_CHARACTERS)
        /** As it is written in the address: no sign in it is one that nobody sees. Cut, as the title is: a long line is slow to lay out. Null for the front page. */
        val path: String? get() = WebAddress.of(url)?.path?.takeIf { it.length > 1 }?.take(MAX_TITLE_CHARACTERS)
        override fun toString() = "Link"
    }

    /** Two or more addresses, each once, in the order they came. It has no titles: a shared list is addresses only. */
    class Links(val urls: List<String>) : SharedInput { override fun toString() = "Links" }

    /** Cut to [MAX_TEXT_POINTS] code points. */
    class Text(val text: String) : SharedInput { override fun toString() = "Text" }

    companion object {
        const val MAX_TITLE_CHARACTERS = 300
        const val MAX_TEXT_POINTS = 3000

        /** @param title the subject of the share, or its title */
        fun of(title: String?, text: String?): SharedInput {
            if (text.isNullOrEmpty()) return Nothing
            val words = text.swiftTrimmed()
            fun named(url: String) = Link(url, title?.takeIf { it.isNotEmpty() && !sameText(it, url) }?.firstCharacters(MAX_TITLE_CHARACTERS))
            link(words)?.let { return named(it) }
            val urls = list(words)
            if (urls.size > 1) return Links(urls)
            return onlyOneAmongWords(words)?.let(::named) ?: Text(if (text.length <= MAX_TEXT_POINTS) text else text.firstPoints(MAX_TEXT_POINTS))
        }

        /** A text that is one web address and nothing else. The scheme in small letters only, as on the iPhone. */
        private fun link(text: String): String? {
            if (!text.startsWith("https:") && !text.startsWith("http:") || text.hasSwiftWhitespace()) return null
            return WebAddress.of(text)?.takeIf { it.encodedHost != null }?.text
        }

        /** The addresses of a list (docs/plan/04, D10), each on a line of its own or after a number; other lines are passed over. */
        private fun list(text: String): List<String> {
            val urls = LinkedHashMap<String, String>()
            for (line in text.lineSequence()) {
                val words = line.swiftTrimmed()
                val url = ImportRules.page(words.afterNumber() ?: words)
                if (url != null) urls.putIfAbsent(ImportRules.favoriteKey(url), url)
            }
            return urls.values.toList()
        }

        /**
         * The address in "Look at this https://…"; null for none and for two. The iPhone's recorded case calls this a text ("a text with a link in it"):
         * there the other app hands the link over beside its words, and an Intent has only the one text.
         */
        private fun onlyOneAmongWords(text: String): String? {
            var found: String? = null
            for (word in text.splitToWords()) {
                // The first in a word: an address may hold another one, which is a part of it.
                val start = listOf(word.indexOf("https://"), word.indexOf("http://")).filter { it >= 0 }.minOrNull() ?: continue
                val url = link(withoutWhatFollows(word.substring(start)))?.takeIf { HostDisplay.host(it) != null } ?: continue
                if (found != null && ImportRules.favoriteKey(url) != ImportRules.favoriteKey(found)) return null
                found = found ?: url
            }
            return found
        }

        /** The sentence's own signs after an address are none of it, and neither is a bracket that opened before it. */
        private fun withoutWhatFollows(word: String): String {
            var round = word.count { it == ')' } - word.count { it == '(' }
            var square = word.count { it == ']' } - word.count { it == '[' }
            return word.substring(0, word.indexOfLast { sign ->
                when (sign) {
                    ')' -> round-- <= 0
                    ']' -> square-- <= 0
                    else -> sign !in SENTENCE
                }
            } + 1)
        }

        private const val SENTENCE = ".,;:!?\"'<>\u2026\u201C\u201D\u2018\u2019\u00AB\u00BB"

        /** What stands after "12. ", null without such a number. */
        private fun String.afterNumber(): String? {
            val end = indexOfFirst { it !in '0'..'9' }
            return if (end > 0 && startsWith(". ", end)) substring(end + 2).swiftTrimmed() else null
        }

        private fun String.firstPoints(count: Int): String = if (codePointCount(0, length) <= count) this else substring(0, offsetByCodePoints(0, count))
    }
}
