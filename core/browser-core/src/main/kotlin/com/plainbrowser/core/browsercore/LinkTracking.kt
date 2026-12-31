package com.plainbrowser.core.browsercore

/**
 * Takes link tracking parameters out of addresses (DA-108; the lists are `FixedChoices.linkAdClickIdentifiers` and its neighbours).
 *
 * Only the tracked names in the query go. Every other parameter keeps its place, its value and its exact encoding, and the fragment stays. An
 * address that changes nothing comes back as it was.
 */
object LinkTracking {
    enum class Use {
        /** A load Plain starts itself (a link from another app, a pasted or typed address): ad click identifiers only. */
        Navigation,
        /** A link a person copies or shares: click, email and affiliate identifiers, campaign tags and share ids. */
        Sharing,
    }

    /**
     * [url] without its tracking parameters for [use]; [url] itself when it has none, is no absolute web address, or is signed
     * (`FixedChoices.linkSignatureParameters`).
     */
    fun cleaned(url: String, use: Use): String {
        val address = WebAddress.of(url) ?: return url
        val query = address.query
        if (query.isNullOrEmpty() || !address.isWeb || address.host.isNullOrEmpty()) return url
        val items = query.split('&')
        val names = items.map(::name)
        // Any change breaks a signature.
        if (names.any { it.swiftLowercase() in FixedChoices.linkSignatureParameters }) return url
        val site = site(address.host)
        val kept = items.filterIndexed { at, _ -> !isTracked(names[at], site, use) }
        if (kept.size == items.size) return url
        // Nothing but empty pieces left ("?&fbclid=1"): no query, not a bare "?".
        return address.withQuery(if (kept.all { it.isEmpty() }) null else kept.joinToString("&"))
    }

    /** Whether [url] has a parameter that [cleaned] would take out. */
    fun isTracked(url: String, use: Use): Boolean = cleaned(url, use) != url

    /** A parameter's name, decoded (`utm%5Fsource` is `utm_source`). Its case stays: a site's own `GCLID` is not Google's. */
    private fun name(item: String): String {
        val raw = item.substringBefore('=').replace('+', ' ')
        return percentDecoded(raw) ?: raw
    }

    private fun isTracked(name: String, site: String?, use: Use): Boolean = when {
        name.isEmpty() -> false
        name in FixedChoices.linkAdClickIdentifiers -> true
        use == Use.Navigation -> false
        name in FixedChoices.linkMessageIdentifiers || name in FixedChoices.linkCampaignParameters -> true
        site == null -> false
        else -> FixedChoices.linkShareIdentifiers.any { (host, names) -> name in names && (site == host || site.endsWith(".$host")) }
    }

    /** The host in small letters, without a last dot and a leading `www.` or `m.`. */
    private fun site(host: String?): String? = host?.swiftLowercase()?.removeSuffix(".")?.removePrefix("www.")?.removePrefix("m.")
}
