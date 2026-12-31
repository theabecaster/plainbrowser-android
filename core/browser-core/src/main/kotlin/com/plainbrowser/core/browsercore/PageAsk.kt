package com.plainbrowser.core.browsercore

/** Who asked for the page that is about to show (ShellUI/BrowserViewController+SidePaneDivider.swift, `givePageItsRoom`). */
enum class PageAsk {
    /**
     * From outside the page on screen: a widget, a shortcut, a notification, New Tab or a search from outside, a new window's page, a link's menu, a
     * toast's Show, a comment's link.
     */
    Outside,

    /**
     * A page link that brought Plain forward from another app. As [Outside], and Messages in every form goes: a side pane on Messages closes too,
     * so no message shows over or beside the link's page. Links tapped inside Plain never ask this.
     */
    LinkFromOutside,

    /** A link or a card in a chat. */
    Chat,

    /** A post's viewer takes the page area beside the chat, or becomes a tab: the viewer is the page, and stays. */
    Post,

    /** Something in the side pane itself: a Find match, a link in its Reader, a History row. */
    Pane,

    /** A page in a split's other pane. */
    OtherPane,

    /** One of this window's tabs another window asked to show, already in its pane: as [Outside], and a split's covered half closes the side pane. */
    RequestedTab,
}

/** How the page that was asked for gets its room. */
sealed interface PageRoom {
    /** A card's zoom into its tab is already putting a page on screen. */
    data object OnItsWay : PageRoom

    /** Back's zoom into a chat's card runs: asked again when it lands. */
    data object AfterTheZoom : PageRoom

    /** What covers the page gives way. */
    data class Given(
        val closesPostViewer: Boolean = false,
        /** Messages over the page goes down as the page comes in, one move. */
        val closesMessages: Boolean = false,
        val sidePane: SidePaneStep = SidePaneStep.Stays,
        /** The page comes out from under the pane and up from a dim. */
        val arrivesFromPane: Boolean = false,
    ) : PageRoom

    sealed interface SidePaneStep {
        data object Stays : SidePaneStep

        data object Closes : SidePaneStep

        /** The divider springs to the rest at [width]. */
        data class Moves(val width: SidePaneWidth) : SidePaneStep

        /** The divider cannot move now: the state changes and the layout draws it. Full Width ends; [width] null keeps the rest the person left. */
        data class Set(val width: SidePaneWidth?) : SidePaneStep
    }
}

object PageAskRules {
    /** A card's zoom that runs now. */
    enum class Zoom { None, IntoTab, BackIntoCard }

    /** The window as a page is asked for. */
    data class State(
        val zoom: Zoom = Zoom.None,
        val showsPostViewer: Boolean = false,
        /** Messages fills the window over the page. */
        val messagesFillsWindow: Boolean = false,
        val sidePaneOpen: Boolean = false,
        val section: SidePaneSection = SidePaneSection.Reader,
        /** The pane has the whole width, was asked to take it, or settles to it: the page must not end covered. */
        val takesOver: Boolean = false,
        /** The width the person left the pane at. */
        val restWidth: SidePaneWidth = SidePaneWidth.Narrow,
        /** `DuoLayout.sidePaneDivider`; null where it cannot be dragged. */
        val divider: SidePaneDividerGeometry? = null,
        /** The divider can move now: the pane's own open or close and a resize hold it. */
        val dividerMoves: Boolean = true,
        /** A split shows, and its second pane has the focus. */
        val secondPaneFocused: Boolean = false,
        val coversSecondPane: Boolean = false,
    )

    fun room(ask: PageAsk, state: State): PageRoom {
        val isPost = ask == PageAsk.Post
        if (!isPost && state.zoom != Zoom.None && !state.showsPostViewer) {
            return if (state.zoom == Zoom.BackIntoCard) PageRoom.AfterTheZoom else PageRoom.OnItsWay
        }
        val room = PageRoom.Given(closesPostViewer = !isPost && state.showsPostViewer, closesMessages = !isPost && state.messagesFillsWindow)
        if (!state.sidePaneOpen) return room
        val showsMessages = state.section == SidePaneSection.Messages
        val closes = when (ask) {
            PageAsk.LinkFromOutside -> showsMessages
            // In a split the pane covers the second page, and with the whole width both: the page would open out of sight.
            PageAsk.OtherPane -> true
            PageAsk.RequestedTab -> state.secondPaneFocused && state.coversSecondPane
            PageAsk.Outside, PageAsk.Chat, PageAsk.Post, PageAsk.Pane -> false
        }
        if (closes) return room.copy(sidePane = PageRoom.SidePaneStep.Closes)
        val fromChat = (ask == PageAsk.Chat || isPost) && showsMessages
        val width = width(state, narrows = fromChat && FixedChoices.messagesLinkNarrowsPane)
        val step = when {
            width == null -> PageRoom.SidePaneStep.Stays
            state.divider != null && state.dividerMoves -> PageRoom.SidePaneStep.Moves(width)
            else -> PageRoom.SidePaneStep.Set(width.takeIf { !state.coversSecondPane })
        }
        return room.copy(sidePane = step, arrivesFromPane = fromChat)
    }

    /** Where Full Width, or the step to Narrow for a chat's page, ends; null: the pane stays as it is. */
    private fun width(state: State, narrows: Boolean): SidePaneWidth? {
        val divider = state.divider
        if (narrows && divider != null && (state.takesOver || divider.rest(state.restWidth).width > SidePaneWidth.Narrow)) {
            return SidePaneWidth.Narrow
        }
        return state.restWidth.takeIf { state.takesOver }
    }
}
