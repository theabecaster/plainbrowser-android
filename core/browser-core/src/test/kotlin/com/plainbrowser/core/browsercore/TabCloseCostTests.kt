package com.plainbrowser.core.browsercore

import kotlin.time.Duration
import kotlin.time.measureTime
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * What closing large batches costs. The iPhone's test times them; here the work is counted (`TabStore.closeSteps`: the tabs and list
 * places visited), so a busy Mac cannot fail it. Closing K of N tabs one by one visits about K x N places; as one batch it must stay
 * within a few times N. The times are printed for the report.
 */
class TabCloseCostTests {
    private class Loaded(val store: TabStore, val window: WindowID, val ids: List<TabID>)

    private fun loaded(tabCount: Int): Loaded {
        val clock = TestClock()
        val store = TabStore(now = { clock.now })
        val window = store.windows[0].id
        return Loaded(store, window, List(tabCount) { store.open("https://tab-$it.example/page", window = window, inBackground = it > 0) })
    }

    /** Runs [close] on seven fresh stores, checks its count each time and prints the middle time. */
    private fun report(name: String, tabCount: Int, most: Int, prepare: Loaded.() -> Unit = {}, close: Loaded.() -> Unit) {
        var steps = 0L
        val times = List(7) {
            val loaded = loaded(tabCount).apply(prepare)
            val before = loaded.store.closeSteps
            val time: Duration = measureTime { loaded.close() }
            steps = loaded.store.closeSteps - before
            expect(steps in 1..most.toLong(), "$name visited $steps places, at most $most")
            time
        }
        println("COST $name n=$tabCount steps=$steps median=${times.sorted()[3]}")
    }

    @Test fun batchCloseScaling() {
        report("tabStore.close500x200", 500, most = 500 * PASSES) {
            store.close(ids.take(200))
            assertEquals(300, store.windows[0].tabIDs.size)
            assertEquals(ids[200], store.selectedTabID(window))
            assertEquals(200, store.recentlyClosed.last().tabs.size)
        }
        report("tabStore.closeOthers500", 500, most = 500 * PASSES, prepare = { store.select(ids[250]) }) {
            assertEquals(499, store.closeOtherTabs(keeping = ids[250]).size)
            assertEquals(listOf(ids[250]), store.windows[0].tabIDs)
            assertEquals(ids[250], store.selectedTabID(window))
        }
        // An unseated parked split (a tab moved between its halves) must not put the other tabs on the slow path.
        report("tabStore.closeWithUnseatedSplit500", 500, most = 501 * PASSES, prepare = {
            store.select(ids[498])
            store.split(window, showing = ids[499])
            val child = store.open("https://child.example/", window = window, opener = ids[498], inBackground = true)
            store.move(child, to = 499)
            store.select(ids[0])
            val left = store.windows[0].tabIDs.indexOf(ids[498])
            val right = store.windows[0].tabIDs.indexOf(ids[499])
            expect(left >= 0 && right >= 0 && right != left + 1, "parked split must remain unseated: $left, $right")
        }) {
            store.close(ids.take(200))
            assertEquals(301, store.windows[0].tabIDs.size)
            assertEquals(ids[200], store.selectedTabID(window))
        }
        report("tabStore.close1000x500", 1000, most = 1000 * PASSES) {
            store.close(ids.take(500))
            assertEquals(500, store.windows[0].tabIDs.size)
            assertEquals(ids[500], store.selectedTabID(window))
        }
    }

    /** Android's own: every tab in a split. Each is asked for its split once, not once for every split there is. */
    @Test fun closingManySplitsIsAFewPasses() {
        val pairUp: Loaded.() -> Unit = {
            for (at in ids.indices step 2) expect(store.pair(ids[at], ids[at + 1], focused = at / 2 % 2, window = window, show = false))
            assertEquals(ids.size / 2, store.windows[0].splits.size)
        }
        report("tabStore.close250Splits", 500, most = 500 * PASSES, prepare = pairUp) {
            store.close(ids.drop(2))
            assertEquals(1, store.windows[0].splits.size)
            assertEquals(498, store.recentlyClosed.last().tabs.count { it.splitID != null })
        }
        report("tabStore.closeHalfOf250Splits", 500, most = 500 * PASSES, prepare = pairUp) {
            store.close(ids.filterIndexed { at, _ -> at % 2 == 1 })
            expect(store.windows[0].splits.isEmpty() && store.recentlyClosed.last().tabs.all { it.splitID == null })
        }
        report("tabStore.closeWindowOf250Splits", 500, most = 500 * PASSES, prepare = pairUp) {
            store.closeWindow(window)
            assertEquals(500, store.recentlyClosed.last().tabs.count { it.splitID != null })
        }
    }

    /** Android's own: many windows. The place of a tab's window is found once, not once for each tab and each step of a sort. */
    @Test fun closingAcrossManyWindowsIsAFewPasses() {
        val spread: Loaded.() -> Unit = {
            repeat(50) { at -> store.addWindow().let { other -> repeat(10) { store.open("https://w$at-$it.example/", window = other) } } }
        }
        report("tabStore.closeAcross50Windows", 1, most = 501 * PASSES + 50 * PASSES, prepare = spread) {
            store.close(store.windows.drop(1).flatMap { it.tabIDs }.reversed())
            val back = store.recentlyClosed.last().tabs
            assertEquals(store.windows.drop(1).map { it.id }, back.map { it.windowID }.distinct())
            expect(back.map { it.index } == List(500) { it % 10 })
        }
    }

    /** Android's own: one tab closed visits its list a few times, not once for each other tab. */
    @Test fun oneCloseIsAFewPasses() =
        report("tabStore.close500x1", 500, most = 500 * PASSES) { store.close(ids[0]) }

    private companion object {
        /** Passes over the tabs of a close: the plan of the batch, its places, the lists written back, the openers. */
        const val PASSES = 6
    }
}
