package com.plainbrowser.core.browsercore

/**
 * What Plain does when an address someone typed or pasted names a site that can't be found: go to the site they almost certainly meant, offer
 * the likely ones, or search for what they typed. The shell checks that the candidates resolve before it uses them.
 *
 * Never the wrong site: only a fix that keeps the typed name and changes an ending that can't exist (`developer.apple.clm`), or a site the
 * person has visited or saved, can open by itself. Every other guess is a row to tap.
 */
object HostCorrection {
    /** How sure Plain is that a candidate is the site meant, from less to more. */
    enum class Confidence {
        /** Offered on the "Did you mean" page. */
        Suggest,
        /** Opened by itself, with a note that says so. */
        Go,
    }

    /** Why a host is a candidate. */
    enum class Reason {
        /** The ending was mistyped (`.clm` for `.com`), or its dot was left out (`applecom`). */
        Ending,
        /** A site in the person's history or favorites, one key away. */
        Visited,
        /** A big site one key away (`FixedChoices.wellKnownSites`). */
        WellKnown,
    }

    data class Candidate(val host: String, val confidence: Confidence, val reason: Reason) {
        override fun toString() = "Candidate"
    }

    /** What to do once the candidates were checked. */
    sealed interface Outcome {
        /** Open this host, with a note that Plain corrected the address. */
        data class Go(val host: String) : Outcome {
            override fun toString() = "Go"
        }
        /** Show the "Did you mean" page with these hosts, best first. */
        data class Suggest(val hosts: List<String>) : Outcome {
            override fun toString() = "Suggest"
        }
        /** Nothing likely: search for what was typed. */
        data object Search : Outcome
        /** A private or local name: the error page. */
        data object ShowError : Outcome
    }

    // Which addresses

    /**
     * Whether the host of [url] is one Plain may correct or search for: a web address with a dotted ASCII name under a public ending, without a
     * port, a user or a password, and no private name. Anything else keeps the error page: an intranet name under an ending of its own
     * (`build.team`) must never reach the search engine, and a password never goes into a search or to another host.
     */
    fun isPublicName(url: String): Boolean {
        val address = WebAddress.of(url) ?: return false
        if (!address.isWeb || address.port != null || address.hasUser) return false
        val host = normalizedHost(address) ?: return false
        return isDottedName(host) && isPublicEnding(host.substringAfterLast('.')) &&
            FixedChoices.privateNameEndings.none { host == it || host.endsWith(".$it") }
    }

    /** An ending the public internet uses: a country's two letters, a common generic one, or a known mistyping of one. */
    private fun isPublicEnding(ending: String): Boolean = ending.length == 2 && ending.all { it in 'a'..'z' } || ending in FixedChoices.publicEndings ||
        ending in FixedChoices.mistypedEndings || ending in FixedChoices.maybeMistypedEndings

    /** The host of [url] in small letters, without a last dot. Null when there is none or it is not ASCII. */
    fun normalizedHost(url: String): String? = WebAddress.of(url)?.let(::normalizedHost)

    /** The host that a visited page tells about, in small letters and with its `www.`; null for what is no website. */
    fun knownHost(url: String): String? = WebAddress.of(url)?.takeIf { it.isWeb }?.host?.swiftLowercase()?.ifEmpty { null }

    private fun normalizedHost(address: WebAddress): String? {
        val written = address.encodedHost?.removePrefix("[")?.removeSuffix("]") ?: return null
        val host = percentDecoded(written)?.swiftLowercase() ?: return null
        return if (host.all { it < '\u0080' }) host.removeSuffix(".").ifEmpty { null } else null
    }

    /** At least two labels that a DNS name may have. */
    private fun isDottedName(host: String): Boolean = '.' in host && host.split('.').all { label ->
        label.length in 1..63 && label.first() != '-' && label.last() != '-' && label.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' }
    }

    // Candidates

    /**
     * The likely sites for [host], best first, each once with its strongest reason. [known] are the person's visited and saved hosts; empty in a
     * private tab, where history is never read. Hosts compare without `www.`; a candidate keeps the `www.` that was typed.
     */
    fun candidates(host: String, known: Set<String> = emptySet()): List<Candidate> {
        val typed = host.swiftLowercase()
        val found = LinkedHashMap<String, Candidate>()
        fun add(candidate: Candidate) {
            if (candidate.host == typed || !isDottedName(candidate.host)) return
            val before = found[candidate.host]
            if (before == null || candidate.confidence > before.confidence) found[candidate.host] = candidate
        }
        endingFixes(typed).forEach(::add)
        val bare = typed.removePrefix(WWW)
        // The name before the ending: one key from a short one ("bbc.com") is too many other names.
        if (bare.substringBeforeLast('.', "").length >= FixedChoices.correctionMinimumLength) {
            // The person's own sites first. The candidate is the host exactly as visited: "www.customer.com" visited is no reason to open
            // "customer.com".
            known.map { it.swiftLowercase() }.filter { it != typed && isOneEdit(bare, it.removePrefix(WWW)) }.sorted()
                .forEach { add(Candidate(it, Confidence.Go, Reason.Visited)) }
            val prefix = if (typed.startsWith(WWW)) WWW else ""
            for (site in FixedChoices.wellKnownSites) wellKnownFix(bare, site)?.let { add(Candidate(prefix + it, Confidence.Suggest, Reason.WellKnown)) }
        }
        val all = found.values.toList()
        // Several sure answers that differ: none of them is sure.
        if (all.count { it.confidence == Confidence.Go } > 1) return all.map { it.copy(confidence = Confidence.Suggest) }
        return all.sortedByDescending { it.confidence }
    }

