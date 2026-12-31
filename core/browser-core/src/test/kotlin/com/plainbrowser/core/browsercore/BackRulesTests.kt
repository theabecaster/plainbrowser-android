package com.plainbrowser.core.browsercore

import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The table of system Back (docs/plan/03, 2.1 item 4), row by row. No iPhone twin: its Back is a button on a page, a swipe or Escape elsewhere. */
class BackRulesTests {
    private class Row(val number: Int, val name: String, val step: BackStep?, val on: BackState.() -> BackState)

    private val one = newID()
    private val two = newID()
    private val post = BackState.PostViewer(tab = one)
    private val first = BackPages(one)
    private val second = BackPages(one, page = 1)
    private val window = BackState.Messages(one, MessagesPlace.Window)
    private val pane = BackState.Messages(one, MessagesPlace.SidePane)

    /** The table in its order. Rows with more than one step stand once for each, the first step first. */
    private val table = listOf(
        Row(1, "the shield of locked private tabs", null) { copy(isPrivateShieldUp = true) },
        Row(2, "a dialog", BackStep.AnswerDialogSafely) { copy(dialog = one) },
        Row(3, "a menu", BackStep.CloseMenu) { copy(menu = one) },
        Row(4, "a sheet, one screen in", BackStep.SheetPageBack) { copy(sheet = second) },
        Row(4, "a sheet", BackStep.CloseSheet) { copy(sheet = sheet ?: first) },
        Row(5, "a page in full screen", BackStep.LeaveFullScreen) { copy(fullScreen = one) },
        Row(6, "the splash", BackStep.EndSplash) { copy(splash = one) },
        Row(7, "the intro, second page", BackStep.IntroPageBack) { copy(intro = second) },
        Row(7, "the intro, first page", null) { copy(intro = intro ?: first) },
        Row(8, "an update intro, second page", BackStep.UpdateIntroPageBack) { copy(updateIntro = second) },
        Row(8, "an update intro, first page", BackStep.CloseUpdateIntro) { copy(updateIntro = updateIntro ?: first) },
        Row(9, "the chat out of a sticker", BackStep.ReturnToSticker) { copy(stickerChat = one) },
        Row(10, "the search sheet", BackStep.CloseSearch) { copy(search = one) },
        Row(11, "Hide Items", BackStep.CancelHideItems) { copy(hideItems = one) },
        Row(12, "Find", BackStep.CloseFind) { copy(find = one) },
        Row(13, "the sidebar as a drawer", BackStep.CloseSidebar) { copy(sidebarDrawer = one) },
        Row(14, "the switcher", BackStep.CloseGallery) { copy(gallery = one) },
        Row(15, "a photo", BackStep.ClosePhoto) { inWindow().copy(photo = one) },
        Row(15, "a message's menu", BackStep.CloseMessageMenu) { inWindow().copy(messageMenu = one) },
        Row(15, "a post zooming in", BackStep.TurnPostViewerRound) { inWindow().with { copy(isOpening = true) } },
        Row(15, "a post's full site", BackStep.PostViewerToPost) { inWindow().with { copy(returnsToPost = true) } },
        Row(15, "a post's page with a history", BackStep.PostViewerPageBack) { inWindow().with { copy(canGoBack = true) } },
        Row(15, "a post", BackStep.ClosePostViewer) { inWindow().with { this } },
        Row(15, "Chat Info, one page in", BackStep.ChatInfoPageBack) { inWindow().copy(chatInfo = second) },
        Row(15, "Chat Info", BackStep.CloseChatInfo) { inWindow().copy(chatInfo = chatInfo ?: first) },
        Row(15, "a chat", BackStep.ChatToList) { inWindow().copy(chat = "c") },
        Row(15, "the chat list", BackStep.CloseMessages) { inWindow() },
        Row(16, "Reader", BackStep.CloseReader) { copy(reader = one) },
        Row(17, "a page with a history", BackStep.PageBack) { copy(canGoBack = true) },
        Row(18, "a summary's source", BackStep.ReturnToSummary) { copy(returnsToSummary = one) },
        Row(19, "a post's full site in a tab", BackStep.ReturnToPostFrame) { copy(returnsToPostFrame = "p") },
        Row(20, "a chat's post in a tab", BackStep.ReturnToChat) { copy(returnsToChat = "c") },
        Row(21, "a child tab", BackStep.ReturnToOpener) { copy(returnsToOpener = one) },
    )

