package com.plainbrowser.core.browsercore

/** A page that matched what was typed: from history, favorites, the reading list, or several of them. */
data class PageCandidate(
    val url: String,
    val title: String?,
    /** The page's [Frecency] key; null for a favorite nobody visited. */
    val frecency: Double?,
    val isFavorite: Boolean,
    /** An unread page in the reading list: it ranks right after favorites. */
    val isSaved: Boolean = false,
    /** How often this page was picked after typing text that starts like this one; null for never. Higher is stronger. */
    val adaptiveUse: Double? = null,
) {
    override fun toString() = "PageCandidate"
}

/** One row in the address bar's suggestion list. */
sealed interface AddressBarSuggestion {
    /** [isSaved]: an unread page in the reading list (its own symbol in the row). */
    data class Page(val url: String, val title: String?, val isFavorite: Boolean, val isSaved: Boolean = false) : AddressBarSuggestion {
        override fun toString() = "Page"
    }
    data class Search(val text: String) : AddressBarSuggestion {
        override fun toString() = "Search"
    }
}

/**
 * Merges history, favorites, the reading list and the engine's suggestions into the address bar's list, in this order:
 * 1. The top hit, the first of: the page picked most after typing this text before; while the text can still be a host ("git", "github.co"),
 *    the site itself (`github.com`, not `github.com/apple/swift`), made from the best matching page when only deeper ones were visited; once
 *    the text reaches a path ("github.com/ap"), the best page whose address starts with it.
 * 2. Pages: favorites, then unread saved pages, then history by frecency.
 * 3. Searches from the engine, filling the rest of the list.
 *
 * Pages are one by [addressKey]. Searches are one in letters of any size, and the typed text itself is left out: Return searches for it.
 */
object AddressBarSuggestions {
    fun merge(
        query: String,
        history: List<PageCandidate>,
        favorites: List<PageCandidate>,
        saved: List<PageCandidate> = emptyList(),
        searches: List<String>,
        maxPages: Int = FixedChoices.maxPageSuggestions,
        maxTotal: Int = FixedChoices.maxAddressBarSuggestions,
    ): List<AddressBarSuggestion> {
        val typed = query.swiftTrimmed()
        if (typed.isEmpty() || maxTotal <= 0) return emptyList()

        val pages = ranked(favorites, saved, history)
        val most = minOf(maxPages, maxTotal)
        val rows = ArrayList<AddressBarSuggestion>(maxTotal)
        fun add(page: PageCandidate) {
            if (rows.size < most) rows += AddressBarSuggestion.Page(page.url, page.title, page.isFavorite, page.isSaved)
        }
        val top = topHit(pages, normalizedPrefix(typed))
        top?.let(::add)
        for (page in pages) if (page.candidate !== top) add(page.candidate)

        if (rows.size < maxTotal && searches.isNotEmpty()) {
            val seen = hashSetOf(typed.swiftLowercase().inOneSpelling())
            for (search in searches) {
                if (rows.size >= maxTotal) break
                val trimmed = search.swiftTrimmed()
                if (trimmed.isNotEmpty() && seen.add(trimmed.swiftLowercase().inOneSpelling())) rows += AddressBarSuggestion.Search(trimmed)
            }
        }
        return rows
    }

    /** A page and its [addressKey], made once: every rule here compares keys. */
    internal class Ranked(var candidate: PageCandidate, val key: String)

    /** The page nearest the field among [pages], or a site made from one; null when nothing fits. */
    private fun topHit(pages: List<Ranked>, typedAddress: String?): PageCandidate? {
        var picked: PageCandidate? = null
        for (page in pages) if ((page.candidate.adaptiveUse ?: 0.0) > (picked?.adaptiveUse ?: 0.0)) picked = page.candidate
        if (picked != null) return picked

        if (typedAddress == null) return null
        val first = pages.firstOrNull { it.key.beginsWith(typedAddress) } ?: return null
        val host = siteKey(first.key)
        // Past the host: the best page whose address starts with the text.
        if (!host.beginsWith(typedAddress)) return first.candidate
        // Still a host: the site itself.
        pages.firstOrNull { it.key == host }?.let { return it.candidate }
        val address = WebAddress.of(first.candidate.url)
        if (address?.host == null) return first.candidate
        return PageCandidate(address.origin(), title = null, frecency = null, isFavorite = false)
    }

    /** The host part of an [addressKey]: host and port, without path or query. */
    fun siteKey(key: String): String = key.indexOfFirst { it == '/' || it == '?' }.let { if (it < 0) key else key.substring(0, it) }

