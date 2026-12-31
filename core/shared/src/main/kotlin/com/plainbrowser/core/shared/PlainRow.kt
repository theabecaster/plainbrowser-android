package com.plainbrowser.core.shared

import com.plainbrowser.core.browsercore.uuidOrNull

/**
 * The addresses behind the taps on Plain's own rows, cards and chat shortcuts (docs/plan/01, 2.3; docs/plan/05, 2.24 owns the kinds):
 *
 * `plain-row://<account tag>/<account generation>/<operation>/<kind>/<field>/<field>`
 *
 * Only Plain can send one, through an entry that no other app can start. It is read as strictly as a link from outside all the same: whatever is
 * not exactly this form opens the Messages list, because a tap never does nothing.
 */
object PlainRow {
    const val SCHEME = "plain-row"

    /** The operation of a tap. A reply or an answer has another one and belongs to its receiver, never to a window. */
    const val OPEN = "open"

    private const val START = "$SCHEME://"
    private const val PARTS = 6

    /** The command of a tap on [address], or null when it is no address of a row at all. The tag is compared later, right before anything opens. */
    fun parse(address: String): PlainCommand? {
        if (!address.startsWith("$SCHEME:", ignoreCase = true)) return null
        return command(address) ?: PlainCommand.OpenMessages
    }

    private fun command(address: String): PlainCommand? {
        if (!address.startsWith(START, ignoreCase = true)) return null
        val parts = address.substring(START.length).split('/', limit = PARTS + 1)
        if (parts.size != PARTS) return null
        val tag = parts[0]
        if (tag.length > TAG_LENGTH || !isBase64URL(tag)) return null
        val (generation, operation, kind, first, second) = parts.drop(1).map { decoded(it) ?: return null }
        if (!isGeneration(generation) || operation != OPEN) return null
        return when (kind) {
            "chat" -> if (second.isEmpty() || isID(second)) chat(first, second.ifEmpty { null }, null, tag) else null
            "countdown" -> if (isShortID(second)) chat(first, null, second, tag) else null
            "request" -> if (isShortID(first) && second.isEmpty()) PlainCommand.OpenRequests(first, tag) else null
            "notices" -> if (first.isEmpty() && second.isEmpty()) PlainCommand.OpenNotices(tag) else null
            "site" -> if (isHostKey(first) && second.isEmpty()) PlainCommand.OpenSite(first, tag) else null
            "thread" -> if (isID(first) && isID(second)) PlainCommand.OpenCommentThread(first, second, tag) else null
            "shortcut" -> if (isID(first) && second.isEmpty()) PlainCommand.OpenChat(first, accountTag = tag) else null
            else -> null
        }
    }

    /** A chat is named by its id or by the name a push gives it. Their lengths differ, so one is never taken for the other. */
    private fun chat(name: String, message: String?, countdown: String?, tag: String): PlainCommand? = when {
        isID(name) -> PlainCommand.OpenChat(name, message, tag, countdown)
        isShortID(name) -> PlainCommand.OpenChatByRef(name, message, countdown, tag)
        else -> null
    }

    /** A part without its percent escapes, or null when one is broken. Bytes become characters one by one: no field has any outside ASCII. */
    private fun decoded(part: String): String? {
        val out = StringBuilder(part.length)
        var at = 0
        while (at < part.length) {
            var c = part[at++]
            if (c == '%') {
                c = LinkText.escapedByte(part, at - 1).also { if (it < 0) return null }.toChar()
                at += 2
            }
            out.append(c)
        }
        return out.toString()
    }

    private fun isID(text: String) = uuidOrNull(text) != null

    /** 16 bytes in base64url: the name of a chat in a push, and a countdown's key. */
    private fun isShortID(text: String) = text.length == 22 && isBase64URL(text)

    private fun isBase64URL(text: String) = text.isNotEmpty() && text.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_' }

    /** A count that fits 64 bits, written the one way there is. */
    private fun isGeneration(text: String) = text.toULongOrNull()?.toString() == text

    /** The form of a site's key. Whether the site can have comments is asked when they open. */
    private fun isHostKey(text: String): Boolean {
        if (text.length > 253) return false
        val labels = text.split('.')
        return labels.size >= 2 && labels.all { label ->
            label.length in 1..63 && !label.startsWith('-') && !label.endsWith('-') && label.all { it in 'a'..'z' || it in '0'..'9' || it == '-' }
        }
    }

    /** The longest account tag, in a link too. */
    internal const val TAG_LENGTH = 64
}
