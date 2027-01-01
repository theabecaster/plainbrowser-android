package com.plainbrowser.engine.web

/** Addresses that no page view of Plain ever loads, whoever asks: the phone's own files, and a script in place of a page (docs/plan/02, WE-005). */
object LocalAddress {
    private val refused = setOf("file", "content", "filesystem", "javascript")

    fun isRefused(address: String) = scheme(address) in refused

    /** What Plain itself never asks a view for: the ones above, and a call of another app, which is no page. A link in a page to an app is asked about (`PageExits`). */
    fun isNoPage(address: String) = isRefused(address) || scheme(address) == "intent"

    /** A page made it, for as long as that page lives. No address brings it back. */
    fun isMadeByPage(address: String) = isNoPage(address) || scheme(address).let { it == "blob" || it == "data" }

    /** What may be written down of it: the address of a `data:` page is the page itself. */
    fun stored(address: String) = if (scheme(address) == "data") "data:" else address

    /**
     * As the engine reads an address: it skips what stands before it and line breaks inside it, and a view of the source has the scheme of what it shows. Empty for one that
     * is none of those here. No more is read than that: a `data:` address is as long as its page.
     */
    private fun scheme(address: String): String {
        val word = StringBuilder()
        for (char in address) when {
            char == '\t' || char == '\n' || char == '\r' || word.isEmpty() && char <= ' ' -> Unit
            char != ':' -> if (word.length < SOURCE.length) word.append(char.lowercaseChar()) else return ""
            word.contentEquals(SOURCE) -> word.clear()
            else -> return word.toString()
        }
        return ""
    }

    /** The longest of them. */
    private const val SOURCE = "view-source"
}
