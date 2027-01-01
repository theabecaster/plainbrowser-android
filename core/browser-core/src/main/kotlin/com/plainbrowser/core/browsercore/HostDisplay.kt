package com.plainbrowser.core.browsercore

/**
 * A host as the address pill shows it.
 *
 * [site] is the registrable domain ("apple.com" of "developer.apple.com", "bbc.co.uk" of "news.bbc.co.uk"): the part someone registered, which
 * says whose page this is. [subdomain] is the rest with its last dot ("developer."), which the site's owner chose and an attacker can fill with
 * any name ("apple.com.evil.example" is evil.example's). The pill shows the subdomain dimmed, drops it first when room is short, and never cuts
 * the site while anything else can give way.
 */
data class HostParts(
    val subdomain: String,
    /** The registrable domain, or the whole host when none is known. */
    val site: String,
    /**
     * [site] is a registrable domain from the Public Suffix List. False for an IP address, a name of one label (localhost), an ending the list
     * doesn't know (printer.lan) and a public suffix itself (github.io): those show whole.
     */
    val isRegistrable: Boolean,
) {
    override fun toString() = "HostParts"

    /** The host where there is room: all of it, less a leading `www.`. */
    val whole: String get() = subdomain + site
}

object HostDisplay {
    private val kept = HashMap<String, HostParts>()
    internal val keptAnswers: Int get() = synchronized(kept) { kept.size }

    /**
     * [host] (as [host] of an address gives it) split for the pill. A leading `www.` goes, but never when it is part of the site itself:
     * "www.co.uk" shown as "co.uk" would name a suffix. Answers are kept: a pill asks whenever the bars change.
     */
    fun parts(host: String): HostParts {
        synchronized(kept) { kept[host] }?.let { return it }
        val parts = split(host)
        synchronized(kept) {
            // A flood of hosts (a chain of redirects) starts over.
            if (kept.size >= FixedChoices.hostDisplayCacheLimit) kept.clear()
            kept[host] = parts
        }
        return parts
    }

    /**
     * The host the pill shows for [url]: always ASCII and never decoded, so no look-alike letter can show. Every `xn--` label shows as it is,
     * valid or not. Null without a host.
     */
    fun host(url: String): String? {
        val host = WebAddress.of(url)?.encodedHost
        return when {
            host.isNullOrEmpty() -> null
            // An IPv6 address shows without its brackets, except with the name of a network interface: so the iPhone does.
            host[0] == '[' && '%' !in host -> host.substring(1, host.length - 1)
            else -> host
        }
    }

    /** An address as a row of the search shows it: the host without `www.`, then a port and the path, no scheme and no query. */
    fun address(url: String): String {
        val host = host(url) ?: return url
        val address = WebAddress.of(url)!!
        return host.withoutStart(WWW) + (address.port?.let { ":$it" } ?: "") + address.path.takeIf { it != "/" }.orEmpty()
    }

    /** An address in a list of pages (`HistoryModel.displayAddress`): the host without `www.` and the path without its last slash, no port. */
    fun page(url: String): String {
        val host = host(url) ?: return url
        return host.withoutStart(WWW) + WebAddress.of(url)!!.path.trimEnd('/')
    }

    internal fun split(host: String): HostParts {
        val lowered = host.swiftLowercase()
        // "example.com." with the root's dot is the same site: looked up without it, shown with it.
        val rooted = lowered.length > 1 && lowered.endsWith('.') && !lowered.endsWith("..")
        val end = if (rooted) lowered.length - 1 else lowered.length
        // Only a name in its plain ASCII form is looked up. "%67ithub.io" would miss its rule and be split at the wrong label.
        val suffix = if (isPlainName(lowered, end)) PublicSuffixList.suffixStart(lowered, end) else -1
        if (suffix <= 0) return HostParts("", withoutWWW(host), isRegistrable = false)
        val site = lowered.lastIndexOf('.', suffix - 2) + 1
        val start = if (site >= WWW.length && lowered.startsWith(WWW)) WWW.length else 0
        return HostParts(lowered.substring(start, site), lowered.substring(site), isRegistrable = true)
    }

