package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Test

class ToolbarSnapTests {
    @Test fun snapKeepsTheSpeedTheBarHadUnderTheFinger() {
        val collapse = ChromeCollapse(distance = 50.0)
        collapse.scrolled(100.0, top = 0.0, bottom = 1000.0)
        collapse.scrolled(125.0, top = 0.0, bottom = 1000.0)
        // 0.2 pt/ms over a 50 pt collapse is 4 progress per second.
        expect(collapse.snapVelocity(scrollVelocity = 0.2, toward = 1.0) == 4.0)
        expect(collapse.snapVelocity(scrollVelocity = -0.2, toward = 0.0) == -4.0)
    }

    @Test fun snapVelocityIsCappedAndNeverAwayFromTheTarget() {
        val collapse = ChromeCollapse(distance = 50.0)
        collapse.scrolled(100.0, top = 0.0, bottom = 1000.0)
        collapse.scrolled(125.0, top = 0.0, bottom = 1000.0)
        expect(collapse.snapVelocity(scrollVelocity = 5.0, toward = 1.0) == 8.0)
        expect(collapse.snapVelocity(scrollVelocity = 0.1, toward = 0.0) == 0.0)
    }
}
