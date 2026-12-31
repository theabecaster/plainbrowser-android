package com.plainbrowser.engine.contentblocking

import com.plainbrowser.core.browsercore.BlockedTracker
import com.plainbrowser.core.browsercore.StoredJson

/**
 * Names the tracker behind a load that was blocked, by the iPhone's index of its lists (ContentBlocking/TrackerIndex.swift), so that both phones
 * count alike. It leaves out whatever it cannot say for certain:
 * - a rule for other sites' loads counts only where the last two labels of the hosts differ, and one for types only with a known type;
 * - nothing counts that an exception could let through; its type and party are taken as met;
 * - nor an address with a port, a user name or a dot at its end, nor `http:` on a secure page.
 *
 * [text] is `trackers.txt`: after the header one rule a line, sorted by the bytes of the host: `host`, or host, conditions (`3p`, `t=image,script`) and the
 * expression behind the host, apart by tabs. [exceptions] is `tracker-exceptions.json`.
 */
internal class TrackerIndex(private val text: ByteArray, exceptions: String) {
    private class Rule(val isThirdParty: Boolean, val types: List<String>?, val rest: String)

    private class Exemption(private val filter: String, val pages: List<Domain>?, val otherPages: List<Domain>) {
        /** Null for an expression that cannot be read. */
        private val expression by lazy(LazyThreadSafetyMode.PUBLICATION) { AddressExpression.of(filter) }

        fun lets(address: String, page: String): Boolean =
            pages?.none { it.has(page) } != true && otherPages.none { it.has(page) } && expression?.isIn(address) != false
    }

    /** `*a.example` is the site with its subdomains, `a.example` that host alone. */
    private class Domain(entry: String) {
        val isWhole = entry.startsWith("*")
        val name = entry.removePrefix("*").lowercase()
        fun has(host: String) = host == name || isWhole && host.endsWith(".$name")
    }

    /** Where each rule begins. */
    private val lines: IntArray

    /** The lists that the index was made from, with their sha256. */
    val sources: Map<String, String>

    private val byHost = HashMap<String, MutableList<Exemption>>()

    /** Those without a host, by the pages they are for. */
    private val byPage = HashMap<String, MutableList<Exemption>>()
    private val general = mutableListOf<Exemption>()

    init {
        val starts = IntArray(text.count { it == LINE_END } + 1)
        val named = HashMap<String, String>()
        var count = 0
        var start = 0
        while (start < text.size) {
            val end = end(start)
            if (text[start] == '#'.code.toByte()) {
                val words = text.decodeToString(start, end).split(' ')
                if (words.size == 3 && words[1].startsWith("blocklist-")) named[words[1]] = words[2]
            } else if (end > start) starts[count++] = start
            start = end + 1
        }
        lines = starts.copyOf(count)
        sources = named
        for (row in requireNotNull(StoredJson.rows(exceptions)) { "the exceptions cannot be read" }) {
            fun domains(name: String) = (row[name] as List<*>?)?.map { Domain(it as String) }
            val pages = domains("ifDomain")
            val exception = Exemption(row["filter"] as String, pages, domains("unlessDomain").orEmpty())
            val host = row["host"] as String?
            when {
                host != null -> byHost.getOrPut(host) { mutableListOf() } += exception
                pages != null -> pages.forEach { byPage.getOrPut(it.name) { mutableListOf() } += exception }
                else -> general += exception
            }
        }
    }

    /** The shortest domain with a rule names the tracker. [type] is a word of the index, or null when nobody knows it. */
    fun tracker(address: String, type: String?, pageHost: String, pageIsSecure: Boolean): BlockedTracker? {
        val host = hostOf(address, pageIsSecure) ?: return null
        val page = pageHost.lowercase().trimEnd('.')
        val name = parents(host).asReversed().firstOrNull { domain -> rules(domain).any { it.blocks(address, type, domain, host, page) } } ?: return null
        val isLet = parents(host).any { domain -> byHost[domain].orEmpty().any { it.lets(address, page) } } ||
            parents(page).any { domain -> byPage[domain].orEmpty().any { it.lets(address, page) } } || general.any { it.lets(address, page) }
        return if (isLet) null else BlockedTracker(name, host)
    }

    private fun Rule.blocks(address: String, type: String?, domain: String, host: String, page: String): Boolean {
        if (isThirdParty && !isCertainlyThirdParty(host, page) || types != null && type !in types) return false
        // One that cannot be read counts nothing.
        return rest.isEmpty() || AddressExpression.of(domain, rest)?.isIn(address) == true
    }

    private fun rules(host: String): List<Rule> {
        val key = host.encodeToByteArray()
        var low = 0
        var high = lines.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (compare(lines[middle], key) < 0) low = middle + 1 else high = middle
        }
        return generateSequence(low) { it + 1 }.takeWhile { it < lines.size && compare(lines[it], key) == 0 }.map { rule(it, key.size) }.toList()
    }

    /** The host of the line at [start] against [key]. */
    private fun compare(start: Int, key: ByteArray): Int {
        for (n in 0..key.size) {
            val byte = text.getOrElse(start + n) { LINE_END }
            val isOver = byte == TAB || byte == LINE_END
            if (n == key.size) return if (isOver) 0 else 1
            if (isOver) return -1
            if (byte != key[n]) return (byte.toInt() and 0xff).compareTo(key[n].toInt() and 0xff)
        }
        return 0
    }

    private fun rule(line: Int, hostLength: Int): Rule {
        val start = lines[line] + hostLength
        val fields = text.decodeToString(start, end(start)).split('\t', limit = 3)
        val conditions = fields.getOrElse(1) { "" }.split(';')
        val types = conditions.firstOrNull { it.startsWith("t=") }?.removePrefix("t=")?.split(',')
        // What `||host^` with a condition has: the end of the host.
        return Rule("3p" in conditions, types, fields.getOrElse(2) { "" }.takeIf { it != "[/:]" }.orEmpty())
    }

    private fun end(start: Int): Int {
        var end = start
        while (end < text.size && text[end] != LINE_END) end++
        return end
    }

    companion object {
        private const val LINE_END = '\n'.code.toByte()
        private const val LINE_BREAKS = "\n\r\u0085\u2028\u2029"
        private const val TAB = '\t'.code.toByte()

        private fun hostOf(address: String, pageIsSecure: Boolean): String? {
            // `.` and `$` treat these apart, and no address has one.
            if (address.any { it in LINE_BREAKS }) return null
            val scheme = address.substringBefore("://", "").lowercase()
            if (scheme != "https" && (scheme != "http" || pageIsSecure)) return null
            val host = address.substring(scheme.length + 3).substringBefore('/').substringBefore('?').substringBefore('#').lowercase()
            return host.takeIf { it.isNotEmpty() && it.none { c -> c == '@' || c == ':' } && it[0] !in ".[" && !it.endsWith('.') }
        }

        /** [host] and each parent, longest first. */
        private fun parents(host: String): List<String> = generateSequence(host) { if ('.' in it) it.substringAfter('.') else null }.toList()

        /** A site has two labels at least under any list of public suffixes, so hosts that differ in them are of two sites. */
        fun isCertainlyThirdParty(host: String, page: String): Boolean = lastTwo(host) != lastTwo(page)

        private fun lastTwo(host: String): String {
            // An IP address is a site of its own.
            if (host.all { it in '0'..'9' || it == '.' }) return host
            return host.substring(host.lastIndexOf('.', host.lastIndexOf('.') - 1) + 1)
        }
    }
}
