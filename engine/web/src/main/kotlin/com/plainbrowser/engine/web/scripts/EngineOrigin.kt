package com.plainbrowser.engine.web.scripts

/**
 * Whether [origin], which a document says of itself (`window.origin`), can be that of the [address] the engine names for it. An address may carry a
 * name and a password, or a port that goes without saying; an origin never does. A sandboxed frame says "null", and one without an address
 * of its own (`about:srcdoc`) has the origin of whoever made it. Without a word of the engine nothing fits.
 */
fun isOriginOf(address: String?, origin: String): Boolean {
    if (address.isNullOrEmpty()) return false
    val (scheme, host) = WEB.find(address)?.destructured ?: return true
    val name = scheme.lowercase()
    val known = "$name://${host.lowercase().removeSuffix(if (name == "http") ":80" else ":443")}"
    return origin == known || origin == "null"
}

private val WEB = Regex("^(https?)://(?:[^/?#]*@)?([^/?#]+)", RegexOption.IGNORE_CASE)
