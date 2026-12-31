package com.plainbrowser.engine.webwebview.scripts

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.JsonText
import com.plainbrowser.core.browsercore.popupMaxURLLength
import com.plainbrowser.engine.web.scripts.HeldPopup
import com.plainbrowser.engine.web.scripts.ScriptAnswer

/** What the bridges say to the app (tools/web-scripts/bridge.js and page.js): a letter, the document's token, the rest, apart by line breaks. */
internal sealed interface BridgeWord {
    val token: String

    /** From the anchor with the [key] of the page's world, if a script of ours is there. That one says hello with its key as the token. */
    data class Hello(override val token: String, val key: String?) : BridgeWord
    data class Goodbye(override val token: String) : BridgeWord

    /** The document has a field in which AutoFill could work. */
    data class Field(override val token: String) : BridgeWord

    /** [id] is there when the script waits for an answer. */
    data class Message(override val token: String, val handler: String, val id: Long?, val json: String) : BridgeWord
    /** What the script gave as JSON, or what it says of its failure. */
    data class Answer(override val token: String, val call: Long, val isGood: Boolean, val text: String) : BridgeWord

    /** The page's own word, passed on by the anchor. */
    data class Popup(override val token: String, val url: String, val features: String) : BridgeWord

    companion object {
        /** The words of a document's first moment come together, and the first is its hello. Any other is one, and may be long. */
        fun split(text: String) = if (text.startsWith('h')) text.split('\u0000') else listOf(text)

        /** Null for anything the bridge of that world does not write. The page's world says hello and nothing else. */
        fun read(text: String, isPage: Boolean): BridgeWord? {
            val kind = text.firstOrNull() ?: return null
            if (isPage && kind != 'h') return null
            if (kind == 'p' && text.length > POPUP_LIMIT) return null
            // Only the head is read here. What a script sends is copied once, however long it is.
            val head = 1 + TOKEN_LENGTH
            if (text.length < head) return null
            val token = text.substring(1, head)
            if (!TOKEN.matches(token)) return null
            val isAlone = text.length == head
            if (!isAlone && text[head] != '\n') return null
            fun rest() = text.substring(minOf(head + 1, text.length))
            return when (kind) {
                'h' -> if (isAlone) Hello(token, null) else rest().let { key -> Hello(token, key).takeIf { !isPage && TOKEN.matches(key) } }
                'b' -> Goodbye(token).takeIf { isAlone }
                'f' -> Field(token).takeIf { isAlone }
                'm' -> parts(text, head + 1)?.let { (handler, id, json) -> if (id.isEmpty()) Message(token, handler, null, json) else id.toLongOrNull()?.let { Message(token, handler, it, json) } }
                'a' -> parts(text, head + 1)?.let { (call, state, said) -> call.toLongOrNull()?.let { Answer(token, it, state == "1", if (state == "1") said else textOf(said).orEmpty()) } }
                'p' -> popup(token, rest())
                else -> null
            }
        }

        private fun parts(text: String, from: Int): Triple<String, String, String>? {
            val first = if (from > text.length) -1 else text.indexOf('\n', from)
            val second = if (first < 0) -1 else text.indexOf('\n', first + 1)
            return if (second < 0) null else Triple(text.substring(from, first), text.substring(first + 1, second), text.substring(second + 1))
        }

        /** A short text that stands as JSON. */
        private fun textOf(json: String) = try { JsonText(json, keepsHalves = true).read() as? String } catch (_: IllegalArgumentException) { null }

        private fun popup(token: String, rest: String): Popup? {
            val parts = rest.split('\n')
            if (parts.size != 2) return null
            val (url, features) = parts.map(::textOf)
            return if (url != null && features != null) Popup(token, url, features) else null
        }

        private const val TOKEN_LENGTH = 32
        private val TOKEN = Regex("[0-9a-f]{32}")

        /** The longest true word about a window: every sign of both texts written as six. */
        private val POPUP_LIMIT = 6 * (FixedChoices.popupMaxURLLength + HeldPopup.FEATURES_READ_LIMIT) + 64
    }
}

/**
 * The answer in what `executeJavaScript` gives, without reading it: Chromium writes the value as JSON itself (js_reply_proxy.cc, 159), `null` for
 * nothing too, and an empty text for what it cannot write: a value nested deeper than 200 (base/json, kAbsoluteMaxDepth).
 */
internal fun evaluated(result: String?): ScriptAnswer = when (result) {
    null -> ScriptAnswer.Value("null")
    "" -> ScriptAnswer.Failed(ScriptAnswer.Why.THREW, "the engine cannot write this value")
    else -> ScriptAnswer.Value(result)
}

/** What `__plain.run` gave, whose own answer comes over the listener: null while that is still to come. A text that is no script gives nothing. */
internal fun refusedCall(result: String?): ScriptAnswer.Failed? = when (result) {
    "true" -> null
    // The world belongs to another document by now.
    "false" -> ScriptAnswer.Failed(ScriptAnswer.Why.GONE, "stale")
    else -> ScriptAnswer.Failed(ScriptAnswer.Why.THREW, "no script")
}