    private fun BackState.inWindow() = copy(messages = window)
    private fun BackState.with(change: BackState.PostViewer.() -> BackState.PostViewer) = copy(postViewer = (postViewer ?: post).change())
    private val page = BackState(tab = two, navigation = 7)

    @Test fun nothingOnScreenIsTheSystems() {
        assertEquals(null, BackRules.next(BackState()))
        assertEquals(null, BackRules.next(page))
    }

    @Test fun everyRowAlone() {
        for (row in table) assertEquals(row.step, BackRules.next(row.on(page)), row.name)
        assertEquals((1..21).toList(), table.map { it.number }.distinct())
        assertEquals(BackStep.entries.toSet() - BackStep.SidePanePageBack, table.mapNotNull { it.step }.toSet(), "a step of no row")
    }

    /** Each pair of neighbours together, and every other pair too. */
    @Test fun theUpperRowWins() {
        for ((at, upper) in table.withIndex()) {
            for (lower in table.drop(at + 1)) assertEquals(upper.step, BackRules.next(upper.on(lower.on(page))), "${upper.name} over ${lower.name}")
        }
    }

    /** Everything on, then one row less at a time from the top. */
    @Test fun everythingBelowIsOn() {
        for (at in table.indices) {
            val state = table.drop(at).foldRight(page) { row, state -> row.on(state) }
            assertEquals(table[at].step, BackRules.next(state), table[at].name)
        }
    }

    /** The first page of the intro: the system goes home and the intro is still due, whatever is under it. Never a step of the page's. */
    @Test fun theSystemsRowsKeepWhatIsUnderThem() {
        val under = page.copy(canGoBack = true, search = one)
        assertEquals(null, BackRules.next(under.copy(intro = first)))
        assertEquals(null, BackRules.next(under.copy(isPrivateShieldUp = true, dialog = one)))
        assertEquals(BackStep.CloseUpdateIntro, BackRules.next(under.copy(updateIntro = first)))
    }

    /** Beside the page, the side touched last has the next Back. */
    @Test fun theSidePaneAndThePage() {
        val beside = page.copy(messages = pane, chat = "c", canGoBack = true)
        assertEquals(BackStep.PageBack, BackRules.next(beside), "the page was touched last")
        val touched = beside.copy(sidePaneHasFocus = true)
        assertEquals(BackStep.ChatToList, BackRules.next(touched))
        assertEquals(BackStep.CloseChatInfo, BackRules.next(touched.copy(chatInfo = first)))
        assertEquals(BackStep.ClosePhoto, BackRules.next(touched.copy(photo = one)))
        assertEquals(BackStep.PageBack, BackRules.next(beside.copy(photo = one, messageMenu = one, chatInfo = second)))
        // The list has no step in the pane: the page's rows follow.
        assertEquals(BackStep.PageBack, BackRules.next(touched.copy(chat = null)))
        assertEquals(null, BackRules.next(touched.copy(chat = null, canGoBack = false)))
    }

    /** A post in the page area beside the pane covers the page: its step comes whichever side was touched last. */
    @Test fun aPostBesideThePane() {
        val state = page.copy(messages = pane, chat = "c", canGoBack = true, postViewer = post.copy(isInPageArea = true))
        assertEquals(BackStep.ClosePostViewer, BackRules.next(state))
        assertEquals(BackStep.ClosePostViewer, BackRules.next(state.copy(sidePaneHasFocus = true)))
        assertEquals(BackStep.ClosePhoto, BackRules.next(state.copy(sidePaneHasFocus = true, photo = one)))
        // A post inside the pane belongs to the pane.
        assertEquals(BackStep.PageBack, BackRules.next(state.copy(postViewer = post)))
        assertEquals(BackStep.ClosePostViewer, BackRules.next(state.copy(postViewer = post, sidePaneHasFocus = true)))
    }

