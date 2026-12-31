package com.plainbrowser.engine.web

/**
 * What the address bar shows about the connection (iOS: `SecurityState`). Android tells nothing of insecure parts of a secure page, and needs not to: Plain has WebView
 * refuse them (`MIXED_CONTENT_NEVER_ALLOW`), where WebKit loads some and Plain then says "Not Secure". Nobody goes on past a bad certificate, so there is no word for that.
 */
enum class PageSecurity {
    /** No page, or one that came over no connection. */
    None,
    Secure,
    NotSecure;

    companion object {
        /** @param hasCertificate the page that is there came with one. The engine's own error page has none, and gets no verdict. */
        fun of(address: String?, hasCertificate: Boolean) = when (address?.substringBefore(':')?.lowercase()) {
            "https" -> if (hasCertificate) Secure else None
            "http" -> NotSecure
            else -> None
        }
    }
}