    /** The candidates, one a page, in their order: favorites, then unread saved pages, then by frecency. What is equal stays as it came. */
    internal fun ranked(vararg lists: List<PageCandidate>): List<Ranked> {
        val byKey = LinkedHashMap<String, Ranked>()
        for (list in lists) for (candidate in list) {
            val key = addressKey(candidate.url)
            val known = byKey[key]
            if (known == null) byKey[key] = Ranked(candidate, key) else known.candidate = merged(known.candidate, candidate)
        }
        return byKey.values.sortedWith(order)
    }

    private fun merged(a: PageCandidate, b: PageCandidate) = a.copy(
        title = if (a.title.isNullOrEmpty()) b.title else a.title,
        frecency = highest(a.frecency, b.frecency),
        isFavorite = a.isFavorite || b.isFavorite,
        isSaved = a.isSaved || b.isSaved,
        adaptiveUse = highest(a.adaptiveUse, b.adaptiveUse),
    )

    private fun highest(a: Double?, b: Double?): Double? = if (a == null || b != null && b > a) b else a

    private val order = Comparator<Ranked> { a, b ->
        val mine = a.candidate
        val other = b.candidate
        when {
            mine.isFavorite != other.isFavorite -> if (mine.isFavorite) -1 else 1
            mine.isSaved != other.isSaved -> if (mine.isSaved) -1 else 1
            else -> (other.frecency ?: Double.NEGATIVE_INFINITY).compareTo(mine.frecency ?: Double.NEGATIVE_INFINITY)
        }
    }

    /**
     * The part of an address that identifies a page: host without `www.`, port, path without a trailing slash, and query. Host in small
     * letters and as it is read ("bücher.de"); scheme, user and fragment dropped. Storage's history query uses it too, so both agree on what
     * one page is. [url] is an address as the engine writes it, with its parts encoded.
     */
    fun addressKey(url: String): String {
        val slashes = url.indexOf("://")
        if (slashes <= 0 || !isScheme(url, slashes)) return url.swiftLowercase()
        val start = slashes + 3
        val fragment = url.indexOf('#', start).let { if (it < 0) url.length else it }
        val query = url.indexOf('?', start).let { if (it < 0 || it > fragment) fragment else it }
        val pathStart = url.indexOf('/', start).let { if (it < 0 || it > query) query else it }
        val hostStart = url.lastIndexOf('@', pathStart - 1).let { if (it < start) start else it + 1 }
        // A port follows the last colon, but not one inside an IPv6 address.
        val hostEnd = url.lastIndexOf(':', pathStart - 1).let { if (it < hostStart || url.indexOf(']', it) in it until pathStart) pathStart else it }
        var pathEnd = query
        while (pathEnd > pathStart && url[pathEnd - 1] == '/') pathEnd--
        val end = if (query + 1 < fragment) fragment else pathEnd

        val written = url.substring(hostStart, hostEnd)
        val host = (WebAddress.readableHost(written) ?: return url.swiftLowercase()).swiftLowercase()
        val bare = if (host.startsWith("www.")) 4 else 0
        // Most addresses have their key in them, in one piece.
        if (host == written && hostEnd == pathStart && (end == pathEnd || pathEnd == query)) return url.substring(hostStart + bare, end)
        val key = StringBuilder(host.length + end - hostEnd).append(host, bare, host.length)
        if (hostEnd < pathStart) url.substring(hostEnd + 1, pathStart).toLongOrNull()?.let { key.append(':').append(it) }
        key.append(url, pathStart, pathEnd)
        if (end > pathEnd) key.append(url, query, end)
        return key.toString()
    }

    /** Typed text as the start of an address ("https://www.Git" is "git"), or null when it can't be one: it is empty or has spaces. */
    fun normalizedPrefix(typed: String): String? {
        if (typed.hasSwiftWhitespace()) return null
        return typed.swiftLowercase().withoutStart("https://").withoutStart("http://").withoutStart("www.").ifEmpty { null }
    }

    /** Whether the first [end] characters can be an address's scheme. */
    internal fun isScheme(text: String, end: Int): Boolean = end > 0 && text[0].isAsciiLetter() &&
        (1 until end).all { text[it].isAsciiLetter() || text[it] in '0'..'9' || text[it] in "+-." }

    private fun Char.isAsciiLetter() = this in 'a'..'z' || this in 'A'..'Z'
}