    /** History and Find in the side pane go back inside themselves and have no last step. */
    @Test fun theOtherSectionsOfThePane() {
        val state = page.copy(sidePaneHasFocus = true, sidePaneSection = second, canGoBack = true)
        assertEquals(BackStep.SidePanePageBack, BackRules.next(state))
        assertEquals(BackStep.PageBack, BackRules.next(state.copy(sidePaneHasFocus = false)))
        assertEquals(BackStep.PageBack, BackRules.next(state.copy(sidePaneSection = first)))
        assertEquals(BackStep.CloseGallery, BackRules.next(state.copy(gallery = one)))
    }

    /** The bar's Back button knows the page's rows alone (`performBack`), and is on when one of them applies. */
    @Test fun theBarsButton() {
        for (row in table) assertEquals(if (row.number >= 16) row.step else null, BackRules.pageStep(row.on(page)), row.name)
        val all = page.copy(canGoBack = true, reader = one, search = one, chat = "c", messages = pane, sidePaneHasFocus = true)
        assertEquals(BackStep.CloseReader, BackRules.pageStep(all))
    }

    /** The walk of 2.9.21: the post's full site, two pages in, back to the post, its card, the list and the page, then the tab. */
    @Test fun aWalkOutOfAPost() {
        var state = page.copy(messages = window, chat = "c", postViewer = post.copy(canGoBack = true), canGoBack = true)
        val walk = ArrayList<BackStep?>()
        while (true) {
            val step = BackRules.next(state)
            walk += step
            state = when (step) {
                BackStep.PostViewerPageBack -> state.copy(postViewer = post.copy(returnsToPost = true))
                BackStep.PostViewerToPost -> state.copy(postViewer = post)
                BackStep.ClosePostViewer -> state.copy(postViewer = null)
                BackStep.ChatToList -> state.copy(chat = null)
                BackStep.CloseMessages -> state.copy(messages = null)
                BackStep.PageBack -> state.copy(canGoBack = false)
                else -> break
            }
        }
        val steps = listOf(
            BackStep.PostViewerPageBack, BackStep.PostViewerToPost, BackStep.ClosePostViewer, BackStep.ChatToList, BackStep.CloseMessages,
            BackStep.PageBack, null,
        )
        assertEquals(steps, walk)
    }

    @Test fun whatShowsUnderTheFinger() {
        val shows = BackStep.entries.associateWith { BackRules.underlay(it) }.filterValues { it != null }
        val wanted = mapOf(
            BackStep.PageBack to BackUnderlay.PreviousPage, BackStep.PostViewerPageBack to BackUnderlay.PreviousPage,
            BackStep.PostViewerToPost to BackUnderlay.PreviousPage, BackStep.ReturnToPostFrame to BackUnderlay.PreviousPage,
            BackStep.ChatToList to BackUnderlay.ChatList, BackStep.ClosePostViewer to BackUnderlay.ChatCard,
            BackStep.ReturnToChat to BackUnderlay.ChatCard, BackStep.ReturnToSummary to BackUnderlay.Summary,
            BackStep.ReturnToOpener to BackUnderlay.Opener,
        )
        assertEquals(wanted, shows)
        // A private picture shows only while the window shows private.
        assertEquals(null, BackRules.underlay(BackStep.PageBack, pictureIsPrivate = true, windowShowsPrivate = false))
        assertEquals(BackUnderlay.PreviousPage, BackRules.underlay(BackStep.PageBack, pictureIsPrivate = true, windowShowsPrivate = true))
        assertEquals(BackUnderlay.PreviousPage, BackRules.underlay(BackStep.PageBack, pictureIsPrivate = false, windowShowsPrivate = true))
    }

