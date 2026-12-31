package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Test

class SidebarDragTests {
    private val rail = 52.0

    @Test fun releaseSnapsToTheNearestAllowedState() {
        val drag = SidebarDrag(widest = SidebarState.Expanded)
        expect(drag.restingState(width = rail + 6.0, velocity = 0.0) == SidebarState.Rail)
        expect(drag.restingState(width = 20.0, velocity = 0.0) == SidebarState.Hidden)
        expect(drag.restingState(width = 200.0, velocity = 0.0) == SidebarState.Expanded)
        // A flick carries it on.
        expect(drag.restingState(width = 80.0, velocity = 1200.0) == SidebarState.Expanded)
        expect(drag.restingState(width = rail, velocity = -800.0) == SidebarState.Hidden)
    }

    @Test fun railIsTheWidestDuringASplit() {
        val drag = SidebarDrag(widest = SidebarState.Rail)
        expect(drag.restingState(width = 250.0, velocity = 900.0) == SidebarState.Rail)
        expect(drag.trackedWidth(rail) == rail)
        expect(drag.trackedWidth(rail + 100.0) == rail + 25.0)
        expect(drag.trackedWidth(-20.0) == 0.0)
    }
}
