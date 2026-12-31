package com.plainbrowser.core.browsercore

import java.util.UUID

// System Back (docs/plan/03, 2.1 item 4). The iPhone has no such rule: there every surface has its own button, swipe or Escape. Android has one
// Back for all, so the order is decided here. The rows of the page (16 to 21) are the iPhone's `performBack` and `postBackToConversation`.

/** Where Messages is. */
enum class MessagesPlace { Window, SidePane }

/** What Back does. In the order of the plan's table; no step means that Back is the system's. */
enum class BackStep {
    /** Its safe answer, the same as Cancel or Go Back. */
    AnswerDialogSafely,
    CloseMenu,
    SheetPageBack,
    CloseSheet,
    LeaveFullScreen,
    /** Ends the launch splash at once, and does nothing else. */
    EndSplash,
    IntroPageBack,
    UpdateIntroPageBack,
    CloseUpdateIntro,
    /** The chat held open out of a sticker goes back into the card and leaves. */
    ReturnToSticker,
    CloseSearch,
    /** Nothing new is hidden. */
    CancelHideItems,
    /** The bars come back; frameless stays on. */
    CloseFind,
    CloseSidebar,
    /** Fades back to what the switcher was opened over: the page, or Messages. */
    CloseGallery,
    ClosePhoto,
    CloseMessageMenu,
    /** A post that is still zooming in turns round, and the page that had begun to load goes. */
    TurnPostViewerRound,
    PostViewerToPost,
    PostViewerPageBack,
    ClosePostViewer,
    ChatInfoPageBack,
    CloseChatInfo,
    ChatToList,
    CloseMessages,
    /** History or Find in the side pane, one screen back inside itself. */
    SidePanePageBack,
    CloseReader,
    PageBack,
    /** Closes a source opened from a summary, and the summary returns. */
    ReturnToSummary,
    /** The full site of a post goes, and the post's frame comes back. */
    ReturnToPostFrame,
    /** A post tab that a chat opened returns into its card. */
    ReturnToChat,
    /** Closes a child tab, and its opener returns. */
    ReturnToOpener,
}

/** What shows under the page while a finger holds a predictive Back. */
enum class BackUnderlay {
    /** The picture of what the tab or the viewer showed before. */
    PreviousPage,
    ChatList,
    ChatCard,
    Summary,
    Opener,
}

/** A surface with pages of its own: a sheet, an intro, Chat Info, a section of the side pane. */
data class BackPages(
    /** Of this opening: the same sheet opened again has another one. */
    val id: UUID,
    /** How deep the page on screen is, from 0. */
    val page: Int = 0,
    /** Goes up with every change of the page on screen, also to another one just as deep. */
    val moves: Long = 0,
)

/**
 * What a window shows, as Back sees it. A new one is an empty window, where Back is the system's.
 *
 * What can close has an id, new at every opening, so that a gesture never closes the next one of its kind ([BackRules.stillHolds]).
 */
