package com.plainbrowser.core.browsercore

/** Who asks for an address, by which the engine draws the line for `SameSite`. */
enum class Asker {
    /** The address's own site, or the person. */
    ItsSite,
    /** Another site's page, or one that has led there. */
    AnotherSite,
    /** The same, in a frame. */
    AnotherSitesFrame,
}

/** The cookies that a page's profile holds. On any thread. */
fun interface PageCookies {
    /** Those for [address], as one `Cookie` line, or null. */
    fun of(address: String, asker: Asker): String?

    /** An answer from [address] sets these, one `Set-Cookie` each. */
    fun came(address: String, asker: Asker, lines: List<String>) {}

    /** The same for an ask that may come only after the end of a private session: what [firsts] get is read now. */
    fun held(firsts: Map<String, Asker>): PageCookies = this
}
