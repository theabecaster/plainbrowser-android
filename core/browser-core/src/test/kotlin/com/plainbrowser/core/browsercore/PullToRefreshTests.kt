package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Test

class PullToRefreshTests {
    @Test fun armsAtEightyPointsOnceAndDisarmsBelow() {
        val tracker = PullToRefreshTracker()
        expect(tracker.pulled(40.0) == null)
        expect(tracker.pulled(79.9) == null)
        expect(tracker.pulled(80.0) == PullToRefreshTracker.Change.Armed)
        expect(tracker.pulled(120.0) == null)
        // Hysteresis: just under the line stays armed, 10 pt under disarms.
        expect(tracker.pulled(75.0) == null)
        expect(tracker.pulled(60.0) == PullToRefreshTracker.Change.Disarmed)
        expect(!tracker.isArmed)
    }

    @Test fun releaseRefreshesOnlyWhenArmed() {
        val tracker = PullToRefreshTracker()
        tracker.pulled(50.0)
        expect(!tracker.released())
        tracker.pulled(90.0)
        expect(tracker.released())
        expect(!tracker.isArmed)
        expect(!tracker.released())
    }
}