data class BackState(
    /** The shield of locked private tabs. */
    val isPrivateShieldUp: Boolean = false,
    /** The permission, certificate, sign-in or page dialog on screen. */
    val dialog: UUID? = null,
    /** The Plain menu, question sheet or large label on screen. */
    val menu: UUID? = null,
    val sheet: BackPages? = null,
    /** What a page shows in full screen. */
    val fullScreen: UUID? = null,
    val splash: UUID? = null,
    val intro: BackPages? = null,
    val updateIntro: BackPages? = null,
    /** The chat held open out of a sticker. */
    val stickerChat: UUID? = null,
    /** The search sheet or the open address field. */
    val search: UUID? = null,
    val hideItems: UUID? = null,
    val find: UUID? = null,
    /** The sidebar as a drawer over the bar. A docked or floating one has no step. */
    val sidebarDrawer: UUID? = null,
    val gallery: UUID? = null,
    val messages: Messages? = null,
    /** The last touch or key went to the side pane, not to the page. */
    val sidePaneHasFocus: Boolean = false,
    /** History or Find, when it is the side pane's section. */
    val sidePaneSection: BackPages? = null,
    /** The picture in the photo viewer: another one with every swipe, because it closes into its place in the chat. */
    val photo: UUID? = null,
    /** A menu or the reactions card over a message. */
    val messageMenu: UUID? = null,
    val postViewer: PostViewer? = null,
    val chatInfo: BackPages? = null,
    /** The chat on screen; null in the list. */
    val chat: String? = null,
    val tab: TabID? = null,
    /** Goes up with every navigation that commits in [tab], and when a post's frame comes or goes there. */
    val navigation: Long = 0,
    /** The article open in Reader. */
    val reader: UUID? = null,
    /** The tab has a page before this one. A post's frame shown over a page is the newest entry there. */
    val canGoBack: Boolean = false,
    // Where a tab goes from its first page.
    val returnsToSummary: UUID? = null,
    /** The post whose frame comes back. */
    val returnsToPostFrame: String? = null,
    /** The chat whose card the tab goes back into. */
    val returnsToChat: String? = null,
    /** The tab it was opened from, while that is open. */
    val returnsToOpener: TabID? = null,
    /** Goes up with every fold and resize of the window. */
    val layout: Long = 0,
) {
    override fun toString() = "BackState"

    data class Messages(val id: UUID, val place: MessagesPlace)

    /** The post viewer, while it opens or shows. */
    data class PostViewer(
        /** Its own tab, which is in no window's list. Each post that opens has a new one. */
        val tab: TabID,
        /** Goes up with every navigation that commits in [tab]. */
        val navigation: Long = 0,
        /** In the page area beside the side pane, over the page: its step comes whichever side was touched last. */
        val isInPageArea: Boolean = false,
        val isOpening: Boolean = false,
        /** It went on from the post to the full site. */
        val returnsToPost: Boolean = false,
        val canGoBack: Boolean = false,
    )
}

/** What a predictive Back began on ([BackRules.stillHolds]). */
data class BackGesture(
    val step: BackStep,
    /** What [step] acts on: the sheet, menu, chat, tab or viewer's tab. */
    val thing: Any?,
    /** Where the thing itself stands: the page number of a surface, and its moves or the viewer's own navigations. */
    val page: Int,
    val moves: Long,
    /** Where [step] leads, when that is another thing: the opener, the summary, the chat of the card. */
    val goesTo: Any?,
    /** The tab's navigation and the window's layout at that moment. */
    val navigation: Long,
    val layout: Long,
) {
    override fun toString() = "BackGesture"
}

/** The one order of Back: the first row of the table that is on screen wins. */
object BackRules {
    /**
     * The next step, or null when Back is the system's: then every callback is off. Null is also the answer of a surface that keeps Back for the
     * system (the shield, the intro's first page), whatever is under it. The keyboard takes the first Back by itself, before all of this.
     */
    fun next(state: BackState): BackStep? = when {
        // The system goes home. Back never opens the lock.
        state.isPrivateShieldUp -> null
        state.dialog != null -> BackStep.AnswerDialogSafely
        state.menu != null -> BackStep.CloseMenu
        state.sheet != null -> if (state.sheet.page > 0) BackStep.SheetPageBack else BackStep.CloseSheet
        state.fullScreen != null -> BackStep.LeaveFullScreen
        state.splash != null -> BackStep.EndSplash
        // On its first page the system goes home, and the intro is still due.
        state.intro != null -> if (state.intro.page > 0) BackStep.IntroPageBack else null
        state.updateIntro != null -> if (state.updateIntro.page > 0) BackStep.UpdateIntroPageBack else BackStep.CloseUpdateIntro
        state.stickerChat != null -> BackStep.ReturnToSticker
        state.search != null -> BackStep.CloseSearch
        state.hideItems != null -> BackStep.CancelHideItems
        state.find != null -> BackStep.CloseFind
        state.sidebarDrawer != null -> BackStep.CloseSidebar
        state.gallery != null -> BackStep.CloseGallery
        else -> besideThePage(state) ?: pageStep(state)
    }

