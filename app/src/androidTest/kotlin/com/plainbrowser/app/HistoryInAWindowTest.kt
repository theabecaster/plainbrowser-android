package com.plainbrowser.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.VisitKind
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** From More to a page of the history. The address leads nowhere, by its own standard (RFC 2606). */
@RunWith(AndroidJUnit4::class)
class HistoryInAWindowTest : PagesTest(hasFieldSheet = false) {
    @Test fun aPageOfTheHistoryOpensInTheTab() = opens { val _ = first.open("ibis") }

    @Test fun moreLeadsThereWithoutAPageToo() = opens {
        onMain { val _ = windows.store.open(window = first.id) }
        first.leaveField()
    }

    private fun opens(begins: () -> Unit) {
        val tab = first.open("heron")
        onMain { services.visits.visited(windows.store.tabs[tab]!!, ADDRESS, "Heron", VisitKind.Typed) }
        begins()
        first.clearForPage()
        first.openSheet()
        pressInSheet("menu.history")
        pressInSheet("historyRow")
        eventually("the page loads in the tab on screen") {
            true.takeIf { windows.store.selectedTabID(first.id)?.let { tab(it).state.value.run { address == ADDRESS || failure?.address == ADDRESS } } == true }
        }
        eventually("and the sheet has gone") { true.takeIf { first.sheet()?.isOpen != true } }
        assertEquals(1, onMain { windows.store.windows.size })
    }

    private companion object { const val ADDRESS = "https://heron.invalid/birds" }
}
