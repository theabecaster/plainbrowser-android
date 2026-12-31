package com.plainbrowser.uitests

import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.plainbrowser.testing.phone.PhoneSettings
import com.plainbrowser.uitests.IsolatedApp.Companion.ID
import com.plainbrowser.uitests.IsolatedApp.Companion.checkOursInFront
import com.plainbrowser.uitests.IsolatedApp.Companion.device
import com.plainbrowser.uitests.IsolatedApp.Companion.shell
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** What Plain says where Android keeps something from it: so far a page that fails for want of a network. The debug arguments say that there is none: no switch of the phone is touched. */
@OpensPages
class SystemAccessTests {
    @After fun end() { shell("am force-stop $ID") }

    private fun fails(vararg arguments: String, says: String, buttons: List<String>) {
        val app = IsolatedApp(*arguments).apply {
            launch()
            waitForStoreReady()
        }
        app.typeAddress("http://nowhere.invalid/")
        app.pressReturn()
        assertTrue(says, device.wait(Until.hasObject(By.res(ID, "pageStateMessage").text(says)), IsolatedApp.LAUNCH_MS))
        assertEquals(buttons, listOf("pageStateButton", "pageStateSecond").mapNotNull { device.findObject(By.res(ID, it))?.text })
    }

    @Test fun offline() = fails("-PlainNetworkPath", "offline", says = "You're offline.", buttons = listOf("Try Again"))

    @Test fun testCellularOffErrorPage() = fails("-PlainSystemAccess", "cellular=denied", says = "Mobile data is off for Plain.", buttons = listOf("Open Settings", "Try Again"))

    /** The button leaves Plain, and what a person's phone shows there is theirs: only on an emulator. */
    @Test fun openSettings() {
        assumeTrue("not on a person's phone", PhoneSettings.isEmulator)
        testCellularOffErrorPage()
        val packages = InstrumentationRegistry.getInstrumentation().context.packageManager
        val name = packages.getApplicationLabel(packages.getApplicationInfo(ID, 0)).toString()
        checkOursInFront()
        device.findObject(By.res(ID, "pageStateButton")).click()
        assertTrue("Android's own page of $name", device.wait(Until.hasObject(By.pkg("com.android.settings").text(name)), IsolatedApp.LAUNCH_MS))
        assertTrue("and of no other app", device.hasObject(By.pkg("com.android.settings").text("Force stop")))
        device.pressBack()
        assertTrue("Plain is there again", device.wait(Until.hasObject(By.res(ID, "pageStateMessage").text("Mobile data is off for Plain.")), IsolatedApp.LAUNCH_MS))
    }
}
