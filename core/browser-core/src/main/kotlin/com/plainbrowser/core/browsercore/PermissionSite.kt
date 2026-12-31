package com.plainbrowser.core.browsercore

/** Whose question it is when a page wants the camera, the microphone or the location (docs/plan/02, WE-025). */
object PermissionSite {
    /**
     * The origin that the question names and the answer is kept for: the page's, also when a frame of another site asks. WebKit gives Plain on the iPhone the origin of
     * the main frame for all of them; WebView tells the frame's. The engine has checked by then that the page lets that frame ask.
     *
     * @param page the page that is there, as the engine tells it
     * @param asker the origin that the engine's own question carries
     * @return `https://example.com`, with the port only where it is not the usual one. Null when nobody may ask: each of the two has to be secure or this phone
     */
    fun of(page: String?, asker: String): String? {
        if (origin(asker) == null) return null
        return page?.let(::origin)
    }

    private fun origin(address: String): String? {
        val page = WebAddress.of(address)?.takeIf { it.isWeb && !it.hasUser } ?: return null
        val host = page.encodedHost?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        val isSecure = page.hasScheme("https")
        if (!isSecure && !isThisPhone(host)) return null
        val port = page.port?.takeIf { it != if (isSecure) 443L else 80L }
        return (if (isSecure) "https://" else "http://") + host + port?.let { ":$it" }.orEmpty()
    }

    private fun isThisPhone(host: String): Boolean =
        host == "localhost" || host.endsWith(".localhost") || host == "[::1]" || readIPv4(host)?.let { it[0].toInt() == 127 } == true
}
