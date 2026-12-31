package com.plainbrowser.engine.web

/**
 * Tells whether a page answered a form. The engine's word of a navigation [N] does not name its method, and only the request does. A form whose server sends on to a page is
 * none: that page was asked for by its address. Main thread.
 */
class FormAnswers<N : Any> {
    private var open: N? = null
    private var address = ""
    private var isSent = false

    fun started(navigation: N, address: String) {
        open = navigation
        this.address = address.substringBefore('#')
        isSent = false
    }

    /** A form went to [address], in the page itself and not in a frame. */
    fun sent(address: String) { if (open != null && address.substringBefore('#') == this.address) isSent = true }

    /** A server sent the load on to a page that is asked for by its address. */
    fun sentOn() { isSent = false }

    fun isAnswer(navigation: N) = isSent && navigation === open
}