    /** Messages, a post over the page and the side pane's other sections: row 15. */
    private fun besideThePage(state: BackState): BackStep? {
        val place = state.messages?.place
        val fillsWindow = place == MessagesPlace.Window
        val hasBack = fillsWindow || (place == MessagesPlace.SidePane && state.sidePaneHasFocus)
        if (hasBack && state.photo != null) return BackStep.ClosePhoto
        if (hasBack && state.messageMenu != null) return BackStep.CloseMessageMenu
        if (state.postViewer != null && (hasBack || state.postViewer.isInPageArea)) return step(state.postViewer)
        return when {
            !hasBack -> if (state.sidePaneHasFocus && (state.sidePaneSection?.page ?: 0) > 0) BackStep.SidePanePageBack else null
            state.chatInfo != null -> if (state.chatInfo.page > 0) BackStep.ChatInfoPageBack else BackStep.CloseChatInfo
            state.chat != null -> BackStep.ChatToList
            // In the pane the list has no step, so the page's rows follow.
            else -> if (fillsWindow) BackStep.CloseMessages else null
        }
    }

    private fun step(viewer: BackState.PostViewer): BackStep = when {
        viewer.isOpening -> BackStep.TurnPostViewerRound
        viewer.returnsToPost -> BackStep.PostViewerToPost
        viewer.canGoBack -> BackStep.PostViewerPageBack
        else -> BackStep.ClosePostViewer
    }

    /** The rows of the page alone: what the bar's Back button does. It is on ([ChromeState.canGoBack]) when there is one. */
    fun pageStep(state: BackState): BackStep? = when {
        state.reader != null -> BackStep.CloseReader
        state.canGoBack -> BackStep.PageBack
        state.returnsToSummary != null -> BackStep.ReturnToSummary
        state.returnsToPostFrame != null -> BackStep.ReturnToPostFrame
        state.returnsToChat != null -> BackStep.ReturnToChat
        state.returnsToOpener != null -> BackStep.ReturnToOpener
        else -> null
    }

    /** What shows under the finger; null when the surface has a motion of its own. A private picture shows only while the window shows private. */
    fun underlay(step: BackStep, pictureIsPrivate: Boolean = false, windowShowsPrivate: Boolean = false): BackUnderlay? = when {
        pictureIsPrivate && !windowShowsPrivate -> null
        else -> when (step) {
            BackStep.PageBack, BackStep.PostViewerPageBack, BackStep.PostViewerToPost, BackStep.ReturnToPostFrame -> BackUnderlay.PreviousPage
            BackStep.ChatToList -> BackUnderlay.ChatList
            BackStep.ClosePostViewer, BackStep.ReturnToChat -> BackUnderlay.ChatCard
            BackStep.ReturnToSummary -> BackUnderlay.Summary
            BackStep.ReturnToOpener -> BackUnderlay.Opener
            else -> null
        }
    }

    /** A finger begins a predictive Back; null when it is the system's. */
    fun begin(state: BackState): BackGesture? = next(state)?.let {
        BackGesture(it, thing(it, state), page(it, state), moves(it, state), goesTo(it, state), state.navigation, state.layout)
    }

    /**
     * The gesture still stands on what it began with. When it does not, it is over: the surface springs back, later progress is ignored and
     * letting go does nothing, so a Back never lands on something the person did not see under the finger. A button or a key has no such time
     * in between and takes [next] of its moment. Asked at every progress event: allocates nothing.
     */
    fun stillHolds(gesture: BackGesture, state: BackState): Boolean = gesture.step == next(state) &&
        gesture.navigation == state.navigation && gesture.layout == state.layout && gesture.thing == thing(gesture.step, state) &&
        gesture.page == page(gesture.step, state) && gesture.moves == moves(gesture.step, state) && gesture.goesTo == goesTo(gesture.step, state)

