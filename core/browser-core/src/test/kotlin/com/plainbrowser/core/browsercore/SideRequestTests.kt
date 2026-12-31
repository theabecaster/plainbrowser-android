package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Test

/**
 * The window's side request ([SidePaneGate]): the one state "Messages is open" is read from (iPhone: docs/state-rules.md, principle 9). It
 * changes in one step and says so once, in the same turn, so what is drawn from it never sees half a change and never misses one.
 */
class SideRequestTests {
    @Test fun aChangeIsToldOnceWithBothValuesIn() {
        val state = SidePaneGate()
        val seen = mutableListOf<Pair<Boolean, SidePaneSection>>()
        state.onChange = { seen += state.isRequested to state.section }
        // Open on Messages from closed on Reader: never "open on Reader" on the way.
        state.set(requested = true, section = SidePaneSection.Messages, cause = PaneCause.User)
        expect(seen == listOf(true to SidePaneSection.Messages))
    }

    @Test fun askingForWhatIsTellsNothing() {
        val state = SidePaneGate()
        state.set(requested = true, section = SidePaneSection.History, cause = PaneCause.User)
        var told = 0
        state.onChange = { told += 1 }
        state.set(requested = true, cause = PaneCause.User)
        state.set(section = SidePaneSection.History, cause = PaneCause.User)
        state.set(requested = true, section = SidePaneSection.History, cause = PaneCause.User)
        state.set(cause = PaneCause.User)
        expect(told == 0)
    }

    @Test fun everyRunOfTogglesEndsOnTheLastOne() {
        // What the bar's button does: read the state, ask for the other. However many times and
        // however fast, the state after the run is the last intent, and each change was told.
        for (count in 1..9) {
            val state = SidePaneGate()
            var told = 0
            state.onChange = { told += 1 }
            repeat(count) {
                val open = state.isRequested && state.section == SidePaneSection.Messages
                state.set(requested = !open, section = if (open) state.section else SidePaneSection.Messages, cause = PaneCause.User)
            }
            expect((state.isRequested && state.section == SidePaneSection.Messages) == (count % 2 == 1))
            expect(told == count)
        }
    }

    @Test fun closedKeepsTheSectionForTheNextOpen() {
        val state = SidePaneGate()
        state.set(requested = true, section = SidePaneSection.Find, cause = PaneCause.User)
        state.set(requested = false, cause = PaneCause.User)
        expect(!state.isRequested)
        expect(state.section == SidePaneSection.Find)
    }
}
