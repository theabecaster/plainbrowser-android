package com.plainbrowser.app

import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.VisitKind
import com.plainbrowser.core.storage.recentVisits
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Clear History and Data from its row in Settings, over pages that are open. Each page says in its title how often its site has seen this visitor. */
@RunWith(AndroidJUnit4::class)
class ClearInAWindowTest : PagesTest(hasFieldSheet = false) {
    @Test fun theOpenPageComesBackAsToAStranger() = HapticsOnThePhoneTest.Site(COUNTING).use { site ->
        assumePagesOpen()
        val tab = opened(site, isPrivate = false)
        onMain { services.visits.visited(windows.store.tabs[tab]!!, "https://heron.invalid/", "Heron", VisitKind.Typed) }
        onMain { tab(tab).reload() }
        says(tab, "heron 2 2")
        clears()
        says(tab, "heron 1 1")
        assertTrue("the sheet stays", first.screen.isSheetOpen)
        runBlocking { assertTrue(services.visits.writeAll()) }
        // Neither what was there nor the page that came again.
        assertEquals(emptyList<String>(), history())
        onMain { tab(tab).reload() }
        says(tab, "heron 2 2")
    }

    @Test fun aPrivatePageStays() = HapticsOnThePhoneTest.Site(COUNTING).use { site ->
        assumePagesOpen()
        val tab = opened(site, isPrivate = true)
        val asked = site.asked.get()
        clears()
        says(tab, "heron 1 1")
        assertEquals("it was not loaded again", asked, site.asked.get())
        onMain { tab(tab).reload() }
        says(tab, "heron 2 2")
    }

    private fun opened(site: HapticsOnThePhoneTest.Site, isPrivate: Boolean): TabID {
        val tab = onMain { windows.store.open("http://127.0.0.1:${site.port}/", window = first.id, isPrivate = isPrivate) }
        says(tab, "heron 1 1")
        return tab
    }

    private fun says(tab: TabID, title: String) {
        val _ = eventually(title, { "${tab(tab).state.value}" }) { true.takeIf { tab(tab).state.value.run { this.title == title && !isLoading && failure == null } } }
    }

    private fun clears() {
        first.clearForPage()
        first.openSheet()
        pressInSheet("menu.settings")
        rollsToClear()
        pressInSheet("settings.clear")
        val before = services.clearing.state.value.count
        pressInSheet("settings.clearNow")
        eventually("it is done", { "${services.clearing.state.value}" }) { true.takeIf { services.clearing.state.value.run { count == before + 1 && !isClearing } } }
        assertFalse("it failed", services.clearing.state.value.hasFailed)
    }

    /** The row is the last one: on a low screen it lies below the edge. */
    private fun rollsToClear() = eventually("the row") {
        automation.clearCache()
        val seen = automation.rootInActiveWindow?.all()?.toList().orEmpty()
        fun AccessibilityNodeInfo.isOfSettings() = viewIdResourceName?.startsWith("settings.") == true
        if (seen.any { it.viewIdResourceName == "settings.clear" }) return@eventually true
        // The page behind the sheet scrolls too.
        val _ = seen.firstOrNull { node -> node.isScrollable && node.all().any { it.isOfSettings() } }?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
        null
    }

    private fun history() = runBlocking { services.core().main.recentVisits(10).map { it.url } }

    internal companion object {
        const val COUNTING = """<!doctype html><meta name=viewport content="width=device-width"><body style="background:#355;height:4000px"><script>
            const seen = 1 + Number(localStorage.seen || 0), met = 1 + Number((document.cookie.match(/met=(\d+)/) || [0, 0])[1]);
            localStorage.seen = seen; document.cookie = 'met=' + met + ';max-age=9999'; document.title = ['heron', seen, met].join(' ')</script>"""
    }
}