    /** At least two labels of small letters, digits, hyphens and underscores, in the 253 characters a DNS name may have. */
    private fun isPlainName(name: String, end: Int): Boolean {
        if (end > 253 || name.indexOf('.').let { it < 0 || it >= end }) return false
        return (0 until end).all { at ->
            if (name[at] == '.') at > 0 && at < end - 1 && name[at - 1] != '.' else name[at] in 'a'..'z' || name[at] in '0'..'9' || name[at] == '-' || name[at] == '_'
        }
    }

    private fun withoutWWW(host: String): String = if (host.length > WWW.length) host.withoutStart(WWW) else host

    private const val WWW = "www."
}

/**
 * The Public Suffix List (publicsuffix.org, MPL-2.0): the endings under which anyone can register a name ("com", "co.uk", and private ones such
 * as "github.io"). The rules are text in the app (`PublicSuffixRules.kt`), sorted, and a lookup is a binary search over that text: nothing to
 * load or to keep, no file to read, and no garbage.
 */
internal object PublicSuffixList {
    /**
     * Where the public suffix begins in the first [end] characters of [name]; -1 when no rule fits. The list's own fallback (an unknown ending is a
     * suffix of one label) is not used: an ending the list doesn't know is no site the pill can vouch for. So an address in numbers ("127.0.0.1",
     * "0x7f.1") has no suffix either: no rule ends in a number.
     */
    fun suffixStart(name: String, end: Int): Int {
        // An exception ("!www.ck") wins over every other rule: its name can be registered, so the suffix begins after its first label.
        var at = 0
        while (at < end) {
            if (contains("!", name, at, end)) return next(name, at, end)
            at = next(name, at, end)
        }
        // Then the longest rule: the name itself ("co.uk"), or a wildcard over its first label ("*.ck" for "anything.ck").
        at = 0
        while (at < end) {
            val rest = next(name, at, end)
            if (contains("", name, at, end) || rest < end && contains("*.", name, rest, end)) return at
            at = rest
        }
        return -1
    }

    /** Where the label after the one at [at] begins, or [end]. */
    private fun next(name: String, at: Int, end: Int) = name.indexOf('.', at).let { if (it < 0 || it >= end) end else it + 1 }

    /** Whether [rule] is a line of the list. */
    fun contains(rule: String): Boolean = contains("", rule, 0, rule.length)

    /** Whether [mark] and the characters [from] until [end] of [name] are a line of the list. */
    private fun contains(mark: String, name: String, from: Int, end: Int): Boolean {
        val parts = PublicSuffixRules.parts
        var part = parts.lastIndex
        while (part > 0 && compare(mark, name, from, end, parts[part], 0) < 0) part--
        val text = parts[part]
        var low = 0
        var high = text.length
        while (low < high) {
            // The line around the middle.
            val start = maxOf(text.lastIndexOf('\n', (low + high) / 2 - 1) + 1, low)
            val order = compare(mark, name, from, end, text, start)
            if (order == 0) return true
            if (order < 0) high = start else low = text.indexOf('\n', start).let { if (it < 0) high else it + 1 }
        }
        return false
    }

    /** The order of the wanted rule and the line that begins at [line], in bytes, as the list is sorted. */
    private fun compare(mark: String, name: String, from: Int, end: Int, text: String, line: Int): Int {
        val length = mark.length + end - from
        for (at in 0 until length) {
            val mine = if (at < mark.length) mark[at] else name[from + at - mark.length]
            if (line + at >= text.length || text[line + at] == '\n') return 1
            if (mine != text[line + at]) return mine.compareTo(text[line + at])
        }
        return if (line + length == text.length || text[line + length] == '\n') 0 else -1
    }
}
