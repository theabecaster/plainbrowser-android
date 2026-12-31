package com.plainbrowser.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.engine.web.Tier
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The page of a tab that was read from the disk. Each test is a process of its own, in this order, and `am force-stop` comes between them: `scripts/pages-phone.sh`
 * runs them. The page is the engine's own empty one, so nothing is asked of the network.
 */
@RunWith(AndroidJUnit4::class)
class PagesAfterTheProcessTest {
    private val heron = "about:blank#heron"

    @Test fun oneTabIsLeft() {
        val window = start("TestEntry", flags = 0, listOf(TestIsolation.TEST_STORE, TestIsolation.RESET))
        eventually("the store is read") { true.takeIf { windows.isLoaded } }
        onMain { windows.store.open(heron, window = window.id) }
        onMain { window.moveTaskToBack(true) }
        val store = checkNotNull(TestIsolation.directory)
        assertNotNull("the tab is written", waitFor {
            true.takeIf { store.walkTopDown().filter { it.isFile }.any { heron in it.readBytes().toString(Charsets.ISO_8859_1) } }
        })
    }

    /** Nobody touches the window: what brings the page is the end of the reading alone. */
    @Test fun itsPageIsOnTheScreenByItself() {
        val window = start("TestEntry", flags = 0, listOf(TestIsolation.TEST_STORE))
        eventually("the stored tab is read") { true.takeIf { windows.isLoaded && windows.store.selectedTabID(window.id) != null } }
        val tab = onMain { (instrumentation.targetContext.applicationContext as PlainApplication).services.browser().pages.tab(windows.store.selectedTabID(window.id)!!)!! }
        // A view that has no page yet lies under a cover.
        eventually("its page is on the screen") {
            true.takeIf { tab.tier.value == Tier.Live && tab.state.value.run { address == heron && !isLoading } && pages(window).singleOrNull()?.isShown == true && covers(window) == 0 }
        }
        window.end()
    }
}
