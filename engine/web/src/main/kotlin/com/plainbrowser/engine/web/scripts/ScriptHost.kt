package com.plainbrowser.engine.web.scripts

import kotlin.time.Duration

/**
 * One document in one frame, as long as it lives. Origin and frame are the engine's word. A new document is another object, also at the same
 * address; a move inside the page (`pushState`, a fragment) keeps it.
 */
class FrameDocument internal constructor(
    /** `https://example.com`, with the port if the address has one. `null` as a text for a sandboxed frame. */
    val origin: String,
    val isMainFrame: Boolean,
    /**
     * Counts the documents of the main frame. Its frames have its number; those that came before the page's own word may have the one before, when the
     * page set out again in that moment. No number means two pages.
     */
    val number: Long,
)

/** What came of a call. A value is JSON; `null` stands for `undefined` too, as WebKit's nil. */
sealed interface ScriptAnswer {
    data class Value(val json: String) : ScriptAnswer
    data class Failed(val why: Why, val told: String = "") : ScriptAnswer

    enum class Why {
        /** The document is no longer there. */
        GONE,

        /** The document has not got that world. */
        NO_WORLD,

        /** The script threw, or its value cannot be written as JSON: one that is nested deeper than 200. */
        THREW,
        LATE,
    }

    val isTrue get() = this is Value && json == "true"
}

/**
 * Plain's scripts in one web view: the twin of WebKit's `WKUserContentController` and of its two ways to call a script. Main thread only.
 * Nothing here reads a page's JSON: it is handed on as text, for whoever wants it to read it elsewhere.
 */
interface ScriptHost {
    /** The page's own document. Null from the moment it goes until the next one has said hello. */
    val mainFrame: FrameDocument?

    /** All of them, the main one first. */
    val documents: List<FrameDocument>

    /** Runs a script as it is, at the top level of that world, and gives its last value (`evaluateJavaScript`). */
    suspend fun evaluate(document: FrameDocument, world: ScriptWorld, script: String, within: Duration): ScriptAnswer

    /**
     * Runs the body of an async function with these arguments (`callAsyncJavaScript`): `null`, `Boolean`, numbers, `String`, lists and maps.
     * Never in the page's world. Without a limit it ends with its document at the latest: that is for a script that waits for a person.
     *
     * Whoever gives up, by the limit or by a cancelled coroutine, hears nothing more; the body may still run, also later. WebView takes no script back that it
     * has got, and WebKit does not either. A body that must not act too late has to look for itself, at what it finds or at an argument.
     */
    suspend fun callAsync(document: FrameDocument, world: ScriptWorld, body: String, arguments: Map<String, Any?>, within: Duration?): ScriptAnswer
}

/** Who hears the scripts of one web view. Main thread. */
interface ScriptMessages {
    /** A script called a handler that answers nothing. It may come right after [ended]: what a script said as its page went, a form that was sent. */
    fun received(document: FrameDocument, handler: String, json: String) {}

    /**
     * A script called a handler that answers: JSON. A failure rejects the script's promise. When the document goes, it is cancelled at its next wait, and
     * its answer is nobody's. So whatever has to happen (something saved) stands before the first wait: that much is done in any case, also
     * right after [ended].
     */
    suspend fun reply(document: FrameDocument, handler: String, json: String): String = throw UnsupportedOperationException(handler)

    /** The browser refused a window that the page wanted to open without a tap. */
    fun heldBack(document: FrameDocument, popup: HeldPopup) {}

    /** The document is there, and calls into its anchor's world are possible. */
    fun began(document: FrameDocument) {}

    /** Whatever was kept for this document goes. */
    fun ended(document: FrameDocument) {}
}
