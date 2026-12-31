package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.Idna

/** A page without a title has its address for one in WebView, written for people: without `http://`, and with the letters of an international host. */
object PageTitle {
    /** Empty when the page at [address] has none, as on the iPhone. */
    fun of(title: String, address: String): String = if (title.isNotEmpty() && title.last() == plain(address).lastOrNull() && plain(title) == plain(address)) "" else title

    private fun plain(text: String): String {
        val scheme = if (text.startsWith("https://")) "https://" else ""
        val rest = text.removePrefix("https://").removePrefix("http://")
        val host = rest.substringBefore('/').substringAfterLast('@')
        val name = host.substringBefore(':')
        val path = rest.substring(rest.substringBefore('/').length)
        val ascii = if (name.all { it < '\u0080' }) name else Idna.toAscii(name) ?: name
        return scheme + ascii + host.substring(name.length) + (if (path == "/") "" else path).replace("%20", " ")
    }
}
