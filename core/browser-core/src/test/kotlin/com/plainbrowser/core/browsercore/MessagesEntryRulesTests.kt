package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Test

/**
 * Messages, easy to find (owner, 2026-12-07; docs/state-rules.md, "Messages button"): the bar's own Messages button, and the unread count it
 * shows.
 */
class MessagesEntryRulesTests {
    private fun page(isPrivate: Boolean = false) = ControlRulesTests.page(isPrivate = isPrivate).copy(offersMessages = true)

    private fun start(isPrivate: Boolean = false) = ControlRulesTests.emptyTab(isPrivate = isPrivate).copy(offersMessages = true)

    private val three = MessagesUnread(3)

    /**
     * The bar's Messages button (owner, 2026-12-07: "add the messages button to the side bar and equivalent in other screens"): wherever the
     * app has Messages, in every bar and resting state, private tabs too.
     */
    @Test fun theBarHasMessagesEverywhere() {
        expect(ControlRules(page()).messagesButton == ControlVisibility.Shown)
        expect(ControlRules(start()).messagesButton == ControlVisibility.Shown, "the start screen too")
        expect(ControlRules(page(isPrivate = true)).messagesButton == ControlVisibility.Shown, "a place, not a page: private too")
        val reader = page().copy(isReaderOpen = true)
        expect(ControlRules(reader).messagesButton == ControlVisibility.Shown)
        val failed = page().copy(condition = PageCondition.Failed)
        expect(ControlRules(failed).messagesButton == ControlVisibility.Shown)
        val top = page().copy(usesTopBar = true)
        expect(ControlRules(top).messagesButton == ControlVisibility.Shown)
        val skinny = top.copy(sideTabs = true)
        expect(ControlRules(skinny).messagesButton == ControlVisibility.Shown, "the skinny bar keeps it")
        val vertical = page().copy(usesVerticalBar = true)
        expect(ControlRules(vertical).messagesButton == ControlVisibility.Shown)
    }

    /** The other ways in are gone: the pill's glyph, More's dot, the page sheet's chip (the shell), the start screen's shortcut. */
    @Test fun theOtherWaysInAreGone() {
        expect(ControlRules(page()).pillMessages(three) == PillMessagesFace.Hidden)
        expect(!ControlRules(page()).moreShowsUnread(three))
        expect(!ControlRules(start()).startShortcuts.contains(StartShortcut.Messages))
    }

    @Test fun withoutMessagesNothingShows() {
        val state = page().copy(offersMessages = false)
        expect(ControlRules(state).messagesButton == ControlVisibility.Hidden)
    }

    /** Selected while Messages is on screen: the side pane's section, or its full-screen surface. */
    @Test fun theButtonIsSelectedWhileMessagesIsOnScreen() {
        val pane = page().copy(usesTopBar = true, canShowSidePane = true, isSidePaneOpen = true, isMessagesInPane = true)
        expect(ControlRules(pane).messagesButtonSelected)
        val surface = page().copy(usesVerticalBar = true, isMessagesSurfaceOpen = true)
        expect(ControlRules(surface).messagesButtonSelected)
        expect(!ControlRules(page()).messagesButtonSelected)
    }

    /**
     * Messages filling the window beside the Duo's vertical bar rests the page's buttons: one that works is dim in its place, a dim one stays
     * dim, a hidden one hidden. Messages stays on.
     */
    @Test fun thePagesButtonsRestBesideMessages() {
        var state = page().copy(usesVerticalBar = true, canGoBack = true)
        val page = ControlRules(state)
        expect(!page.barRestsForMessages)
        expect(page.resting(page.back) == ControlVisibility.Shown)
        expect(page.resting(page.forward) == ControlVisibility.Dimmed)

        state = state.copy(isMessagesSurfaceOpen = true)
        val rules = ControlRules(state)
        expect(rules.barRestsForMessages)
        for (rule in listOf(rules.back, rules.tabsButton, rules.newTab, rules.more)) {
            expect(rule == ControlVisibility.Shown, "its own rule is as on the page")
            expect(rules.resting(rule) == ControlVisibility.Dimmed)
        }
        expect(rules.resting(rules.forward) == ControlVisibility.Dimmed)
        expect(rules.resting(ControlVisibility.Hidden) == ControlVisibility.Hidden, "nothing comes in: the bar keeps its shape")
        expect(rules.messagesButton == ControlVisibility.Shown)
        expect(rules.messagesButtonSelected)
    }

    /**
     * Unfolded, Messages is the side pane's, at Full Width too: the top bar's buttons work. On a phone the surface hides the bar, so nothing
     * rests there either.
     */
    @Test fun onlyTheVerticalBarRestsForMessages() {
        val open = page().copy(usesTopBar = true, canShowSidePane = true, isSidePaneOpen = true, isMessagesInPane = true)
        expect(!ControlRules(open).barRestsForMessages)
        expect(ControlRules(open).resting(ControlVisibility.Shown) == ControlVisibility.Shown)
        val phone = page().copy(isMessagesSurfaceOpen = true)
        expect(!ControlRules(phone).barRestsForMessages)
    }

    /** The start screen's shortcuts, without Messages: the bar's button is there. */
    @Test fun theStartScreenHasNoMessagesShortcut() {
        var state = start()
        expect(ControlRules(state).startShortcuts == listOf(StartShortcut.PrivateTab))
        state = state.copy(hasClosed = true, hasArchived = true, offersImport = true)
        val all = listOf(StartShortcut.PrivateTab, StartShortcut.ReopenClosedTab, StartShortcut.ArchivedTabs, StartShortcut.ImportData)
        expect(ControlRules(state).startShortcuts == all)
        expect(ControlRules(start(isPrivate = true)).startShortcuts == listOf(StartShortcut.RegularTab))
    }

    /**
     * A narrow phone's bar (the SE, the mini) has no Forward: Back, the pill, Messages, Tabs and More fill it. Elsewhere Forward keeps its
     * place.
     */
    @Test fun forwardLeavesANarrowPhonesBar() {
        val narrow = page().copy(isNarrowWindow = true, canGoBack = true, canGoForward = true)
        expect(!ControlRules(narrow).forwardInPhoneBar, "Back has the place; Forward is in its long press")
        expect(ControlRules(narrow).forward == ControlVisibility.Shown, "still somewhere forward: the page sheet's row has it")
        // Nowhere back: Forward takes Back's place.
        val first = narrow.copy(canGoBack = false)
        expect(ControlRules(first).forwardInPhoneBar)
        expect(ControlRules(first).back == ControlVisibility.Hidden)
        val wide = narrow.copy(isNarrowWindow = false)
        expect(ControlRules(wide).forwardInPhoneBar)
        val top = narrow.copy(usesTopBar = true)
        expect(ControlRules(top).forwardInPhoneBar, "only the phone bar")
    }

    @Test fun theUnreadCountReadsAsTheBadgeAndTheWords() {
        expect(!MessagesUnread.none.showsDot)
        expect(MessagesUnread.none.badge == null)
        expect(MessagesUnread.none.spoken == null)
        expect(MessagesUnread(-2) == MessagesUnread.none, "never below zero")
        val three = MessagesUnread(3)
        expect(three.showsDot)
        expect(three.badge == "3")
        expect(english(three.spoken) == "3 unread")
        expect(english(three.spokenOnMore) == "3 unread messages")
        expect(MessagesUnread(99).badge == "99")
        expect(MessagesUnread(100).badge == "99+")
        expect(english(MessagesUnread(100).spoken) == "100 unread", "TalkBack says the real count")
    }
}
