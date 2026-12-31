package com.plainbrowser.engine.web

/**
 * Whether the load under way is the one that the last link of the page, or the app, began: only its redirects are offered to apps (docs/plan/02, WE-041). A form that the
 * page sends is announced by nobody. The engine may tell of the start of a load only after its first redirects, and then with the address they lead to (seen on WebView 149).
 * Main thread.
 *
 * @param N a navigation of the engine
 */
class LeadingLoad<N : Any> {
    private var own: N? = null

    /** A link of whose start nothing was told, and where it was sent on to since. */
    private val link = hashSetOf<String>()

    /** The app has asked, and the engine has not begun. */
    private var isAsked = false

    /** Set out, and nobody has said why. */
    private var unnamed: Pair<N, String>? = null

    /** A server sends a load on to [address]. @return it is the one that the link or the app began */
    fun isSentOn(address: String): Boolean {
        if (link.isNotEmpty()) link += address
        return own != null || isAsked || link.isNotEmpty()
    }

    /** The app loads a page, now: until then a redirect is one of the load before. */
    fun asked() {
        over()
        isAsked = true
    }

    /** The page leads to [address]. The engine may say so before the way has begun, or after. */
    fun leads(address: String) {
        val begun = unnamed?.takeIf { it.second == address }?.first
        over()
        if (begun != null) own = begun else link += address
    }

    fun started(navigation: N, address: String, isByApp: Boolean) {
        val isOwn = isByApp && isAsked || address in link
        over()
        if (isOwn) own = navigation else if (!isByApp) unnamed = navigation to address
    }

    /** It came to a page, or to nothing. */
    fun ended(navigation: N) {
        if (navigation === own) own = null
        if (navigation === unnamed?.first) unnamed = null
    }

    /** Something else is wanted. */
    fun over() {
        own = null
        link.clear()
        isAsked = false
        unnamed = null
    }
}
