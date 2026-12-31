package com.plainbrowser.uitests

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.testing.support.TestServer
import com.plainbrowser.uitests.IsolatedApp.Companion.ID
import com.plainbrowser.uitests.IsolatedApp.Companion.device
import com.plainbrowser.uitests.IsolatedApp.Companion.shell
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** A real page in the browser's own window, through what a person and Android do (`plans/suites.tsv`). */
@OpensPages
@RunWith(AndroidJUnit4::class)
class PageLifecycleTests {
    @After fun end() { shell("am force-stop $ID") }

    private fun launched(vararg arguments: String, store: String = TestIsolation.IN_MEMORY) = IsolatedApp(*arguments, store = store).apply {
        launch()
        waitForStoreReady()
    }

    private fun shows(text: String) = assertTrue("$text is not on the screen", device.wait(Until.hasObject(By.pkg(ID).textStartsWith(text)), IsolatedApp.LAUNCH_MS))

    /** The page of before comes back in a new process, and Plain itself asks the server for it. */
    @Test fun aPageFromTheServerAndARelaunch() = TestServer().use { server ->
        val _ = launched(TestIsolation.RESET, store = TestIsolation.TEST_STORE)
        val app = launched(store = TestIsolation.TEST_STORE)
        server.open("/count")
        shows("Load 1")
        val before = shell("pidof $ID").trim()
        Deeds.act("relaunch") {
            // Plain writes its tabs as it is left.
            device.pressHome()
            assertTrue(device.wait(Until.gone(By.pkg(ID)), IsolatedApp.waitMs))
            app.launch()
        }
        shows("Load 2")
        assertNotEquals(before, shell("pidof $ID").trim())
    }

    @Test fun oneLongScroll() = TestServer().use { server ->
        val _ = launched()
        server.open("/long")
        shows("Paragraph 1.")
        val last = By.pkg(ID).textStartsWith("Paragraph 80.")
        assertFalse("the page fits on the screen", device.hasObject(last))
        val page = checkNotNull(device.findObject(By.pkg(ID).scrollable(true))) { "nothing here scrolls" }
        page.setGestureMargin(page.visibleBounds.width() / 5)
        repeat(30) {
            if (!device.hasObject(last)) Deeds.act("fling") {
                IsolatedApp.checkOursInFront()
                page.fling(Direction.DOWN)
            }
        }
        assertTrue("the last paragraph after 30 flings", device.wait(Until.hasObject(last), IsolatedApp.waitMs))
    }
}
