package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Test

/**
 * [SidePaneGate]'s causes and tickets, and the width and Full Width choices: a late change applies only while its ticket is current, any real
 * change by the user (a width, Full Width, the start of a drag too) makes earlier tickets stale, and a refused change touches nothing. The
 * other tests of the iPhone's PaneGateTests drive its controllers and come with the shell.
 */
class PaneGateTests {
    private fun late(ticket: IntentGate.Ticket, door: String = "test") = PaneCause.Late(ticket, door = door)

    private fun openOnMessages(onStale: (String) -> Unit = {}): SidePaneGate {
        val state = SidePaneGate(onStale)
        state.set(requested = true, section = SidePaneSection.Messages, cause = PaneCause.User)
        return state
    }

    // MARK: Cause and gate

    @Test fun lateSetAppliesWithCurrentTicketAndBumpsGate() {
        val state = SidePaneGate()
        var changes = 0
        state.onChange = { changes += 1 }
        val ticket = state.ticket()

        expect(state.set(requested = true, section = SidePaneSection.Messages, cause = late(ticket)))
        expect(state.isRequested)
        expect(state.section == SidePaneSection.Messages)
        expect(changes == 1)
        expect(!state.isCurrent(ticket))
    }

    @Test fun lateSetRefusesAfterUserChangeWithoutChangingState() {
        val dropped = mutableListOf<String>()
        val state = SidePaneGate(onStale = { dropped += it })
        val beforeOpen = state.ticket()
        state.set(requested = true, section = SidePaneSection.Messages, cause = PaneCause.User)

        var changes = 0
        state.onChange = { changes += 1 }
        expect(!state.set(requested = false, cause = late(beforeOpen, door = "link")))
        expect(state.isRequested)
        expect(state.section == SidePaneSection.Messages)
        expect(changes == 0)

        val beforeSection = state.ticket()
        state.set(section = SidePaneSection.History, cause = PaneCause.User)
        changes = 0
        expect(!state.set(requested = false, section = SidePaneSection.Reader, cause = late(beforeSection, door = "arrival")))
        expect(state.isRequested)
        expect(state.section == SidePaneSection.History)
        expect(changes == 0)
        expect(dropped == listOf("link", "arrival"), "each drop is told, with the door it came by")
    }

    @Test fun refusedLateSetDoesNotBumpGate() {
        val state = SidePaneGate()
        val stale = state.ticket()
        state.set(requested = true, section = SidePaneSection.Messages, cause = PaneCause.User)
        val current = state.ticket()

        expect(!state.set(requested = false, cause = late(stale)))
        expect(state.isCurrent(current))

        expect(state.set(requested = false, cause = late(current)))
        expect(!state.isRequested)
    }

    @Test fun userNoOpDoesNotBumpGate() {
        val state = SidePaneGate()
        state.set(requested = true, section = SidePaneSection.History, cause = PaneCause.User)
        val ticket = state.ticket()

        expect(state.set(requested = true, section = SidePaneSection.History, cause = PaneCause.User))
        expect(state.isCurrent(ticket))
    }

    // MARK: A width, Full Width and the start of a drag

    @Test fun lateSetRefusedAfterFullWidthUserChoice() {
        val state = openOnMessages()
        val cardTicket = state.ticket()

        // The user picks Full Width, before the spring has arrived there.
        expect(state.chooseWidth(takesOver = true, cause = PaneCause.User))
        val afterChoice = state.ticket()
        expect(state.widthChoice.takesOver && !state.takesOver)
        expect(!state.isCurrent(cardTicket))

        expect(!state.set(takesOver = false, cause = late(cardTicket, door = "cardOffer")))
        expect(!state.chooseWidth(restWidth = SidePaneWidth.Narrow, takesOver = false, cause = late(cardTicket, door = "cardOffer")))
        expect(state.widthChoice.takesOver)
        expect(state.isCurrent(afterChoice))
    }

    @Test fun lateSetRefusedAfterWidthPresetUserChoice() {
        val state = openOnMessages()
        val ticket = state.ticket()

        expect(state.chooseWidth(restWidth = SidePaneWidth.Half, takesOver = false, cause = PaneCause.User))
        expect(state.widthChoice.restWidth == SidePaneWidth.Half)
        expect(!state.isCurrent(ticket))

        expect(!state.chooseWidth(restWidth = SidePaneWidth.Narrow, takesOver = false, cause = late(ticket)))
        expect(state.widthChoice.restWidth == SidePaneWidth.Half)
    }