    /** A gesture ends when what it began on is gone: it never lands on something the person did not see under the finger. */
    @Test fun aGestureKeepsItsTarget() {
        val state = page.copy(canGoBack = true)
        val gesture = need(BackRules.begin(state))
        assertEquals(BackStep.PageBack, gesture.step)
        expect(BackRules.stillHolds(gesture, state))
        expect(BackRules.stillHolds(gesture, state.copy(returnsToOpener = one)), "a lower row changes nothing")
        expect(!BackRules.stillHolds(gesture, state.copy(sheet = first)), "a sheet came")
        expect(!BackRules.stillHolds(gesture, state.copy(dialog = one)), "a dialog came")
        expect(!BackRules.stillHolds(gesture, state.copy(menu = one)), "a menu came")
        expect(!BackRules.stillHolds(gesture, state.copy(tab = one)), "the tab closed")
        expect(!BackRules.stillHolds(gesture, state.copy(navigation = 8)), "a navigation committed")
        expect(!BackRules.stillHolds(gesture, state.copy(layout = 1)), "the phone folded")
        expect(!BackRules.stillHolds(gesture, state.copy(canGoBack = false)), "nothing to go back to")
        assertEquals(null, BackRules.begin(page), "the system's own gesture")
    }

    private fun others(vararg changes: BackState.() -> BackState) = changes.toList()

    /** Every step on another thing of its kind: the same row, so only the thing tells. */
    private val replaced: Map<BackStep, List<BackState.() -> BackState>> = mapOf(
        BackStep.AnswerDialogSafely to others({ copy(dialog = two) }),
        BackStep.CloseMenu to others({ copy(menu = two) }),
        BackStep.SheetPageBack to others({ copy(sheet = second.copy(id = two)) }, { copy(sheet = second.copy(page = 2)) }, { copy(sheet = second.copy(moves = 2)) }),
        BackStep.CloseSheet to others({ copy(sheet = BackPages(two)) }, { copy(sheet = first.copy(moves = 2)) }),
        BackStep.LeaveFullScreen to others({ copy(fullScreen = two) }),
        BackStep.EndSplash to others({ copy(splash = two) }),
        BackStep.IntroPageBack to others({ copy(intro = second.copy(page = 2)) }, { copy(intro = second.copy(id = two)) }, { copy(intro = second.copy(moves = 2)) }),
        BackStep.UpdateIntroPageBack to
            others({ copy(updateIntro = second.copy(page = 2)) }, { copy(updateIntro = second.copy(id = two)) }, { copy(updateIntro = second.copy(moves = 2)) }),
        BackStep.CloseUpdateIntro to others({ copy(updateIntro = BackPages(two)) }),
        BackStep.ReturnToSticker to others({ copy(stickerChat = two) }),
        BackStep.CloseSearch to others({ copy(search = two) }),
        BackStep.CancelHideItems to others({ copy(hideItems = two) }),
        BackStep.CloseFind to others({ copy(find = two) }),
        BackStep.CloseSidebar to others({ copy(sidebarDrawer = two) }),
        BackStep.CloseGallery to others({ copy(gallery = two) }),
        BackStep.ClosePhoto to others({ copy(photo = two) }),
        BackStep.CloseMessageMenu to others({ copy(messageMenu = two) }),
        BackStep.TurnPostViewerRound to others({ with { copy(tab = two) } }, { with { copy(navigation = 1) } }, { copy(chat = "d") }),
        BackStep.PostViewerToPost to others({ with { copy(tab = two) } }, { with { copy(navigation = 1) } }),
        BackStep.PostViewerPageBack to others({ with { copy(tab = two) } }, { with { copy(navigation = 1) } }),
        BackStep.ClosePostViewer to others({ with { copy(tab = two) } }, { with { copy(navigation = 1) } }, { copy(chat = "d") }),
        BackStep.ChatInfoPageBack to others({ copy(chatInfo = second.copy(page = 2)) }, { copy(chatInfo = second.copy(id = two)) }, { copy(chatInfo = second.copy(moves = 2)) }),
        BackStep.CloseChatInfo to others({ copy(chatInfo = BackPages(two)) }),
        BackStep.ChatToList to others({ copy(chat = "d") }),
        BackStep.CloseMessages to others({ copy(messages = window.copy(id = two)) }),
        BackStep.SidePanePageBack to
            others({ copy(sidePaneSection = second.copy(page = 2)) }, { copy(sidePaneSection = second.copy(id = two)) }, { copy(sidePaneSection = second.copy(moves = 2)) }),
        BackStep.CloseReader to others({ copy(reader = two) }),
        BackStep.PageBack to others({ copy(tab = one) }, { copy(navigation = 8) }),
        BackStep.ReturnToSummary to others({ copy(tab = one) }, { copy(returnsToSummary = two) }),
        BackStep.ReturnToPostFrame to others({ copy(tab = one) }, { copy(returnsToPostFrame = "q") }),
        BackStep.ReturnToChat to others({ copy(tab = one) }, { copy(returnsToChat = "d") }),
        BackStep.ReturnToOpener to others({ copy(tab = one) }, { copy(returnsToOpener = two) }),
    )

