package com.plainbrowser.core.browsercore

/**
 * The rest of an address, drawn selected after what was typed ("git" + "hub.com").
 *
 * It comes from the address bar's own rows: the top page row, or an open tab's row when no page row starts like the text. So the field and the
 * row nearest it always name the same page, and Return goes where the field says. The shell decides when the field may show it.
 */
data class InlineCompletion(
    /** The field's text it completes, exactly as typed. */
    val typed: String,
    /** What is drawn after the caret. */
    val suffix: String,
    /** The page Return opens. */
    val url: String,
) {
    override fun toString() = "InlineCompletion"

    /** The field's text once the completion is taken. */
    val text: String get() = typed + suffix

    /** The page's [AddressBarSuggestions.addressKey]. */
    val key: String get() = AddressBarSuggestions.addressKey(url)

    /**
     * This completion after more was typed: the rest of the same address while the text still runs along it ("git" + "h" keeps "ub.com"), else
     * null. It keeps the drawn text steady between a keystroke and its rows.
     */
    fun narrowed(text: String): InlineCompletion? {
        val before = typed.inOneSpelling()
        val now = text.inOneSpelling()
        val rest = suffix.inOneSpelling()
        val added = now.length - before.length
        if (added <= 0 || added >= rest.length || !now.beginsWith(before) || !Graphemes.isEnd(rest, added)) return null
        // Letters of the host match in any size, those of the path letter for letter, as in [make].
        val whole = before + rest
        val start = whole.length - (Bare.of(whole)?.text ?: whole).length
        val hostEnd = (start until whole.length).firstOrNull { whole[it] == '/' || whole[it] == '?' } ?: whole.length
        for (at in 0 until added) {
            val mine = now[before.length + at]
            if (mine != rest[at] && (before.length + at >= hostEnd || !sameLetter(mine, rest[at]))) return null
        }
        return InlineCompletion(text, rest.substring(added), url)
    }

    private fun sameLetter(a: Char, b: Char) = Character.toLowerCase(a) == Character.toLowerCase(b)

    /** Typed text with the scheme and `www.` set aside, in its own letters. */
    private class Bare(
        /** "http" or "https" when typed. */
        val scheme: String?,
        val hasWWW: Boolean,
        val text: String,
    ) {
        companion object {
            fun of(typed: String): Bare? {
                val scheme = if (typed.startsWith("https://", ignoreCase = true)) "https" else if (typed.startsWith("http://", ignoreCase = true)) "http" else null
                val start = if (scheme == null) 0 else scheme.length + 3
                val hasWWW = typed.startsWith("www.", start, ignoreCase = true)
                val text = typed.substring(if (hasWWW) start + 4 else start)
                return if (text.isEmpty()) null else Bare(scheme, hasWWW, text)
            }
        }
    }

    companion object {
        /**
         * The completion for [typed], or null.
         *
         * [pages] are the page rows' addresses in their order, [tabs] the open tabs' rows, best first; the shell passes none in a private field:
         * a page seen only in a private tab is never completed. The rules, in order:
         * - The text must be able to start an address: no spaces, no letters that run from right to left.
         * - A text that is already a row's whole address completes nothing.
         * - The top page row decides when its address starts with the text; otherwise the first open tab whose address does.
         * - While the text is still a host ("git"), only a site's front page completes. Once it reaches a path, the row's page.
         * - Never into a query, and never to a results page of [engines]: a completion shows no search.
         */
        fun make(typed: String, pages: List<String>, tabs: List<String> = emptyList(), engines: List<SearchEngine> = SearchEngine.catalog): InlineCompletion? {
            if (hasRightToLeftText(typed)) return null
            val prefix = AddressBarSuggestions.normalizedPrefix(typed)?.inOneSpelling() ?: return null
            if (prefix.hasFewerCharactersThan(FixedChoices.inlineCompletionMinLength)) return null
            var source: String? = null
            for ((at, url) in (pages.asSequence() + tabs).withIndex()) {
                val key = AddressBarSuggestions.addressKey(url).swiftLowercase()
                // The text already names a page the rows show: Return goes there as typed.
                if (key == prefix) return null
                if (source == null && (at == 0 || at >= pages.size) && key.beginsWith(prefix)) source = url
            }
            return source?.let { completion(typed, prefix, it, engines) }
        }

        /**
         * [typed] completed to the address of [url]. The drawn text and the page must agree: a scheme or `www.` that was typed must be the page's,
         * and a path matches letter for letter, so Return and the row open the same page.
         */
        private fun completion(typed: String, prefix: String, url: String, engines: List<SearchEngine>): InlineCompletion? {
            val address = WebAddress.of(url) ?: return null
            val bare = Bare.of(typed) ?: return null
            if (!address.isWeb || !sameText(bare.text.swiftLowercase(), prefix)) return null
            if (bare.scheme != null && !address.hasScheme(bare.scheme)) return null
            if (bare.hasWWW && address.host?.swiftLowercase()?.startsWith("www.") != true) return null
            val key = AddressBarSuggestions.addressKey(url)
            val site = AddressBarSuggestions.siteKey(key)
            if (prefix.none { it == '/' || it == '?' }) {
                if (site != key) return null
            } else {
                // Past the host the typed letters must be the page's own.
                val host = AddressBarSuggestions.siteKey(prefix).length
                if (!key.startsWith(bare.text.inOneSpelling().drop(host), host)) return null
            }
            val suffix = key.substring(prefix.length)
            if ('?' in suffix || '?' in prefix) return null
            if (engines.any { it.results?.fits(address) == true }) return null
            // The page itself, not a place on it: the field shows no fragment, so Return opens none.
            return InlineCompletion(typed, suffix, address.withoutFragment())
        }

        /** Hebrew, Arabic and the other scripts that run from right to left, or a mark that does: the field lays such text out from the other end. */
        fun hasRightToLeftText(text: String): Boolean {
            var at = 0
            while (at < text.length) {
                val point = text.codePointAt(at)
                when (point) {
                    in 0x0590..0x08FF, in 0xFB1D..0xFDFF, in 0xFE70..0xFEFF, in 0x10800..0x10FFF, in 0x1E800..0x1EFFF, 0x200F, 0x202B, 0x202E, 0x2067 -> return true
                }
                at += Character.charCount(point)
            }
            return false
        }
    }
}

