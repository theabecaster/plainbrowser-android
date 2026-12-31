package com.plainbrowser.core.shared

/**
 * Something from outside the window asks Plain to do: a link, a shortcut, a widget or tile tap, a row of a notification, a Handoff. The app turns
 * each into one browser action.
 *
 * [toString] is the command's name alone, so a command in a log or an exception never says which page, chat or words it is about.
 */
sealed class PlainCommand(
    /** The name in the trace, the same as the iPhone's where it has the command. */
    val signpostName: String,
) {
    final override fun toString() = signpostName

    /** The search field, focused, in a new tab. */
    data object FocusSearch : PlainCommand("focusSearch")

    /** Search for the text with the engine chosen in Settings, in a new tab. */
    data class Search(val text: String) : PlainCommand("search")

    /**
     * Open a web page in a new tab. [from] says who asked: a link another app handed Plain is offered to the app that claims it first; one the
     * person asked Plain for never is.
     */
    data class Open(val url: String, val from: LinkOrigin = LinkOrigin.System) : PlainCommand("open")

    data object NewTab : PlainCommand("newTab")

    data object NewPrivateTab : PlainCommand("newPrivateTab")

    /** The tab switcher. */
    data object ShowTabs : PlainCommand("showTabs")

    /**
     * Messages on a conversation, scrolled to [messageID] when given, or to the countdown with [countdownKey], which only a row of Plain's own
     * names ([PlainRow]). With an [accountTag] the chat opens only under that account (two accounts can share a chat), and the list otherwise.
     */
    data class OpenChat(
        val conversationID: String, val messageID: String? = null, val accountTag: String? = null, val countdownKey: String? = null,
    ) : PlainCommand("openChat")

    /** The Messages list. */
    data object OpenMessages : PlainCommand("openMessages")

    // The five that only a row of Plain's own can ask for. On the iPhone the notification's own fields play this part. Each carries the tag of the
    // account it was made under; under another account it opens the Messages list.

    /** The chat behind a push that Plain could not read yet: [ref] is the push's name for it. */
    data class OpenChatByRef(
        val ref: String, val messageID: String?, val countdownKey: String?, val accountTag: String,
    ) : PlainCommand("openChatByRef")

    /** Messages, then Add Friends. */
    data class OpenRequests(val ref: String, val accountTag: String) : PlainCommand("openRequests")

    /** The Passport at Notices. */
    data class OpenNotices(val accountTag: String) : PlainCommand("openNotices")

    /** The comments of the site with this host key. */
    data class OpenSite(val host: String, val accountTag: String) : PlainCommand("openSite")

    /** The thread of the comment whose card is in this message, if the card may still be shown; else the chat. */
    data class OpenCommentThread(
        val conversationID: String, val messageID: String, val accountTag: String,
    ) : PlainCommand("openCommentThread")
}

/** Who asked Plain to open a web page. */
enum class LinkOrigin {
    /** Another app or a notification opened a web link, and Plain is the default browser. */
    OtherApp,

    /** The person asked for Plain: a widget, a shortcut, a tile, Handoff. */
    System,
}
