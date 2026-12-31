package com.plainbrowser.core.browsercore

/** Which `http:` address is tried over https first (docs/plan/02, WE-017). The iPhone's `NavigationRules.keepsHTTPAsRequested`, asked the other way round. */
object HttpsFirst {
    private val local = listOf(".local", ".localhost", ".internal", ".home.arpa", ".lan")

    /**
     * The same address over https. Null when that can't help: it is no `http:`, it has a port of its own, or its host is a number or a name at home. None of these
     * has a public certificate, and a server that gets the greeting of a secure connection there says nothing for seconds.
     */
    fun of(address: String): String? {
        val web = WebAddress.of(address)?.takeIf { it.hasScheme("http") } ?: return null
        val host = web.encodedHost?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        if (web.port.let { it != null && it != 80L } || isAtHome(host)) return null
        return web.withoutPort("https")
    }

    /** The page is there over `http:`, so its host had no https a moment ago. A link to the same host is not tried again: every page of such a site would wait for that. */
    fun isKnownWithout(page: String?, address: String): Boolean {
        val from = page?.let(WebAddress::of)?.takeIf { it.hasScheme("http") } ?: return false
        return from.encodedHost.equals(WebAddress.of(address)?.encodedHost, ignoreCase = true)
    }

    private fun isAtHome(host: String) =
        ':' in host || '.' !in host || host.split('.').filter { it.isNotEmpty() }.size == 4 && host.all { it.isDigit() || it == '.' } || local.any(host::endsWith)
}
