package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.Asker

/** What goes along is the engine's to decide, and for a file that Plain asks for it says only what each cookie says of itself. */
object CookieRules {
    /** Those of [cookies] that go along, each with its words as in a `Set-Cookie` line. */
    fun sent(cookies: List<String>, asker: Asker): List<String> = when (asker) {
        Asker.ItsSite -> cookies
        Asker.AnotherSite -> cookies.filterNot { it.says("Strict") }
        Asker.AnotherSitesFrame -> cookies.filter { it.says("None") }
    }

    /** Those of [lines] that an answer may set. */
    fun kept(lines: List<String>, asker: Asker): List<String> = if (asker == Asker.AnotherSitesFrame) sent(lines, asker) else lines

    private fun String.says(value: String) = split(';').drop(1).any { it.replace(" ", "").equals("SameSite=$value", ignoreCase = true) }
}