    @Test fun aGestureKnowsTheThingItActsOn() {
        assertEquals(BackStep.entries.toSet(), replaced.keys, "a step without a case")
        val states = table.filter { it.step != null }.associate { need(it.step) to it.on(page) } +
            (BackStep.SidePanePageBack to page.copy(sidePaneHasFocus = true, sidePaneSection = second))
        for ((step, others) in replaced) {
            val state = states.getValue(step)
            val gesture = need(BackRules.begin(state))
            assertEquals(step, gesture.step)
            expect(gesture.thing != null, "$step acts on nothing")
            expect(BackRules.stillHolds(gesture, state), "$step")
            expect(BackRules.stillHolds(gesture, state.copy()), "$step: the same state made again")
            for ((at, other) in others.withIndex()) {
                val now = state.other()
                assertEquals(step, BackRules.next(now))
                expect(!BackRules.stillHolds(gesture, now), "$step holds on to another thing (${at + 1})")
            }
        }
        // What the row does not act on may change.
        expect(BackRules.stillHolds(need(BackRules.begin(page.copy(sheet = first))), page.copy(sheet = first, tab = one)))
    }

    @Test
    fun whatAHeldBackBeganOnIsWhatItDoes() {
        val held = BackHold()
        val before = BackState(tab = UUID(0, 1), canGoBack = true, navigation = 1)
        held.begin(before)
        assertEquals(false, held.ends(before))
        assertEquals(true, held.isOn)
        assertEquals(BackStep.PageBack, held.release(before))

        // Another page came.
        held.begin(before)
        assertEquals(null, held.release(before.copy(navigation = 2)))

        // A sheet came, and has gone again: the gesture is over all the same, and is let go of once.
        held.begin(before)
        assertEquals(true, held.ends(before.copy(sheet = BackPages(UUID(0, 2)))))
        assertEquals(false, held.isOn)
        assertEquals(false, held.ends(before.copy(navigation = 2)))
        assertEquals(false, held.ends(before))
        assertEquals(false, held.cancel())
        held.begin(before)
        assertEquals(true, held.ends(before.copy(sheet = BackPages(UUID(0, 2)))))
        assertEquals(null, held.release(before))

        // A button and a key have no beginning, and nothing of an older gesture is left to them.
        assertEquals(BackStep.CloseSheet, held.release(before.copy(sheet = BackPages(UUID(0, 2)))))
        held.begin(before)
        assertEquals(true, held.cancel())
        assertEquals(BackStep.PageBack, held.release(before.copy(navigation = 2)))

        // It began where Back was the system's.
        held.begin(BackState())
        assertEquals(null, held.release(before))
    }
}
