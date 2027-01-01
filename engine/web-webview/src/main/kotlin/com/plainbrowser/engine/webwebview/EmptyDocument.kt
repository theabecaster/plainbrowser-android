package com.plainbrowser.engine.webwebview

/**
 * The document that a window begins with when a page opens it without an address. The opener may write into it at once, later or never, and no load tells of that: the view
 * draws again, and then the document is asked. Main thread.
 *
 * @param isThere the view has a document. Before that it never answers
 * @param ask runs a script in it
 * @param filled there is something in it, for the first time
 */
internal class EmptyDocument(private val isThere: () -> Boolean, private val ask: (script: String, answer: (String?) -> Unit) -> Unit, private val filled: () -> Unit) {
    var isEmpty = true
        private set
    private var isAsked = false
    private var hasDrawnSince = false

    /** Counts documents: an answer is about the one that was asked. */
    private var number = 0

    /** Another document in its place, and nobody has written into that one. What the last one was asked may stay without an answer. */
    fun isAnother() {
        number++
        isEmpty = true
        isAsked = false
        look()
    }

    fun look() {
        if (!isEmpty || !isThere()) return
        hasDrawnSince = isAsked
        if (isAsked) return
        isAsked = true
        val asked = number
        ask(IS_WRITTEN) { answer ->
            if (number != asked) return@ask
            isAsked = false
            if (answer == "true") {
                isEmpty = false
                filled()
            } else if (hasDrawnSince) look()
        }
    }

    private companion object {
        /** A child, an attribute or a style, or something drawn that the tree does not show, as in a shadow root. */
        const val IS_WRITTEN = "(() => { const root = document.documentElement, body = document.body; return !!(root && body && (body.childNodes.length || body.attributes.length || " +
            "root.attributes.length || document.querySelector('head style, head link')) || performance.getEntriesByName('first-contentful-paint').length) })()"
    }
}
