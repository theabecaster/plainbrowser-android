package com.plainbrowser.core.browsercore

/** What a person meant by the text in the address bar: a page to open, or a search. */
sealed interface AddressBarInput {
    /** [url] is the exact address that goes to the page. */
    data class Url(val url: String) : AddressBarInput {
        override fun toString() = "Url"
    }
    data class Search(val text: String) : AddressBarInput {
        override fun toString() = "Search"
    }

    /** The address to load, searching with [engine] when it is a search. */
    fun destination(engine: SearchEngine): String? = when (this) {
        is Url -> url
        is Search -> engine.resultsURL(text)
    }

    companion object {
        /**
         * What [text] means; null when there is nothing but white space. In this order:
         * 1. Text with white space inside is a search.
         * 2. Text with a scheme the browser loads itself (`https://...`, `about:blank`) is that address.
         * 3. Text whose host is `localhost`, an IPv4 address, or a dotted name that ends in two or more letters is an address. `localhost` and
         *    IP addresses get `http` (dev servers and routers), everything else `https`.
         * 4. Anything else is a search.
         */
        fun of(text: String): AddressBarInput? {
            val trimmed = text.swiftTrimmed()
            if (trimmed.isEmpty()) return null
            return pageAddress(trimmed)?.let(::Url) ?: Search(trimmed)
        }

        /** The address in text without white space around it, or null when it is a search. */
        internal fun pageAddress(trimmed: String): String? {
            if (trimmed.hasSwiftWhitespace()) return null
            // A word: most of what is typed. It needs a dot, a colon or a slash to be anything else, or to be this one name.
            if (trimmed.none { it in ".:/?#%" || it >= '\u0080' } && !trimmed.equals(LOCALHOST, ignoreCase = true)) return null
            if (':' in trimmed) {
                val url = WebAddress.of(trimmed)
                // "https://" alone has a scheme but nothing to load.
                if (url != null && (url.hasScheme("about") || url.isWeb && url.hasHost)) return url.text
            }
            return withoutScheme(trimmed)
        }

        private fun withoutScheme(text: String): String? {
            val url = WebAddress.of("https://$text") ?: return null
            // "mailto:me@example.com" is no user "mailto" at example.com.
            if (url.hasUser) return null
            val host = url.host?.swiftLowercase() ?: return null
            return when {
                host == LOCALHOST || isIPv4(host) -> url.withScheme("http")
                endsLikeAName(host.oneSignEach()) -> url.text
                else -> null
            }
        }

        /** Four numbers up to 255, of three characters at most. A sign before one counts, as it does on the iPhone. */
        private fun isIPv4(host: String): Boolean {
            var parts = 0
            var start = 0
            while (true) {
                val end = host.indexOf('.', start).let { if (it < 0) host.length else it }
                if (end - start !in 1..3 || (start until end).any { host[it] !in '0'..'9' && !(it == start && host[it] in "+-") }) return false
                val value = host.substring(start, end).toIntOrNull()
                if (value == null || value !in 0..255) return false
                parts++
                if (end == host.length) return parts == 4
                start = end + 1
            }
        }

        /** [host] has one sign for each character. */
        private fun endsLikeAName(host: String): Boolean {
            if (host.startsWith('.') || ".." in host) return false
            val dot = host.lastIndexOf('.')
            if (dot < 0) return false
            val ending = host.substring(dot + 1)
            return ending.length >= 2 && ending.isAllLetters()
        }

        private const val LOCALHOST = "localhost"
    }
}
