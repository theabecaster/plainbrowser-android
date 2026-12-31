package com.plainbrowser.core.browsercore

/**
 * What is typed, as favorites are found by it (iOS: `AppDatabase.favoriteMatches`): every typed word is somewhere in the title or the address,
 * whatever its capitals and accents. One letter only finds addresses that begin with it.
 */
class FavoriteQuery(query: HistoryQuery) {
    val addressOnly: Boolean = query.matchesAddressesOnly

    /** Without capitals and accents. */
    val words: List<String> = nameKey(query.text).splitToWords()

    /** The text as the beginning of an address key; null when it cannot be one. */
    val prefix: String? = AddressBarSuggestions.normalizedPrefix(query.text)

    fun matches(url: String, title: String?): Boolean {
        val address = nameKey(OpenTabSearch.searchableAddress(url))
        if (addressOnly) return address.beginsWith(words.firstOrNull() ?: return false)
        val text = address + " " + nameKey(title.orEmpty())
        return words.all(text::hasPiece)
    }

    /** Whether the page with this `AddressBarSuggestions.addressKey` could be the address bar's top hit. */
    fun isLead(key: String): Boolean = prefix != null && key.beginsWith(prefix)

    /** The key of the site itself, while the text can still be a host and [lead], a page that begins with it, lies deeper. */
    fun site(lead: String): String? = AddressBarSuggestions.siteKey(lead).takeIf { it != lead && isLead(it) }
}
