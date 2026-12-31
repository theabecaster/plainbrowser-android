package com.plainbrowser.core.browsercore

/** Whether a text is an `https` address with a host, for modules that need to know no more of it. As Foundation's `URLComponents` answers. */
object SecureWebAddress {
    fun isOne(text: String): Boolean = WebAddress.of(text)?.let { it.scheme == "https" && !it.host.isNullOrEmpty() } ?: false
}