    /**
     * The host with its ending fixed: a mistyped one (`.clm`, sure), one that may be (`.co`), or a dot left out before it (`www.applecom`). The
     * last is only offered: where the name ends is a guess (`www.intercom` is not `inter.com`).
     */
    private fun endingFixes(host: String): List<Candidate> {
        if ('.' !in host) return emptyList()
        val last = host.substringAfterLast('.')
        val head = host.dropLast(last.length)
        FixedChoices.mistypedEndings[last]?.let { return listOf(Candidate(head + it, Confidence.Go, Reason.Ending)) }
        FixedChoices.maybeMistypedEndings[last]?.let { return listOf(Candidate(head + it, Confidence.Suggest, Reason.Ending)) }
        val ending = listOf("com", "org", "net").firstOrNull { last.length > it.length + 1 && last.endsWith(it) && !last.endsWith("-$it") }
        return if (ending == null) emptyList() else listOf(Candidate("$head${last.removeSuffix(ending)}.$ending", Confidence.Suggest, Reason.Ending))
    }

    /**
     * [bare] with its end replaced by [site] when that end is one key from it (`developer.aple.com` and `apple.com` give `developer.apple.com`).
     */
    private fun wellKnownFix(bare: String, site: String): String? {
        // As many labels from the end as the site has.
        var from = bare.length + 1
        repeat(site.count { it == '.' } + 1) {
            if (from == 0) return null
            from = bare.lastIndexOf('.', from - 2) + 1
        }
        return if (!isOneEdit(bare.substring(from), site)) null else if (from == 1) site else bare.substring(0, from) + site
    }

    /** One character changed, added or removed, or two neighbours swapped. Equal texts are not one edit apart. */
    fun isOneEdit(a: String, b: String): Boolean {
        if (Math.abs(a.length - b.length) > 1) return false
        var at = 0
        while (at < a.length && at < b.length && a[at] == b[at]) at++
        if (a.length == b.length) {
            if (at == a.length) return false
            if (sameFrom(a, at + 1, b, at + 1)) return true
            return at + 1 < a.length && a[at] == b[at + 1] && a[at + 1] == b[at] && sameFrom(a, at + 2, b, at + 2)
        }
        return if (a.length > b.length) sameFrom(a, at + 1, b, at) else sameFrom(b, at + 1, a, at)
    }

    private fun sameFrom(a: String, from: Int, b: String, other: Int) = a.length - from == b.length - other && a.regionMatches(from, b, other, a.length - from)

    // Outcome

    /**
     * What to do, once the shell knows which candidates resolve. A sure one opens when it is the only one that does; any other set is offered.
     * With none it is a search, unless the name is private ([isPublicName]), where the error page stays.
     */
    fun outcome(candidates: List<Candidate>, resolving: Set<String>, isPublicName: Boolean = true): Outcome {
        if (!isPublicName) return Outcome.ShowError
        val live = candidates.filter { it.host in resolving }
        return when {
            live.isEmpty() -> Outcome.Search
            live.size == 1 && live[0].confidence == Confidence.Go -> Outcome.Go(live[0].host)
            else -> Outcome.Suggest(live.take(FixedChoices.didYouMeanMaxSuggestions).map { it.host })
        }
    }

    /** [url] with its host replaced; scheme, path, query and fragment stay. */
    fun withHost(url: String, host: String): String? = WebAddress.of(url)?.withHost(host)

    /** Whether [told] is [typed] as an engine tells the address of a load: the host in small letters, the path with a slash at its end or none. */
    fun isSame(told: String, typed: String): Boolean {
        val (one, other) = (WebAddress.of(told) ?: return false) to (WebAddress.of(typed) ?: return false)
        return one.host.equals(other.host, ignoreCase = true) && one.path.removeSuffix("/") == other.path.removeSuffix("/") && one.query == other.query
    }

    private const val WWW = "www."
}
