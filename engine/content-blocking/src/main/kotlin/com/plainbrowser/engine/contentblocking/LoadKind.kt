package com.plainbrowser.engine.contentblocking

/** What is loaded, for the rules. The order is the library's (rust/blocker/src/engines.rs, `Kind`). */
enum class LoadKind {
    /** A page that a person opens: the document of the tab. */
    PAGE,
    FRAME, SCRIPT, STYLE, IMAGE, FONT, MEDIA, FETCH, PING, WEB_SOCKET, OBJECT, OTHER,

    /** Nobody said. Only a rule for every type of load decides. */
    UNKNOWN,

    /** Nobody said, and its method leaves these two: a rule for either stops it, an exception for either frees it. What may be a beacon is stopped only as a fetch. */
    SCRIPT_OR_FETCH, FETCH_OR_PING;

    companion object {
        /**
         * WebView names no type. `Sec-Fetch-Dest` would say it, and it is asked first. But WebView 159 sends that header to the site and
         * leaves it out of what it shows here (docs/research/blocker-2026-12-28.md). So `Accept` and the address's ending are asked, and what
         * they leave open the method narrows down: only a GET can be a script, and only a POST a beacon.
         */
        fun ofWebView(isForMainFrame: Boolean, method: String, address: String, headers: Map<String, String>): LoadKind {
            if (isForMainFrame) return PAGE
            // What `<a ping>` sends. `sendBeacon` has nothing of its own.
            if (headers.named("Ping-To") != null) return PING
            headers.named("Sec-Fetch-Dest")?.let { return destinations[it.lowercase()] ?: OTHER }
            val accept = headers.named("Accept")?.lowercase().orEmpty()
            return when {
                // No tag and no beacon asks so.
                method != "GET" && method != "POST" -> FETCH
                accept.startsWith("text/html") -> FRAME
                accept.startsWith("text/css") -> STYLE
                accept.startsWith("image/") -> IMAGE
                method == "POST" -> FETCH_OR_PING
                else -> endings[ending(address)] ?: SCRIPT_OR_FETCH
            }
        }

        private val destinations = mapOf(
            "document" to FRAME, "iframe" to FRAME, "frame" to FRAME, "fencedframe" to FRAME,
            "script" to SCRIPT, "worker" to SCRIPT, "sharedworker" to SCRIPT, "serviceworker" to SCRIPT, "audioworklet" to SCRIPT, "paintworklet" to SCRIPT,
            "style" to STYLE, "xslt" to STYLE, "image" to IMAGE, "font" to FONT, "audio" to MEDIA, "video" to MEDIA, "track" to MEDIA,
            "object" to OBJECT, "embed" to OBJECT, "json" to FETCH,
            // fetch(), XMLHttpRequest, EventSource and sendBeacon.
            "empty" to FETCH,
        )

        private val endings = mapOf(
            "js" to SCRIPT, "mjs" to SCRIPT, "css" to STYLE, "woff" to FONT, "woff2" to FONT, "ttf" to FONT, "otf" to FONT,
            "png" to IMAGE, "gif" to IMAGE, "jpg" to IMAGE, "jpeg" to IMAGE, "webp" to IMAGE, "avif" to IMAGE, "svg" to IMAGE, "ico" to IMAGE,
            "mp4" to MEDIA, "webm" to MEDIA, "mp3" to MEDIA, "m4a" to MEDIA, "ogg" to MEDIA,
        )

        private fun ending(address: String): String {
            val path = address.substringBefore('#').substringBefore('?').substringAfter("://").substringAfter('/', "")
            return path.substringAfterLast('.', "").lowercase()
        }
    }
}

internal fun Map<String, String>.named(name: String): String? = this[name] ?: entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

/**
 * The address that a service worker's request comes from, or an empty text. WebView gives such a request to nobody's tab, so the selected tab
 * is never asked. Without an address the load is third-party, and no site's rule or choice counts for it (docs/plan/02, 2.4).
 */
fun workerSource(headers: Map<String, String>): String =
    listOfNotNull(headers.named("Origin"), headers.named("Referer")).firstOrNull { it.startsWith("https://", true) || it.startsWith("http://", true) }.orEmpty()
