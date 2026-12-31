package com.plainbrowser.core.browsercore

import com.plainbrowser.core.browsercore.PageAskRules.State
import com.plainbrowser.core.browsercore.PageAskRules.Zoom
import com.plainbrowser.core.browsercore.PageRoom.SidePaneStep
import org.junit.jupiter.api.Test

/** How a page that was asked for gets its room (`givePageItsRoom` in the iPhone's shell, which its tests reach only through the interface). */
class PageAskTests {
    /** 1000 wide: every rest fits. */
    private val divider = SidePaneDividerGeometry(0.0..1000.0)
    private val chat = State(sidePaneOpen = true, section = SidePaneSection.Messages, restWidth = SidePaneWidth.Half, divider = divider)

    private fun room(ask: PageAsk, state: State) = PageAskRules.room(ask, state)

    private fun step(ask: PageAsk, state: State): SidePaneStep = (room(ask, state) as PageRoom.Given).sidePane

    @Test fun whatLiesOverThePageGivesWay() {
        val covered = State(showsPostViewer = true, messagesFillsWindow = true)
        for (ask in PageAsk.entries) {
            val gives = ask != PageAsk.Post
            expect(room(ask, covered) == PageRoom.Given(closesPostViewer = gives, closesMessages = gives), "$ask")
            expect(room(ask, State()) == PageRoom.Given(), "$ask, nothing in the way")
        }
    }

    /** A card's zoom puts its page on screen itself. The viewer's own zoom does not: the viewer goes. */
    @Test fun aZoomThatRunsIsWaitedFor() {
        for (ask in PageAsk.entries.filter { it != PageAsk.Post }) {
            expect(room(ask, chat.copy(zoom = Zoom.IntoTab)) == PageRoom.OnItsWay, "$ask")
            expect(room(ask, chat.copy(zoom = Zoom.BackIntoCard)) == PageRoom.AfterTheZoom, "$ask")
            expect((room(ask, chat.copy(zoom = Zoom.IntoTab, showsPostViewer = true)) as? PageRoom.Given)?.closesPostViewer == true, "$ask")
        }
        expect(room(PageAsk.Post, chat.copy(zoom = Zoom.IntoTab)) is PageRoom.Given)
    }

    @Test fun whichAskClosesTheSidePane() {
        // The pane covers the split's second half, and that half has the focus.
        val covering = chat.copy(secondPaneFocused = true, coversSecondPane = true)
        for (ask in PageAsk.entries) {
            for (section in SidePaneSection.entries) {
                val closes = ask == PageAsk.OtherPane || ask == PageAsk.LinkFromOutside && section == SidePaneSection.Messages
                expect((step(ask, chat.copy(section = section)) == SidePaneStep.Closes) == closes, "$ask $section")
            }
            val closes = ask in listOf(PageAsk.OtherPane, PageAsk.LinkFromOutside, PageAsk.RequestedTab)
            expect((step(ask, covering) == SidePaneStep.Closes) == closes, "$ask over the second half")
        }
        expect(step(PageAsk.RequestedTab, covering.copy(coversSecondPane = false)) == SidePaneStep.Stays)
        expect(step(PageAsk.RequestedTab, covering.copy(secondPaneFocused = false)) == SidePaneStep.Stays)
    }

    /** Full Width ends at the width the person left the pane at; a chat's page takes it down to Narrow. */
    @Test fun aPaneOverThePageGivesItsWidthBack() {
        val whole = chat.copy(takesOver = true)
        for (ask in listOf(PageAsk.Outside, PageAsk.Pane, PageAsk.RequestedTab)) {
            expect(step(ask, whole) == SidePaneStep.Moves(SidePaneWidth.Half), "$ask")
            expect(step(ask, chat) == SidePaneStep.Stays, "$ask, beside the page already")
        }
        for (ask in listOf(PageAsk.Chat, PageAsk.Post)) {
            for (state in listOf(whole, chat)) expect(step(ask, state) == SidePaneStep.Moves(SidePaneWidth.Narrow), "$ask")
            expect(step(ask, chat.copy(restWidth = SidePaneWidth.Narrow)) == SidePaneStep.Stays, "$ask, narrow already")
            // The rest kept for a wider window shows as Narrow here.
            expect(step(ask, chat.copy(divider = SidePaneDividerGeometry(0.0..640.0))) == SidePaneStep.Stays, "$ask")
            expect(step(ask, whole.copy(section = SidePaneSection.Reader)) == SidePaneStep.Moves(SidePaneWidth.Half), "$ask, not beside a chat")
        }
    }

    @Test fun aChatsPageComesOutFromUnderThePane() {
        for (ask in PageAsk.entries) {
            val arrives = (room(ask, chat) as PageRoom.Given).arrivesFromPane
            expect(arrives == (ask == PageAsk.Chat || ask == PageAsk.Post), "$ask")
            expect(!(room(ask, chat.copy(section = SidePaneSection.History)) as PageRoom.Given).arrivesFromPane, "$ask")
        }
    }

    /** While the pane opens, closes or the window resizes, the state changes at once and the layout draws it. */
    @Test fun aDividerThatCannotMoveIsSet() {
        val whole = chat.copy(takesOver = true, dividerMoves = false)
        expect(step(PageAsk.Outside, whole) == SidePaneStep.Set(SidePaneWidth.Half))
        expect(step(PageAsk.Chat, whole) == SidePaneStep.Set(SidePaneWidth.Narrow))
        expect(step(PageAsk.Outside, whole.copy(coversSecondPane = true)) == SidePaneStep.Set(null), "a split's width is no choice of the person's")
        expect(step(PageAsk.Chat, whole.copy(divider = null)) == SidePaneStep.Set(SidePaneWidth.Half), "no rests here to step down to")
    }
}
