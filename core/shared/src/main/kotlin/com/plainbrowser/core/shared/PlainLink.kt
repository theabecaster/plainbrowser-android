package com.plainbrowser.core.shared

import com.plainbrowser.core.browsercore.uuidOrNull
import java.util.regex.Pattern

/**
 * The `plainbrowser:` links that the widget, tiles and fixed shortcuts use to reach the app, and the reverse: a link the app receives turned back
 * into a command. A plain `http` or `https` link is an open.
 *
 * Any app can send these links, so they are read as hostile. Each one does only what a tap in Plain does (open a page, a tab, the search field,
 * Messages or a chat), so that is safe. Nothing here logs a link or puts it in an exception.
 *
 * [flavorScheme] is the scheme this build registers. [isDebugBuild] is the app's own `BuildConfig.DEBUG`.
 */
class PlainLink(flavorScheme: String?, private val hostNames: HostNames, private val isDebugBuild: Boolean = false) {
    /** `plainbrowser`, or `plainbrowser.dev` in Plain Dev, so a Plain Dev widget never opens the other app, or the reverse. */
    val scheme: String = flavorScheme?.lowercase()?.takeIf { it.startsWith(DEFAULT_SCHEME) } ?: DEFAULT_SCHEME

    /** The link for [command], or null for a command that only a row of Plain's own can ask for ([PlainRow]): it is never written as a link. */
    fun link(command: PlainCommand): String? = when (command) {
        PlainCommand.FocusSearch -> "$scheme://search"
        is PlainCommand.Search -> "$scheme://search?q=${LinkText.encodedValue(command.text)}"
        is PlainCommand.Open -> "$scheme://open?url=${LinkText.encodedValue(command.url)}"
        PlainCommand.NewTab -> "$scheme://new-tab"
        PlainCommand.NewPrivateTab -> "$scheme://private-tab"
        PlainCommand.ShowTabs -> "$scheme://tabs"
        is PlainCommand.OpenChat -> if (command.countdownKey != null) null else buildString {
            append(scheme).append("://chat?c=").append(LinkText.encodedValue(command.conversationID))
            command.messageID?.let { append("&m=").append(LinkText.encodedValue(it)) }
            command.accountTag?.let { append("&a=").append(LinkText.encodedValue(it)) }
        }
        PlainCommand.OpenMessages -> "$scheme://messages"
        is PlainCommand.OpenChatByRef, is PlainCommand.OpenRequests, is PlainCommand.OpenNotices, is PlainCommand.OpenSite,
        is PlainCommand.OpenCommentThread -> null
    }

    /** The command [link] stands for, or null when it is neither a Plain link nor a web page. */
    fun command(link: String): PlainCommand? {
        val parts = LinkText.parse(link, hostNames) ?: return null
        // A plain web link comes from another app (Plain is the default browser).
        if (parts.isWebPage) return PlainCommand.Open(parts.text, LinkOrigin.OtherApp)
        if (!parts.scheme.equals(scheme, ignoreCase = true)) return null
        return when (parts.host?.lowercase()) {
            "search" -> {
                val words = parts.value("q").orEmpty().trim(::isTrimmed)
                if (words.isEmpty()) PlainCommand.FocusSearch else PlainCommand.Search(words)
            }
            "open" -> open(parts)
            "new-tab" -> PlainCommand.NewTab
            "private-tab" -> PlainCommand.NewPrivateTab
            "tabs" -> PlainCommand.ShowTabs
            "chat" -> chat(parts)
            "messages" -> PlainCommand.OpenMessages
            else -> null
        }
    }

    /** Only web pages: a Plain link never opens another scheme. */
    private fun open(parts: LinkText): PlainCommand? {
        val page = LinkText.parse(parts.value("url") ?: return null, hostNames) ?: return null
        if (!page.isWebPage) return null
        // Tests reach the way of a link from another app like this.
        val from = if (isDebugBuild && parts.value("from") == "app") LinkOrigin.OtherApp else LinkOrigin.System
        return PlainCommand.Open(page.text, from)
    }

    private fun chat(parts: LinkText): PlainCommand? {
        val conversation = parts.value("c")?.takeIf(::isID) ?: return null
        // A tag of any other shape is no tag, so the chat never opens on an account it was not checked against.
        val tag = parts.value("a")
        if (parts.isUnreadable("a") || tag != null && !isTag(tag)) return PlainCommand.OpenMessages
        if (!parts.has("m")) return PlainCommand.OpenChat(conversation, null, tag)
        val message = parts.value("m")?.takeIf(::isID) ?: return null
        return PlainCommand.OpenChat(conversation, message, tag)
    }

    private fun isID(text: String) = uuidOrNull(text) != null

    /** 1 to 64 characters, each a letter, a digit, `-` or `_`, as Swift sees characters: a letter in any script, with its accents. */
    private fun isTag(text: String): Boolean {
        val characters = character.matcher(text)
        var count = 0
        while (characters.find()) {
            if (++count > PlainRow.TAG_LENGTH) return false
            val first = text.codePointAt(characters.start())
            if (!isLetterOrNumber(first) && characters.group() != "-" && characters.group() != "_") return false
        }
        return count > 0
    }

    private fun isLetterOrNumber(point: Int) = Character.isAlphabetic(point) || when (Character.getType(point).toByte()) {
        Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER -> true
        else -> false
    }

    /** What Foundation trims as white space and line ends: Unicode's, and the space without a width. */
    private fun isTrimmed(c: Char) = c in '\u0009'..'\u000D' || c == '\u0085' || c == '\u200B' || Character.isSpaceChar(c)

    private companion object {
        const val DEFAULT_SCHEME = "plainbrowser"
        val character: Pattern = Pattern.compile("\\X")
    }
}
