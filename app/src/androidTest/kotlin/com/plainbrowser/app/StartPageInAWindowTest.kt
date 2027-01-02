package com.plainbrowser.app

import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.ui.shell.R as Shell
import java.net.InetAddress
import java.net.ServerSocket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The start page with the real store behind it. */
@RunWith(AndroidJUnit4::class)
class StartPageInAWindowTest : PagesTest(hasFieldSheet = false) {
    private val start get() = first.screen.pages.start
    private val isSearched get() = start?.isFieldOpen == true && first.isInField
    private fun tabs(isPrivate: Boolean): List<TabID> = windows.store.tabs(first.id, isPrivate).map { it.id }
    private fun press(id: Int) = onMain { assertTrue(start!!.findViewById<View>(id).performClick()) }
    private fun newTab() = onMain { assertTrue(first.findViewById<View>(Shell.id.browserAddress).performAccessibilityAction(Shell.id.pillNewTab, null)) }

    private fun rests(isPrivate: Boolean) {
        first.leaveField()
        eventually("its start page, private: $isPrivate") { true.takeIf { first.showsPrivate == isPrivate && start?.isShown == true && !start!!.isFieldOpen } }
    }

    /** An empty private tab goes as its person leaves it, and the empty ordinary one they came from is there again. */
    @Test fun threeTimesPrivateAndBackLeavesOneEmptyTab() {
        rests(isPrivate = false)
        // The first way takes the tab that Plain made itself: one of theirs stands in its place after it.
        var left: TabID? = null
        repeat(3) { times ->
            press(Shell.id.startPrivateTab)
            eventually("the search in private") { true.takeIf { first.showsPrivate && isSearched } }
            onMain { assertEquals(1 to minOf(times, 1), tabs(isPrivate = true).size to windows.store.userTabCount(first.id, isPrivate = false)) }
            rests(isPrivate = true)
            press(Shell.id.startRegularTab)
            eventually("the search outside") { true.takeIf { !first.showsPrivate && isSearched } }
            onMain {
                assertEquals(0 to 1, tabs(isPrivate = true).size to tabs(isPrivate = false).size)
                val now = tabs(isPrivate = false).single()
                if (times > 0) assertEquals("the same one", left, now)
                left = now
            }
            rests(isPrivate = false)
        }
    }

    @Test fun aNewTabShowsItsStartPageThenTheSearchAndBackRestsOnIt() {
        val page = first.open("heron")
        first.clearForPage()
        onMain { assertNull("a page has none", start) }
        val from = System.nanoTime()
        newTab()
        onMain { assertNotNull(start) }
        eventually("the search") { true.takeIf { isSearched } }
        assertTrue("the page is seen first", System.nanoTime() - from >= FixedChoices.newTabSheetDelay.inWholeNanoseconds)
        rests(isPrivate = false)
        onMain {
            assertEquals(2, tabs(isPrivate = false).size)
            windows.store.select(page)
        }
        eventually("the page again, and no start page over it") { true.takeIf { start == null && first.web != null } }
    }

    /** As a command from outside does it, which is the only way to another tab while the search waits: the window is cleared, then the tab is chosen. */
    private fun goesElsewhereInTheWait(to: TabID) {
        onMain { windows.store.select(to) }
        first.clearForPage()
        newTab()
        onMain {
            assertTrue("the field", first.isInField)
            assertFalse("the search still waits", start!!.isFieldOpen)
            first.screen.clear { windows.store.select(to) }
            assertEquals(to, windows.store.selectedTabID(first.id))
        }
        var late = 0
        onMain { first.window.decorView.viewTreeObserver.addOnPreDrawListener { true.also { if (first.isInField || start?.isFieldOpen == true) late++ } } }
        val end = System.nanoTime() + 2 * FixedChoices.newTabSheetDelay.inWholeNanoseconds
        eventually("the wait is long over") { true.takeIf { System.nanoTime() > end } }
        onMain { assertEquals("frames with the search over the tab that was chosen", 0, late) }
    }

    @Test fun noSearchComesOverAPageChosenInTheWait() {
        goesElsewhereInTheWait(first.open("heron"))
        onMain { assertNull(start) }
    }

    @Test fun noSearchComesOverAnotherEmptyTabChosenInTheWait() {
        val _ = first.open("heron")
        goesElsewhereInTheWait(onMain { windows.store.open(window = first.id) })
        onMain { assertFalse(start!!.isFieldOpen) }
    }

    /** It is gone while the page is on its way, and stays so until its failure is there. The server takes the call and never answers. */
    @Test fun itDoesNotComeBackOnTheWayToAPage() = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")).use { server ->
        val _ = first.open("heron")
        first.clearForPage()
        newTab()
        eventually("the search") { true.takeIf { isSearched } }
        var returns = 0
        var wasGone = false
        onMain {
            first.window.decorView.viewTreeObserver.addOnPreDrawListener {
                if (start == null) wasGone = true else if (wasGone) returns++
                true
            }
            first.field.setText("http://127.0.0.1:${server.localPort}/")
            first.field.onEditorAction(EditorInfo.IME_ACTION_GO)
        }
        val id = onMain { windows.store.selectedTabID(first.id)!! }
        eventually("it is gone, and the page still on its way", { "start $start, ${tab(id).state.value}" }) { true.takeIf { start == null && tab(id).state.value.run { isLoading && failure == null } } }
        server.close()
        eventually("its failure", { "${tab(id).state.value}" }) { true.takeIf { tab(id).state.value.failure != null && !first.isInField } }
        onMain {
            assertTrue(wasGone)
            assertEquals(0, returns)
            assertFalse(isSearched)
        }
    }
}