    private fun thing(step: BackStep, state: BackState): Any? = when (step) {
        BackStep.AnswerDialogSafely -> state.dialog
        BackStep.CloseMenu -> state.menu
        BackStep.LeaveFullScreen -> state.fullScreen
        BackStep.EndSplash -> state.splash
        BackStep.ReturnToSticker -> state.stickerChat
        BackStep.CloseSearch -> state.search
        BackStep.CancelHideItems -> state.hideItems
        BackStep.CloseFind -> state.find
        BackStep.CloseSidebar -> state.sidebarDrawer
        BackStep.CloseGallery -> state.gallery
        BackStep.ClosePhoto -> state.photo
        BackStep.CloseMessageMenu -> state.messageMenu
        BackStep.TurnPostViewerRound, BackStep.PostViewerToPost, BackStep.PostViewerPageBack, BackStep.ClosePostViewer -> state.postViewer?.tab
        BackStep.ChatToList -> state.chat
        BackStep.CloseMessages -> state.messages?.id
        BackStep.CloseReader -> state.reader
        BackStep.PageBack, BackStep.ReturnToSummary, BackStep.ReturnToPostFrame, BackStep.ReturnToChat, BackStep.ReturnToOpener -> state.tab
        BackStep.SheetPageBack, BackStep.CloseSheet, BackStep.IntroPageBack, BackStep.UpdateIntroPageBack, BackStep.CloseUpdateIntro,
        BackStep.ChatInfoPageBack, BackStep.CloseChatInfo, BackStep.SidePanePageBack,
        -> pages(step, state)?.id
    }

    /** The surface whose pages [step] turns or that it closes; null for a step on anything else. */
    private fun pages(step: BackStep, state: BackState): BackPages? = when (step) {
        BackStep.SheetPageBack, BackStep.CloseSheet -> state.sheet
        BackStep.IntroPageBack -> state.intro
        BackStep.UpdateIntroPageBack, BackStep.CloseUpdateIntro -> state.updateIntro
        BackStep.ChatInfoPageBack, BackStep.CloseChatInfo -> state.chatInfo
        BackStep.SidePanePageBack -> state.sidePaneSection
        else -> null
    }

    private fun page(step: BackStep, state: BackState): Int = pages(step, state)?.page ?: 0

    private fun moves(step: BackStep, state: BackState): Long = when (step) {
        BackStep.TurnPostViewerRound, BackStep.PostViewerToPost, BackStep.PostViewerPageBack, BackStep.ClosePostViewer ->
            state.postViewer?.navigation ?: 0
        else -> pages(step, state)?.moves ?: 0
    }

    private fun goesTo(step: BackStep, state: BackState): Any? = when (step) {
        // The card that the post came out of.
        BackStep.TurnPostViewerRound, BackStep.ClosePostViewer -> state.chat
        BackStep.ReturnToSummary -> state.returnsToSummary
        BackStep.ReturnToPostFrame -> state.returnsToPostFrame
        BackStep.ReturnToChat -> state.returnsToChat
        BackStep.ReturnToOpener -> state.returnsToOpener
        else -> null
    }
}

/** The Back of one window, from the finger that begins it to the lift: what it began on is what it does, or it does nothing. Main thread. */
class BackHold {
    private var gesture: BackGesture? = null
    private var isHeld = false

    fun begin(state: BackState) {
        isHeld = true
        gesture = BackRules.begin(state)
    }

    val isOn get() = gesture != null

    /**
     * Something in the window has changed. What the gesture began on must be there without a break: a first moment without it ends the gesture, also when it comes back.
     *
     * @return whether this ended it. That is said once: then the surface goes back, and nothing that the finger still does counts
     */
    fun ends(state: BackState): Boolean {
        val gesture = gesture ?: return false
        if (BackRules.stillHolds(gesture, state)) return false
        this.gesture = null
        return true
    }

    /** @return whether there was something to let go of */
    fun cancel(): Boolean {
        val was = isOn
        isHeld = false
        gesture = null
        return was
    }

    /** The finger lifts, or a button or a key asks, which has no beginning. @return what is to be done; null: nothing */
    fun release(state: BackState): BackStep? {
        val step = if (!isHeld) BackRules.next(state) else if (ends(state)) null else gesture?.step
        val _ = cancel()
        return step
    }
}
