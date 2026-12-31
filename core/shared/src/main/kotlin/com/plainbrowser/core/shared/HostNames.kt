package com.plainbrowser.core.shared

/**
 * Maps a host that is written with letters outside ASCII to the name the network knows (`bücher.de` to `xn--bcher-kva.de`), as the iPhone's `URL`
 * does it; null when it refuses the name. The rules are UTS #46, nontransitional, and a name that starts with a hyphen or mixes directions is
 * refused too. The app hands in `Idna.toAscii` of `:core:browser-core`, the same on each Android version; never `java.net.IDN`, whose rules are
 * older ones. `hosts` in the tests' `plain-link-answers.json` holds the iPhone's answers, and `HostNamesTests` holds `Idna` to them.
 */
fun interface HostNames {
    fun toASCII(host: String): String?
}