    @Test fun lateSetRefusedAfterUserWidthDragBegins() {
        val state = openOnMessages()
        val ticket = state.ticket()

        expect(state.beginUserWidthDrag(cause = PaneCause.User))
        expect(!state.isCurrent(ticket))

        expect(!state.set(requested = false, cause = late(ticket, door = "arrival")))
        expect(state.isRequested)
    }

    /** The iPhone's test moves its divider. Here is what it proves of the state: a move that was called off is no choice any more. */
    @Test fun cancelledFullWidthSettleReconcilesWidthChoiceSoRepeatBumpsGateAndRefusesLate() {
        val state = openOnMessages()
        // 1. Start settling to Full Width, then cancel before it commits.
        expect(state.chooseWidth(takesOver = true, cause = PaneCause.User))
        expect(state.widthChoice.takesOver && !state.takesOver)
        state.reconcileWidthChoice()
        expect(!state.widthChoice.takesOver && !state.takesOver)

        // 2. Capture a ticket, then repeat Full Width: must bump the gate.
        val ticket = state.ticket()
        expect(state.chooseWidth(takesOver = true, cause = PaneCause.User))
        expect(state.widthChoice.takesOver)
        expect(!state.isCurrent(ticket))

        // 3. A late completion carrying the pre-repeat ticket must be refused.
        expect(!state.set(takesOver = false, cause = late(ticket)))
        expect(!state.chooseWidth(restWidth = SidePaneWidth.Narrow, takesOver = false, cause = late(ticket)))
        expect(state.widthChoice.takesOver)
    }

    // MARK: Android's own, of the same state

    /** A spring that arrives says nothing new: the choice was made as it began. */
    @Test fun aSettledWidthMakesNoTicketStale() {
        val state = openOnMessages()
        state.chooseWidth(restWidth = SidePaneWidth.Half, cause = PaneCause.User)
        val ticket = state.ticket()
        state.commitSettledWidth(restWidth = SidePaneWidth.Half)
        expect(state.restWidth == SidePaneWidth.Half && !state.takesOver)
        expect(state.widthChoice == SidePaneGate.WidthChoice(SidePaneWidth.Half, takesOver = false))
        expect(state.isCurrent(ticket))
        expect(state.chooseWidth(restWidth = SidePaneWidth.Half, cause = PaneCause.User) && state.isCurrent(ticket), "the same choice again")
    }

    /** What a window had when it was last open comes back without a word against the link that started Plain. */
    @Test fun aRestoredPaneKeepsTheTicketOfAColdLaunch() {
        val state = SidePaneGate()
        var changes = 0
        state.onChange = { changes += 1 }
        val ticket = state.ticket()
        state.restore(requested = true, section = SidePaneSection.History, restWidth = SidePaneWidth.Wide, takesOver = true)
        expect(state.isRequested && state.section == SidePaneSection.History && state.restWidth == SidePaneWidth.Wide && state.takesOver)
        expect(state.widthChoice == SidePaneGate.WidthChoice(SidePaneWidth.Wide, takesOver = true))
        expect(changes == 1)
        expect(state.isCurrent(ticket))
    }

    /** The layout takes the pane away where there is no room for it. That is nobody's wish. */
    @Test fun theLayoutsOwnChangeIsNobodysWish() {
        val state = openOnMessages()
        state.set(takesOver = true, cause = PaneCause.User)
        var changes = 0
        state.onChange = { changes += 1 }
        val ticket = state.ticket()
        state.reconcileForLayout(takesOver = false)
        expect(!state.takesOver && !state.widthChoice.takesOver && changes == 0)
        state.reconcileForLayout(requested = false)
        state.reconcileForLayout(requested = false)
        expect(!state.isRequested && changes == 1)
        expect(state.isCurrent(ticket))
    }

    /** Work through the state itself: its content opens, its pane only while nothing newer was asked for. */
    @Test fun workFinishesThroughTheState() {
        val dropped = mutableListOf<String>()
        val state = openOnMessages(onStale = { dropped += it })
        val opened = mutableListOf<String>()
        val current = LateWork(state.ticket())
        val stale = LateWork(state.ticket())
        fun close() {
            state.set(requested = false, cause = PaneCause.User)
        }
        expect(state.finish(current, door = "drop", content = { opened += "one" }, pane = ::close))
        expect(!state.isRequested)
        state.set(requested = true, cause = PaneCause.User)
        expect(!state.finish(stale, door = "command", content = { opened += "two" }, pane = ::close))
        expect(state.isRequested && opened == listOf("one", "two") && dropped == listOf("command"))
    }
}