/** What the results pages of an engine have in common: everything before the place of the query. */
internal class ResultsPattern private constructor(
    /** The host's fixed parts around the query, for an engine that has it there (`https://%s.find.example/`). */
    private val hostParts: List<String>?,
    /** The address up to the query, without scheme and `www.`, in small letters. */
    private val stem: String,
) {
    /** Whether [page] is a results page. Something must follow where the query goes: the bare host of a template is no search. */
    fun fits(page: WebAddress): Boolean {
        if (hostParts != null) {
            val host = page.encodedHost?.let(::percentDecoded)?.swiftLowercase()
            if (host != null) return host.length > hostParts.sumOf { it.length } && host.startsWith(hostParts.first()) && host.endsWith(hostParts.last())
        }
        if (stem.isEmpty()) return false
        var start = 0
        for (lead in LEADS) if (page.text.startsWith(lead, start, ignoreCase = true)) start += lead.length
        return page.text.length - start > stem.length && page.text.startsWith(stem, start, ignoreCase = true)
    }

    companion object {
        private const val MARKER = "plainqueryplaceholder"
        private val LEADS = listOf("https://", "http://", "www.")

        /** The pattern of a template, read as an address so that its letters are encoded like a visited page's. */
        fun of(template: String): ResultsPattern? {
            val address = WebAddress.of(template.replace(SearchEngine.PLACEHOLDER, MARKER)) ?: return null
            val place = address.text.indexOf(MARKER)
            if (place < 0) return null
            val host = address.encodedHost?.let(::percentDecoded)?.swiftLowercase()
            val stem = LEADS.fold(address.text.substring(0, place).swiftLowercase()) { text, lead -> text.removePrefix(lead) }
            return ResultsPattern(if (host != null && MARKER in host) host.split(MARKER) else null, stem)
        }
    }
}
