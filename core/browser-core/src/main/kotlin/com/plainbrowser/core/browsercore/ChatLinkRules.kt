package com.plainbrowser.core.browsercore

/**
 * What a tap on a link or a card in a chat opens (docs/plan/03, 2.9.21; iOS: `messagesOpenLink`, `messagesOpenPost` and `openInAppNoticeLink` in
 * ShellUI/Messages). The first row that fits wins.
 */
object ChatLinkRules {
    /** What was tapped, as Messages reads it. */
    enum class Tapped {
        /** A mention card. */
        Mention,

        /** A link, or a card, with the address of a Site Comment. */
        SiteComment,

        /** Any other link in a message. */
        Link,

        /** A post's card. */
        Post,

        /** A post's card whose address the viewer does not load. */
        PostWithoutViewer,
    }

    /** Where the chat stands. */
    enum class Place {
        /** Messages fills the window. */
        Window,
        SidePane,

        /** Held open out of a sticker. */
        Held,
    }

    enum class Opens {
        /** The kept page of the mention, with the comments sheet at that comment. */
        KeptPageAtComment,

        /** The site in a new tab, with its comments open at that comment. Never the viewer, never another app. */
        SiteAtComment,

        /** The app that claims it. */
        App,

        /** A new tab, whose load starts before it shows. */
        NewTab,
        PostViewer,

        /** A new tab that grows out of the card; Back returns into the card. */
        TabFromCard,

        /** A plain new tab beside the side pane. */
        TabBesidePane,
    }

    /**
     * What becomes of the chat.
     *
     * [Closes]: a held chat closes first, then a tab switcher that shows fades away, and only then the page opens. There is no way back into it.
     */
    enum class Chat { StepsAside, Stays, Closes }

    /** @property ask how the page gets its room from what covers it ([PageAskRules]); null: it takes none, or its zoom out of the card makes it */
    data class Answer(val opens: Opens, val chat: Chat, val ask: PageAsk?)

    /** Whether to ask the system for an app that takes the address, before [answer]. */
    fun mayOpenApp(tapped: Tapped, place: Place): Boolean = when (tapped) {
        Tapped.SiteComment -> false
        // In a held chat a card is only its address.
        Tapped.Mention, Tapped.PostWithoutViewer -> place == Place.Held
        Tapped.Link, Tapped.Post -> true
    }

    /** @param appClaims an app takes the address; asked only where [mayOpenApp] */
    fun answer(tapped: Tapped, place: Place, appClaims: Boolean): Answer {
        val claimed = appClaims && mayOpenApp(tapped, place)
        if (place == Place.Held) {
            val opens = when {
                tapped == Tapped.SiteComment -> Opens.SiteAtComment
                claimed -> Opens.App
                else -> Opens.NewTab
            }
            return Answer(opens, Chat.Closes, ask(opens, place))
        }
        val opens = when (tapped) {
            Tapped.Mention -> Opens.KeptPageAtComment
            Tapped.SiteComment -> Opens.SiteAtComment
            Tapped.Link -> if (claimed) Opens.App else Opens.NewTab
            Tapped.Post -> if (claimed) Opens.App else Opens.PostViewer
            Tapped.PostWithoutViewer -> if (place == Place.Window) Opens.TabFromCard else Opens.TabBesidePane
        }
        // The other app comes over Plain, and the viewer over or beside the chat.
        val stays = place == Place.SidePane || opens == Opens.App || opens == Opens.PostViewer
        return Answer(opens, if (stays) Chat.Stays else Chat.StepsAside, ask(opens, place))
    }

    private fun ask(opens: Opens, place: Place): PageAsk? = when (opens) {
        Opens.KeptPageAtComment, Opens.SiteAtComment -> PageAsk.Outside
        Opens.NewTab, Opens.TabBesidePane -> PageAsk.Chat
        Opens.PostViewer -> PageAsk.Post.takeIf { place == Place.SidePane }
        Opens.App, Opens.TabFromCard -> null
    }
}
