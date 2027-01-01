package com.plainbrowser.app

import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.ui.shell.R as Shell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** In the wide window of an open fold, where More hangs from its button and the page keeps its light. */
@RunWith(AndroidJUnit4::class)
class SignsOverAPopoverTest : SignsTest(hasFieldSheet = false) {
    @Test fun aPopoverTurnsNothing() {
        assumeTrue("no window of 600 dp: a popover needs an open fold", onMain { first.resources.configuration.screenWidthDp >= 600 })
        night(true)
        opens("#999999")
        val gray = 0xFF999999.toInt()
        isReadable("popover-before", gray, isDark = false)
        val heard = mutableListOf<Boolean>()
        onMain {
            hears(heard)
            assertTrue(first.findViewById<View>(Shell.id.browserMore).performClick())
        }
        eventually("it is open") { true.takeIf { first.screen.isSheetOpen && sheetNow().getChildAt(1).run { isLaidOut && width > 0 } } }
        // Waits, so that it stands, and the strip has the page's own gray: nothing dims it, as a card would.
        isReadable("popover", gray, isDark = false)
        onMain { sheetNow().let { assertTrue("a popover, ${it.getChildAt(1).width} of ${it.width}", it.getChildAt(1).width < it.width * 2 / 3) } }
        onMain { first.screen.back() }
        eventually("it is gone") { true.takeIf { !first.screen.isSheetOpen } }
        isReadable("popover-after", gray, isDark = false)
        assertEquals("the signs never turned", emptyList<Boolean>(), onMain { heard.toList() })
    }
}
